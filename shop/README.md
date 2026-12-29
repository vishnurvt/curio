# Shop

A small secondhand shop that puts the engine's answers on screen: picks with reasons, a trail of what you looked at, and an honest note when picks are simpler than usual.

## Run it

You need Node 22.12 or newer and a [running engine](../engine).

```bash
cd shop
corepack enable
pnpm install
pnpm dev          # http://localhost:5173
```

| Command      | Does                                                                          |
| ------------ | ----------------------------------------------------------------------------- |
| `pnpm test`  | Component tests with a pretend engine                                         |
| `pnpm lint`  | ESLint and Prettier                                                           |
| `pnpm build` | Checks types and builds                                                       |
| `pnpm e2e`   | Real browser tests against `docker compose up`, on a desktop and a phone size |

The browser tests also cover keyboard use, contrast and other accessibility rules, widths from 320 to 1440 pixels, reduced motion, a broken ranker and a rollback. Those last two need the engine to run with `CURIO_FAULTS_ENABLED=true` and are skipped otherwise.

## Design

- **Listings first.** Near-black background, one accent colour, no decoration. The accent only marks live picks, focus and what is selected.
- **Text cards.** The data has no photos, so cards are built around the title and price instead of placeholder pictures.
- **Say what is happening.** Every pick has a reason. If the engine falls back or an action isn't saved, the page says so.
- **Nothing leaves your computer.** The font is bundled and there is no tracking. The only thing stored in the browser is a random visitor id, and "Clear trail" deletes everything kept under it.

Colours, spacing and type sizes are in [`src/styles/tokens.css`](src/styles/tokens.css).
