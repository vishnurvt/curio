import { Heart } from "lucide-react";
import { Link } from "react-router";
import type { TrailItem } from "../lib/api";
import { CategoryIcon } from "./CategoryIcon";

/** The last few listings the engine used, newest first. */
export function Trail({
  items,
  traced,
  onClear,
}: {
  items: TrailItem[];
  traced: number | null;
  onClear: () => void;
}) {
  if (items.length === 0) return null;
  return (
    <div className="trail">
      <ol className="trail-items" aria-label="Your trail, newest first">
        {items.map((item) => (
          <li key={item.id} data-traced={item.id === traced || undefined}>
            <Link to={`/item/${item.id}`} title={item.name}>
              <CategoryIcon listing={item} size={16} />
              <span className="trail-name">{item.name}</span>
              {item.interest === "liked" && (
                <Heart
                  size={12}
                  fill="currentColor"
                  strokeWidth={0}
                  role="img"
                  aria-label="Liked"
                />
              )}
            </Link>
          </li>
        ))}
      </ol>
      <button type="button" className="quiet" onClick={onClear}>
        Clear trail
      </button>
    </div>
  );
}
