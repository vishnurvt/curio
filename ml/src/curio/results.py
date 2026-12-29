"""Turn a scored run into numbers for the record and a page people can read."""

from __future__ import annotations

import itertools
from dataclasses import asdict

import numpy as np

from curio.experiment import METHODS, YARDSTICKS, RunResult, Scores
from curio.metrics import Estimate

KEY = "recall@10"
LADDER = ("popular", "popular_in_category", "group", "match", "ranked", "varied", "served")
DETAIL = ("popular", "group", "title", "match", "ranked", "served")  # columns of the breakdowns
# The trained models against the best simple ones.
CHECKS = (("item_to_item", "match"), ("title", "match"), ("title", "served"))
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
            for base, better in (*_steps(), *CHECKS)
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
    return list(itertools.pairwise(LADDER))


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
                "methods": {m: _plain(scores.estimate(m, KEY, chosen)) for m in DETAIL},
            }
        )
    return rows


def _by_gap(scores: Scores) -> list[dict]:
    rows = []
    for title, low, high in GAPS:
        chosen = np.flatnonzero((scores.since >= low) & (scores.since < high))
        if len(chosen):
            methods = {m: _plain(scores.estimate(m, KEY, chosen)) for m in DETAIL}
            rows.append({"gap": title, "questions": len(chosen), "methods": methods})
    return rows


def _share(value: dict[str, float], points: bool = False) -> str:
    sign = "+" if points and value["value"] > 0 else ""
    unit = " points" if points else "%"
    low, high = value["low"] * 100, value["high"] * 100
    return f"{sign}{value['value'] * 100:.2f}{unit} ({low:.2f} to {high:.2f})"


