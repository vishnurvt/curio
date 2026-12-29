import { Link } from "react-router";
import type { Listing, Reason } from "../lib/api";
import { because, facts, price } from "../lib/format";
import { CategoryIcon } from "./CategoryIcon";
import { LikeButton } from "./LikeButton";

interface Props {
  listing: Listing;
  reason?: Reason;
  fresh?: boolean;
  /** Called with the trail listing behind this pick while the pick is hovered or focused. */
  onTrace?: (itemId: number | null) => void;
}

export function Card({ listing, reason, fresh = false, onTrace }: Props) {
  const trace = () => onTrace?.(reason?.itemId ?? null);
  const stop = () => onTrace?.(null);
  return (
    <li
      className="card"
      data-fresh={fresh || undefined}
      onPointerEnter={trace}
      onPointerLeave={stop}
      onFocus={trace}
      onBlur={stop}
    >
      <div className="card-top">
        <CategoryIcon listing={listing} />
        <span className="price">{price(listing.price)}</span>
      </div>
      <h3 className="card-name">
        <Link to={`/item/${listing.id}`}>{listing.name}</Link>
      </h3>
      <div className="card-foot">
        <p className="card-facts">{facts(listing) || listing.category}</p>
        <LikeButton listing={listing} />
      </div>
      {reason && <p className="card-why">{because(reason) ?? listing.category}</p>}
    </li>
  );
}

export function CardSkeletons({
  count,
  withReason = false,
}: {
  count: number;
  withReason?: boolean;
}) {
  return Array.from({ length: count }, (_, i) => (
    <li key={i} className="card card-skeleton" aria-hidden="true">
      <div className="card-top" />
      <div className="card-name" />
      <div className="card-foot" />
      {withReason && <div className="card-why" />}
    </li>
  ));
}
