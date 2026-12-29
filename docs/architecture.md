# How Curio works

This page follows a click through the system, then covers how models get there, what happens when things break, and why it is built this way.

- [The parts](#the-parts)
- [A click, start to finish](#a-click-start-to-finish)
- [Working out a list](#working-out-a-list)
- [When something breaks](#when-something-breaks)
- [Releases](#releases)
- [Decisions worth explaining](#decisions-worth-explaining)
- [What it doesn't do](#what-it-doesnt-do)
- [Where to look in the code](#where-to-look-in-the-code)

## The parts

| Part | Job | Built with |
|---|---|---|
| [`ml/`](../ml) | Turns raw activity into models, scores them and packages releases | Python, DuckDB, PyTorch, MLflow |
| [`engine/`](../engine) | Records events and answers "what next?" | Java, Spring Boot, ONNX Runtime, PostgreSQL |
| [`shop/`](../shop) | A small secondhand shop that shows the engine at work | React, TypeScript |
| [`ops/`](../ops) | Metrics, a dashboard and load tests | Prometheus, Grafana, k6 |

Python and Java never call each other. A **release folder** is the only thing that passes between them.

## A click, start to finish

```mermaid
sequenceDiagram
  participant S as Shop
  participant E as Engine
  participant D as PostgreSQL
  S->>E: POST /v1/events (like)
  E->>D: save the event
  D-->>E: saved
  Note over E: update the visitor in memory
  E-->>S: 201 confirmed
  S->>E: GET /v1/recommendations
  Note over E: history from memory,<br/>then find, rank and lay out
  E-->>S: nine finds, with reasons
```

1. The shop sends `POST /v1/events` with a visitor id, a listing and an action. The shop picks the event id, so sending the same event twice does nothing.
2. The engine saves the event to PostgreSQL, then updates its in-memory copy of that visitor, and only then replies.
3. The shop asks for `GET /v1/recommendations`. The visitor's history comes from memory, so this step doesn't touch the database.

Because step 2 finishes before the reply goes out, **the next request always includes a confirmed click**. If the reply itself gets lost, sending the event again gives the same guarantee. A separate lock for each visitor keeps their saves in order without making visitors wait for each other.

## Working out a list

```mermaid
flowchart TB
  H[Last 20 listings] --> V[Visitor model]
  V --> S[Compare with every listing]
  H --> G[Related product groups]
  H --> P[Popular in the same categories]
  S -->|200| C[Candidates]
  G -->|100| C
  P -->|50| C
  C --> R[Ranker] --> D[Variety rule,<br/>then shared page] --> L[Finds with reasons]
```

- **Visitor model.** Half of the two-tower model. It turns the last 20 listings, how keen the visitor was on each and how long ago they were into one vector. Listing vectors were computed ahead of time in Python.
- **Comparing with every listing.** This is an exact search over the whole catalog, not an approximate index. With the processor's vector instructions it takes about 3.5 milliseconds for 177,000 listings (5.3 without them), so an index would add complexity and lose accuracy to save very little. It would need another look at a few million listings.
- **Related product groups.** Collaborative filtering on brand plus category, because most single listings are seen by one or two people.
- **Ranker.** A small network that scores every candidate on 15 inputs, such as similarity, popularity, price gap and shared brands.
- **Variety rule.** Limits how many picks can share a product group or brand. It costs some measured accuracy, which the results page shows, and avoids a page of near-identical cards. Listings without a brand are never limited.
- **Shared page.** Ranking alone tends to fill the page with whatever the visitor cared about most. So the history is split into interests, by how alike the listings are, and the three newest are promised places among the first nine: one each, or two each for somebody with fewer than ten listings behind them. A page that is fair already stays as it was. This costs about one point of accuracy. In return, every recent interest with anything to suggest is on the first page, against 47% without the rule.
- **Reasons.** "Because of…" names the listing in the history that is most similar to the find, and only when that similarity is unusually high. Otherwise the find gets a plainer reason.

### Showing the work

With `explain=true` an answer also says how it came about: the visitor's vector, how many candidates came from where, how long each step took, which interests got how many places, and what moved the best find to the top. All of it is read off the calculation that made the list, and a test checks that asking for it never changes the list. Steps that didn't run are missing, not guessed. It adds about half a millisecond, because each step hands over numbers it already has.

The dots in the shop are those vectors. Each of the 64 numbers is a dot, and bigger numbers are bigger dots. Numbers below zero are drawn as the smallest dot. Python works out the order of the dots, so that numbers which tend to be big together sit close together. A dot is lit when it is big both in the find and in the visitor's taste.

`method` asks for a simpler level on purpose, so that the shop can answer "what if it knew less?" with a real list.

## When something breaks

```mermaid
flowchart LR
  R[Ranked] -->|ranker fails<br/>or is too slow| M[Matched]
  R -->|visitor model fails<br/>or is too slow| L[Related]
  R -->|no history yet,<br/>or too busy| P[Popular]
```

Each level needs less than the one above it. The engine starts at the top and steps down only as far as it has to.

| Level | Needs | Used when |
|---|---|---|
| Ranked | Both models | Everything works |
| Matched | Visitor model only | The ranker fails or runs out of time |
| Related | No model | The visitor model fails |
| Popular | Nothing but memory | No history yet, too busy, or no usable release |

Every level leaves out listings the visitor has already seen or said no to.

- **Time limits.** The visitor step gets 40 ms and the ranker 25 ms. A step that runs out of time is told to stop, and the request moves on without it.
- **Pausing a failing step.** If at least half of recent calls fail, the engine stops trying that step for two seconds, then lets a single call through to see whether it has recovered.
- **A cap on work.** At most 48 requests use the models at once. Any more get popular listings straight away instead of joining a queue. Time spent waiting for a free thread never counts as a model failure.
- **Database down.** Visitors already in memory keep their recommendations. Others get popular listings, after at most a fraction of a second. New events get a clear `503`, because accepting an event that wasn't saved would be a lie. The shop tells the visitor.
- **Database slow.** Only so many requests may wait for it at once, so it can't use up every web thread and take recommendations down with it.

Every level and every case above has a test that causes it on purpose, and the [failure drills](results/speed.md) do the same under load. The same switches work in a running engine when `CURIO_FAULTS_ENABLED=true`, which is handy for a demo.

## Releases

One training run produces four releases, one for each step up from "most popular". Each folder holds listing vectors, related groups, popularity, the models as ONNX files, a manifest with a fingerprint of every file, and **worked examples**: a set of invented histories with the exact lists Python got for them.

Before a release goes live, the engine:

1. checks every file against its fingerprint,
2. checks that sizes and shapes fit together,
3. answers the worked examples and compares its lists with Python's, place by place.

Rounding can swap two listings with nearly equal scores, so one place in ten may differ. Anything more and the switch is refused, while the current release keeps serving. This is how the Java and Python versions of the same calculation stay the same.

**Switching** loads the new release next to the old one, then swaps a single reference. Each request holds a lease on the release it started with, and the old models are freed when the last lease ends. No request sees a half-loaded release, and none is dropped. New listings are read into the database just before the swap.

**Rolling back** is the same thing in reverse: `curio releases previous`.

## Decisions worth explaining

**Java for serving, Python for training.** Each does what it is good at. The cost is that a few calculations exist twice, and the worked examples cover that risk.

**Listing vectors use no listing id.** They come from the title, brand, category, condition and price. Six in ten listings are only ever seen by one shopper in the data, so an id would teach the model very little, and a brand-new listing would have no vector at all.

**PostgreSQL holds events, memory holds visitors.** One engine on one machine doesn't need a separate cache. Running several engines would need visitors pinned to an engine, or shared storage for their history.

**Three picks before the first recommendations.** One pick says little, and a page built on it would look like more of the same. Three are quick to find, and enough to show that different interests share a page.

**Search is plain word matching in memory.** It finds listings where every word starts a word in the title, brand or category, and shows the most popular first. That takes a few milliseconds, works while the database is down, and is enough to get started. Finding what people can't name is the recommendations' job.

**"Not for me" hides one listing and says nothing else.** The data has no dislikes, so no model has learned what one means. Guessing at it would be untested.

## What it doesn't do

- It runs as a single engine. If that process stops, recommendations stop until it restarts, and it needs the database to start.
- Events are kept until a visitor clears them. Nothing removes old ones.
- Models are trained by hand, not on a schedule. New listings need a new release.
- There are no accounts. A visitor is a random id kept in the browser, and "Start over" deletes everything stored under it.
- There is no login on the engine. Docker publishes it to this machine only, and the admin port must never be public.

## Where to look in the code

| To see | Open |
|---|---|
| How clicks are saved and remembered, in order | [`Visitors.java`](../engine/src/main/java/dev/curio/engine/events/Visitors.java) |
| How a request steps down from one level to the next | [`RecommendationService.java`](../engine/src/main/java/dev/curio/engine/recommend/RecommendationService.java) |
| Time limits and pausing a failing step | [`Guard.java`](../engine/src/main/java/dev/curio/engine/recommend/Guard.java), [`CircuitBreaker.java`](../engine/src/main/java/dev/curio/engine/recommend/CircuitBreaker.java) |
| The search over every listing | [`VectorIndex.java`](../engine/src/main/java/dev/curio/engine/recommend/VectorIndex.java), [`SimdVectorMath.java`](../engine/src/main/java/dev/curio/engine/recommend/SimdVectorMath.java) |
| Checking a release and switching to it | [`ReleaseLoader.java`](../engine/src/main/java/dev/curio/engine/release/ReleaseLoader.java), [`ReleaseManager.java`](../engine/src/main/java/dev/curio/engine/release/ReleaseManager.java), [`Release.java`](../engine/src/main/java/dev/curio/engine/release/Release.java) |
| The two models | [`two_tower.py`](../ml/src/curio/models/two_tower.py), [`ranker.py`](../ml/src/curio/models/ranker.py) |
| The same list, worked out in Python | [`recommend.py`](../ml/src/curio/recommend.py) |
| Breaking things on purpose | [`FailureTest.java`](../engine/src/test/java/dev/curio/engine/api/FailureTest.java), [`DatabaseDownTest.java`](../engine/src/test/java/dev/curio/engine/api/DatabaseDownTest.java), [`drills.py`](../ops/drills.py) |