def report(summary: dict) -> str:
    facts, dates = summary["facts"], summary["dates"]
    methods, served = summary["methods"], summary["methods"]["served"]["recall@10"]
    quick = sum(b["questions"] for b in summary["by_gap"] if b["gap"] == GAPS[0][0])
    lines = [
        f"# Model results: {summary['run']} run",
        "",
        f"The two-tower model learned from {dates['start']} up to {dates['towers_end']}, the ranker "
        f"from the days up to {dates['ranker_end']}, and everything was scored on the days up to "
        f"{dates['scored_end']} (each end date is not included).",
        "",
        *(
            [
                "**Settings were chosen on these days**, so these scores are a little optimistic. "
                "The final run is the one to quote.",
                "",
            ]
            if summary["run"] == "tuning"
            else [
                "**These days were scored twice.** The first time was before the shared page existed. "
                "That rule was then chosen on the tuning days, and this second run measures it. No "
                "other setting changed. The models were trained again, though, and training on a "
                "graphics card never gives exactly the same model twice. That alone moved the ranker "
                "from 24.09% to 24.32%.",
                "",
            ]
        ),
        "**The question.** Given what a shopper did before they first met a listing, would we have "
        "suggested it? The right answer is a listing they then liked, carted, offered on or bought. "
        f"There are {facts['questions']:,} such questions from {facts['shoppers']:,} shoppers, at most "
        f"{summary['settings']['max_per_shopper']} each. Each method picks from the same "
        f"{facts['catalogue']:,} listings.",
        "",
        f"**The answer.** What the shop shows has the right listing in its first ten "
        f"{_share(served)} of the time. Guessing would manage {facts['chance']:.3%}.",
        "",
        "**What is left out.** Only listings that were already active can be suggested, and that is "
        f"{facts['liked_in_catalogue']:.1%} of the {facts['liked']:,} listings shoppers went on to like "
        "or more in these days. The rest are not in the questions at all, so this is a score for "
        "picking among known listings, not for finding everything a shopper will like. "
        f"{facts['liked_unknown_before']:.0%} of them had never appeared in our data before.",
        "",
        "Recall@10 is how often the right listing was in the first ten. NDCG@10 also rewards placing "
        "it higher. Both are averaged per shopper, so heavy users don't count more. The ranges are "
        "95% intervals from resampling shoppers.",
        "",
        "## Every method",
        "",
        "| Method | Recall@10 | NDCG@10 | Listings that made anybody's first 48 |",
        "|---|---:|---:|---:|",
    ]
    for method, title in METHODS.items():
        row = methods[method]
        note = " *" if method in YARDSTICKS else ""
        lines.append(
            f"| {title}{note} | {_share(row['recall@10'])} | {row['ndcg@10']['value']:.4f} "
            f"| {row['coverage']:.1%} |"
        )
    lines += [
        "",
        "\\* Only here to compare with. The engine doesn't serve these. Title matching ranks listings "
        "by the words they share with what the shopper looked at, and needs no training.",
        "",
        "## What each step adds",
        "",
        "| Step | Change in Recall@10 | Clear of zero? |",
        "|---|---:|---|",
    ]
    for base, better in (*_steps(), *CHECKS):
        gain = summary["gains"][f"{better} over {base}"]["recall@10"]
        clear = "yes" if gain["low"] > 0 or gain["high"] < 0 else "no"
        lines.append(f"| {METHODS[base]} → {METHODS[better]} | {_share(gain, True)} | {clear} |")
    lines += [
        "",
        f"The candidate step found the right listing {facts['candidates_found']:.1%} of the time, "
        "which is the most the ranker could ever reach. The last two steps give up some of the score on "
        "purpose. The variety rule keeps one brand or product from filling the page. The shared page "
        "keeps places for each of the shopper's three newest interests. Of those with anything to "
        f"suggest, {facts['interests_shown_served']:.0%} show up among the first "
        f"{summary['settings']['serving']['page_length']} listings, against "
        f"{facts['interests_shown_varied']:.0%} without it.",
        "",
        "## By length of history",
        "",
        "| Listings seen before | Questions | " + " | ".join(METHODS[m] for m in DETAIL) + " |",
        "|---|---:|" + "---:|" * len(DETAIL),
    ]
    for band in summary["by_history"]:
        span = (
            f"{band['from']} or more" if band["to"] is None else f"{band['from']} to {band['to']}"
        )
        cells = " | ".join(f"{band['methods'][m]['value']:.2%}" for m in DETAIL)
        lines.append(f"| {span} | {band['questions']:,} | {cells} |")
    lines += [
        "",
        "## By time since the shopper's last action",
        "",
        "People often look at several similar listings in a row, and the next one is easier to guess "
        f"in the middle of that than days later. {quick / facts['questions']:.0%} of the questions "
        "come less than a minute after the last action.",
        "",
        "| Time since last action | Questions | " + " | ".join(METHODS[m] for m in DETAIL) + " |",
        "|---|---:|" + "---:|" * len(DETAIL),
    ]
    for band in summary["by_gap"]:
        cells = " | ".join(f"{band['methods'][m]['value']:.2%}" for m in DETAIL)
        lines.append(f"| {band['gap']} | {band['questions']:,} | {cells} |")
    if "new_listings" in summary:
        new = summary["new_listings"]
        lines += [
            "",
            "## Listings with no earlier activity",
            "",
            f"The same question for {new['questions']:,} first meetings with listings that first "
            f"appear in our data during the scored days, picking from {new['candidates']:,} of them. "
            "Some of these are new, others simply had no visitors in our slice before. Either way "
            "popularity has nothing to go on. Collaborative filtering can't tell listings of one "
            "product group apart here, so its ties are settled by listing number.",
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
        "asked again with another shopper's history, so a method can only use what is true for "
        "everybody:",
        "",
        "| Method | Own history | Somebody else's |",
        "|---|---:|---:|",
        *(
            f"| {METHODS[m]} | {methods[m]['recall@10']['value']:.2%} | {facts[f'swapped_{m}']:.3%} |"
            for m in ("popular", "match", "ranked", "served")
        ),
        "",
        "This rules out the catalogue or popularity giving answers away. It can't show a leak through "
        "the history itself. For that, tests check that a history holds only what came before the "
        "question, and that changing later events changes nothing that was learned.",
        "",
        "## What these numbers don't show",
        "",
        f"- {facts['without_history']:.1%} of the questions came from shoppers with no history yet. "
        "They are left out, because every method can only show popular listings then.",
        "- Shoppers could only react to what the shop showed them at the time. A good suggestion they "
        "never saw counts as a miss, and following the shop's own similar listings counts in our "
        "favour. So these scores compare methods and don't predict sales.",
        '- "First met" means first seen in our slice, which starts on '
        f"{dates['start']}. A shopper may have known a listing from before.",
        "- The ranges cover which shoppers were sampled, not which days, nor the luck of one training "
        "run. Small differences between the tuning and final runs mean little.",
        "",
    ]
    return "\n".join(lines)
