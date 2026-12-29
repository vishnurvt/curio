"""Command line for the whole pipeline. Run `curio --help` for the list of steps."""

from __future__ import annotations

import argparse
import sys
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
    for name, count in prepare(paths.raw, paths.prepared / "curio.duckdb").items():
        print(f"{name:>15}: {count:,}")


def _report(args: argparse.Namespace) -> None:
    from curio.prepare import open_warehouse
    from curio.report import data_report

    paths = Paths(name=args.data)
    con = open_warehouse(paths.prepared / "curio.duckdb", read_only=True)
    text = data_report(con, paths.raw)
    target = Path(args.out) if args.out else paths.results / "data-report.md"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(text, "utf-8", newline="\n")
    print(f"wrote {target.relative_to(REPO_ROOT) if target.is_relative_to(REPO_ROOT) else target}")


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
    for step in (prepare, report):
        step.add_argument("--data", choices=["mercari", "sample"], default="mercari")
    return parser


def main(argv: list[str] | None = None) -> None:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    args = build_parser().parse_args(argv)
    args.run(args)


if __name__ == "__main__":
    main()
