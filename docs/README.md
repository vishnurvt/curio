# Documentation

New here? Start with the [main page](../README.md), then read [how Curio works](architecture.md).

| If you want to know | Read |
|---|---|
| How a click becomes a page of finds, and why it is built this way | [How Curio works](architecture.md) |
| Where the data comes from and how it is cleaned | [Data](data.md) |
| How good the recommendations are | [Final results](results/models-final.md) |
| How fast it is, and what happens when things break | [Speed and failure drills](results/speed.md) |

**The evidence behind the choices**

| Page | What it shows |
|---|---|
| [Data report](results/data-report.md) | What is in the slice of MerRec used here |
| [Tuning run](results/models-tuning.md) | Scores on the days used for making choices |
| [Settings tried](results/tuning.md) | Every change that was tested, what it did, and what was picked |

The numbers on the result pages are written by the scripts that measured them, not by hand.

**Working on a part**

| Part | Guide |
|---|---|
| Models and data | [`ml/`](../ml/README.md) |
| Engine and its API | [`engine/`](../engine/README.md) |
| Shop | [`shop/`](../shop/README.md) |
| Load tests, drills and dashboard | [`ops/`](../ops/README.md) |
