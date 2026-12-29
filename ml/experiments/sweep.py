"""Try one change at a time on the tuning days, and keep a table of what each did.

    uv run --extra gpu python experiments/sweep.py towers
    uv run --extra gpu python experiments/sweep.py ranker --tower data/mercari/models/tower-base.pt
    uv run --extra gpu python experiments/sweep.py page --tower data/mercari/models/tower-base.pt

Results go to docs/results/tuning.json and tuning.md. Finished rows are skipped, so it can be stopped and resumed.
The final test days are never touched here.
"""

from __future__ import annotations

import argparse
import json
import time
import warnings
from dataclasses import asdict, replace
from pathlib import Path

import numpy as np
import torch

from curio.config import Paths
from curio.dataset import Warehouse
from curio.experiment import (
    TUNING,
    Scores,
    Settings,
    World,
    make_yardsticks,
    run,
    score,
    train_tower,
)
from curio.metrics import compare
from curio.models.collaborative import CollaborativeSettings
from curio.models.two_tower import TwoTower
from curio.models.yardsticks import YardstickSettings
from curio.recommend import ServingSettings

# Where the search began. The defaults have since moved to what it found.
START = Settings(
    collaborative=CollaborativeSettings(recency_decay=0.85),
    yardsticks=YardstickSettings(title_decay=0.85, item_to_item_decay=0.85),
    serving=ServingSettings(max_per_group=2, max_per_brand=4),
)

TOWERS: dict[str, dict] = {
    "base": {},
    "temperature 0.07": {"temperature": 0.07},
    "temperature 0.035": {"temperature": 0.035},
    "views count 0.1": {"view_weight": 0.1},
    "views count 0.6": {"view_weight": 0.6},
    "learning rate 4e-3": {"learning_rate": 4e-3},
    "128 numbers per listing": {"dim": 128},
    "16384 random listings": {"extra_negatives": 16384},
    "2 passes": {"epochs": 2},
    "6 passes": {"epochs": 6},
}

RANKER: dict[str, tuple[str, dict]] = {
    "base": ("ranker", {}),
    "ranker 128 wide": ("ranker", {"hidden": 128}),
    "ranker 32 wide": ("ranker", {"hidden": 32}),
    "ranker 16 passes": ("ranker", {"epochs": 16}),
    "ranker no dropout": ("ranker", {"dropout": 0.0}),
    "400 two-tower candidates": ("serving", {"match_candidates": 400}),
    "100 two-tower candidates": ("serving", {"match_candidates": 100}),
    "200 group candidates": ("serving", {"group_candidates": 200}),
    "3 per group, 6 per brand": ("serving", {"max_per_group": 3, "max_per_brand": 6}),
    "4 per group, 8 per brand": ("serving", {"max_per_group": 4, "max_per_brand": 8}),
    "6 per group, 12 per brand": ("serving", {"max_per_group": 6, "max_per_brand": 12}),
    "100 related groups": ("collaborative", {"neighbours": 100}),
    "20 related groups": ("collaborative", {"neighbours": 20}),
    "history decay 0.3": ("decay", {"decay": 0.3}),
    "history decay 0.5": ("decay", {"decay": 0.5}),
    "history decay 0.7": ("decay", {"decay": 0.7}),
    "history decay 0.95": ("decay", {"decay": 0.95}),
    "popularity over 3 days": ("snapshot", {"popularity_days": 3}),
    "popularity over 1 day": ("snapshot", {"popularity_days": 1}),
    "shrink 30": ("collaborative", {"shrink": 30.0}),
    "shrink 3": ("collaborative", {"shrink": 3.0}),
}


# Places on the first page promised to each of the three newest interests, for shoppers who have met
# fewer than ten listings and for everybody else.
PAGE: dict[str, tuple[int, int]] = {
    "1 and 1": (1, 1),
    "2 and 1": (2, 1),
    "3 and 1": (3, 1),
    "3 and 3": (3, 3),
}

