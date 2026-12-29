import type { Listing, Pick, Reason } from "./api";

const whole = new Intl.NumberFormat("en-US", {
  style: "currency",
  currency: "USD",
  maximumFractionDigits: 0,
});
const cents = new Intl.NumberFormat("en-US", { style: "currency", currency: "USD" });
const count = new Intl.NumberFormat("en-US");
const share = new Intl.NumberFormat("en-US", { style: "percent", minimumFractionDigits: 1 });
const order = new Intl.PluralRules("en-US", { type: "ordinal" });
const ENDINGS: Record<string, string> = { one: "st", two: "nd", few: "rd", other: "th" };

export function price(value: number): string {
  return Number.isInteger(value) ? whole.format(value) : cents.format(value);
}

export function number(value: number): string {
  return count.format(value);
}

export function percent(value: number): string {
  return share.format(value);
}

/** 1st, 22nd, 1,113th. */
export function nth(value: number): string {
  return count.format(value) + (ENDINGS[order.select(value)] ?? "th");
}

export function millis(value: number): string {
  return value < 1 ? "under 1 ms" : `${Math.round(value)} ms`;
}

/** Brand and condition, leaving out whatever is missing. */
export function facts(listing: Listing): string {
  return [listing.brand, listing.condition].filter(Boolean).join(" · ") || listing.category;
}

/** Says only what the engine reported. */
export function because({ type, itemName }: Reason): string {
  switch (type) {
    case "similar":
      return itemName ? `Because of ${itemName}` : "Fits your taste overall";
    case "related":
      return itemName ? `Often seen with ${itemName}` : "Fits your taste overall";
    case "taste":
      return "Fits your taste overall";
    case "popular_in_category":
      return "Popular in a category you chose";
    case "popular":
      return "Popular with everybody";
  }
}

/**
 * The dots that are big in both patterns, strongest agreement first. Worked out from the two
 * pictures on screen, so anybody can check them.
 */
export function shared(taste: number[] | undefined, pattern: Pick["pattern"]): ReadonlySet<number> {
  if (!taste || !pattern) return new Set();
  const both = pattern
    .map((size, dot) => ({ dot, size, own: taste[dot] ?? 0 }))
    .filter(({ size, own }) => size >= 30 && own >= 30)
    .sort((a, b) => b.size * b.own - a.size * a.own);
  return new Set(both.slice(0, 10).map(({ dot }) => dot));
}
