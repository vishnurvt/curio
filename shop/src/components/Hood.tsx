import { X } from "lucide-react";
import { useEffect, useRef, type ReactNode } from "react";
import type { Answer, Explanation, Level, Pick, TrailItem } from "../lib/api";
import { millis, nth, number, percent } from "../lib/format";
import { useShopper } from "../lib/shopper";
import { Dots, Thumb } from "./Dots";
import { FALLBACKS } from "./Finds";

/** The ranker's inputs in plain words. */
const SIGNALS: Record<string, string> = {
  visitor_match: "it matches your taste overall",
  group_match: "shoppers like you looked at things like it",
  popularity: "it's popular right now",
  closest_recent: "it's very close to one thing you chose",
  newest_recent: "it's close to your latest choice",
  keen_recent: "it's close to what you liked",
  price_gap: "it's priced like the things you choose",
  price_above: "it's not dearer than you usually go",
  same_brand: "it's a brand you chose before",
  same_group: "it's the same brand and type as something you chose",
  same_category: "it's in a category you chose",
  same_subcategory: "it's the same kind of thing",
  condition: "its condition",
  freshness: "how recently it was listed",
};

const METHODS: Record<Level, { name: string; what: string }> = {
  ranked: { name: "Everything", what: "This is what the shop uses." },
  matched: { name: "Taste only", what: "Just the nearest patterns, without ranking." },
  related: { name: "Shoppers like you", what: "What similar shoppers looked at. No patterns." },
  popular: { name: "Popular", what: "The same for everybody." },
};
const LEVELS = Object.keys(METHODS) as Level[];

interface Props {
  open: boolean;
  listings: number | null;
  onOpen: () => void;
  onClose: () => void;
}

