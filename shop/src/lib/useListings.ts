import { useCallback, useEffect, useRef, useState } from "react";
import { isAbort, type Api, type Listing, type Sort } from "./api";

interface Loaded {
  items: Listing[];
  next: string | undefined;
}

interface State extends Partial<Loaded> {
  key: string;
  status: "loading" | "ready" | "more" | "failed";
}

/** Pages already loaded, so going back from an item returns to the same place in the list. */
const kept = new Map<string, Loaded>();

export function forgetListings(): void {
  kept.clear();
}

export function useListings(api: Api, category: string | undefined, sort: Sort) {
  const key = `${category ?? ""}|${sort}`;
  const [state, setState] = useState<State>(() => start(key));
  const [attempt, setAttempt] = useState(0);
  const running = useRef<AbortController | null>(null);

  // A new filter shows its own list straight away, never the previous one.
  if (state.key !== key) setState(start(key));

  useEffect(() => {
    if (kept.has(key)) return;
    const mine = new AbortController();
    api.items({ sort, signal: mine.signal, ...(category ? { category } : {}) }).then(
      (page) => {
        const loaded = { items: page.items, next: page.nextCursor };
        kept.set(key, loaded);
        setState({ key, status: "ready", ...loaded });
      },
      (problem: unknown) => {
        if (!mine.signal.aborted && !isAbort(problem)) setState({ key, status: "failed" });
      },
    );
    return () => mine.abort();
  }, [api, category, sort, key, attempt]);

  useEffect(() => () => running.current?.abort(), [key]);

  const loadMore = useCallback(async () => {
    const before = kept.get(key);
    if (!before?.next) return;
    running.current?.abort();
    const mine = new AbortController();
    running.current = mine;
    setState({ key, status: "more", ...before });
    try {
      const page = await api.items({
        sort,
        cursor: before.next,
        signal: mine.signal,
        ...(category ? { category } : {}),
      });
      const known = new Set(before.items.map((item) => item.id));
      const loaded = {
        items: [...before.items, ...page.items.filter((item) => !known.has(item.id))],
        next: page.nextCursor,
      };
      kept.set(key, loaded);
      setState({ key, status: "ready", ...loaded });
    } catch (problem) {
      if (!mine.signal.aborted && !isAbort(problem)) setState({ key, status: "failed", ...before });
    }
  }, [api, category, sort, key]);

  const retry = useCallback(() => {
    if (kept.has(key)) void loadMore();
    else {
      setState({ key, status: "loading" });
      setAttempt((n) => n + 1);
    }
  }, [key, loadMore]);

  return { ...state, loadMore, retry };
}

function start(key: string): State {
  const loaded = kept.get(key);
  return loaded ? { key, status: "ready", ...loaded } : { key, status: "loading" };
}
