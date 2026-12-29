import { Heart } from "lucide-react";
import type { Listing } from "../lib/api";
import { useShopper } from "../lib/shopper";

export function LikeButton({ listing, wide = false }: { listing: Listing; wide?: boolean }) {
  const { liked, toggleLike } = useShopper();
  const on = liked.has(listing.id);
  return (
    <button
      type="button"
      className={wide ? "like like-wide" : "like"}
      aria-pressed={on}
      aria-label={wide ? undefined : `Like ${listing.name}`}
      onClick={() => void toggleLike(listing.id)}
    >
      <Heart size={18} strokeWidth={1.5} aria-hidden="true" fill={on ? "currentColor" : "none"} />
      {wide && (on ? "Liked" : "Like")}
    </button>
  );
}
