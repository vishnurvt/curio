# Speed and failure drills

Measured on 2026-12-29 with [`ops/drills.py`](../../ops/drills.py): 200 requests a second for 60 seconds in each drill, against 180,812 listings.

**Hardware:** 11th Gen Intel(R) Core(TM) i7-11800H @ 2.30GHz, 16 threads. The engine, the database and the load generator all share this one laptop, so these are not datacentre numbers.

**The mix:** 80% recommendations, 15% views and likes, 5% searches, from 2,000 visitors. Each recommendation is what the shop asks for: nine listings and how they were found. Requests arrive at a fixed rate whether or not earlier ones have finished, so a slow engine can't hide by slowing the test down.

## Recommendations, in milliseconds

| Drill | Median | 95% | 99% | Slowest | Failed | Answered by |
|---|---:|---:|---:|---:|---:|---|
| Nothing broken | 6.7 | 7.9 | 9.0 | under 13 | 0 | ranked 100% |
| Ranker fails | 6.5 | 7.8 | 9.0 | under 16 | 0 | ranked 63%, matched 37% |
| Ranker hangs | 6.5 | 7.7 | 8.9 | under 34 | 0 | ranked 63%, matched 37% |
| Visitor model hangs | 6.5 | 8.1 | 9.5 | under 45 | 0 | ranked 62%, related 38% |
| Releases switch | 6.4 | 7.8 | 9.1 | under 17 | 0 | ranked 67%, matched 16%, related 16% |
| Database freezes | 6.7 | 8.2 | 9.3 | under 23 | 0 | ranked 100% |

The load generator measures all but the slowest, which comes from the engine's own timings. Docker Desktop moves its clock forward by almost a second twice every half minute, and the load generator counts that as waiting. The engine's timer isn't affected.

What was broken:

- **Nothing broken.** The reference.
- **Ranker fails.** Every ranker call throws an error for 20 seconds.
- **Ranker hangs.** Every ranker call takes 2 seconds, for 20 seconds.
- **Visitor model hangs.** The same for the model everything else depends on.
- **Releases switch.** Four switches, two of them rollbacks.
- **Database freezes.** PostgreSQL is paused for 20 seconds, so it accepts connections but never answers. All of these visitors are in the engine's memory by then. A new one would get popular listings.

## Other requests

| Drill | Events: median | Events: 99% | Events refused | Searches: 99% |
|---|---:|---:|---:|---:|
| Nothing broken | 4.8 | 16.7 | 0 of about 1,800 | 1.3 |
| Ranker fails | 4.9 | 17.0 | 0 of about 1,800 | 1.2 |
| Ranker hangs | 4.8 | 16.2 | 0 of about 1,800 | 1.2 |
| Visitor model hangs | 4.9 | 16.9 | 0 of about 1,800 | 1.2 |
| Releases switch | 5.0 | 17.8 | 0 of about 1,800 | 1.2 |
| Database freezes | 6.1 | 501.6 | 641 of about 1,800 | 1.3 |

Events are refused while the database is frozen because the engine never says it saved something it didn't. The shop tells the visitor and keeps showing picks.

## Switching releases under load

| Asked for | Went live | Seconds |
|---|---|---:|
| `3-two-tower` | `3-two-tower` | 3.90 |
| `previous` | `4-ranker` | 3.95 |
| `2-collaborative` | `2-collaborative` | 2.82 |
| `previous` | `4-ranker` | 3.79 |

Most of that time goes on checking the new release while the old one keeps answering.

## Finding the limit

Nothing broken, 30 seconds at each rate. When there is more work than the processor can do in time, the engine answers with simpler picks instead of making everybody wait.

| Requests a second | Median | 95% | 99% | Slowest | Failed | Never sent | Answered by |
|---:|---:|---:|---:|---:|---:|---:|---|
| 400 | 6.9 | 9.0 | 11.0 | under 23 | 0 | 0 | ranked 100% |
| 800 | 9.5 | 16.5 | 26.0 | under 51 | 0 | 0 | ranked 100% |
| 1200 | 0.9 | 47.9 | 59.7 | under 90 | 0 | 4 | ranked 4%, matched 8%, related 86%, popular 1% |
