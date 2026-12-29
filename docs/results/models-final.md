# Model results: final run

The two-tower model learned from 2023-05-01 up to 2023-05-22, the ranker from the days up to 2023-05-27, and everything was scored on the days up to 2023-05-31 (each end date is not included).

**The question.** Given what a shopper did before they first met a listing, would we have suggested it? The right answer is a listing they then liked, carted, offered on or bought. There are 19,760 such questions from 10,452 shoppers, at most 10 each. Each method picks from the same 180,812 listings.

**The answer.** What the shop shows has the right listing in its first ten 21.23% (20.51 to 21.95) of the time. Guessing would manage 0.010%.

**What is left out.** Only listings that were already active can be suggested, and that is 13.7% of the 156,240 listings shoppers went on to like or more in these days. The rest are not in the questions at all, so this is a score for picking among known listings, not for finding everything a shopper will like. 53% of them had never appeared in our data before.

Recall@10 is how often the right listing was in the first ten. NDCG@10 also rewards placing it higher. Both are averaged per shopper, so heavy users don't count more. The ranges are 95% intervals from resampling shoppers.

## Every method

| Method | Recall@10 | NDCG@10 | Listings that made anybody's first 48 |
|---|---:|---:|---:|
| Most popular | 0.07% (0.03 to 0.12) | 0.0003 | 0.0% |
| Most popular in the shopper's categories | 0.29% (0.20 to 0.38) | 0.0013 | 1.1% |
| Collaborative filtering | 3.93% (3.61 to 4.26) | 0.0206 | 28.7% |
| Item-to-item collaborative filtering * | 6.81% (6.41 to 7.28) | 0.0384 | 87.9% |
| Title matching, no training * | 15.57% (14.96 to 16.21) | 0.0949 | 74.5% |
| Two-tower | 21.21% (20.53 to 21.92) | 0.1244 | 83.6% |
| Two-tower + ranker | 24.09% (23.32 to 24.80) | 0.1445 | 79.9% |
| Two-tower + ranker + variety rule | 21.23% (20.51 to 21.95) | 0.1349 | 68.7% |

\* Only here to compare with. The engine doesn't serve these. Title matching ranks listings by the words they share with what the shopper looked at, and needs no training.

## What each step adds

| Step | Change in Recall@10 | Clear of zero? |
|---|---:|---|
| Most popular → Most popular in the shopper's categories | +0.22 points (0.12 to 0.31) | yes |
| Most popular in the shopper's categories → Collaborative filtering | +3.64 points (3.31 to 3.98) | yes |
| Collaborative filtering → Two-tower | +17.29 points (16.56 to 18.01) | yes |
| Two-tower → Two-tower + ranker | +2.88 points (2.41 to 3.33) | yes |
| Two-tower + ranker → Two-tower + ranker + variety rule | -2.86 points (-3.28 to -2.44) | yes |
| Item-to-item collaborative filtering → Two-tower | +14.40 points (13.65 to 15.11) | yes |
| Title matching, no training → Two-tower | +5.65 points (5.01 to 6.33) | yes |
| Title matching, no training → Two-tower + ranker + variety rule | +5.66 points (5.02 to 6.31) | yes |

The candidate step found the right listing 60.4% of the time, which is the most the ranker could ever reach. The variety rule gives up some of the score on purpose, so that one brand or product can't fill the page.

## By length of history

| Listings seen before | Questions | Most popular | Collaborative filtering | Title matching, no training | Two-tower | Two-tower + ranker | Two-tower + ranker + variety rule |
|---|---:|---:|---:|---:|---:|---:|---:|
| 1 to 2 | 700 | 0.30% | 5.33% | 15.32% | 19.52% | 20.57% | 19.37% |
| 3 to 9 | 1,754 | 0.00% | 5.21% | 18.88% | 23.97% | 25.88% | 21.67% |
| 10 to 49 | 5,301 | 0.06% | 4.26% | 16.32% | 22.84% | 26.02% | 22.98% |
| 50 or more | 12,005 | 0.06% | 3.20% | 14.34% | 19.65% | 22.88% | 20.14% |

## By time since the shopper's last action

People often look at several similar listings in a row, and the next one is easier to guess in the middle of that than days later. 53% of the questions come less than a minute after the last action.

| Time since last action | Questions | Most popular | Collaborative filtering | Title matching, no training | Two-tower | Two-tower + ranker | Two-tower + ranker + variety rule |
|---|---:|---:|---:|---:|---:|---:|---:|
| Under a minute | 10,541 | 0.03% | 4.50% | 22.40% | 29.57% | 32.26% | 28.90% |
| A minute to an hour | 5,976 | 0.07% | 3.85% | 11.68% | 17.00% | 19.20% | 16.34% |
| An hour to a day | 1,605 | 0.07% | 1.93% | 6.12% | 8.46% | 11.89% | 9.52% |
| Over a day | 1,638 | 0.12% | 2.70% | 6.51% | 8.87% | 13.14% | 11.23% |

## Listings with no earlier activity

The same question for 20,000 first meetings with listings that first appear in our data during the scored days, picking from 200,000 of them. Some of these are new, others simply had no visitors in our slice before. Either way popularity has nothing to go on. Collaborative filtering can't tell listings of one product group apart here, so its ties are settled by listing number.

| Method | Recall@10 |
|---|---:|
| Guessing | 0.005% |
| Collaborative filtering | 3.07% (2.78 to 3.37) |
| Title matching, no training | 18.19% (17.57 to 18.80) |
| Two-tower | 22.63% (21.98 to 23.29) |

## Is anything leaking?

Scores this far above popularity should be doubted first. As a check, every question was asked again with another shopper's history, so a method can only use what is true for everybody:

| Method | Own history | Somebody else's |
|---|---:|---:|
| Most popular | 0.07% | 0.070% |
| Two-tower | 21.21% | 0.030% |
| Two-tower + ranker | 24.09% | 0.040% |
| Two-tower + ranker + variety rule | 21.23% | 0.040% |

This rules out the catalogue or popularity giving answers away. It can't show a leak through the history itself. For that, tests check that a history holds only what came before the question, and that changing later events changes nothing that was learned.

## What these numbers don't show

- 2.2% of the questions came from shoppers with no history yet. They are left out, because every method can only show popular listings then.
- Shoppers could only react to what the shop showed them at the time. A good suggestion they never saw counts as a miss, and following the shop's own similar listings counts in our favour. So these scores compare methods and don't predict sales.
- "First met" means first seen in our slice, which starts on 2023-05-01. A shopper may have known a listing from before.
- The ranges cover which shoppers were sampled, not which days, nor the luck of one training run. Small differences between the tuning and final runs mean little.
