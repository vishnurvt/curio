import type { Listing, Reason } from "./api";

const whole = new Intl.NumberFormat("en-US", {
  style: "currency",
  currency: "USD",
  maximumFractionDigits: 0,
});
const cents = new Intl.NumberFormat("en-US", { style: "currency", currency: "USD" });
const count = new Intl.NumberFormat("en-US");

export function price(value: number): string {
  return Number.isInteger(value) ? whole.format(value) : cents.format(value);
}

export function number(value: number): string {
  return count.format(value);
}

/** Brand and condition, leaving out whatever is missing. */
export function facts(listing: Listing): string {
  return [listing.brand, listing.condition].filter(Boolean).join(" · ");
}

/** Says only what the engine reported. */
export function because(reason: Reason): string | null {
  switch (reason.type) {
    case "similar":
      return reason.itemName ? `Similar to ${reason.itemName}` : null;
    case "related":
      return reason.itemName ? `Often seen with ${reason.itemName}` : null;
    case "taste":
      return "Fits your trail";
    case "popular_in_category":
      return "Popular in a category you viewed";
    case "popular":
      return null;
  }
}
