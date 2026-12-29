import { vi } from "vitest";
import type { Listing, Pick, Picks, Reason } from "../src/lib/api";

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
    ...extra,
  };
}

export function pick(id: number, reason: Reason = { type: "taste" }): Pick {
  return { ...listing(id), reason };
}

export function picks(ids: number[], extra: Partial<Picks> = {}): Picks {
  return {
    modelVersion: "4-ranker",
    level: "ranked",
    fallback: "none",
    historyComplete: true,
    trail: [],
    items: ids.map((id) => pick(id)),
    ...extra,
  };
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

/** Stands in for the engine. Keys look like "GET /v1/items"; a handler returns the reply body. */
export function fakeEngine(handlers: Record<string, Handler>) {
  const calls: Call[] = [];
  const all: Record<string, Handler> = {
    "GET /v1/visitor": () => ({ complete: true, liked: [], inCart: [] }),
    "GET /v1/categories": () => [],
    "GET /v1/items": () => ({ items: [] }),
    "GET /v1/recommendations": () => picks([1, 2]),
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
