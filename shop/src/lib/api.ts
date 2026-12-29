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
  /** Its numbers as dot sizes from 0 to 100. Missing when the live release has none. */
  pattern?: number[];
}

/** How a list was made, from best to simplest. */
export type Level = "ranked" | "matched" | "related" | "popular";
export type Fallback =
  "none" | "ranker_unavailable" | "models_unavailable" | "overloaded" | "no_release";

export interface Reason {
  type: "similar" | "related" | "taste" | "popular_in_category" | "popular";
  itemId?: number;
  itemName?: string;
}

/** How alike a pick is to something on the trail. 1 is identical, around 0 is unrelated. */
export interface Likeness {
  itemId: number;
  score: number;
}

export interface Pick extends Listing {
  reason: Reason;
  alike?: Likeness[];
  /** Its place going by taste alone. Missing when it isn't among the nearest. */
  tastePlace?: number;
  /** Its place among the candidates after ranking. */
  rankedPlace?: number;
}

export type Interest = "viewed" | "liked" | "in_cart";

export interface TrailItem extends Listing {
  interest: Interest;
}

/** What the engine did to make a list. Steps that didn't run are missing or null. */
export interface Explanation {
  taste?: number[];
  listings: number;
  sources?: {
    match: number | null;
    group: number | null;
    popular: number | null;
    together: number;
  };
  millis: { taste: number | null; compare: number | null; rank: number | null };
  /** Newest first. */
  interests: { itemId: number; chosen: number; shown: number }[];
  signals: string[];
  testScores: Partial<Record<Level, number>>;
}

export interface Answer {
  modelVersion: string | null;
  level: Level;
  fallback: Fallback;
  historyComplete: boolean;
  trail: TrailItem[];
  items: Pick[];
  explanation?: Explanation;
}

export interface Results {
  items: Listing[];
  total: number;
}

export interface Starters {
  items: Listing[];
  /** How many listings the whole shop has. */
  listings: number;
}

export type Action = "view" | "like" | "dismiss" | "forget";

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

  recommend(options: { limit: number; method: Level; signal?: AbortSignal }): Promise<Answer> {
    const query = new URLSearchParams({
      limit: String(options.limit),
      method: options.method,
      explain: "true",
    });
    return this.#send(`/v1/recommendations?${query}`, { signal: options.signal });
  }

  search(text: string, signal?: AbortSignal): Promise<Results> {
    return this.#send(`/v1/search?${new URLSearchParams({ q: text })}`, { signal });
  }

  starters(signal?: AbortSignal): Promise<Starters> {
    return this.#send("/v1/starters", { signal });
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
