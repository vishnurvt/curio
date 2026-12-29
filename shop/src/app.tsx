import { X } from "lucide-react";
import { useCallback, useRef, useState } from "react";
import { Broken } from "./components/Broken";
import { Details } from "./components/Details";
import { Dots } from "./components/Dots";
import { Finds } from "./components/Finds";
import { Hood } from "./components/Hood";
import { Pool } from "./components/Pool";
import { EmptyRing, Ring } from "./components/Rings";
import { Search } from "./components/Search";
import type { Answer, Api, Listing, Pick } from "./lib/api";
import { number } from "./lib/format";
import { useKeepFocus } from "./lib/motion";
import { usePool } from "./lib/search";
import { ENOUGH, ShopperProvider, useShopper } from "./lib/shopper";

export function App({ api }: { api: Api }) {
  return (
    <Broken>
      <ShopperProvider api={api}>
        <Shop />
      </ShopperProvider>
    </Broken>
  );
}

const HINTS = ["Find three things you like. Curio takes it from there.", "Two more.", "One more."];
/** How many picks fit on one or two lines. The others still count. */
const RINGS = 10;

function Shop() {
  const { api, answer, trail, live, like, look, doneLooking, notice, closeNotice } = useShopper();
  const [typed, setTyped] = useState("");
  const [hood, setHood] = useState(false);
  const [opened, setOpened] = useState<{ pick: Pick; answer: Answer } | null>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const finds = useRef<HTMLHeadingElement>(null);
  const pool = usePool(api, typed);
  useKeepFocus(live ? finds : heading, answer);

  const pick = (listing: Listing) => {
    like(listing);
    // Enough to go on, so back to the finds.
    if (live || trail.length + 1 >= ENOUGH) {
      setTyped("");
      window.scrollTo({ top: 0 });
    }
  };
  const closeHood = useCallback(() => setHood(false), []);
  const searching = pool.text !== "" && typed.trim() !== "";
  // Only where there is room for a keyboard and the page.
  const [wide] = useState(() => window.matchMedia("(min-width: 1000px)").matches);

  return (
    <div className="shop" data-hood={hood || undefined}>
      <a className="skip" href="#main">
        Skip to content
      </a>
      <header className="page top">
        <a href="/" className="wordmark">
          curio
        </a>
        {live && (
          <Search text={typed} placeholder="Search for something else" onChange={setTyped} />
        )}
      </header>
      <main id="main" className="page" tabIndex={-1}>
        {live && answer ? (
          <>
            <section className="mine" aria-labelledby="mine">
              {answer.explanation?.taste && (
                <div className="taste">
                  <Dots pattern={answer.explanation.taste} />
                </div>
              )}
              <div>
                <h1 id="mine" ref={heading} tabIndex={-1}>
                  {answer.explanation?.taste ? "Your taste" : "Your picks"}
                </h1>
                <Trail />
              </div>
            </section>
            {!searching && (
              <Finds
                answer={answer}
                heading={finds}
                onOpen={(found) => {
                  setOpened({ pick: found, answer });
                  look(found);
                }}
              />
            )}
          </>
        ) : (
          <section className="hero" aria-labelledby="start">
            <h1 id="start" ref={heading} tabIndex={-1}>
              What are you into?
            </h1>
            <Search
              text={typed}
              placeholder={
                wide && pool.listings
                  ? `Search ${number(pool.listings)} secondhand listings`
                  : "Search secondhand listings"
              }
              eager={wide}
              onChange={setTyped}
            />
            <Slots />
          </section>
        )}
        {(!live || searching) && <Pool pool={pool} onPick={pick} />}
      </main>
      <footer className="page bottom">
        <p>
          A demo of a recommendation engine. Nothing here is really for sale, and the only thing
          kept about you is a random id.
        </p>
      </footer>
      <Hood open={hood} listings={pool.listings} onOpen={() => setHood(true)} onClose={closeHood} />
      {opened && (
        <Details
          pick={opened.pick}
          answer={opened.answer}
          onClose={() => {
            setOpened(null);
            doneLooking();
          }}
        />
      )}
      <div className="notice" role="status">
        {notice && (
          <p>
            {notice}
            <button
              type="button"
              className="icon-button"
              aria-label="Dismiss"
              onClick={closeNotice}
            >
              <X size={16} strokeWidth={1.5} aria-hidden="true" />
            </button>
          </p>
        )}
      </div>
    </div>
  );
}

/** Three circles that fill up as things are picked. */
function Slots() {
  const { trail, remove, failed, refresh } = useShopper();
  const chosen = [...trail].reverse().slice(0, ENOUGH);
  return (
    <>
      <div className="rings">
        {Array.from({ length: ENOUGH }, (_, i) => {
          const item = chosen[i];
          return item ? (
            <Ring key={item.id} item={item} onRemove={remove} />
          ) : (
            <EmptyRing key={`empty-${i}`} next={i === chosen.length} />
          );
        })}
      </div>
      {failed ? (
        <p className="hint" role="status">
          Couldn&apos;t load your finds.{" "}
          <button type="button" className="link" onClick={refresh}>
            Try again
          </button>
        </p>
      ) : (
        <p className="hint" role="status">
          {HINTS[trail.length] ?? "Looking."}
        </p>
      )}
    </>
  );
}

function Trail() {
  const { trail, remove } = useShopper();
  return (
    <ul className="rings" aria-label="What you chose, newest first">
      {trail.slice(0, RINGS).map((item) => (
        <li key={item.id}>
          <Ring item={item} onRemove={remove} />
        </li>
      ))}
      {trail.length > RINGS && <li className="rings-more">+{trail.length - RINGS}</li>}
    </ul>
  );
}