COLUMNS = {
    "match_recall@200": "Two-tower, first 200",
    "match": "Two-tower",
    "ranked": "+ ranker",
    "varied": "+ variety rule",
    "group": "Collaborative",
    "item_to_item": "Item-to-item",
    "title": "Title matching",
}

CHOSEN = """
## What was chosen, and why

- **64 numbers per listing.** 128 improved the ranked list by 0.6 points (0.1 to 1.1, comparing the
  same shoppers), but what the shop shows by only 0.2 (-0.3 to 0.7). It would double the time and
  memory of the search, so it isn't worth it here.
- **Three passes.** Six learns the training days too well and does worse on new ones.
- **3 per product group and 6 per brand.** Tighter limits throw away good picks. Looser ones score
  higher still, but let one brand fill the page. With these, at most 6 of the 8 picks on a page can
  share a brand, and at most 3 a product type.
- **History decay 0.5.** What somebody just looked at says far more than what they saw before. This
  mostly helps the simple methods, and they should be compared at their best. Item-to-item keeps
  0.85, which suits it better.
- **2 places per interest for new shoppers and 1 for others.** Showing all of
  somebody's interests is worth some accuracy to us, up to about one point of Recall@10. This costs
  0.7, and for new shoppers the loss can't be told from zero. A third place would cost them three
  times as much.
- **Everything else stays as it was.** The other changes are too small to tell from noise, so there
  is no reason to prefer them.
"""


def page(table: dict) -> str:
    """The table as a page, with each change shown against the row it started from."""
    lines = [
        "# Settings tried",
        "",
        "Each row changes one thing and is scored on the tuning days (May 24 to 26). The numbers are "
        "Recall@10 in percent, except the first column, which is Recall@200. Differences under about "
        "half a point are within the noise of which shoppers were sampled.",
    ]
    for part, title in (("towers", "Two-tower model"), ("ranker", "Everything after it")):
        rows = table.get(part)
        if not rows:
            continue
        lines += ["", f"## {title}", "", "| Change | " + " | ".join(COLUMNS.values()) + " |"]
        lines.append("|---|" + "---:|" * len(COLUMNS))
        for name, row in rows.items():
            cells = [f"{row[c] * 100:.1f}" if c in row else "" for c in COLUMNS]
            shown = "Starting point" if name == "base" else name
            lines.append(f"| {shown} | " + " | ".join(cells) + " |")
    if table.get("page"):
        lines += [
            "",
            "## Sharing the first page",
            "",
            "Somebody who likes three different things can get a page about only one of them. This rule "
            "promises each of the three newest interests some of the first nine places. The first number "
            "is for shoppers who have met fewer than ten listings, the second for everybody else. "
            "Changes are in points of Recall@10 against the variety rule alone, with 95% intervals. The "
            "last column is how many of those interests show up on the first page.",
            "",
            "| Places per interest | All shoppers | Under ten listings met | Interests shown |",
            "|---|---:|---:|---:|",
        ]
        for name, row in table["page"].items():
            cells = [
                "{:+.2f} ({:+.2f} to {:+.2f})".format(
                    *(100 * row[who][k] for k in ("value", "low", "high"))
                )
                for who in ("all", "new")
            ]
            shown = f"{row['shown_before']:.0%} → {row['shown']:.0%}"
            lines.append(f"| {name} | " + " | ".join(cells) + f" | {shown} |")
    return "\n".join(lines) + "\n" + CHOSEN


def page_row(scores: Scores) -> dict:
    """What sharing the page costs, and what it shows for that."""
    new = np.flatnonzero(scores.seen < ServingSettings().new_visitor_below)
    rows = {"all": np.arange(len(scores.seen)), "new": new}
    changes = {}
    for who, chosen in rows.items():
        change = compare(
            scores.metric("served", "recall@10", chosen),
            scores.metric("varied", "recall@10", chosen),
            scores.shopper[chosen],
        )
        changes[who] = {name: round(value, 5) for name, value in asdict(change).items()}
    return {
        **changes,
        "shown_before": round(float(np.nanmean(scores.interests_shown["varied"])), 4),
        "shown": round(float(np.nanmean(scores.interests_shown["served"])), 4),
    }


