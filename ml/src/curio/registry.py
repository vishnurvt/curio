"""Keep a record of every run and release in MLflow, and switch the engine between releases.

MLflow is the record. The engine never depends on it: a release folder holds everything needed to
serve, so recommendations keep working when this is unavailable.
"""

from __future__ import annotations

import json
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

MODEL = "curio"
LIVE = "live"


class EngineRefused(RuntimeError):
    """The engine would not switch, and kept serving what it had."""


def _client(tracking: Path) -> Any:
    from mlflow import MlflowClient

    tracking.parent.mkdir(parents=True, exist_ok=True)
    uri = f"sqlite:///{tracking.as_posix()}"
    return MlflowClient(tracking_uri=uri, registry_uri=uri)


def _flat(values: dict, prefix: str = "") -> dict[str, Any]:
    out: dict[str, Any] = {}
    for name, value in values.items():
        if isinstance(value, dict):
            out |= _flat(value, f"{prefix}{name}.")
        else:
            out[prefix + name] = value
    return out


def record_run(tracking: Path, summary: dict) -> str:
    """Store a run's settings and scores. Returns its id."""
    client = _client(tracking)
    name = f"curio-{summary['run']}"
    experiment = client.get_experiment_by_name(name)
    experiment_id = experiment.experiment_id if experiment else client.create_experiment(name)
    run = client.create_run(experiment_id)
    run_id = run.info.run_id
    for key, value in _flat(summary["settings"]).items():
        client.log_param(run_id, key, value)
    for method, row in summary["methods"].items():
        for metric in ("recall@10", "ndcg@10"):
            client.log_metric(run_id, f"{method}.{metric.replace('@', '_')}", row[metric]["value"])
        client.log_metric(run_id, f"{method}.coverage", row["coverage"])
    client.set_terminated(run_id)
    return run_id


def register(tracking: Path, run_id: str, release: Path) -> None:
    """Add a release to the model registry, pointing at the run it came from."""
    client = _client(tracking)
    if not client.search_registered_models(f"name = '{MODEL}'"):
        client.create_registered_model(MODEL)
    manifest = json.loads((release / "manifest.json").read_text("utf-8"))
    client.create_model_version(
        MODEL,
        source=f"runs:/{run_id}/{release.name}",
        run_id=run_id,
        description=manifest["title"],
        tags={"release": release.name, "snapshot": manifest["snapshot"]},
    )


def _mark_live(tracking: Path, release: str) -> bool:
    """Point the `live` alias at the newest registration of a release."""
    client = _client(tracking)
    found = [
        version
        for version in client.search_model_versions(f"name = '{MODEL}'")
        if version.tags.get("release") == release
    ]
    if not found:
        return False
    newest = max(found, key=lambda version: int(version.version))
    client.set_registered_model_alias(MODEL, LIVE, newest.version)
    return True


def live_release(tracking: Path) -> str | None:
    from mlflow.exceptions import MlflowException

    try:
        return _client(tracking).get_model_version_by_alias(MODEL, LIVE).tags.get("release")
    except MlflowException:
        return None


def ask_engine(engine: str, version: str | None = None) -> dict:
    """Ask which release is live, or switch to one. `previous` rolls back."""
    body = None if version is None else json.dumps({"version": version}).encode()
    request = urllib.request.Request(
        f"{engine.rstrip('/')}/actuator/releases",
        data=body,
        headers={"Content-Type": "application/json", "Accept": "application/json"},
    )
    try:
        with urllib.request.urlopen(request, timeout=120) as reply:
            return json.load(reply)
    except urllib.error.HTTPError as problem:
        try:
            detail = json.load(problem).get("error", str(problem))
        except ValueError:
            detail = str(problem)
        raise EngineRefused(detail) from None
    except urllib.error.URLError as problem:
        raise EngineRefused(f"can't reach the engine at {engine}: {problem.reason}") from None


def activate(tracking: Path, engine: str, version: str) -> tuple[dict, bool]:
    """Switch the engine first, then note it. The record never claims a switch that didn't happen."""
    state = ask_engine(engine, version)
    return state, tracking.exists() and _mark_live(tracking, state["active"])
