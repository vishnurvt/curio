import { useEffect, useRef } from "react";
import type { Answer, Pick } from "../lib/api";
import { because, facts, price, shared } from "../lib/format";
import { useShopper } from "../lib/shopper";
import { Bars } from "./Bars";
import { Thumb } from "./Dots";

interface Props {
  pick: Pick;
  /** The answer this pick came from. */
  answer: Answer;
  onClose: () => void;
}

/** A closer look at one find. */
export function Details({ pick, answer, onClose }: Props) {
  const { like, dismiss } = useShopper();
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    dialog.current?.showModal();
  }, []);
  const lit = shared(answer.explanation?.taste, pick.pattern);
  const close = () => dialog.current?.close();
  const kind = [...new Set([pick.category, pick.subcategory])].filter(Boolean).join(" · ");
  return (
    <dialog
      ref={dialog}
      className="details"
      aria-labelledby="details"
      onClose={onClose}
      onClick={(event) => {
        // The dialog itself is only hit outside its contents, on the backdrop.
        if (event.target === event.currentTarget) close();
      }}
    >
      <div className="details-body">
        <div className="details-side">
          <Thumb listing={pick} lit={lit} />
          {lit.size > 0 && <p>Lit dots are big in your taste too.</p>}
        </div>
        <div className="details-main">
          <p>{kind}</p>
          <h2 id="details">{pick.name}</h2>
          <span className="price">{price(pick.price)}</span>
          <p>{facts(pick)}</p>
          <p className="details-why">{because(pick.reason)}</p>
          <Bars alike={pick.alike} trail={answer.trail} />
          <div className="details-actions">
            <button
              type="button"
              className="button"
              onClick={() => {
                like(pick);
                close();
              }}
            >
              Like
            </button>
            <button
              type="button"
              className="button"
              onClick={() => {
                dismiss(pick);
                close();
              }}
            >
              Not for me
            </button>
            <button type="button" className="button" onClick={close}>
              Close
            </button>
          </div>
        </div>
      </div>
    </dialog>
  );
}
