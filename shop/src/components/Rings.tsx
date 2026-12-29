import { X } from "lucide-react";
import type { TrailItem } from "../lib/api";
import { Thumb } from "./Dots";

/** Something the visitor chose. Clicking it takes it back. */
export function Ring({ item, onRemove }: { item: TrailItem; onRemove: (id: number) => void }) {
  return (
    <button
      type="button"
      className="ring"
      data-interest={item.interest}
      aria-label={`Remove ${item.name}`}
      title={item.name}
      onClick={() => onRemove(item.id)}
    >
      <Thumb listing={item} />
      <X className="ring-x" size={18} strokeWidth={1.75} aria-hidden="true" />
    </button>
  );
}

export function EmptyRing({ next }: { next: boolean }) {
  return <span className="ring ring-empty" data-next={next || undefined} />;
}
