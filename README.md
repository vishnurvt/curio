# Curio

**A recommendation engine that reacts to every click, and keeps working when its models don't.**

Curio learns what people like from real marketplace activity and serves picks in a few milliseconds. The demo is a small secondhand shop: search, choose three things you like, and Curio takes it from there. A button in the corner shows what it did, step by step, with the real numbers.

![Three searches and three picks turn into finds, then the panel shows how they were chosen](docs/images/demo.gif)

- **Fast:** 99% of recommendations within **9 ms** at 200 requests a second, searching all 180,812 listings, on a laptop that also ran the database and the load test.
- **Hard to break:** with a failed model, a hung model, a frozen database or a model switch in the middle of traffic, **no recommendation request failed**.
- **Measured honestly:** the listing a shopper went on to like is in the first ten **20.6%** of the time. Matching titles without any training gets 15.6%, and showing what is popular 0.1%.

## Try it

You need [Docker](https://docs.docker.com/get-docker/). It runs on a small made-up shop, so there is nothing to download first.

```bash
docker compose up --build --wait
```

Then open **http://localhost:3000** and choose three things. **Under the hood** explains every list.

| | |
|---|---|
| Shop | http://localhost:3000 |
| Dashboard | http://localhost:3001 |
| Engine | http://localhost:8080/v1/categories |

**Break something.** Start it with `CURIO_FAULTS_ENABLED=true`, then make the ranking model fail and like something else:

```bash
curl -X POST localhost:8081/actuator/faults -H 'Content-Type: application/json' -d '{"step":"RANK","mode":"FAIL"}'
```

The finds get simpler and the shop says so. Send `"mode":"NONE"` to repair it.

**Switch models while it runs:**

```bash
curl -X POST localhost:8081/actuator/releases -H 'Content-Type: application/json' -d '{"version":"3-two-tower"}'
curl -X POST localhost:8081/actuator/releases -H 'Content-Type: application/json' -d '{"version":"previous"}'
```

## How it works

```mermaid
flowchart LR
  A[(Marketplace<br/>activity)] --> B[Python<br/>train and score]
  B -->|release folder| C[Java engine]
  D[Shop] -->|clicks| C
  C -->|finds and how<br/>they were made| D
  C --- E[(PostgreSQL)]
```

1. **Find candidates.** A two-tower model turns the visitor's last 20 listings into a vector and compares it with every listing in the shop. Related products and popular listings add more.
2. **Rank them.** A small network scores each candidate on 15 inputs, such as similarity, price and brand.
3. **Lay out the page.** One brand can't fill it, and each of the visitor's three newest interests keeps a place. Someone who likes cameras and teapots sees both.
4. **Explain.** Each find says why it is there, and the shop can show the whole route from clicks to page.

If a step fails or takes too long, the engine drops to a simpler one: ranked → matched → related → popular. [How Curio works](docs/architecture.md) covers this in full, with the reasons behind the design.

## Results

**Does each model earn its place?** Every method was asked the same 19,760 questions: given what a shopper did before they first met a listing, would we have suggested it? The answers come from days no model had learned from.

| Method | Right listing in the first ten |
|---|---:|
| Most popular | 0.1% |
| Collaborative filtering | 3.9% |
| Title matching, no training (only to compare) | 15.6% |
| Two-tower | 21.3% |
| Two-tower + ranker | 24.3% |
| Two-tower + ranker + variety rule | 21.7% |
| **What the shop shows:** all of that + shared page | **20.6%** (19.9 to 21.3) |

The last two steps give up 3.7 points on purpose. The variety rule stops a page of the same thing, and the shared page makes room for every recent interest: every one with anything to suggest shows up on the first page, against 47% before. The questions only cover listings that were already active, which is 14% of what shoppers went on to like. [Full results](docs/results/models-final.md), [every setting tried](docs/results/tuning.md).

**Does it hold up?** Each row is a minute at 200 requests a second, every list with its explanation, with something broken for part of it.

| | 99% within | Slowest | Failed recommendations |
|---|---:|---:|---:|
| Nothing broken | 9.0 ms | under 13 ms | 0 |
| Ranker hangs | 8.9 ms | under 34 ms | 0 |
| Visitor model hangs | 9.5 ms | under 45 ms | 0 |
| Four model switches | 9.1 ms | under 17 ms | 0 |
| Database frozen | 9.3 ms | under 22 ms | 0 |

While the database is frozen, clicks are refused with a clear message instead of being silently lost. [Full results](docs/results/speed.md), including where the limit is.

## Use the real data

The [MerRec dataset](docs/data.md) is free for non-commercial use. You need [uv](https://docs.astral.sh/uv/), about 10 GB of disk space, and ideally an NVIDIA card.

```bash
cd ml
uv sync --extra gpu                                   # or --extra cpu
uv run --no-sync curio fetch                          # about 2.8 GB
uv run --no-sync curio prepare
uv run --no-sync curio train final --release          # about 20 minutes
cd ..
CURIO_RELEASES_DIR=./releases docker compose up --build --wait
```

In PowerShell, set variables first: `$env:CURIO_RELEASES_DIR="./releases"`.

## What's inside

| | |
|---|---|
| [`ml/`](ml) | Data pipeline, models, evaluation. Python, DuckDB, PyTorch, MLflow |
| [`engine/`](engine) | Serving. Java 17, Spring Boot, ONNX Runtime, PostgreSQL |
| [`shop/`](shop) | The demo. React, TypeScript |
| [`ops/`](ops) | Load tests, failure drills, metrics. k6, Prometheus, Grafana |

There are 234 automated tests and 22 more in a real browser. They train every model on made-up data, check that Java and Python give the same lists, break things on purpose, and check accessibility. Every push runs them, along with security scans.

## Limits

- **Offline scores compare methods. They don't prove more sales.** Shoppers in the data could only react to what Mercari showed them. Proving more would take a live experiment.
- It runs as one engine on one machine, with no login. Don't put it on the internet as it is.
- Listings have no photos, because the dataset has none.

## Credits

Trained on [MerRec](https://huggingface.co/datasets/mercari-us/merrec) by Mercari, described in [Li and others, 2024](https://arxiv.org/abs/2402.14230) and licensed [CC BY-NC 4.0](https://creativecommons.org/licenses/by-nc/4.0/). Neither the data nor models trained on it are in this repository. The recording above shows listing titles from it. Curio isn't connected to Mercari.

The code is under the [MIT licence](LICENSE).
