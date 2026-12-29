# Data

Curio is trained on **MerRec**, a public dataset of activity on Mercari, a secondhand marketplace.

- **Source:** [mercari-us/merrec](https://huggingface.co/datasets/mercari-us/merrec) on Hugging Face, pinned to one revision
- **Paper:** Li and others, [MerRec: A Large-scale Multipurpose Mercari Dataset for Consumer-to-Consumer Recommendation Systems](https://arxiv.org/abs/2402.14230)
- **License:** [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/). Free for non-commercial use, with credit

**The data is not in this repository, and neither are models trained on it.** You download it yourself from the source. The small releases in [`fixtures/`](../fixtures) come from a made-up shop, so tests and the default demo need no download.

## What we use

One month (May 2023) and two departments: *Toys & Collectibles* and *Vintage & collectibles*. The download reads 64 of the month's 312 files and only the columns it needs, about 2.8 GB. It stops at a size limit and can be interrupted and resumed.

Each file holds complete histories for one range of shopper ids. The first and last shopper of each file are dropped, because their history may continue in another file.

The [data report](results/data-report.md) describes the slice in detail. In short:

| | |
|---|---:|
| Actions | 8,235,194 |
| Shoppers | 282,493 |
| Listings | 2,869,804 |
| Listings that can be recommended | 180,812 |

## From raw activity to training data

Three SQL files run in DuckDB, in [`ml/src/curio/sql`](../ml/src/curio/sql):

1. **Events.** One row per action, exact repeats removed.
2. **Listings.** One row per listing. Name, price and the rest come from the *first* time a listing was seen, so later edits can't leak backwards.
3. **Meetings.** When each shopper first met each listing, and what it led to.

A fourth builds a **snapshot**: which listings exist at a given moment and how popular they are, using only what came before it. Nine checks run at the end, and the pipeline stops if any fails.

## Which listings can be recommended

A listing is in the catalog at a given moment if:

- at least 3 shoppers have met it, and somebody did so in the last 3 days
- it hasn't been bought in the data
- it isn't held for a named buyer ("reserved for…")
- its title isn't adult or hateful

That comes to 180,812 of 2.9 million listings in the final run. Many real purchases are of listings outside it, because most listings are seen by only one or two people in this slice. Scores describe how well Curio picks **within** the catalog.

## Limits to know about

- **People could only click what Mercari showed them.** A good score partly means agreeing with Mercari's own recommendations. It suggests better picks but doesn't prove more sales. That would take a live experiment.
- **It is one month.** Seasons and slow trends don't show up.
- **"Sold" is incomplete.** We only see purchases by the shoppers in the slice.
- **No photos.** For secondhand goods, that is a lot of missing information.
