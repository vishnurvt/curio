import type { Pool as Choices } from "../lib/search";
import type { Listing } from "../lib/api";
import { facts, number, price } from "../lib/format";
import { useShopper } from "../lib/shopper";
import { Thumb } from "./Dots";
import { Skeletons } from "./Skeletons";

/** Things to choose from: starters, or what a search found. */
export function Pool({ pool, onPick }: { pool: Choices; onPick: (listing: Listing) => void }) {
  const { trail, remove } = useShopper();
  const chosen = new Set(trail.map((item) => item.id));
  return (
    <section aria-labelledby="pool" aria-busy={!pool.items && !pool.failed}>
      <header className="section-head">
        <h2 id="pool" className="quiet-title">
          <span role="status">{title(pool)}</span>
        </h2>
        {pool.failed && (
          <button type="button" className="link" onClick={pool.retry}>
            Try again
          </button>
        )}
      </header>
      {!(pool.failed && !pool.items) && (
        <ul className="grid">
          {pool.items ? (
            pool.items.map((listing) => (
              <li
                key={listing.id}
                className="card option"
                data-on={chosen.has(listing.id) || undefined}
              >
                <div className="card-top">
                  <Thumb listing={listing} />
                  <span className="price">{price(listing.price)}</span>
                </div>
                <h3 className="card-name">
                  <button
                    type="button"
                    className="cover"
                    aria-pressed={chosen.has(listing.id)}
                    onClick={() => (chosen.has(listing.id) ? remove(listing.id) : onPick(listing))}
                  >
                    {listing.name}
                  </button>
                </h3>
                <p className="card-facts">{facts(listing)}</p>
              </li>
            ))
          ) : (
            <Skeletons count={12} />
          )}
        </ul>
      )}
    </section>
  );
}

function title({ text, items, total, failed }: Choices): string {
  if (failed) return text ? "Couldn't search right now." : "Couldn't load the listings.";
  if (!text) return "Or start with one of these";
  if (!items) return "Searching";
  if (total === 0) return `Nothing matches “${text}”. Try fewer words.`;
  return `${number(total)} ${total === 1 ? "match" : "matches"} for “${text}”`;
}
