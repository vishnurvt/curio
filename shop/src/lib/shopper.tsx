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
import { Api, type Action, type Answer, type Level, type Listing, type TrailItem } from "./api";

export const FINDS = 9;
/** How many things to pick before recommendations begin. */
export const ENOUGH = 3;

interface Shopper {
  api: Api;
  /** The newest answer. Everything on the page about the picks comes from this one object. */
  answer: Answer | null;
  /** What the visitor chose, newest first. Clicks show up here before the engine confirms them. */
  trail: TrailItem[];
  /** Whether recommendations have begun. */
  live: boolean;
  /** Set when the last refresh failed. Older picks stay on screen. */
  failed: boolean;
  method: Level;
  notice: string | null;
  like: (listing: Listing) => void;
  dismiss: (listing: Listing) => void;
  /** Takes something off the trail, as if it was never chosen. */
  remove: (itemId: number) => void;
  /** Counts as a view. The picks stay as they are until `doneLooking`. */
  look: (listing: Listing) => void;
  doneLooking: () => void;
  choose: (method: Level) => void;
  startOver: () => void;
  refresh: () => void;
  closeNotice: () => void;
}

const Context = createContext<Shopper | null>(null);

export function useShopper(): Shopper {
  const shopper = use(Context);
  if (!shopper) throw new Error("useShopper needs a ShopperProvider around it");
  return shopper;
}

export function ShopperProvider({ api, children }: { api: Api; children: ReactNode }) {
  const [answer, setAnswer] = useState<Answer | null>(null);
  const [trail, setTrail] = useState<TrailItem[]>([]);
  const [live, setLive] = useState(false);
  const [failed, setFailed] = useState(false);
  const [method, setMethod] = useState<Level>("ranked");
  const [notice, setNotice] = useState<string | null>(null);

  const asking = useRef<AbortController | null>(null);
  const wanted = useRef<Level>("ranked");
  /** Saves wait for each other, so the engine learns about clicks in the order they were made. */
  const queue = useRef<Promise<void>>(Promise.resolve());
  const saving = useRef(0);
  const looking = useRef(false);
  const confirmed = useRef<TrailItem[]>([]);
  /**
   * What each method answered since the last click. The models notice how many seconds ago things
   * happened, so asking again would change a list although nobody did anything.
   */
  const compared = useRef(new Map<Level, Answer>());

  const show = useCallback((next: Answer) => {
    confirmed.current = next.trail;
    setAnswer(next);
    setTrail(next.trail);
    setLive((was) => next.trail.length >= ENOUGH || (was && next.trail.length > 0));
    setFailed(false);
  }, []);

  /** A new question cancels the one before it, so the newest answer always wins. */
  const refresh = useCallback(async () => {
    asking.current?.abort();
    const mine = new AbortController();
    asking.current = mine;
    try {
      const next = await api.recommend({
        limit: FINDS,
        method: wanted.current,
        signal: mine.signal,
      });
      if (mine.signal.aborted) return;
      if (next.fallback === "none") compared.current.set(wanted.current, next);
      show(next);
    } catch {
      if (!mine.signal.aborted) setFailed(true);
    }
  }, [api, show]);

  useEffect(() => {
    // Not an update loop: this asks the engine once, when the shop opens.
    void refresh();
    return () => asking.current?.abort();
  }, [refresh]);

  /** Runs after all earlier saves. The picks are only refreshed once nothing is left to save. */
  const save = useCallback(
    (work: () => Promise<void>, problem: string) => {
      // An answer that is on its way doesn't know about this click yet.
      asking.current?.abort();
      compared.current.clear();
      saving.current += 1;
      queue.current = queue.current.then(async () => {
        try {
          await work();
          setNotice(null);
        } catch {
          setNotice(problem);
          setTrail(confirmed.current);
        }
        saving.current -= 1;
        if (saving.current === 0 && !looking.current) void refresh();
      });
    },
    [refresh],
  );

  const record = useCallback(
    (itemId: number, action: Action) => {
      const problem =
        action === "view"
          ? "This view couldn't be saved, so your picks don't include it."
          : "That couldn't be saved. Try again in a moment.";
      save(() => api.record(itemId, action), problem);
    },
    [api, save],
  );

  const like = useCallback(
    (listing: Listing) => {
      setTrail((now) => [{ ...listing, interest: "liked" }, ...without(now, listing.id)]);
      record(listing.id, "like");
    },
    [record],
  );

  const dismiss = useCallback(
    (listing: Listing) => {
      setTrail((now) => without(now, listing.id));
      record(listing.id, "dismiss");
    },
    [record],
  );

  const remove = useCallback(
    (itemId: number) => {
      setTrail((now) => without(now, itemId));
      record(itemId, "forget");
    },
    [record],
  );

  const look = useCallback(
    (listing: Listing) => {
      looking.current = true;
      record(listing.id, "view");
    },
    [record],
  );

  const doneLooking = useCallback(() => {
    looking.current = false;
    if (saving.current === 0) void refresh();
  }, [refresh]);

  const choose = useCallback(
    (next: Level) => {
      wanted.current = next;
      setMethod(next);
      if (saving.current > 0) return;
      const before = compared.current.get(next);
      if (!before) return void refresh();
      asking.current?.abort();
      show(before);
    },
    [refresh, show],
  );

  const startOver = useCallback(() => {
    save(async () => {
      await api.forget();
      wanted.current = "ranked";
      setMethod("ranked");
      setTrail([]);
    }, "Your picks couldn't be cleared. Try again in a moment.");
  }, [api, save]);

  const closeNotice = useCallback(() => setNotice(null), []);

  const value = useMemo(
    () => ({
      api,
      answer,
      trail,
      live,
      failed,
      method,
      notice,
      like,
      dismiss,
      remove,
      look,
      doneLooking,
      choose,
      startOver,
      refresh: () => void refresh(),
      closeNotice,
    }),
    [
      api,
      answer,
      trail,
      live,
      failed,
      method,
      notice,
      like,
      dismiss,
      remove,
      look,
      doneLooking,
      choose,
      startOver,
      refresh,
      closeNotice,
    ],
  );
  return <Context value={value}>{children}</Context>;
}

function without(trail: TrailItem[], itemId: number): TrailItem[] {
  return trail.filter((item) => item.id !== itemId);
}