def try_pages(world: World, tower: TwoTower, device: torch.device) -> dict:
    """One trained model, scored once for every way of sharing the page."""
    settings = Settings()
    result = run(world, TUNING, settings, device, tower=tower, checks=False)
    yardsticks = make_yardsticks(world, result.snapshot, settings, device)
    rows = {}
    for name, (new, each) in PAGE.items():
        serving = replace(settings.serving, places_each_new=new, places_each=each)
        rows[name] = page_row(
            score(
                result.catalogue, result.lookup, tower, result.ranker, result.questions,
                replace(settings, serving=serving), yardsticks,
            )
        )  # fmt: skip
        print(name, rows[name], flush=True)
    return rows


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("part", choices=["towers", "ranker", "page"])
    parser.add_argument("--tower", type=Path, help="reuse a trained two-tower model")
    parser.add_argument("--only", nargs="*", help="names of rows to run")
    args = parser.parse_args()
    warnings.filterwarnings("ignore")
    torch.set_num_threads(2)
    paths = Paths()
    out = paths.results / "tuning.json"
    table = json.loads(out.read_text("utf-8")) if out.exists() else {}
    done = table.setdefault(args.part, {})
    world, device = World.load(Warehouse(paths.warehouse)), torch.device("cuda")
    base = START

    tower = None
    if args.part != "towers":
        tower = TwoTower(world.listings.sizes, base.two_tower).to(device)
        tower.load_state_dict(torch.load(args.tower))
        tower.eval()
    if args.part == "page":
        done.update(try_pages(world, tower, device))
        out.write_text(json.dumps(table, indent=2) + "\n", "utf-8", newline="\n")
        out.with_suffix(".md").write_text(page(table), "utf-8", newline="\n")
        return

    for name in args.only or (TOWERS if args.part == "towers" else RANKER):
        if name in done:
            continue
        started = time.time()
        if args.part == "towers":
            settings = replace(base, two_tower=replace(base.two_tower, **TOWERS[name]))
            saved = paths.models / f"tower-{name.replace(' ', '-')}.pt"
            if saved.exists():
                model = TwoTower(world.listings.sizes, settings.two_tower).to(device)
                model.load_state_dict(torch.load(saved))
                model.eval()
            else:
                model = train_tower(world, TUNING, settings, device)
                paths.models.mkdir(parents=True, exist_ok=True)
                torch.save(model.state_dict(), saved)
        else:
            part, change = RANKER[name]
            if part == "decay":  # used by three methods
                decay = change["decay"]
                settings = replace(
                    base,
                    collaborative=replace(base.collaborative, recency_decay=decay),
                    yardsticks=YardstickSettings(decay, decay),
                )
            else:
                settings = replace(base, **{part: replace(getattr(base, part), **change)})
            assert tower is not None
            model = tower
        scores = run(world, TUNING, settings, device, tower=model, checks=False).scores
        done[name] = {
            **{
                method: round(scores.estimate(method, "recall@10").value, 5)
                for method in ("group", "item_to_item", "title", "match", "ranked", "varied")
            },
            "match_recall@200": round(scores.estimate("match", "recall@200").value, 5),
            "ranked_ndcg@10": round(scores.estimate("ranked", "ndcg@10").value, 5),
            "minutes": round((time.time() - started) / 60, 1),
        }
        out.write_text(json.dumps(table, indent=2) + "\n", "utf-8", newline="\n")
        out.with_suffix(".md").write_text(page(table), "utf-8", newline="\n")
        print(name, done[name], flush=True)
        torch.cuda.empty_cache()


if __name__ == "__main__":
    main()
