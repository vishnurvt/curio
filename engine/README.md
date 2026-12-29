# Engine

Records what visitors do and answers "what next?" in a few milliseconds. [How it works](../docs/architecture.md) explains the design.

## Run it

The easy way is `docker compose up --build --wait` in the main folder. For development you need Java 17 and Docker:

```bash
docker run -d --name curio-dev-db -p 127.0.0.1:5433:5432 -e POSTGRES_DB=curio -e POSTGRES_USER=curio -e POSTGRES_PASSWORD=curio postgres:18-alpine
cd engine
CURIO_RELEASES=../fixtures/releases ./mvnw spring-boot:run
```

`./mvnw verify` runs the tests against a real PostgreSQL in Docker, and checks that Java and Python give the same lists. `./mvnw -Pbenchmark verify -DskipTests` measures the vector search.

**On Windows**, a Java that ships an old `msvcp140.dll` can stop ONNX Runtime from loading. The engine says so clearly when it happens. A current [Temurin 17](https://adoptium.net) works.

## Requests

Visitors are identified by an `X-Visitor-Id` header holding a UUID the caller picks.

| Request | Does |
|---|---|
| `GET /v1/recommendations?limit=9` | Finds with reasons, the visitor's trail, and which level answered |
| `GET /v1/recommendations?explain=true` | The same, with every step that led there |
| `GET /v1/recommendations?method=related` | The same from a simpler level: `ranked`, `matched`, `related` or `popular` |
| `GET /v1/recommendations?similarTo=<id>` | Listings like this one |
| `GET /v1/search?q=<words>` | Listings with those words, most popular first |
| `GET /v1/starters` | Twelve different listings to begin with |
| `POST /v1/events` | Saves `{"eventId", "itemId", "action"}`. Safe to repeat with the same `eventId` |
| `GET /v1/visitor`, `DELETE /v1/visitor` | What is remembered about a visitor, and forgetting it |
| `GET /v1/items`, `GET /v1/items/<id>`, `GET /v1/categories` | Browsing |

<details>
<summary><b>What an answer looks like</b></summary>

After one like, `GET /v1/recommendations?limit=1&explain=true` on the made-up shop. Vectors and a few fields are left out here.

```json
{
  "modelVersion": "4-ranker",
  "level": "ranked",
  "fallback": "none",
  "items": [
    {
      "id": 10008,
      "name": "Meridian rangefinder camera, for parts",
      "price": 82.0,
      "brand": "Meridian",
      "reason": {
        "type": "similar",
        "itemId": 11714,
        "itemName": "1982 Meridian rangefinder camera, for parts"
      },
      "tastePlace": 1,
      "rankedPlace": 1
    }
  ],
  "explanation": {
    "listings": 1217,
    "sources": { "match": 200, "group": 100, "popular": 50, "together": 237 },
    "millis": { "taste": 0.325273, "compare": 0.070378, "rank": 0.725664 },
    "signals": ["visitor_match", "same_group", "freshness"]
  }
}
```

</details>

Actions are `view`, `like`, `add_to_cart`, and their opposites `unlike` and `remove_from_cart`. `dismiss` means it should never be shown again, and `forget` makes it as if the visitor had never met it.

On the admin port, 8081:

| Request | Does |
|---|---|
| `GET /actuator/releases` | What is live and what else there is |
| `POST /actuator/releases` | Switches: `{"version": "3-two-tower"}`, or `"previous"` to roll back |
| `POST /actuator/sold` | Marks a listing as sold: `{"id": 123}` |
| `POST /actuator/faults` | Breaks a model on purpose: `{"step": "RANK", "mode": "FAIL"}`. Off unless `CURIO_FAULTS_ENABLED=true` |
| `GET /actuator/health`, `GET /actuator/prometheus` | Health and metrics |

There is no login. Never make the admin port public.

## Settings

| Variable | Default | |
|---|---|---|
| `CURIO_RELEASES` | `../releases` | Folder with releases |
| `CURIO_DB_URL`, `CURIO_DB_USER`, `CURIO_DB_PASSWORD` | local, port 5433 | PostgreSQL |
| `CURIO_PORT`, `CURIO_MANAGEMENT_PORT` | `8080`, `8081` | |
| `CURIO_FAULTS_ENABLED` | `false` | Allows breaking things on purpose |

The searches behind the starters are in [`application.yaml`](src/main/resources/application.yaml). Time limits and sizes are in [`CurioProperties.java`](src/main/java/dev/curio/engine/CurioProperties.java).
