# Models and data

Turns raw marketplace activity into models, measures what each one adds, and packages them for the [engine](../engine).

## Set up

You need [uv](https://docs.astral.sh/uv/). It installs Python 3.12 and everything else into `ml/.venv`.

```bash
cd ml
uv sync --extra cpu     # any computer
uv sync --extra gpu     # with an NVIDIA card
uv run --no-sync pytest
```

The tests make up a small shop, train every model on it and check the exported files. No download is needed.

## The steps

Run these with `uv run --no-sync curio …`:

| Step | What it does |
|---|---|
| `fetch` | Downloads a slice of [MerRec](../docs/data.md), about 2.8 GB. It stops at a size limit and can be resumed |
| `prepare` | Runs the SQL pipeline and its checks |
| `report` | Describes the data |
| `train tuning` | Trains everything and scores it on May 24–26. All choices are made here |
| `train final --release` | Trains again three days later, scores May 27–30, and builds releases |
| `releases` | Lists releases. Add a version to switch the running engine, or `previous` to roll back |

`sample` writes made-up data instead of downloading. Add `--data sample` to the later steps to use it.

Training takes about 20 minutes on a laptop RTX 3070. It watches the card's temperature and takes short rests, because a laptop card that overheats slows down far more than the rests cost.

## The models

Each one has to beat the one before it.

1. **Popular.** What most people looked at this week.
2. **Collaborative filtering.** Product groups that the same shoppers care about.
3. **Two-tower.** One network turns a listing into 64 numbers, another does the same for a visitor's last 20 listings. A good match means the two point the same way. It reads titles, brands, categories, condition and price but no listing ids, so a new listing works from the start.
4. **Ranker.** Scores 350 or fewer candidates on [15 inputs](src/curio/models/ranker.py).

Two more methods are only scored, never served: matching titles without any training, and item-to-item collaborative filtering. They show whether the trained models are worth their complexity.

## How they are scored

The question is always: *given what a shopper did before they first met a listing, would we have suggested it?* The right answer is a listing they then liked, carted, offered on or bought.

- **Nothing from the future.** The towers, the ranker and the scores each use later days than the one before.
- **Everybody counts once.** Scores are averaged per shopper first. Ranges come from resampling shoppers.
- **Settings are chosen on the tuning days only.** The final days only measure the result. They have been scored twice, because the shared page came later, and the [final run](../docs/results/models-final.md) says what changed.

Results: [final run](../docs/results/models-final.md), [tuning run](../docs/results/models-tuning.md) and [every setting tried](../docs/results/tuning.md).

## Where things are

| File | Job |
|---|---|
| `src/curio/sql/` | From raw activity to clean tables |
| `src/curio/history.py` | What a shopper did, exactly as the engine sees it |
| `src/curio/models/` | The models |
| `src/curio/recommend.py` | From a history to a list. The engine repeats this in Java |
| `src/curio/experiment.py` | Trains and scores a whole run |
| `src/curio/release.py` | Packages models, with worked examples for the engine to check itself against |
| `experiments/sweep.py` | Tries one change at a time |

Runs and releases are recorded with MLflow in `data/mercari/mlflow.db`, on your computer only. To browse them, run this from the main folder:

```bash
uvx mlflow ui --backend-store-uri sqlite:///data/mercari/mlflow.db
```
