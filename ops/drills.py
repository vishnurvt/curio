"""Break the running system on purpose, under load, and write down what shoppers would notice.

    CURIO_FAULTS_ENABLED=true docker compose up --build --wait
    python ops/drills.py                  # prints the results
    python ops/drills.py --write          # also updates docs/results/speed.md and .json

Needs Python 3.12 and Docker, nothing else. Each drill sends 200 requests a second for a minute and
breaks something part of the way through.
"""

from __future__ import annotations

import argparse
import json
import math
import os
import platform
import subprocess
import threading
import time
import urllib.request
from collections.abc import Callable
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ADMIN = "http://localhost:8081/actuator"
SECONDS = 60


def ask(path: str, body: dict | None = None) -> dict:
    request = urllib.request.Request(
        f"{ADMIN}/{path}",
        data=json.dumps(body).encode() if body else None,
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(request, timeout=30) as reply:
        return json.load(reply)


def recommendation_times() -> dict[float, int]:
    """How many recommendations the engine has answered within each time limit, in seconds."""
    with urllib.request.urlopen(f"{ADMIN}/prometheus", timeout=30) as reply:
        lines = reply.read().decode().splitlines()
    counts: dict[float, int] = {}
    for line in lines:
        if line.startswith("http_server_requests_seconds_bucket") and "/v1/recommend" in line:
            limit = float(line.split('le="')[1].split('"')[0])
            counts[limit] = counts.get(limit, 0) + int(float(line.rsplit(" ", 1)[1]))
    return counts


def slowest(before: dict[float, int], after: dict[float, int]) -> float:
    """The time limit, in milliseconds, that every recommendation in between stayed under."""
    grown = {limit: count - before.get(limit, 0) for limit, count in after.items()}
    total = max(grown.values())
    return 1000 * min(limit for limit, count in grown.items() if count == total)


def compose(*command: str) -> str:
    done = subprocess.run(
        ["docker", "compose", *command], cwd=ROOT, capture_output=True, text=True, encoding="utf-8"
    )
    # The load test fails on purpose when it misses a target. Its results are still what we want.
    if done.returncode and command[0] != "run":
        raise RuntimeError(f"docker compose {' '.join(command)} failed:\n{done.stderr}")
    return done.stdout + done.stderr


def fault(step: str, mode: str) -> None:
    ask("faults", {"step": step, "mode": mode})


def shoppers(rate: int, seconds: int = SECONDS) -> dict:
    """Runs the load test. Thresholds are ignored, because here we report what happened instead."""
    settings = {"RATE": rate, "DURATION": f"{seconds}s", "FORMAT": "json"}
    flags = [part for name, value in settings.items() for part in ("-e", f"{name}={value}")]
    before = recommendation_times()
    output = compose("run", "--rm", *flags, "load")
    for line in reversed(output.splitlines()):
        if line.startswith("{"):
            return {**json.loads(line), "slowest": slowest(before, recommendation_times())}
    raise RuntimeError(f"the load test gave no result:\n{output}")


def broken(break_it: Callable[[], None], fix_it: Callable[[], None]) -> Callable[[dict], None]:
    def during(_notes: dict) -> None:
        time.sleep(20)
        try:
            break_it()
            time.sleep(20)
        finally:
            fix_it()

    return during


def switch_and_roll_back(notes: dict) -> None:
    notes["switches"] = []
    time.sleep(15)
    for version in ("3-two-tower", "previous", "2-collaborative", "previous"):
        started = time.perf_counter()
        live = ask("releases", {"version": version})["active"]
        took = round(time.perf_counter() - started, 2)
        notes["switches"].append({"asked": version, "live": live, "seconds": took})
        time.sleep(6)


DRILLS: list[tuple[str, str, Callable[[dict], None] | None]] = [
    ("Nothing broken", "The reference.", None),
    (
        "Ranker fails",
        "Every ranker call throws an error for 20 seconds.",
        broken(lambda: fault("RANK", "FAIL"), lambda: fault("RANK", "NONE")),
    ),
    (
        "Ranker hangs",
        "Every ranker call takes 2 seconds, for 20 seconds.",
        broken(lambda: fault("RANK", "SLOW"), lambda: fault("RANK", "NONE")),
    ),
    (
        "Visitor model hangs",
        "The same for the model everything else depends on.",
        broken(lambda: fault("MATCH", "SLOW"), lambda: fault("MATCH", "NONE")),
    ),
    ("Releases switch", "Four switches, two of them rollbacks.", switch_and_roll_back),
    (
        "Database freezes",
        "PostgreSQL is paused for 20 seconds, so it accepts connections but never answers. All of "
        "these visitors are in the engine's memory by then. A new one would get popular listings.",
        broken(lambda: compose("pause", "db"), lambda: compose("unpause", "db")),
    ),
]


def run_drill(during: Callable[[dict], None] | None, rate: int) -> dict:
    notes: dict = {}
    failure: list[BaseException] = []

    def guarded() -> None:
        try:
            if during:
                during(notes)
        except BaseException as problem:
            failure.append(problem)

    side = threading.Thread(target=guarded)
    side.start()
    result = shoppers(rate)
    side.join()
    if failure:
        raise failure[0]
    return {**result, **notes}


def processor() -> str:
    if platform.system() == "Windows":
        import winreg

        key = r"HARDWARE\DESCRIPTION\System\CentralProcessor\0"
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, key) as found:
            return str(winreg.QueryValueEx(found, "ProcessorNameString")[0]).strip()
    try:
        lines = Path("/proc/cpuinfo").read_text("utf-8").splitlines()
        return next(
            line.split(":", 1)[1].strip() for line in lines if line.startswith("model name")
        )
    except (OSError, StopIteration):
        return platform.processor()


