import type { Listing } from "../lib/api";
import { CategoryIcon } from "./CategoryIcon";

const CELL = 10;
const NONE: ReadonlySet<number> = new Set();

/** Numbers drawn as dots: the bigger the number, the bigger its dot. */
export function Dots({
  pattern,
  lit = NONE,
}: {
  pattern: number[];
  /** Dots to pick out in the accent colour. */
  lit?: ReadonlySet<number> | undefined;
}) {
  const side = Math.ceil(Math.sqrt(pattern.length));
  return (
    <svg className="dots" viewBox={`0 0 ${side * CELL} ${side * CELL}`} aria-hidden="true">
      {pattern.map((size, dot) => (
        <circle
          key={dot}
          cx={(dot % side) * CELL + CELL / 2}
          cy={Math.floor(dot / side) * CELL + CELL / 2}
          r={0.7 + size * 0.04}
          className={lit.has(dot) ? "lit" : undefined}
        />
      ))}
    </svg>
  );
}

/** A listing's pattern, or its category's symbol when the live release has no patterns. */
export function Thumb({ listing, lit }: { listing: Listing; lit?: ReadonlySet<number> }) {
  return (
    <span className="thumb">
      {listing.pattern ? (
        <Dots pattern={listing.pattern} lit={lit} />
      ) : (
        <CategoryIcon listing={listing} size={24} />
      )}
    </span>
  );
}
