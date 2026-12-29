# Settings tried

Each row changes one thing and is scored on the tuning days (May 24 to 26). The numbers are Recall@10 in percent, except the first column, which is Recall@200. Differences under about half a point are within the noise of which shoppers were sampled.

## Two-tower model

| Change | Two-tower, first 200 | Two-tower | + ranker | + variety rule | Collaborative | Item-to-item | Title matching |
|---|---:|---:|---:|---:|---:|---:|---:|
| Starting point | 57.1 | 21.6 | 25.1 | 20.1 | 3.4 | 7.5 | 13.3 |
| temperature 0.07 | 58.1 | 21.5 | 25.0 | 20.2 | 3.4 | 7.5 | 13.3 |
| temperature 0.035 | 56.9 | 21.1 | 25.1 | 20.0 | 3.4 | 7.5 | 13.3 |
| views count 0.1 | 55.6 | 20.8 | 24.5 | 19.5 | 3.4 | 7.5 | 13.3 |
| views count 0.6 | 56.9 | 21.3 | 25.0 | 20.1 | 3.4 | 7.5 | 13.3 |
| learning rate 4e-3 | 57.0 | 21.1 | 25.0 | 19.9 | 3.4 | 7.5 | 13.3 |
| 128 numbers per listing | 57.6 | 22.1 | 25.7 | 20.3 | 3.4 | 7.5 | 13.3 |
| 16384 random listings | 56.8 | 21.9 | 25.2 | 20.1 | 3.4 | 7.5 | 13.3 |
| 2 passes | 57.8 | 21.1 | 24.7 | 19.9 | 3.4 | 7.5 | 13.3 |
| 6 passes | 54.3 | 20.7 | 24.0 | 19.1 | 3.4 | 7.5 | 13.3 |

## Everything after it

| Change | Two-tower, first 200 | Two-tower | + ranker | + variety rule | Collaborative | Item-to-item | Title matching |
|---|---:|---:|---:|---:|---:|---:|---:|
| Starting point | 57.1 | 21.6 | 25.1 | 20.1 | 3.4 | 7.5 | 13.3 |
| ranker 128 wide | 57.1 | 21.6 | 25.2 | 20.0 | 3.4 | 7.5 | 13.3 |
| ranker 32 wide | 57.1 | 21.6 | 25.1 | 20.1 | 3.4 | 7.5 | 13.3 |
| ranker 16 passes | 57.1 | 21.6 | 25.3 | 20.1 | 3.4 | 7.5 | 13.3 |
| ranker no dropout | 57.1 | 21.6 | 25.2 | 20.0 | 3.4 | 7.5 | 13.3 |
| 400 two-tower candidates | 57.1 | 21.6 | 25.2 | 20.1 | 3.4 | 7.5 | 13.3 |
| 100 two-tower candidates | 57.1 | 21.6 | 25.1 | 19.9 | 3.4 | 7.5 | 13.3 |
| 200 group candidates | 57.1 | 21.6 | 25.2 | 20.1 | 3.4 | 7.5 | 13.3 |
| 3 per group, 6 per brand | 57.1 | 21.6 | 25.1 | 22.2 | 3.4 | 7.5 | 13.3 |
| 4 per group, 8 per brand | 57.1 | 21.6 | 25.1 | 23.6 | 3.4 | 7.5 | 13.3 |
| 6 per group, 12 per brand | 57.1 | 21.6 | 25.1 | 24.6 | 3.4 | 7.5 | 13.3 |
| 100 related groups | 57.1 | 21.6 | 25.1 | 20.0 | 3.4 | 7.5 | 13.3 |
| 20 related groups | 57.1 | 21.6 | 25.2 | 20.0 | 3.4 | 7.5 | 13.3 |
| history decay 0.3 | 57.1 | 21.6 | 25.4 | 20.1 | 4.2 | 6.8 | 16.1 |
| history decay 0.5 | 57.1 | 21.6 | 25.3 | 20.1 | 4.0 | 7.0 | 16.3 |
| history decay 0.7 | 57.1 | 21.6 | 25.2 | 20.1 | 3.9 | 7.4 | 15.3 |
| history decay 0.95 | 57.1 | 21.6 | 25.2 | 20.0 | 2.9 | 7.0 | 10.6 |
| popularity over 3 days | 57.1 | 21.6 | 25.2 | 19.9 | 3.7 | 7.5 | 13.3 |
| popularity over 1 day | 57.1 | 21.6 | 25.3 | 20.3 | 3.9 | 7.5 | 13.3 |
| shrink 30 | 57.1 | 21.6 | 25.1 | 20.0 | 3.3 | 7.5 | 13.3 |
| shrink 3 | 57.1 | 21.6 | 25.1 | 20.1 | 3.4 | 7.5 | 13.3 |

## Sharing the first page

Somebody who likes three different things can get a page about only one of them. This rule promises each of the three newest interests some of the first nine places. The first number is for shoppers who have met fewer than ten listings, the second for everybody else. Changes are in points of Recall@10 against the variety rule alone, with 95% intervals. The last column is how many of those interests show up on the first page.

| Places per interest | All shoppers | Under ten listings met | Interests shown |
|---|---:|---:|---:|
| 1 and 1 | -0.65 (-0.83 to -0.46) | -0.13 (-0.47 to +0.19) | 47% → 100% |
| 2 and 1 | -0.72 (-0.92 to -0.51) | -0.43 (-0.93 to +0.06) | 47% → 100% |
| 3 and 1 | -0.89 (-1.11 to -0.66) | -1.40 (-2.10 to -0.75) | 47% → 100% |
| 3 and 3 | -3.34 (-3.70 to -2.97) | -1.40 (-2.10 to -0.75) | 47% → 100% |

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
