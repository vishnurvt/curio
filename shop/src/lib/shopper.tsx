import {
  createContext,
  use,
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { Api, isAbort, type Action, type Picks } from "./api";

export const PICKS = 8;

interface Shopper {
  api: Api;
  picks: Picks | null;
  /** Set when the last refresh failed. Older picks stay on screen. */
  failed: boolean;
  /** Milliseconds the newest answer took, as measured here in the browser. */
  took: number | null;
  /** Picks that were not in the previous list. */
  fresh: ReadonlySet<number>;
  liked: ReadonlySet<number>;
  notice: string | null;
  view: (itemId: number) => Promise<void>;
  toggleLike: (itemId: number) => Promise<void>;
  clearTrail: () => Promise<void>;
  refresh: () => Promise<void>;
  dismiss: () => void;
}

const Context = createContext<Shopper | null>(null);

export function useShopper(): Shopper {
  const shopper = use(Context);
  if (!shopper) throw new Error("useShopper needs a ShopperProvider around it");
  return shopper;
}

const NONE: ReadonlySet<number> = new Set();

export function ShopperProvider({ api, children }: { api: Api; children: ReactNode }) {
  const [picks, setPicks] = useState<Picks | null>(null);
  const [failed, setFailed] = useState(false);
  const [took, setTook] = useState<number | null>(null);
  const [fresh, setFresh] = useState<ReadonlySet<number>>(NONE);
  const [liked, setLiked] = useState<ReadonlySet<number>>(NONE);
  const [notice, setNotice] = useState<string | null>(null);
  const running = useRef<AbortController | null>(null);
  const shown = useRef<Set<number> | null>(null);
  /** Likes still on their way to the engine. */
  const saving = useRef(new Set<number>());

  /** Starting a refresh cancels the one before it, so the newest answer always wins. */
  const refresh = useCallback(async () => {
    running.current?.abort();
    const mine = new AbortController();
    running.current = mine;
    const started = performance.now();
    try {
      const next = await api.picks({ limit: PICKS, signal: mine.signal });
      if (mine.signal.aborted) return;
      const ids = new Set(next.items.map((item) => item.id));
      const before = shown.current;
      setFresh(before ? new Set([...ids].filter((id) => !before.has(id))) : NONE);
      shown.current = ids;
      setTook(Math.round(performance.now() - started));
      setPicks(next);
      setFailed(false);
    } catch (problem) {
      if (!mine.signal.aborted && !isAbort(problem)) setFailed(true);
    }
  }, [api]);

  useEffect(() => {
    const first = new AbortController();
    // Not an update loop: this asks the engine once, when the shop opens.
    void refresh();
    api.visitor(first.signal).then(
      (known) => setLiked((now) => new Set([...now, ...known.liked])),
      () => {
        // Hearts start empty. The picks show their own message when the engine is unreachable.
      },
    );
    return () => {
      first.abort();
      running.current?.abort();
    };
  }, [api, refresh]);

  const record = useCallback(
    async (itemId: number, action: Action) => {
      try {
        await api.record(itemId, action);
      } catch {
        setNotice(
          action === "view"
            ? "This view couldn't be saved, so your picks don't include it."
            : "That couldn't be saved. Try again in a moment.",
        );
        return false;
      }
      setNotice(null);
      await refresh();
      return true;
    },
    [api, refresh],
  );

  const view = useCallback(
    async (itemId: number) => {
      await record(itemId, "view");
    },
    [record],
  );

  const toggleLike = useCallback(
    async (itemId: number) => {
      if (saving.current.has(itemId)) return;
      saving.current.add(itemId);
      const wasLiked = liked.has(itemId);
      setLiked((now) => withItem(now, itemId, !wasLiked));
      const saved = await record(itemId, wasLiked ? "unlike" : "like");
      if (!saved) setLiked((now) => withItem(now, itemId, wasLiked));
      saving.current.delete(itemId);
    },
    [liked, record],
  );

  const clearTrail = useCallback(async () => {
    try {
      await api.forget();
    } catch {
      setNotice("Your trail couldn't be cleared. Try again in a moment.");
      return;
    }
    setNotice(null);
    setLiked(NONE);
    await refresh();
  }, [api, refresh]);

  const dismiss = useCallback(() => setNotice(null), []);

  const value = useMemo(
    () => ({
      api,
      picks,
      failed,
      took,
      fresh,
      liked,
      notice,
      view,
      toggleLike,
      clearTrail,
      refresh,
      dismiss,
    }),
    [
      api,
      picks,
      failed,
      took,
      fresh,
      liked,
      notice,
      view,
      toggleLike,
      clearTrail,
      refresh,
      dismiss,
    ],
  );
  return <Context value={value}>{children}</Context>;
}

function withItem(set: ReadonlySet<number>, id: number, present: boolean): ReadonlySet<number> {
  const next = new Set(set);
  if (present) next.add(id);
  else next.delete(id);
  return next;
}
