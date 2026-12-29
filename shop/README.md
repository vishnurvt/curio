# Shop

A small secondhand shop on one page. Search, choose three things you like, and the finds begin. **Under the hood** shows how the engine got to them.

![The shop with the Under the hood panel open, showing each step from three likes to nine finds](../docs/images/under-the-hood.png)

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

The browser tests also cover keyboard use, contrast and other accessibility rules, widths from 320 to 1440 pixels, reduced motion, a broken ranker and a rollback to a release without patterns. Those last two need the engine to run with `CURIO_FAULTS_ENABLED=true` and are skipped otherwise.

## Design

- **One page.** Start, search, finds and explanation share it, so the effect of a click is always in view. The best find is large and the others stand around it.
- **Real patterns.** The data has no photos, so each listing is drawn as the 64 numbers the model sees, one dot each. Lit dots are big in your taste too.
- **Show the work.** The panel holds numbers from the answer on screen and nothing else. Steps that didn't run say so.
- **Say what is happening.** Every find has a reason. If the engine falls back or an action isn't saved, the page says so.
- **Quiet colors.** Near-black, with one accent for your taste and picks, live finds, focus and selection.
- **Nothing leaves your computer.** The font is bundled and there is no tracking. The only thing stored in the browser is a random visitor id, and "Start over" deletes everything kept under it.

Colors, spacing and type sizes are in [`src/styles/tokens.css`](src/styles/tokens.css).
