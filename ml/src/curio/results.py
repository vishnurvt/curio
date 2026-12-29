"""Turn a scored run into numbers for the record and a page people can read."""

from __future__ import annotations

import itertools
from dataclasses import asdict

import numpy as np

from curio.experiment import METHODS, RunResult, Scores
from curio.metrics import Estimate

KEY = "recall@10"
LADDER = ("popular", "popular_in_category", "group", "match", "ranked")
HISTORY_BANDS = ((1, 2), (3, 9), (10, 49), (50, 10**9))
GAPS = (
    ("Under a minute", 0, 60),
    ("A minute to an hour", 60, 3600),
    ("An hour to a day", 3600, 86400),
    ("Over a day", 86400, 2**31),
)


def _plain(value: Estimate) -> dict[str, float]:
    return {name: round(number, 5) for name, number in asdict(value).items()}


def summarise(result: RunResult) -> dict:
    scores = result.scores
    out: dict = {
        "run": result.dates.name,
        "dates": asdict(result.dates),
        "settings": asdict(result.settings),
        "facts": {name: round(value, 4) for name, value in result.facts.items()},
        "methods": {
            method: {
                **{m: _plain(scores.estimate(method, m)) for m in ("recall@10", "ndcg@10")},
                "coverage": round(scores.coverage(method), 4),
            }
            for method in METHODS
        },
        "gains": {
            f"{better} over {base}": {
                m: _plain(scores.gain(better, base, m)) for m in ("recall@10", "ndcg@10")
            }
            for base, better in _steps()
        },
        "by_history": _by_history(scores),
        "by_gap": _by_gap(scores),
    }
    if result.new_scores is not None:
        new = result.new_scores
        out["new_listings"] = {
            "questions": len(new.shopper),
            "candidates": new.catalogue_size,
            "chance": new.chance(),
            "methods": {m: _plain(new.recall(m)) for m in new.ranks},
        }
    return out


def _steps() -> list[tuple[str, str]]:
    return [*itertools.pairwise(LADDER), ("ranked", "served")]


def _by_history(scores: Scores) -> list[dict]:
    rows = []
    for low, high in HISTORY_BANDS:
        chosen = np.flatnonzero((scores.seen >= low) & (scores.seen <= high))
        if len(chosen) == 0:
            continue
        rows.append(
            {
                "from": low,
                "to": high if high < 10**9 else None,
                "questions": len(chosen),
                "methods": {m: _plain(scores.estimate(m, KEY, chosen)) for m in LADDER},
            }
        )
    return rows


def _by_gap(scores: Scores) -> list[dict]:
    rows = []
    for title, low, high in GAPS:
        chosen = np.flatnonzero((scores.since >= low) & (scores.since < high))
        if len(chosen):
            methods = {m: _plain(scores.estimate(m, KEY, chosen)) for m in LADDER}
            rows.append({"gap": title, "questions": len(chosen), "methods": methods})
    return rows


def _share(value: dict[str, float], points: bool = False) -> str:
    sign = "+" if points and value["value"] > 0 else ""
    unit = " points" if points else "%"
    low, high = value["low"] * 100, value["high"] * 100
    return f"{sign}{value['value'] * 100:.2f}{unit} ({low:.2f} to {high:.2f})"