/** A button that is always there, and the panel it opens: what the engine did, step by step. */
export function Hood({ open, listings, onOpen, onClose }: Props) {
  const { answer, live } = useShopper();
  const opener = useRef<HTMLButtonElement>(null);
  const closer = useRef<HTMLButtonElement>(null);
  const wasOpen = useRef(open);

  useEffect(() => {
    if (wasOpen.current !== open) {
      (open ? closer : opener).current?.focus({ preventScroll: true });
    }
    wasOpen.current = open;
  }, [open]);

  useEffect(() => {
    if (!open) return;
    const onKey = (event: KeyboardEvent) => {
      // Escape belongs to an open dialog first.
      if (event.key === "Escape" && !document.querySelector("dialog[open]")) onClose();
    };
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [open, onClose]);

  const started = answer !== null && answer.trail.length > 0;
  return (
    <>
      <button
        ref={opener}
        type="button"
        className="hood-open"
        aria-expanded={open}
        aria-controls="hood"
        hidden={open}
        onClick={onOpen}
      >
        <svg viewBox="0 0 20 20" aria-hidden="true">
          {[1.3, 2.4, 1.3, 2.6, 1.3, 2, 1.3, 2, 1.3].map((r, i) => (
            <circle key={i} cx={(i % 3) * 6 + 4} cy={Math.floor(i / 3) * 6 + 4} r={r} />
          ))}
        </svg>
        Under the hood
      </button>
      <aside
        id="hood"
        className="hood"
        data-open={open || undefined}
        aria-labelledby="hood-title"
        inert={!open}
      >
        <header>
          <h2 id="hood-title">Under the hood</h2>
          <button
            ref={closer}
            type="button"
            className="icon-button"
            aria-label="Close"
            onClick={onClose}
          >
            <X size={20} strokeWidth={1.5} aria-hidden="true" />
          </button>
        </header>
        {open && (started ? <Flow answer={answer} /> : <Preview listings={listings} />)}
        {open && live && answer?.explanation && <Compare explanation={answer.explanation} />}
      </aside>
    </>
  );
}

function Step({
  title,
  aside,
  skipped = false,
  children,
}: {
  title: string;
  aside?: string | undefined;
  skipped?: boolean;
  children?: ReactNode;
}) {
  return (
    <li data-skipped={skipped || undefined}>
      <h3>
        {title}
        {(aside ?? skipped) && <span>{aside ?? "skipped"}</span>}
      </h3>
      {children}
    </li>
  );
}

/** Before anything is picked: what is going to happen. */
function Preview({ listings }: { listings: number | null }) {
  return (
    <ol className="flow" data-waiting>
      <Step title="You pick something">
        <p>Search or choose from the page. This fills in with real numbers as you go.</p>
      </Step>
      <Step title="It becomes your taste">
        <p>Each listing is 64 numbers, drawn as dots. Yours are blended into one pattern.</p>
      </Step>
      <Step title="Compare">
        <p>
          Your pattern is checked against {listings ? `all ${number(listings)}` : "all the"}{" "}
          listings.
        </p>
      </Step>
      <Step title="Rank">
        <p>A second model puts the best few hundred in order.</p>
      </Step>
      <Step title="Lay out the page">
        <p>Each of your interests gets a place.</p>
      </Step>
    </ol>
  );
}

function Flow({ answer }: { answer: Answer }) {
  const { trail, level, items, explanation } = answer;
  const names = new Map(trail.map((item) => [item.id, item.name]));
  const time = explanation?.millis;
  const note = FALLBACKS[answer.fallback];
  return (
    <>
      {note && <p className="note">{note}</p>}
      <ol className="flow">
        <Step title={chosen(trail)}>
          <div className="flow-picks" aria-hidden="true">
            {trail.slice(0, 8).map((item) => (
              <span key={item.id} className="ring" data-interest={item.interest}>
                <Thumb listing={item} />
              </span>
            ))}
          </div>
        </Step>
        {explanation?.taste ? (
          <Step
            title="They became your taste"
            aside={time?.taste == null ? undefined : millis(time.taste)}
          >
            <div className="taste">
              <Dots pattern={explanation.taste} />
            </div>
            <p>
              The first model blends your picks into {explanation.taste.length} numbers, drawn as
              dots. The bigger the dot, the more your taste leans that way.
            </p>
          </Step>
        ) : (
          <Step title="Your taste" skipped>
            <p>These picks don&apos;t use it.</p>
          </Step>
        )}
        <Gathered level={level} explanation={explanation} />
        {level === "ranked" && explanation?.sources ? (
          <Step
            title={`Ranked ${number(explanation.sources.together)} on 15 signals`}
            aside={time?.rank == null ? undefined : millis(time.rank)}
          >
            <p>Place on taste alone, then after ranking:</p>
            <dl className="rows">
              {items.slice(0, 4).map((pick) => (
                <div key={pick.id}>
                  <dt>{pick.name}</dt>
                  <dd>
                    {placeByTaste(pick, explanation.sources?.match)} →{" "}
                    {pick.rankedPlace && nth(pick.rankedPlace)}
                  </dd>
                </div>
              ))}
            </dl>
            <Signals names={explanation.signals} />
          </Step>
        ) : (
          <Step title="Ranking" skipped>
            <p>The order comes straight from the step above.</p>
          </Step>
        )}
        <LaidOut count={items.length} explanation={explanation} names={names} />
      </ol>
    </>
  );
}

/** You liked 3 and opened 1. */
function chosen(trail: TrailItem[]): string {
  const opened = trail.filter((item) => item.interest === "viewed").length;
  const liked = trail.length - opened;
  const parts = [liked > 0 && `liked ${number(liked)}`, opened > 0 && `opened ${number(opened)}`];
  return `You ${parts.filter(Boolean).join(" and ")}`;
}

/** Anything further out than the nearest came from another source. */
function placeByTaste({ tastePlace }: Pick, nearest: number | null | undefined): string {
  return tastePlace ? nth(tastePlace) : `${number(nearest ?? 0)}+`;
}

/** Where the candidates came from. */
function Gathered({ level, explanation }: { level: Level; explanation: Explanation | undefined }) {
  const sources = explanation?.sources;
  if (!explanation || !sources) {
    return (
      <Step title="Took the most popular">
        <p>Leaving out what you&apos;ve already seen.</p>
      </Step>
    );
  }
  const time = explanation.millis.compare;
  const rows = [
    { name: "Closest to your taste", value: sources.match },
    { name: "From shoppers like you", value: sources.group },
    { name: "Popular in your categories", value: sources.popular },
  ].filter((row) => row.value !== null);
  return (
    <Step
      title={
        level === "related"
          ? "Asked what similar shoppers looked at"
          : `Compared with ${number(explanation.listings)} listings`
      }
      aside={time === null ? undefined : millis(time)}
    >
      <dl className="rows">
        {rows.map(({ name, value }) => (
          <div key={name}>
            <dt>{name}</dt>
            <dd>{number(value ?? 0)}</dd>
          </div>
        ))}
        {rows.length > 1 && (
          <div className="rows-sum">
            <dt>Without repeats</dt>
            <dd>{number(sources.together)}</dd>
          </div>
        )}
      </dl>
    </Step>
  );
}

function Signals({ names }: { names: string[] }) {
  const words = names.map((name) => SIGNALS[name]).filter(Boolean);
  if (words.length === 0) return null;
  return <p className="signals">What put the best find first: {words.join("; ")}.</p>;
}

/** How many of the newest interests are promised a place. Any more take their chances. */
const PROMISED = 3;

function LaidOut({
  count,
  explanation,
  names,
}: {
  count: number;
  explanation: Explanation | undefined;
  names: Map<number, string>;
}) {
  const interests = explanation?.interests ?? [];
  if (interests.length === 0) {
    return (
      <Step title={`Laid out ${count}`}>
        <p>Best first, limiting repeats of one brand.</p>
      </Step>
    );
  }
  if (interests.length === 1) {
    return (
      <Step title={`Laid out ${count}`}>
        <p>All one interest so far. Add something different and the page makes room for both.</p>
      </Step>
    );
  }
  const others = interests.slice(PROMISED).reduce((sum, { shown }) => sum + shown, 0);
  return (
    <Step title={`Laid out ${count}`}>
      <p>
        Your picks fall into {interests.length} interests.{" "}
        {interests.length > PROMISED
          ? "The newest three always get a place."
          : "Each gets a place."}
      </p>
      <dl className="rows">
        {interests.slice(0, PROMISED).map(({ itemId, shown }) => (
          <div key={itemId}>
            <dt>{names.get(itemId) ?? "An earlier pick"}</dt>
            <dd>{shown}</dd>
          </div>
        ))}
        {interests.length > PROMISED && (
          <div>
            <dt>Older interests</dt>
            <dd>{others}</dd>
          </div>
        )}
      </dl>
    </Step>
  );
}

/** The same picks, had the engine known less. */
function Compare({ explanation }: { explanation: Explanation }) {
  const { method, choose } = useShopper();
  const scores = explanation.testScores;
  const available = LEVELS.filter((level) => scores[level] !== undefined);
  const score = scores[method];
  if (available.length < 2) return null;
  // On a release without the best models, the best it has is what the shop uses.
  const chosen = available.includes(method) ? method : available[0];
  return (
    <section className="compare" aria-labelledby="compare">
      <h3 id="compare">What if it knew less?</h3>
      <div className="methods" role="group" aria-label="Chosen by">
        {available.map((level) => (
          <button
            key={level}
            type="button"
            aria-pressed={level === chosen}
            onClick={() => choose(level)}
          >
            {METHODS[level].name}
          </button>
        ))}
      </div>
      <p aria-live="polite">
        {chosen && METHODS[chosen].what}{" "}
        {score !== undefined &&
          `In tests, its first ten held a listing the shopper went on to like ${percent(score)} of the time, before laying out the page.`}
      </p>
    </section>
  );
}
