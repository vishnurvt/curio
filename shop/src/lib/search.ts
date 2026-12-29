import { useCallback, useEffect, useState } from "react";
import type { Api, Listing, Results, Starters } from "./api";

/** Long enough to skip most letters of a word, short enough to feel immediate. */
const PAUSE_MS = 120;

export interface Pool {
  /** The words these listings were found with, or empty for the starters. */
  text: string;
  /** Null while there is nothing to show yet. */
  items: Listing[] | null;
  total: number;
  failed: boolean;
  retry: () => void;
}

/** What there is to choose from: starters, or whatever matches the search. */
export function usePool(api: Api, typed: string): Pool & { listings: number | null } {
  const text = typed.trim();
  const [starters, setStarters] = useState<Starters | null>(null);
  const [found, setFound] = useState<(Results & { text: string }) | null>(null);
  /** The words that couldn't be looked up, or null when all is well. */
  const [failed, setFailed] = useState<string | null>(null);
  const [tries, setTries] = useState(0);
  const waiting = starters === null;

  useEffect(() => {
    if (!waiting) return;
    const mine = new AbortController();
    api.starters(mine.signal).then(
      (next) => setStarters(next),
      () => {
        if (!mine.signal.aborted) setFailed("");
      },
    );
    return () => mine.abort();
  }, [api, waiting, tries]);

  useEffect(() => {
    if (!text) return;
    const mine = new AbortController();
    const pause = setTimeout(() => {
      api.search(text, mine.signal).then(
        (next) => {
          setFound({ ...next, text });
          setFailed(null);
        },
        () => {
          if (!mine.signal.aborted) setFailed(text);
        },
      );
    }, PAUSE_MS);
    return () => {
      clearTimeout(pause);
      mine.abort();
    };
  }, [api, text, tries]);

  const retry = useCallback(() => {
    setFailed(null);
    setTries((n) => n + 1);
  }, []);

  const listings = starters?.listings ?? null;
  if (!text) {
    const items = starters?.items ?? null;
    return { text, items, total: 0, failed: !starters && failed === "", retry, listings };
  }
  // Older results stay up while the next ones are on their way, with the words they belong to.
  return {
    text: found?.text ?? text,
    items: found?.items ?? null,
    total: found?.total ?? 0,
    failed: failed === text,
    retry,
    listings,
  };
}
