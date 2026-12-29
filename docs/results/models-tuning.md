# Model results: tuning run

The two-tower model learned from 2023-05-01 up to 2023-05-19, the ranker from the days up to 2023-05-24, and everything was scored on the days up to 2023-05-27 (each end date is not included).

**Settings were chosen on these days**, so these scores are a little optimistic. The final run is the one to quote.

**The question.** Given what a shopper did before they first met a listing, would we have suggested it? The right answer is a listing they then liked, carted, offered on or bought. There are 15,184 such questions from 8,313 shoppers, at most 10 each. Each method picks from the same 176,517 listings.

**The answer.** What the shop shows has the right listing in its first ten 22.29% (21.52 to 23.08) of the time. Guessing would manage 0.010%.

**What is left out.** Only listings that were already active can be suggested, and that is 14.8% of the 111,185 listings shoppers went on to like or more in these days. The rest are not in the questions at all, so this is a score for picking among known listings, not for finding everything a shopper will like. 52% of them had never appeared in our data before.

Recall@10 is how often the right listing was in the first ten. NDCG@10 also rewards placing it higher. Both are averaged per shopper, so heavy users don't count more. The ranges are 95% intervals from resampling shoppers.

## Every method

| Method | Recall@10 | NDCG@10 | Listings that made anybody's first 48 |
|---|---:|---:|---:|
| Most popular | 0.03% (0.00 to 0.07) | 0.0001 | 0.0% |
| Most popular in the shopper's categories | 0.20% (0.13 to 0.29) | 0.0008 | 1.0% |
| Collaborative filtering | 4.03% (3.67 to 4.42) | 0.0213 | 27.2% |
| Item-to-item collaborative filtering * | 7.46% (6.96 to 7.95) | 0.0419 | 83.4% |
| Title matching, no training * | 16.30% (15.58 to 16.99) | 0.0993 | 68.8% |
| Two-tower | 21.73% (20.96 to 22.51) | 0.1260 | 79.4% |
| Two-tower + ranker | 25.51% (24.68 to 26.35) | 0.1513 | 75.8% |
| Two-tower + ranker + variety rule | 22.29% (21.52 to 23.08) | 0.1406 | 64.3% |

\* Only here to compare with. The engine doesn't serve these. Title matching ranks listings by the words they share with what the shopper looked at, and needs no training.

## What each step adds

| Step | Change in Recall@10 | Clear of zero? |
|---|---:|---|
| Most popular → Most popular in the shopper's categories | +0.17 points (0.09 to 0.26) | yes |
| Most popular in the shopper's categories → Collaborative filtering | +3.83 points (3.46 to 4.22) | yes |
| Collaborative filtering → Two-tower | +17.69 points (16.91 to 18.50) | yes |
| Two-tower → Two-tower + ranker | +3.78 points (3.23 to 4.32) | yes |
| Two-tower + ranker → Two-tower + ranker + variety rule | -3.22 points (-3.67 to -2.76) | yes |
| Item-to-item collaborative filtering → Two-tower | +14.27 points (13.41 to 15.07) | yes |
| Title matching, no training → Two-tower | +5.43 points (4.71 to 6.13) | yes |
| Title matching, no training → Two-tower + ranker + variety rule | +5.99 points (5.26 to 6.72) | yes |

The candidate step found the right listing 60.2% of the time, which is the most the ranker could ever reach. The variety rule gives up some of the score on purpose, so that one brand or product can't fill the page.

## By length of history

| Listings seen before | Questions | Most popular | Collaborative filtering | Title matching, no training | Two-tower | Two-tower + ranker | Two-tower + ranker + variety rule |
|---|---:|---:|---:|---:|---:|---:|---:|
| 1 to 2 | 517 | 0.00% | 4.64% | 20.57% | 22.58% | 24.90% | 21.98% |
| 3 to 9 | 1,419 | 0.08% | 5.53% | 18.48% | 24.50% | 28.85% | 25.54% |
| 10 to 49 | 4,340 | 0.00% | 4.14% | 16.95% | 22.64% | 26.68% | 23.02% |
| 50 or more | 8,908 | 0.04% | 3.40% | 14.78% | 20.09% | 23.66% | 20.79% |

## By time since the shopper's last action

People often look at several similar listings in a row, and the next one is easier to guess in the middle of that than days later. 54% of the questions come less than a minute after the last action.

| Time since last action | Questions | Most popular | Collaborative filtering | Title matching, no training | Two-tower | Two-tower + ranker | Two-tower + ranker + variety rule |
|---|---:|---:|---:|---:|---:|---:|---:|
| Under a minute | 8,262 | 0.03% | 4.35% | 21.97% | 29.33% | 33.03% | 29.74% |
| A minute to an hour | 4,360 | 0.03% | 4.16% | 12.05% | 17.20% | 20.09% | 16.84% |
| An hour to a day | 1,281 | 0.00% | 2.79% | 6.49% | 8.33% | 12.79% | 10.13% |
| Over a day | 1,281 | 0.00% | 2.04% | 8.67% | 10.87% | 16.13% | 14.05% |

## Listings with no earlier activity

The same question for 20,000 first meetings with listings that first appear in our data during the scored days, picking from 200,000 of them. Some of these are new, others simply had no visitors in our slice before. Either way popularity has nothing to go on. Collaborative filtering can't tell listings of one product group apart here, so its ties are settled by listing number.

| Method | Recall@10 |
|---|---:|
| Guessing | 0.005% |
| Collaborative filtering | 3.28% (2.97 to 3.59) |
| Title matching, no training | 18.43% (17.77 to 19.08) |
| Two-tower | 22.26% (21.55 to 22.97) |

## Is anything leaking?

Scores this far above popularity should be doubted first. As a check, every question was asked again with another shopper's history, so a method can only use what is true for everybody:

| Method | Own history | Somebody else's |
|---|---:|---:|
| Most popular | 0.03% | 0.030% |
| Two-tower | 21.73% | 0.030% |
| Two-tower + ranker | 25.51% | 0.040% |
| Two-tower + ranker + variety rule | 22.29% | 0.020% |

This rules out the catalogue or popularity giving answers away. It can't show a leak through the history itself. For that, tests check that a history holds only what came before the question, and that changing later events changes nothing that was learned.

## What these numbers don't show

- 2.5% of the questions came from shoppers with no history yet. They are left out, because every method can only show popular listings then.
- Shoppers could only react to what the shop showed them at the time. A good suggestion they never saw counts as a miss, and following the shop's own similar listings counts in our favour. So these scores compare methods and don't predict sales.
- "First met" means first seen in our slice, which starts on 2023-05-01. A shopper may have known a listing from before.
- The ranges cover which shoppers were sampled, not which days, nor the luck of one training run. Small differences between the tuning and final runs mean little.
