import type { Likeness, TrailItem } from "../lib/api";

/** How alike a pick is to the things that were chosen, out of 100. */
export function Bars({ alike, trail }: { alike: Likeness[] | undefined; trail: TrailItem[] }) {
  const names = new Map(trail.map((item) => [item.id, item.name]));
  const known = (alike ?? []).filter(({ itemId }) => names.has(itemId));
  if (known.length === 0) return null;
  return (
    <ul className="bars" aria-label="How alike it is to what you chose, out of 100">
      {known.map(({ itemId, score }) => {
        const value = Math.max(0, Math.round(score * 100));
        return (
          <li key={itemId}>
            <span className="bars-name">{names.get(itemId)}</span>
            <svg viewBox="0 0 100 3" preserveAspectRatio="none" aria-hidden="true">
              <rect width="100" height="3" />
              <rect className="bars-value" width={Math.max(1, value)} height="3" />
            </svg>
            <span className="number">{value}</span>
          </li>
        );
      })}
    </ul>
  );
}
