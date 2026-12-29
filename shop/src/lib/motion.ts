import { useEffect, useLayoutEffect, useRef, type RefObject } from "react";

const EASE = { duration: 420, easing: "cubic-bezier(.2,.7,.2,1)" };

/**
 * Lets the children of a list settle after a change: those that stayed slide to their new place, new
 * ones fade in. The page itself changes at once, so nothing ever waits for an animation.
 */
export function useSettle(list: RefObject<HTMLElement | null>, change: unknown): void {
  const before = useRef(new Map<string, { x: number; y: number }>());

  useLayoutEffect(() => {
    const element = list.current;
    if (!element) return;
    const after = places(element);
    const still = matchMedia("(prefers-reduced-motion: reduce)").matches;
    // Nothing moves the first time the list is shown.
    if (!still && before.current.size > 0) {
      for (const child of children(element)) {
        const from = before.current.get(child.dataset.id ?? "");
        const to = { x: child.offsetLeft, y: child.offsetTop };
        if (!from) {
          const start = { opacity: 0, transform: "translateY(10px)" };
          child.animate([start, { opacity: 1, transform: "none" }], EASE);
        } else if (from.x !== to.x || from.y !== to.y) {
          const start = { transform: `translate(${from.x - to.x}px, ${from.y - to.y}px)` };
          child.animate([start, { transform: "none" }], EASE);
        }
      }
    }
    before.current = after;
  }, [list, change]);

  // A new width moves things too. That needs no animation, only the new places.
  useEffect(() => {
    const element = list.current;
    if (!element) return;
    const watcher = new ResizeObserver(() => {
      before.current = places(element);
    });
    watcher.observe(element);
    return () => watcher.disconnect();
  }, [list]);
}

function children(list: HTMLElement): HTMLElement[] {
  return [...list.querySelectorAll<HTMLElement>(":scope > [data-id]")];
}

function places(list: HTMLElement): Map<string, { x: number; y: number }> {
  return new Map(
    children(list).map((child) => [
      child.dataset.id ?? "",
      { x: child.offsetLeft, y: child.offsetTop },
    ]),
  );
}

/**
 * Picking something can remove the very button that was used. Then the keyboard goes on from
 * `fallback` and not from the top of the page.
 */
export function useKeepFocus(fallback: RefObject<HTMLElement | null>, change: unknown): void {
  const last = useRef<Element | null>(null);

  useEffect(() => {
    const remember = (event: FocusEvent) => {
      last.current = event.target as Element;
    };
    document.addEventListener("focusin", remember);
    return () => document.removeEventListener("focusin", remember);
  }, []);

  useEffect(() => {
    if (last.current && !last.current.isConnected && document.activeElement === document.body) {
      fallback.current?.focus({ preventScroll: true });
    }
  }, [fallback, change]);
}
