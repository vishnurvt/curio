# Data report

Source: [mercari-us/merrec](https://huggingface.co/datasets/mercari-us/merrec), revision `dd2b3c6f6f19`, May 2023.

64 of the month's 312 files were read, spread evenly over shopper ids. They hold 35,778,663 actions by 566,475 shoppers. 23.0% of those actions are in our two categories, and only those are kept.

## Size

| What | Count |
|---|---:|
| Actions | 8,235,194 |
| Shoppers | 282,493 |
| Listings | 2,869,804 |
| Dates | 2023-05-01 to 2023-05-30 |

| Department | Actions | Listings |
|---|---:|---:|
| Toys & Collectibles | 6,659,212 | 2,238,049 |
| Vintage & collectibles | 1,575,982 | 631,755 |

## Actions

| Action | Count | Share |
|---|---:|---:|
| View | 6,758,333 | 82.07% |
| Like | 1,219,437 | 14.81% |
| Add to cart | 173,458 | 2.11% |
| Offer | 50,725 | 0.62% |
| Purchase started | 22,546 | 0.27% |
| Purchase | 10,695 | 0.13% |

Purchases are far too rare to learn from alone, so likes, carts and offers count as interest too.

## How many shoppers meet each listing

| Shoppers | Listings | Share of listings | Share of shopper-listing pairs |
|---|---:|---:|---:|
| 1 | 1,753,729 | 61.1% | 28.7% |
| 2 | 507,626 | 17.7% | 16.6% |
| 3 to 4 | 349,735 | 12.2% | 19.2% |
| 5 to 9 | 196,971 | 6.9% | 20.2% |
| 10 or more | 61,743 | 2.2% | 15.3% |

Most listings are met by very few shoppers. A model that only counts who clicked what has little to work with, so listing text and attributes have to carry a lot of weight.

## Product groups (brand plus category)

There are 85,605 groups. 28,980 of them were met by at least 5 shoppers, and those cover 98.3% of all shopper-listing pairs. That is why collaborative filtering works on groups.

## Shopper histories

| Different listings per shopper | Value |
|---|---:|
| Lower quarter | 1 |
| Middle | 4 |
| Upper quarter | 14 |
| Top tenth starts at | 48 |
| Shoppers with only one | 27.7% |
| Shoppers with five or more | 46.8% |

## Missing values

| Field | Listings without it |
|---|---:|
| Brand | 20.2% |
| Narrow category | 6.0% |
| Condition | 0.0% |

## Prices

Middle price $20. One in ten listings is under $7, one in ten is over $95, and one in a hundred is over $480.
