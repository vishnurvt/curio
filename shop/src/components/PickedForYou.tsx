import { useState } from "react";
import type { Fallback, Level, Picks } from "../lib/api";
import { PICKS, useShopper } from "../lib/shopper";
import { Card, CardSkeletons } from "./Card";
import { Trail } from "./Trail";

const LEVELS: Record<Level, string> = {
  ranked: "Two-tower and ranker",
  matched: "Two-tower",
  related: "Related listings",
  popular: "Most popular",
};

const FALLBACKS: Record<Fallback, string | null> = {
  none: null,
  ranker_unavailable: "The ranker is resting, so this order is simpler than usual.",
  models_unavailable: "The models are resting, so these are related listings.",
  overloaded: "It's busy right now, so these are popular listings.",
  no_release: "No model is loaded, so these are popular listings.",
};

export function PickedForYou() {
  const { picks, failed, took, fresh, clearTrail, refresh } = useShopper();
  const [traced, setTraced] = useState<number | null>(null);
  const personal = picks !== null && picks.level !== "popular";
  return (
    <section className="section" aria-labelledby="picked" aria-busy={picks === null && !failed}>
      {picks && <Trail items={picks.trail} traced={traced} onClear={() => void clearTrail()} />}
      <header className="section-head">
        <h2 id="picked" className={personal ? "live" : undefined}>
          {title(picks, failed)}
        </h2>
        {picks && <Source picks={picks} took={took} />}
      </header>
      {failed && (
        <p className="message" role="status">
          {picks ? "Couldn't update your picks." : "Couldn't load any picks."}{" "}
          <button type="button" className="quiet" onClick={() => void refresh()}>
            Try again
          </button>
        </p>
      )}
      {!(failed && !picks) && (
        <ul className="grid grid-picks">
          {picks ? (
            picks.items.map((item) => (
              <Card
                key={item.id}
                listing={item}
                reason={item.reason}
                fresh={fresh.has(item.id)}
                onTrace={setTraced}
              />
            ))
          ) : (
            <CardSkeletons count={PICKS} withReason />
          )}
        </ul>
      )}
      <p className="visually-hidden" role="status">
        {picks && fresh.size > 0 ? `${fresh.size} new picks` : ""}
      </p>
    </section>
  );
}

function title(picks: Picks | null, failed: boolean): string {
  if (!picks) return failed ? "Picks" : "Finding picks";
  return picks.level === "popular" ? "Popular right now" : "Picked for you";
}

/** Which part of the engine answered, how long it took, and whether anything was skipped. */
function Source({ picks, took }: { picks: Picks; took: number | null }) {
  const fallback = FALLBACKS[picks.fallback];
  const note =
    fallback ?? (picks.historyComplete ? null : "Your earlier activity can't be read right now.");
  return (
    <p className="source">
      {note ?? LEVELS[picks.level]}
      {took !== null && <span className="number"> · {took} ms</span>}
    </p>
  );
}
