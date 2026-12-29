import { useRef, type RefObject } from "react";
import type { Answer, Fallback, Listing, Pick } from "../lib/api";
import { because, facts, price, shared } from "../lib/format";
import { useSettle } from "../lib/motion";
import { useShopper } from "../lib/shopper";
import { Bars } from "./Bars";
import { Thumb } from "./Dots";

/** What went wrong, for as long as it lasts. */
export const FALLBACKS: Record<Fallback, string | null> = {
  none: null,
  ranker_unavailable: "The ranker is resting, so this order is simpler than usual.",
  models_unavailable: "The models are resting, so these come from shoppers like you.",
  overloaded: "It's busy right now, so these are popular listings.",
  no_release: "No model is loaded, so these are popular listings.",
};

interface Props {
  answer: Answer;
  heading: RefObject<HTMLHeadingElement | null>;
  onOpen: (pick: Pick) => void;
}

/** The recommendations: the best one large, the others around it. */
export function Finds({ answer, heading, onOpen }: Props) {
  const { failed, refresh, startOver, like, dismiss } = useShopper();
  const list = useRef<HTMLUListElement>(null);
  useSettle(list, answer);
  const personal = answer.level !== "popular";
  const note =
    FALLBACKS[answer.fallback] ??
    (answer.historyComplete ? null : "Your earlier picks can't be read right now.");
  return (
    <section aria-labelledby="finds">
      <header className="section-head">
        <h2 id="finds" ref={heading} tabIndex={-1} className={personal ? "live" : undefined}>
          {personal ? "Found for you" : "Popular right now"}
        </h2>
        <button type="button" className="link" onClick={startOver}>
          Start over
        </button>
      </header>
      {note && <p className="note">{note}</p>}
      {failed && (
        <p className="note" role="status">
          Couldn&apos;t update your finds.{" "}
          <button type="button" className="link" onClick={refresh}>
            Try again
          </button>
        </p>
      )}
      <ul className="grid" ref={list}>
        {answer.items.map((pick, i) => (
          <Find
            key={pick.id}
            pick={pick}
            lead={i === 0}
            answer={answer}
            onOpen={onOpen}
            onLike={like}
            onDismiss={dismiss}
          />
        ))}
      </ul>
      <p className="visually-hidden" role="status">
        {answer.items[0] ? `${answer.items.length} finds. First: ${answer.items[0].name}` : ""}
      </p>
    </section>
  );
}

function Find({
  pick,
  lead,
  answer,
  onOpen,
  onLike,
  onDismiss,
}: {
  pick: Pick;
  lead: boolean;
  answer: Answer;
  onOpen: (pick: Pick) => void;
  onLike: (listing: Listing) => void;
  onDismiss: (listing: Listing) => void;
}) {
  return (
    <li className={lead ? "card lead" : "card"} data-id={pick.id}>
      <div className="card-top">
        <Thumb listing={pick} lit={shared(answer.explanation?.taste, pick.pattern)} />
        {!lead && <span className="price">{price(pick.price)}</span>}
      </div>
      <div className="card-text">
        {lead && (
          <span className="tag">{answer.level === "popular" ? "Most popular" : "Best find"}</span>
        )}
        <h3 className="card-name">
          <button type="button" className="cover" onClick={() => onOpen(pick)}>
            {pick.name}
          </button>
        </h3>
        <p className="card-facts">{facts(pick)}</p>
        {lead && <span className="price">{price(pick.price)}</span>}
      </div>
      <p className="card-why">{because(pick.reason)}</p>
      {lead && <Bars alike={pick.alike} trail={answer.trail} />}
      <div className="card-actions">
        <button type="button" aria-label={`Like ${pick.name}`} onClick={() => onLike(pick)}>
          Like
        </button>
        <button
          type="button"
          aria-label={`Not for me: ${pick.name}`}
          onClick={() => onDismiss(pick)}
        >
          Not for me
        </button>
      </div>
    </li>
  );
}
