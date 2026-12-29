# Speed and failure drills

Measured on 2026-12-29 with [`ops/drills.py`](../../ops/drills.py): 200 requests a second for 60 seconds in each drill, against 180,812 listings.

**Hardware:** 11th Gen Intel(R) Core(TM) i7-11800H @ 2.30GHz, 16 threads. The engine, the database and the load generator all share this one laptop, so these are not datacentre numbers.

**The mix:** 80% recommendations, 15% views and likes, 5% browsing, from 2,000 visitors. Requests arrive at a fixed rate whether or not earlier ones have finished, so a slow engine can't hide by slowing the test down.

## Recommendations, in milliseconds

| Drill | Median | 95% | 99% | Slowest | Failed | Answered by |
|---|---:|---:|---:|---:|---:|---|
| Nothing broken | 5.1 | 6.3 | 7.3 | under 13 | 0 | ranked 100% |
| Ranker fails | 4.9 | 5.8 | 6.6 | under 11 | 0 | ranked 63%, matched 37% |
| Ranker hangs | 4.9 | 5.8 | 6.7 | under 34 | 0 | ranked 63%, matched 37% |
| Visitor model hangs | 4.8 | 5.7 | 6.7 | under 45 | 0 | ranked 62%, related 38% |
| Releases switch | 4.9 | 5.9 | 6.9 | under 10 | 0 | ranked 69%, matched 15%, related 15% |
| Database freezes | 5.1 | 6.0 | 7.0 | under 11 | 0 | ranked 100% |

The load generator measures all but the slowest, which comes from the engine's own timings. Docker Desktop moves its clock forward by almost a second twice every half minute, and the load generator counts that as waiting. The engine's timer isn't affected.

What was broken:

- **Nothing broken.** The reference.
- **Ranker fails.** Every ranker call throws an error for 20 seconds.
- **Ranker hangs.** Every ranker call takes 2 seconds, for 20 seconds.
- **Visitor model hangs.** The same for the model everything else depends on.
- **Releases switch.** Four switches, two of them rollbacks.
- **Database freezes.** PostgreSQL is paused for 20 seconds, so it accepts connections but never answers. All of these visitors are in the engine's memory by then. A new one would get popular listings.

## Other requests

| Drill | Events: median | Events: 99% | Events refused | Browsing: 99% |
|---|---:|---:|---:|---:|
| Nothing broken | 4.5 | 15.7 | 0 of about 1,800 | 1.8 |
| Ranker fails | 4.6 | 15.7 | 0 of about 1,800 | 1.5 |
| Ranker hangs | 4.5 | 16.3 | 0 of about 1,800 | 1.4 |
| Visitor model hangs | 4.5 | 15.4 | 0 of about 1,800 | 1.3 |
| Releases switch | 4.6 | 15.6 | 0 of about 1,800 | 1.5 |
| Database freezes | 5.7 | 501.4 | 550 of about 1,800 | 501.7 |

Events are refused while the database is frozen because the engine never says it saved something it didn't. The shop tells the visitor and keeps showing picks.

## Switching releases under load

| Asked for | Went live | Seconds |
|---|---|---:|
| `3-two-tower` | `3-two-tower` | 3.79 |
| `previous` | `4-ranker` | 3.76 |
| `2-collaborative` | `2-collaborative` | 2.82 |
| `previous` | `4-ranker` | 3.74 |

Most of that time goes on checking the new release while the old one keeps answering.

## Finding the limit

Nothing broken, 30 seconds at each rate. When there is more work than the processor can do in time, the engine answers with simpler picks instead of making everybody wait.

| Requests a second | Median | 95% | 99% | Slowest | Failed | Never sent | Answered by |
|---:|---:|---:|---:|---:|---:|---:|---|
| 400 | 5.1 | 6.1 | 7.1 | under 11 | 0 | 0 | ranked 100% |
| 800 | 6.1 | 8.1 | 10.6 | under 28 | 0 | 0 | ranked 100% |
| 1200 | 16.5 | 51.4 | 54.8 | under 89 | 3 | 6 | ranked 48%, matched 43%, related 7%, popular 2% |
