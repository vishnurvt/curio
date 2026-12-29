/** Everything the shop asks the engine. Shapes match the engine's /v1 API. */

export interface Listing {
  id: number;
  name: string;
  price: number;
  department: string;
  category: string;
  categorySlug: string;
  subcategory?: string;
  brand?: string;
  condition?: string;
}

export type Level = "ranked" | "matched" | "related" | "popular";
export type Fallback =
  "none" | "ranker_unavailable" | "models_unavailable" | "overloaded" | "no_release";

export interface Reason {
  type: "similar" | "related" | "taste" | "popular_in_category" | "popular";
  itemId?: number;
  itemName?: string;
}

export interface Pick extends Listing {
  reason: Reason;
}

export interface TrailItem extends Listing {
  interest: "viewed" | "liked" | "in_cart";
}

export interface Picks {
  modelVersion: string | null;
  level: Level;
  fallback: Fallback;
  historyComplete: boolean;
  trail: TrailItem[];
  items: Pick[];
}

export type Sort = "popular" | "price_low" | "price_high";
export type Action = "view" | "like" | "unlike";

export interface Page {
  items: Listing[];
  nextCursor?: string;
}

export interface Category {
  slug: string;
  department: string;
  name: string;
  listings: number;
}

export class ApiError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = "ApiError";
    this.status = status;
  }

  /** Worth another try: the connection failed or the engine said "not right now". */
  get temporary(): boolean {
    return this.status === 0 || this.status >= 500;
  }
}

const TIMEOUT_MS = 8000;

export class Api {
  readonly #visitorId: string;

  constructor(visitorId: string) {
    this.#visitorId = visitorId;
  }

  picks(options: { limit: number; similarTo?: number; signal?: AbortSignal }): Promise<Picks> {
    const query = new URLSearchParams({ limit: String(options.limit) });
    if (options.similarTo !== undefined) query.set("similarTo", String(options.similarTo));
    return this.#send(`/v1/recommendations?${query}`, { signal: options.signal });
  }

  items(options: {
    category?: string;
    sort: Sort;
    cursor?: string;
    signal?: AbortSignal;
  }): Promise<Page> {
    const query = new URLSearchParams({ sort: options.sort, limit: "24" });
    if (options.category) query.set("category", options.category);
    if (options.cursor) query.set("cursor", options.cursor);
    return this.#send(`/v1/items?${query}`, { signal: options.signal });
  }

  item(id: number, signal?: AbortSignal): Promise<Listing & { sold: boolean }> {
    return this.#send(`/v1/items/${id}`, { signal });
  }

  categories(signal?: AbortSignal): Promise<Category[]> {
    return this.#send("/v1/categories", { signal });
  }

  visitor(signal?: AbortSignal): Promise<{ complete: boolean; liked: number[] }> {
    return this.#send("/v1/visitor", { signal });
  }

  /** Tries again after a hiccup. The event id stays the same, so it can never count twice. */
  async record(itemId: number, action: Action, wait = 400): Promise<void> {
    const body = JSON.stringify({ eventId: crypto.randomUUID(), itemId, action });
    const send = () => this.#send("/v1/events", { method: "POST", body });
    try {
      await send();
    } catch (problem) {
      if (!(problem instanceof ApiError && problem.temporary)) throw problem;
      await new Promise((resolve) => setTimeout(resolve, wait));
      await send();
    }
  }

  forget(): Promise<void> {
    return this.#send("/v1/visitor", { method: "DELETE" });
  }

  async #send<T>(
    path: string,
    init: { method?: string; body?: string; signal?: AbortSignal | undefined } = {},
  ): Promise<T> {
    const timeout = AbortSignal.timeout(TIMEOUT_MS);
    const { signal, ...rest } = init;
    const headers: Record<string, string> = { "X-Visitor-Id": this.#visitorId };
    if (init.body) headers["Content-Type"] = "application/json";
    let response: Response;
    try {
      response = await fetch(path, {
        ...rest,
        headers,
        signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
      });
    } catch (problem) {
      if (signal?.aborted) throw problem;
      throw new ApiError(0, "The shop can't reach the engine.");
    }
    if (!response.ok) {
      const detail = await response.json().then(
        (body: { detail?: string }) => body.detail,
        () => undefined,
      );
      throw new ApiError(response.status, detail ?? "Something went wrong.");
    }
    return (response.status === 204 ? undefined : await response.json()) as T;
  }
}

export function isAbort(problem: unknown): boolean {
  return problem instanceof DOMException && problem.name === "AbortError";
}
