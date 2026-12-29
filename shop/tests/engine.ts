import { vi } from "vitest";
import type { Answer, Explanation, Interest, Listing, Pick, TrailItem } from "../src/lib/api";

export function listing(id: number, extra: Partial<Listing> = {}): Listing {
  return {
    id,
    name: `Item ${id}`,
    price: id,
    department: "Toys & Collectibles",
    category: "Trading Cards",
    categorySlug: "toys-trading-cards",
    brand: "Acme",
    condition: "Good",
    pattern: [90, 10, 0, 40],
    ...extra,
  };
}

export function pick(id: number, extra: Partial<Pick> = {}): Pick {
  return { ...listing(id), reason: { type: "taste" }, ...extra };
}

export function chosen(id: number, interest: Interest = "liked"): TrailItem {
  return { ...listing(id), interest };
}

export function explanation(extra: Partial<Explanation> = {}): Explanation {
  return {
    taste: [80, 0, 50, 60],
    listings: 5000,
    sources: { match: 200, group: 100, popular: 50, together: 240 },
    millis: { taste: 2.4, compare: 12.2, rank: 0.4 },
    interests: [
      { itemId: 103, chosen: 1, shown: 2 },
      { itemId: 102, chosen: 1, shown: 4 },
      { itemId: 101, chosen: 1, shown: 3 },
    ],
    signals: ["visitor_match", "same_brand"],
    testScores: { ranked: 0.24, matched: 0.21, related: 0.068, popular: 0.0007 },
    ...extra,
  };
}

/** An answer for somebody who has chosen three things already. */
export function answer(ids: number[], extra: Partial<Answer> = {}): Answer {
  return {
    modelVersion: "4-ranker",
    level: "ranked",
    fallback: "none",
    historyComplete: true,
    trail: [chosen(103), chosen(102), chosen(101)],
    items: ids.map((id) => pick(id)),
    explanation: explanation(),
    ...extra,
  };
}

/** An answer for somebody who has just arrived. */
export function newcomer(trail: TrailItem[] = []): Answer {
  return answer([901], { level: "popular", trail });
}

export interface Call {
  method: string;
  path: string;
  query: URLSearchParams;
  body: { eventId: string; itemId: number; action: string } | null;
  signal: AbortSignal | null;
}

export type Handler = (call: Call) => unknown;

export class Refusal {
  readonly status: number;
  constructor(status: number) {
    this.status = status;
  }
}

/** Stands in for the engine. Keys look like "GET /v1/search"; a handler returns the reply body. */
export function fakeEngine(handlers: Record<string, Handler>) {
  const calls: Call[] = [];
  const all: Record<string, Handler> = {
    "GET /v1/starters": () => ({ items: [1, 2, 3, 4].map((id) => listing(id)), listings: 5000 }),
    "GET /v1/search": () => ({ items: [], total: 0 }),
    "GET /v1/recommendations": () => newcomer(),
    "POST /v1/events": () => ({ duplicate: false }),
    ...handlers,
  };
  vi.stubGlobal(
    "fetch",
    vi.fn(async (input: string, init: RequestInit = {}) => {
      const url = new URL(input, "http://shop.test");
      const call: Call = {
        method: init.method ?? "GET",
        path: url.pathname,
        query: url.searchParams,
        body: init.body ? JSON.parse(String(init.body)) : null,
        signal: init.signal ?? null,
      };
      calls.push(call);
      const handler = all[`${call.method} ${call.path}`];
      const reply = handler ? await handler(call) : new Refusal(404);
      if (call.signal?.aborted) throw new DOMException("stopped", "AbortError");
      if (reply instanceof Refusal) {
        return Response.json({ detail: "Refused." }, { status: reply.status });
      }
      return reply === undefined ? new Response(null, { status: 204 }) : Response.json(reply);
    }),
  );
  const to = (method: string, path: string) =>
    calls.filter((call) => call.method === method && call.path === path);
  return { calls, to };
}

/** A promise that is settled from outside. */
export function later<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((done) => (resolve = done));
  return { promise, resolve };
}