def report(summary: dict) -> str:
    facts, dates = summary["facts"], summary["dates"]
    lines = [
        f"# Model results: {summary['run']} run",
        "",
        f"The two-tower model learned from {dates['start']} up to {dates['towers_end']}, the ranker "
        f"from the days up to {dates['ranker_end']}, and everything was scored on the days up to "
        f"{dates['scored_end']} (each end date is not included).",
        "",
        "**The question.** Given what a shopper did before they first met a listing, would we have "
        "suggested it? The right answer is a listing they then liked, carted, offered on or bought. "
        f"There are {facts['questions']:,} such questions from {facts['shoppers']:,} shoppers. Each "
        f"method picks from the same {facts['catalogue']:,} listings.",
        "",
        "Recall@10 is how often the right listing was in the first ten. NDCG@10 also rewards placing "
        "it higher. Both are averaged per shopper, so heavy users don't count more. The ranges are "
        "95% intervals from resampling shoppers.",
        "",
        "## What each step adds",
        "",
        "| Method | Recall@10 | NDCG@10 | Share of listings ever shown |",
        "|---|---:|---:|---:|",
    ]
    for method, title in METHODS.items():
        row = summary["methods"][method]
        lines.append(
            f"| {title} | {_share(row['recall@10'])} | {row['ndcg@10']['value']:.4f} "
            f"| {row['coverage']:.1%} |"
        )
    lines += ["", "| Step | Change in Recall@10 | Clear of zero? |", "|---|---:|---|"]
    for base, better in _steps():
        gain = summary["gains"][f"{better} over {base}"]["recall@10"]
        clear = "yes" if gain["low"] > 0 or gain["high"] < 0 else "no"
        lines.append(f"| {METHODS[base]} → {METHODS[better]} | {_share(gain, True)} | {clear} |")
    lines += [
        "",
        f"The candidate step found the right listing {facts['candidates_found']:.1%} of the time, "
        "which is the most the ranker could ever reach.",
        "",
        "## By length of history",
        "",
        "| Listings seen before | Questions | " + " | ".join(METHODS[m] for m in LADDER) + " |",
        "|---|---:|" + "---:|" * len(LADDER),
    ]
    for band in summary["by_history"]:
        span = (
            f"{band['from']} or more" if band["to"] is None else f"{band['from']} to {band['to']}"
        )
        cells = " | ".join(f"{band['methods'][m]['value']:.2%}" for m in LADDER)
        lines.append(f"| {span} | {band['questions']:,} | {cells} |")
    lines += [
        "",
        "## By time since the shopper's last action",
        "",
        "People often look at several similar listings in a row, and the next one is easier to guess "
        "in the middle of that than days later.",
        "",
        "| Time since last action | Questions | " + " | ".join(METHODS[m] for m in LADDER) + " |",
        "|---|---:|" + "---:|" * len(LADDER),
    ]
    for band in summary["by_gap"]:
        cells = " | ".join(f"{band['methods'][m]['value']:.2%}" for m in LADDER)
        lines.append(f"| {band['gap']} | {band['questions']:,} | {cells} |")
    if "new_listings" in summary:
        new = summary["new_listings"]
        lines += [
            "",
            "## Listings nobody had met before",
            "",
            f"The same question for {new['questions']:,} first meetings with listings that appeared "
            f"during the scored days, picking from {new['candidates']:,} of them. Popularity has "
            "nothing to go on here.",
            "",
            "| Method | Recall@10 |",
            "|---|---:|",
            f"| Guessing | {new['chance'] * 100:.3f}% |",
        ]
        for method, value in new["methods"].items():
            lines.append(f"| {METHODS[method]} | {_share(value)} |")
    lines += [
        "",
        "## Is anything leaking?",
        "",
        "Scores this far above popularity should be doubted first. As a check, every question was "
        "asked again with another shopper's history. The full engine's Recall@10 fell from "
        f"{summary['methods']['ranked']['recall@10']['value']:.2%} to "
        f"{facts['swapped_ranked']:.2%}, so its skill comes from the shopper's own history.",
        "",
        "## What these numbers don't show",
        "",
        f"- {facts['without_history']:.1%} of the questions came from shoppers with no history yet. "
        "They are left out, because every method can only show popular listings then.",
        "- Only listings with some recent activity can be suggested, so most of what shoppers met is "
        "out of reach for every method here.",
        "- Shoppers could only react to what the shop showed them at the time. A good suggestion they "
        "never saw counts as a miss, so these scores compare methods and don't predict sales.",
        "",
    ]
    return "\n".join(lines)
