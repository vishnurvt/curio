import { useEffect, useState } from "react";
import { useSearchParams } from "react-router";
import type { Category, Listing, Sort } from "../lib/api";
import { number } from "../lib/format";
import { useShopper } from "../lib/shopper";
import { useListings } from "../lib/useListings";
import { Card, CardSkeletons } from "./Card";

const SORTS: Record<Sort, string> = {
  popular: "Popular first",
  price_low: "Lowest price",
  price_high: "Highest price",
};

interface Props {
  /** Listings to leave out of the unfiltered list, or null while that isn't known yet. */
  shownAbove: readonly Listing[] | null;
}

export function Browse({ shownAbove }: Props) {
  const { api } = useShopper();
  const [search, setSearch] = useSearchParams();
  const category = search.get("category") ?? undefined;
  const wanted = search.get("sort") ?? "popular";
  const sort: Sort = wanted in SORTS ? (wanted as Sort) : "popular";
  const [categories, setCategories] = useState<Category[]>([]);
  const loaded = useListings(api, category, sort);
  const overlaps = !category && sort === "popular";
  const list =
    overlaps && !shownAbove ? { ...loaded, status: "loading" as const, items: undefined } : loaded;
  const above = new Set(overlaps ? shownAbove?.map((item) => item.id) : []);

  useEffect(() => {
    const mine = new AbortController();
    api.categories(mine.signal).then(setCategories, () => {
      // The list below still works without the filter, and shows its own message if it fails too.
    });
    return () => mine.abort();
  }, [api]);

  const choose = (name: "category" | "sort", value: string) => {
    const next = new URLSearchParams(search);
    if (value && value !== "popular") next.set(name, value);
    else next.delete(name);
    setSearch(next, { replace: true, preventScrollReset: true });
  };

  const departments = Map.groupBy(categories, (entry) => entry.department);
  const total = category
    ? categories.find((entry) => entry.slug === category)?.listings
    : categories.reduce((sum, entry) => sum + entry.listings, 0);

  return (
    <section className="section" aria-labelledby="browse">
      <header className="section-head">
        <h2 id="browse">Browse</h2>
        {total ? <p className="source number">{number(total)} listings</p> : null}
        <div className="filters">
          <label>
            <span className="visually-hidden">Category</span>
            <select
              value={category ?? ""}
              onChange={(event) => choose("category", event.target.value)}
            >
              <option value="">All categories</option>
              {[...departments].map(([department, entries]) => (
                <optgroup key={department} label={department}>
                  {entries.map((entry) => (
                    <option key={entry.slug} value={entry.slug}>
                      {entry.name}
                    </option>
                  ))}
                </optgroup>
              ))}
            </select>
          </label>
          <label>
            <span className="visually-hidden">Sort by</span>
            <select value={sort} onChange={(event) => choose("sort", event.target.value)}>
              {Object.entries(SORTS).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </label>
        </div>
      </header>

      <ul className="grid" aria-busy={list.status === "loading"}>
        {list.items
          ?.filter((item) => !above.has(item.id))
          .map((item) => (
            <Card key={item.id} listing={item} />
          ))}
        {list.status === "loading" && <CardSkeletons count={12} />}
      </ul>

      {list.status === "ready" && list.items?.length === 0 && (
        <p className="message">
          Nothing is for sale here right now.{" "}
          <button type="button" className="quiet" onClick={() => choose("category", "")}>
            Show everything
          </button>
        </p>
      )}
      {list.status === "failed" && (
        <p className="message" role="status">
          Couldn't load {list.items ? "more listings" : "the listings"}.{" "}
          <button type="button" className="quiet" onClick={list.retry}>
            Try again
          </button>
        </p>
      )}
      {(list.status === "more" || (list.status === "ready" && list.next)) && (
        <button
          type="button"
          className="more"
          aria-disabled={list.status === "more"}
          onClick={() => {
            if (list.status === "ready") void list.loadMore();
          }}
        >
          {list.status === "more" ? "Loading" : "Show more"}
        </button>
      )}
    </section>
  );
}
