# Model results: final run

The two-tower model learned from 2023-05-01 up to 2023-05-22, the ranker from the days up to 2023-05-27, and everything was scored on the days up to 2023-05-31 (each end date is not included).

**These days were scored twice.** The first time was before the shared page existed. That rule was then chosen on the tuning days, and this second run measures it. No other setting changed. The models were trained again, though, and training on a graphics card never gives exactly the same model twice. That alone moved the ranker from 24.09% to 24.32%.

**The question.** Given what a shopper did before they first met a listing, would we have suggested it? The right answer is a listing they then liked, carted, offered on or bought. There are 19,760 such questions from 10,452 shoppers, at most 10 each. Each method picks from the same 180,812 listings.

**The answer.** What the shop shows has the right listing in its first ten 20.58% (19.88 to 21.28) of the time. Guessing would manage 0.010%.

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
| Two-tower | 21.34% (20.65 to 22.04) | 0.1249 | 83.7% |
| Two-tower + ranker | 24.32% (23.56 to 25.04) | 0.1452 | 79.9% |
| Two-tower + ranker + variety rule | 21.65% (20.93 to 22.36) | 0.1363 | 68.8% |
| Two-tower + ranker + variety rule + shared page | 20.58% (19.88 to 21.28) | 0.1329 | 68.9% |

\* Only here to compare with. The engine doesn't serve these. Title matching ranks listings by the words they share with what the shopper looked at, and needs no training.

## What each step adds

| Step | Change in Recall@10 | Clear of zero? |
|---|---:|---|
| Most popular → Most popular in the shopper's categories | +0.22 points (0.12 to 0.31) | yes |
| Most popular in the shopper's categories → Collaborative filtering | +3.64 points (3.31 to 3.98) | yes |
| Collaborative filtering → Two-tower | +17.41 points (16.69 to 18.13) | yes |
| Two-tower → Two-tower + ranker | +2.98 points (2.52 to 3.46) | yes |
| Two-tower + ranker → Two-tower + ranker + variety rule | -2.68 points (-3.10 to -2.28) | yes |
| Two-tower + ranker + variety rule → Two-tower + ranker + variety rule + shared page | -1.07 points (-1.28 to -0.87) | yes |
| Item-to-item collaborative filtering → Two-tower | +14.53 points (13.80 to 15.26) | yes |
| Title matching, no training → Two-tower | +5.77 points (5.14 to 6.46) | yes |
| Title matching, no training → Two-tower + ranker + variety rule + shared page | +5.01 points (4.39 to 5.65) | yes |

The candidate step found the right listing 60.4% of the time, which is the most the ranker could ever reach. The last two steps give up some of the score on purpose. The variety rule keeps one brand or product from filling the page. The shared page keeps places for each of the shopper's three newest interests. Of those with anything to suggest, 100% show up among the first 9 listings, against 47% without it.

## By length of history

| Listings seen before | Questions | Most popular | Collaborative filtering | Title matching, no training | Two-tower | Two-tower + ranker | Two-tower + ranker + variety rule + shared page |
|---|---:|---:|---:|---:|---:|---:|---:|
| 1 to 2 | 700 | 0.30% | 5.33% | 15.32% | 19.82% | 21.62% | 20.57% |
| 3 to 9 | 1,754 | 0.00% | 5.21% | 18.88% | 23.92% | 26.42% | 20.33% |
| 10 to 49 | 5,301 | 0.06% | 4.26% | 16.32% | 22.73% | 26.30% | 22.51% |
| 50 or more | 12,005 | 0.06% | 3.20% | 14.34% | 19.97% | 22.91% | 19.33% |

## By time since the shopper's last action

People often look at several similar listings in a row, and the next one is easier to guess in the middle of that than days later. 53% of the questions come less than a minute after the last action.

| Time since last action | Questions | Most popular | Collaborative filtering | Title matching, no training | Two-tower | Two-tower + ranker | Two-tower + ranker + variety rule + shared page |
|---|---:|---:|---:|---:|---:|---:|---:|
| Under a minute | 10,541 | 0.03% | 4.50% | 22.40% | 29.64% | 32.55% | 27.92% |
| A minute to an hour | 5,976 | 0.07% | 3.85% | 11.68% | 17.12% | 19.32% | 15.70% |
| An hour to a day | 1,605 | 0.07% | 1.93% | 6.12% | 8.53% | 12.02% | 9.35% |
| Over a day | 1,638 | 0.12% | 2.70% | 6.51% | 9.05% | 13.23% | 11.39% |

## Listings with no earlier activity

The same question for 20,000 first meetings with listings that first appear in our data during the scored days, picking from 200,000 of them. Some of these are new, others simply had no visitors in our slice before. Either way popularity has nothing to go on. Collaborative filtering can't tell listings of one product group apart here, so its ties are settled by listing number.

| Method | Recall@10 |
|---|---:|
| Guessing | 0.005% |
| Collaborative filtering | 3.07% (2.78 to 3.37) |
| Title matching, no training | 18.19% (17.57 to 18.80) |
| Two-tower | 22.79% (22.12 to 23.49) |

## Is anything leaking?

Scores this far above popularity should be doubted first. As a check, every question was asked again with another shopper's history, so a method can only use what is true for everybody:

| Method | Own history | Somebody else's |
|---|---:|---:|
| Most popular | 0.07% | 0.070% |
| Two-tower | 21.34% | 0.040% |
| Two-tower + ranker | 24.32% | 0.040% |
| Two-tower + ranker + variety rule + shared page | 20.58% | 0.040% |

This rules out the catalogue or popularity giving answers away. It can't show a leak through the history itself. For that, tests check that a history holds only what came before the question, and that changing later events changes nothing that was learned.

## What these numbers don't show

- 2.2% of the questions came from shoppers with no history yet. They are left out, because every method can only show popular listings then.
- Shoppers could only react to what the shop showed them at the time. A good suggestion they never saw counts as a miss, and following the shop's own similar listings counts in our favour. So these scores compare methods and don't predict sales.
- "First met" means first seen in our slice, which starts on 2023-05-01. A shopper may have known a listing from before.
- The ranges cover which shoppers were sampled, not which days, nor the luck of one training run. Small differences between the tuning and final runs mean little.
