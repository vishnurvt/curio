# Load tests, drills and dashboard

Shows what the [engine](../engine) does under pressure, and what shoppers notice when something breaks.

![Dashboard: when a model step fails, a simpler level takes over and requests keep being answered at the same rate](../docs/images/failures.png)

*Four minutes at 200 requests a second. The ranker fails at 16:06:40, the visitor model hangs at 16:08, and the models are switched and rolled back from 16:09. No request failed.*

## Dashboard

`docker compose up --build --wait` in the main folder starts it at http://localhost:3001. No login is needed. It shows which release is live, how long lists take, which level answered, which model steps failed, and memory in use.

Prometheus collects the numbers from the engine's admin port every five seconds and keeps them for two days.

## Load test

```bash
docker compose run --rm load
```

Sends the mix a busy shop would: 80% recommendations, 15% views and likes, 5% searches, from 2,000 visitors. Requests arrive at a fixed rate whether or not earlier ones have finished, so a slow engine can't hide by slowing the test down.

| Variable | Default | |
|---|---|---|
| `RATE` | `200` | Requests a second |
| `DURATION` | `60s` | How long |
| `LIMIT_MS` | `50` | The test fails if 99% of recommendations aren't faster than this |

## Failure drills

You need Python 3.12 and Docker.

```bash
CURIO_FAULTS_ENABLED=true docker compose up --build --wait
python ops/drills.py            # prints the results
python ops/drills.py --write    # also updates docs/results/speed.md
```

Each drill runs for a minute under load and breaks something partway through:

| Drill | What happens |
|---|---|
| Nothing broken | The reference |
| Ranker fails | Every ranker call throws an error |
| Ranker hangs | Every ranker call takes two seconds |
| Visitor model hangs | The same for the model everything else depends on |
| Releases switch | Four switches, two of them rollbacks |
| Database freezes | PostgreSQL accepts connections but never answers |

It then raises the rate until the engine has to simplify its answers. [Latest results](../docs/results/speed.md).

## Recording the demo

[`make_demo.py`](make_demo.py) turns the pictures taken by [`record-demo.ts`](../shop/e2e/record-demo.ts) into the animation on the main page.
