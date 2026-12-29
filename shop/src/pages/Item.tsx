import { useEffect, useRef, useState } from "react";
import { Link, useLocation, useParams } from "react-router";
import { Card, CardSkeletons } from "../components/Card";
import { CategoryIcon } from "../components/CategoryIcon";
import { LikeButton } from "../components/LikeButton";
import { PickedForYou } from "../components/PickedForYou";
import { ApiError, isAbort, type Listing, type Pick } from "../lib/api";
import { price } from "../lib/format";
import { PICKS, useShopper } from "../lib/shopper";
import { Missing } from "./Missing";

/** A fresh page for each listing, so nothing from the previous one can linger. */
export function Item() {
  const { id } = useParams();
  const number = Number(id);
  if (!Number.isSafeInteger(number) || number <= 0) return <Missing />;
  return <ItemPage key={number} id={number} />;
}

type State =
  | { status: "loading" | "missing" | "failed" }
  | { status: "ready"; item: Listing & { sold: boolean } };

function ItemPage({ id }: { id: number }) {
  const { api, view } = useShopper();
  const { key } = useLocation();
  const [state, setState] = useState<State>({ status: "loading" });
  const [attempt, setAttempt] = useState(0);
  const counted = useRef<string | null>(null);

  useEffect(() => {
    const mine = new AbortController();
    api.item(id, mine.signal).then(
      (item) => {
        setState({ status: "ready", item });
        // One visit counts once, however often this effect runs.
        if (counted.current !== key) {
          counted.current = key;
          void view(id);
        }
      },
      (problem: unknown) => {
        if (mine.signal.aborted || isAbort(problem)) return;
        const gone = problem instanceof ApiError && problem.status === 404;
        setState({ status: gone ? "missing" : "failed" });
      },
    );
    return () => mine.abort();
  }, [api, id, key, view, attempt]);

  if (state.status === "missing") return <Missing />;
  return (
    <>
      <title>{state.status === "ready" ? `${state.item.name} · Curio` : "Curio"}</title>
      {state.status === "ready" ? (
        <Details item={state.item} />
      ) : state.status === "failed" ? (
        <p className="message" role="status">
          Couldn't load this listing.{" "}
          <button type="button" className="quiet" onClick={() => setAttempt((n) => n + 1)}>
            Try again
          </button>
        </p>
      ) : (
        <div className="item item-skeleton" aria-busy="true" />
      )}
      <PickedForYou />
      <Similar id={id} />
    </>
  );
}

function Details({ item }: { item: Listing & { sold: boolean } }) {
  const rows = [
    ["Brand", item.brand],
    ["Condition", item.condition],
    ["Type", item.subcategory],
  ].filter((row): row is [string, string] => Boolean(row[1]));
  return (
    <article className="item">
      <div className="item-icon">
        <CategoryIcon listing={item} size={40} />
      </div>
      <div>
        <p className="item-category">
          <Link to={`/?category=${item.categorySlug}`}>{item.category}</Link>
        </p>
        <h1>{item.name}</h1>
        <dl>
          {rows.map(([label, value]) => (
            <div key={label}>
              <dt>{label}</dt>
              <dd>{value}</dd>
            </div>
          ))}
        </dl>
      </div>
      <div className="item-side">
        <p className="price">{price(item.price)}</p>
        {item.sold ? <p className="sold">Sold</p> : <LikeButton listing={item} wide />}
      </div>
    </article>
  );
}

const SIMILAR = 4;

/** Like this one listing, whatever else is on the trail. Leaves out what the picks already show. */
function Similar({ id }: { id: number }) {
  const { api, picks } = useShopper();
  const [items, setItems] = useState<Pick[] | null>(null);
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    const mine = new AbortController();
    api.picks({ limit: SIMILAR + PICKS, similarTo: id, signal: mine.signal }).then(
      // Popular listings aren't similar to anything, so they don't belong under this heading.
      (found) => setItems(found.level === "popular" ? [] : found.items),
      (problem: unknown) => {
        if (!mine.signal.aborted && !isAbort(problem)) setFailed(true);
      },
    );
    return () => mine.abort();
  }, [api, id]);

  const picked = new Set(picks?.items.map((item) => item.id));
  const others = items?.filter((item) => !picked.has(item.id)).slice(0, SIMILAR);
  if (failed || others?.length === 0) return null;
  return (
    <section className="section" aria-labelledby="similar" aria-busy={!others}>
      <header className="section-head">
        <h2 id="similar">More like this</h2>
      </header>
      <ul className="grid grid-similar">
        {others?.map((item) => <Card key={item.id} listing={item} />) ?? (
          <CardSkeletons count={SIMILAR} />
        )}
      </ul>
    </section>
  );
}