def page(facts: dict, drills: list[dict]) -> str:
    def ms(result: dict) -> str:
        v = result["recommendations"]
        shown = [f"{v[k]:.1f}" for k in ("med", "p(95)", "p(99)")]
        return " | ".join([*shown, f"under {math.ceil(result['slowest'])}"])

    def share(result: dict) -> str:
        total = sum(result["answers"].values())
        return ", ".join(f"{k} {v / total:.0%}" for k, v in result["answers"].items() if v)

    lines = [
        "# Speed and failure drills",
        "",
        f"Measured on {facts['date']} with [`ops/drills.py`](../../ops/drills.py): "
        f"{facts['rate']} requests a second for {SECONDS} seconds in each drill, "
        f"against {facts['listings']:,} listings.",
        "",
        f"**Hardware:** {facts['processor']}, {facts['cores']} threads. The engine, the database and "
        "the load generator all share this one laptop, so these are not datacentre numbers.",
        "",
        "**The mix:** 80% recommendations, 15% views and likes, 5% searches, from 2,000 visitors. "
        "Each recommendation is what the shop asks for: nine listings and how they were found. "
        "Requests arrive at a fixed rate whether or not earlier ones have finished, so a slow "
        "engine can't hide by slowing the test down.",
        "",
        "## Recommendations, in milliseconds",
        "",
        "| Drill | Median | 95% | 99% | Slowest | Failed | Answered by |",
        "|---|---:|---:|---:|---:|---:|---|",
    ]
    for d in drills:
        lines.append(f"| {d['name']} | {ms(d)} | {d['failedRecommendations']} | {share(d)} |")
    lines += [
        "",
        "The load generator measures all but the slowest, which comes from the engine's own timings. "
        "Docker Desktop moves its clock forward by almost a second twice every half minute, and the "
        "load generator counts that as waiting. The engine's timer isn't affected.",
        "",
        "What was broken:",
        "",
    ]
    lines += [f"- **{d['name']}.** {d['what']}" for d in drills]
    lines += [
        "",
        "## Other requests",
        "",
        "| Drill | Events: median | Events: 99% | Events refused | Searches: 99% |",
        "|---|---:|---:|---:|---:|",
    ]
    for d in drills:
        lines.append(
            f"| {d['name']} | {d['events']['med']:.1f} | {d['events']['p(99)']:.1f} | "
            f"{d['failedEvents']} of about {round(facts['rate'] * SECONDS * 0.15):,} | "
            f"{d['searches']['p(99)']:.1f} |"
        )
    lines += [
        "",
        "Events are refused while the database is frozen because the engine never says it saved "
        "something it didn't. The shop tells the visitor and keeps showing picks.",
        "",
        "## Switching releases under load",
        "",
        "| Asked for | Went live | Seconds |",
        "|---|---|---:|",
    ]
    for d in drills:
        for s in d.get("switches", []):
            lines.append(f"| `{s['asked']}` | `{s['live']}` | {s['seconds']:.2f} |")
    lines += [
        "",
        "Most of that time goes on checking the new release while the old one keeps answering.",
    ]
    if facts["steps"]:
        lines += [
            "",
            "## Finding the limit",
            "",
            "Nothing broken, 30 seconds at each rate. When there is more work than the processor can "
            "do in time, the engine answers with simpler picks instead of making everybody wait.",
            "",
            "| Requests a second | Median | 95% | 99% | Slowest | Failed | Never sent | Answered by |",
            "|---:|---:|---:|---:|---:|---:|---:|---|",
        ]
        for s in facts["steps"]:
            lines.append(
                f"| {s['rate']} | {ms(s)} | {s['failed']} | {s['neverSent']} | {share(s)} |"
            )
    return "\n".join(lines) + "\n"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rate", type=int, default=200)
    parser.add_argument("--steps", type=int, nargs="*", default=[400, 800, 1200])
    parser.add_argument("--only", nargs="*", help="names of drills to run, instead of all of them")
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    if args.write and args.only:
        parser.error("the results page needs every drill")

    for step in ("MATCH", "RANK"):
        fault(step, "NONE")
    live = ask("releases")
    print(f"live: {live['active']}, warming up")
    shoppers(args.rate, 20)

    drills = []
    for name, what, during in DRILLS:
        if args.only and name not in args.only:
            continue
        result = {"name": name, "what": what, **run_drill(during, args.rate)}
        drills.append(result)
        v = result["recommendations"]
        print(
            f"{name}: median {v['med']:.1f} ms, 99% {v['p(99)']:.1f} ms, "
            f"{result['failedRecommendations']} failed, {result['answers']}",
            flush=True,
        )
        time.sleep(5)
    steps = []
    for rate in args.steps:
        steps.append(shoppers(rate, 30))
        v = steps[-1]["recommendations"]
        print(f"{rate}/s: median {v['med']:.1f} ms, 99% {v['p(99)']:.1f} ms", flush=True)

    listings = json.load(urllib.request.urlopen("http://localhost:8080/v1/categories"))
    facts = {
        "date": date.today().isoformat(),
        "rate": args.rate,
        "processor": processor(),
        "cores": os.cpu_count(),
        "listings": sum(entry["listings"] for entry in listings),
        "steps": steps,
    }
    text = page(facts, drills)
    if args.write:
        out = ROOT / "docs" / "results"
        (out / "speed.md").write_text(text, "utf-8", newline="\n")
        record = json.dumps({"facts": facts, "drills": drills}, indent=2)
        (out / "speed.json").write_text(record + "\n", "utf-8", newline="\n")
        print("wrote docs/results/speed.md")
    else:
        print(text)


if __name__ == "__main__":
    main()
