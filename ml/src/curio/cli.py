"""Command line for the whole pipeline. Run `curio --help` for the list of steps."""

from __future__ import annotations

import argparse
import logging
import sys
import warnings
from pathlib import Path

from curio.config import DEFAULT_BUDGET_BYTES, DEFAULT_FILES, REPO_ROOT, Paths


def _fetch(args: argparse.Namespace) -> None:
    from curio.fetch import fetch

    result = fetch(Paths().raw, args.files, round(args.max_gb * 1e9))
    rows = sum(f["rows"] for f in result["files"])
    print(f"done: read {rows:,} actions from {len(result['files'])} files")


def _sample(args: argparse.Namespace) -> None:
    from curio.synth import make_raw

    print(f"wrote {make_raw(Paths(name='sample').raw)}")


def _prepare(args: argparse.Namespace) -> None:
    from curio.prepare import prepare

    paths = Paths(name=args.data)
    for name, count in prepare(paths.raw, paths.warehouse).items():
        print(f"{name:>15}: {count:,}")


def _report(args: argparse.Namespace) -> None:
    from curio.prepare import open_warehouse
    from curio.report import data_report

    paths = Paths(name=args.data)
    con = open_warehouse(paths.warehouse, read_only=True)
    text = data_report(con, paths.raw)
    target = Path(args.out) if args.out else paths.results / "data-report.md"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(text, "utf-8", newline="\n")
    print(f"wrote {_short(target)}")


def _train(args: argparse.Namespace) -> None:
    import json

    import torch

    from curio.dataset import Warehouse
    from curio.experiment import FINAL, SAMPLE_SETTINGS, TUNING, Settings, World, run
    from curio.registry import record_run, register
    from curio.release import build_releases, code_version, parts_of, write_catalogue
    from curio.results import report, summarise

    # Notes about beta features and missing optional packages that nobody can act on.
    warnings.filterwarnings("ignore", message=".*[Ss]parse")
    for noisy in ("mlflow", "alembic", "torch"):
        logging.getLogger(noisy).setLevel(logging.ERROR)

    # Training runs on the graphics card, and extra processor threads only add heat.
    torch.set_num_threads(args.threads)
    device = torch.device(args.device or ("cuda" if torch.cuda.is_available() else "cpu"))
    paths = Paths(name=args.data)
    settings = SAMPLE_SETTINGS if args.data == "sample" else Settings()
    warehouse = Warehouse(paths.warehouse)
    world = World.load(warehouse)
    result = run(world, {"tuning": TUNING, "final": FINAL}[args.dates], settings, device)

    summary = summarise(result)
    paths.results.mkdir(parents=True, exist_ok=True)
    page = paths.results / f"models-{args.dates}.md"
    page.write_text(report(summary), "utf-8", newline="\n")
    page.with_suffix(".json").write_text(
        json.dumps(summary, indent=2) + "\n", "utf-8", newline="\n"
    )
    print(f"wrote {_short(page)}")
    run_id = record_run(paths.tracking, summary)

    if args.release:
        source = {"data": args.data, "code": code_version(), "run": run_id}
        parts = parts_of(world, result)
        for folder in build_releases(parts, paths.releases, summary["methods"], source):
            register(paths.tracking, run_id, folder)
            print(f"built {_short(folder)}")
        print(f"wrote {_short(write_catalogue(warehouse, result.snapshot, paths.releases))}")


def _releases(args: argparse.Namespace) -> None:
    from curio.registry import EngineRefused, activate, ask_engine

    tracking = Paths(name=args.data).tracking
    try:
        if args.version is None:
            state = ask_engine(args.engine)
            for version in state["available"]:
                print(f"{'*' if version == state['active'] else ' '} {version}")
            return
        state, noted = activate(tracking, args.engine, args.version)
    except EngineRefused as problem:
        sys.exit(f"not switched: {problem}")
    print(f"{state['active']} is live, previously {state['previous']}")
    if not noted:
        print("(not in the MLflow record on this machine)")


def _short(path: Path) -> Path:
    return path.relative_to(REPO_ROOT) if path.is_relative_to(REPO_ROOT) else path


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="curio", description=__doc__)
    steps = parser.add_subparsers(required=True, metavar="step")

    fetch = steps.add_parser("fetch", help="download a slice of MerRec, within a size limit")
    fetch.add_argument("--files", type=int, default=DEFAULT_FILES)
    fetch.add_argument("--max-gb", type=float, default=DEFAULT_BUDGET_BYTES / 1e9)
    fetch.set_defaults(run=_fetch)

    sample = steps.add_parser("sample", help="write made-up data instead of downloading")
    sample.set_defaults(run=_sample)

    prepare = steps.add_parser("prepare", help="run the SQL pipeline and its checks")
    prepare.set_defaults(run=_prepare)
    report = steps.add_parser("report", help="describe the data slice")
    report.add_argument("--out")
    report.set_defaults(run=_report)

    train = steps.add_parser("train", help="train every model, score them and write the results")
    train.add_argument("dates", choices=["tuning", "final"], help="which days to score on")
    train.add_argument("--release", action="store_true", help="also build releases for the engine")
    train.add_argument("--device", help="cuda or cpu; picked for you by default")
    train.add_argument("--threads", type=int, default=2, help="processor threads")
    train.set_defaults(run=_train)

    releases = steps.add_parser("releases", help="list releases or switch the running engine")
    releases.add_argument("version", nargs="?", help="a version, or 'previous' to roll back")
    releases.add_argument("--engine", default="http://localhost:8081", help="its admin address")
    releases.set_defaults(run=_releases)

    for step in (prepare, report, train, releases):
        step.add_argument("--data", choices=["mercari", "sample"], default="mercari")
    return parser


def main(argv: list[str] | None = None) -> None:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    args = build_parser().parse_args(argv)
    args.run(args)


if __name__ == "__main__":
    main()
