# Curio

**A recommendation engine that reacts to every click, and keeps working when its models don't.**

[![CI](https://github.com/vishnurvt/curio/actions/workflows/ci.yml/badge.svg)](https://github.com/vishnurvt/curio/actions/workflows/ci.yml)
[![Security](https://github.com/vishnurvt/curio/actions/workflows/security.yml/badge.svg)](https://github.com/vishnurvt/curio/actions/workflows/security.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue)](LICENSE)

Curio is trained and tested on 8.2 million real marketplace actions, and picks from 180,812 listings in a few milliseconds. The demo is a small secondhand shop: search, choose three things you like, and Curio takes it from there. One button shows how every list was made, step by step, with the real numbers.

![Three searches and three picks turn into finds, then the panel shows how they were chosen](docs/images/demo.gif)

| 9.0 ms | 0 of 57,000+ | 20.6% | 256 |
|:---:|:---:|:---:|:---:|
| 99% of recommendations are at least this fast, at 200 requests a second on one laptop | recommendation requests failed while models failed, hung and were switched, and the database froze | of the time, the listing a shopper went on to like is in the first ten. Popularity alone: 0.1% | automated tests on every push, 22 of them in a real browser |

**[Try it](#try-it) · [How it works](#how-it-works) · [Engineering highlights](#engineering-highlights) · [Results](#results) · [All documentation](docs/README.md)**

## Try it

All you need is [Docker](https://docs.docker.com/get-docker/). It comes with a small made-up shop, so there is no data to download.

```bash
git clone https://github.com/vishnurvt/curio.git
cd curio
docker compose up --build --wait
```

Open **http://localhost:3000** and choose three things. The live dashboard is at http://localhost:3001.

<details>
<summary><b>Break it on purpose</b></summary>

Start it with fault injection allowed:

```bash
CURIO_FAULTS_ENABLED=true docker compose up --build --wait
```

In PowerShell, run `$env:CURIO_FAULTS_ENABLED="true"` first instead. Then make the ranking model fail, and like something else in the shop:

```bash
curl -X POST localhost:8081/actuator/faults -H 'Content-Type: application/json' -d '{"step":"RANK","mode":"FAIL"}'
```

The finds get simpler and the shop says so. Send `"mode":"NONE"` to repair it.

</details>

<details>
<summary><b>Switch models while it runs</b></summary>

```bash
curl -X POST localhost:8081/actuator/releases -H 'Content-Type: application/json' -d '{"version":"3-two-tower"}'
curl -X POST localhost:8081/actuator/releases -H 'Content-Type: application/json' -d '{"version":"previous"}'
```

The second line rolls back. No request is dropped either way.

</details>

## How it works

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/how-dark.svg">
  <img alt="Python trains models from marketplace activity and packs them into a release folder. The Java engine checks a release and swaps it in live. Every click in the shop is saved, then the engine finds candidates, ranks them, lays out the page and sends finds with reasons back to the shop." src="docs/images/how-light.svg">
</picture>

1. **Find candidates.** A two-tower neural network turns the visitor's last 20 listings into a vector and compares it with every listing in the shop. Related products and popular listings add more.
2. **Rank them.** A second network scores each candidate on 15 signals, such as similarity, price and brand.
3. **Lay out the page.** One brand can't fill it, and each of the visitor's three newest interests keeps a place. Someone who likes cameras and teapots sees both.
4. **Explain.** Each find says why it is there, and **Under the hood** shows the whole route from clicks to page.

The listings have no photos, so each is drawn as what the model sees: its 64 numbers, one dot each. Lit dots are the ones that are big in your taste too.

## Engineering highlights

**Your last click always counts.** An event is saved and in memory before the reply goes out, so the next request is guaranteed to include it. Sending it twice changes nothing, and each visitor has their own lock, so nobody waits for anybody else's clicks. [`Visitors.java`](engine/src/main/java/dev/curio/engine/events/Visitors.java)

**Java has to prove it agrees with Python.** Models are trained in one language and served in another, which is where such systems quietly go wrong. Every release carries worked examples from Python, and the engine refuses to switch to it unless its own lists match, allowing only for rounding. [`ReleaseLoader.java`](engine/src/main/java/dev/curio/engine/release/ReleaseLoader.java)

**Models switch without dropping a request.** The new release loads beside the old one and is swapped in with a single reference. Each request holds a lease on the version it started with, and the last one out frees the memory. [`Release.java`](engine/src/main/java/dev/curio/engine/release/Release.java)

**It degrades instead of failing.** Ranked → matched → related → popular: each level needs less than the one above. Time limits, circuit breakers and a cap on concurrent work decide when to step down, and a hung model can't take the rest with it. [`Guard.java`](engine/src/main/java/dev/curio/engine/recommend/Guard.java)

**Exact search, no vector database.** Processor vector instructions compare a visitor with every listing in about 4 milliseconds. There is no approximate index to tune and no accuracy lost to one. [`SimdVectorMath.java`](engine/src/main/java/dev/curio/engine/recommend/SimdVectorMath.java)

**The explanations are real.** They are read off the calculation that made the list, not written afterwards. A test checks that asking for one never changes the answer. [`Explanation.java`](engine/src/main/java/dev/curio/engine/recommend/Explanation.java)

[How Curio works](docs/architecture.md) covers all of this in depth, with the reasons behind each decision.

## Results

### Does each model earn its place?

Every method was asked the same questions: *given what a shopper did before they first met a listing, would we have suggested it?*

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/results-dark.svg">
  <img alt="How often the right listing is in the first ten. Most popular 0.1%, collaborative filtering 3.9%, title matching without training 15.6%, two-tower model 21.3%, plus ranker 24.3%, plus variety rule 21.6%, plus shared page, which is what the shop shows, 20.6%" src="docs/images/results-light.svg">
</picture>

- **The last two steps trade 3.7 points for a better page.** Without them it fills up with more of the same. With them, every recent interest that has anything to suggest is on the first page, up from 47%.
- **It works for listings nobody has clicked yet.** The two-tower model reads titles, brands and prices, not listing ids. On listings with no earlier activity it still finds the right one 22.8% of the time, against 3.1% for collaborative filtering.
- **The score comes from the shopper's own history.** Given somebody else's, the same models drop to 0.04%.

These are offline scores on listings that were already active. [Full results](docs/results/models-final.md) has the method, the 95% intervals and what the questions leave out, and [every setting tried](docs/results/tuning.md) is written up too.

### Does it hold up when things break?

The live dashboard over four minutes at 200 requests a second. The ranker fails, then the visitor model hangs, then the models are switched and rolled back. A simpler level takes over each time, and **every request still gets an answer**:

![Dashboard: when a model step fails, a simpler level takes over and requests keep being answered at the same rate](docs/images/failures.png)

Each official drill runs for a minute at the same rate, searching all 180,812 listings and explaining every list:

| Drill | 99% within | Slowest | Failed recommendations |
|---|---:|---:|---:|
| Nothing broken | 9.0 ms | under 13 ms | **0** |
| Ranker fails | 9.0 ms | under 16 ms | **0** |
| Ranker hangs | 8.9 ms | under 34 ms | **0** |
| Visitor model hangs | 9.5 ms | under 45 ms | **0** |
| Four model switches | 9.1 ms | under 17 ms | **0** |
| Database freezes | 9.3 ms | under 23 ms | **0** |

At 800 requests a second every list is still fully ranked, 99% of them within 26 ms. At 1,200 the engine answers with simpler lists instead of making people wait. While the database is frozen, clicks are refused with a clear message rather than silently lost.

All of it ran on one laptop that was also running the database and the load generator. [Full results](docs/results/speed.md).

## Train it on real data

The [MerRec dataset](docs/data.md) from Mercari is free for non-commercial use. You need [uv](https://docs.astral.sh/uv/), about 10 GB of disk space, and ideally an NVIDIA card.

```bash
cd ml
uv sync --extra gpu                            # or --extra cpu
uv run --no-sync curio fetch                   # about 2.8 GB
uv run --no-sync curio prepare                 # SQL pipeline and its checks
uv run --no-sync curio train final --release   # about 20 minutes on a laptop RTX 3070
cd ..
CURIO_RELEASES_DIR=./releases docker compose up --build --wait
```

In PowerShell, run `$env:CURIO_RELEASES_DIR="./releases"` before the last command instead.

## What's inside

| | | Built with |
|---|---|---|
| [`ml/`](ml) | Data pipeline, models, evaluation, releases | Python, PyTorch, DuckDB, MLflow |
| [`engine/`](engine) | Records clicks and serves recommendations | Java 17, Spring Boot, ONNX Runtime, PostgreSQL |
| [`shop/`](shop) | The demo and its look under the hood | React, TypeScript, Vite |
| [`ops/`](ops) | Load tests, failure drills, dashboard | k6, Prometheus, Grafana |

The tests train every model on made-up data, compare Java's lists with Python's, break models and the database on purpose, and check the shop's accessibility. GitHub runs all of them on every push, along with code scanning.

## Credits

Trained on [MerRec](https://huggingface.co/datasets/mercari-us/merrec) by Mercari, described in [Li and others, 2024](https://arxiv.org/abs/2402.14230) and licensed [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/). Neither the data nor models trained on it are in this repository. The pictures above show listing titles from it. Curio isn't connected to Mercari.

The code is under the [MIT license](LICENSE).
