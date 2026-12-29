export const SCROLL_KEY = "curio-scroll";

/**
 * The router remembers the scroll position for as long as the tab is open. That is right for going
 * back and for reloading, but opening the shop afresh should start at the top.
 */
export function startAtTop(): void {
  const [navigation] = performance.getEntriesByType("navigation");
  if ((navigation as PerformanceNavigationTiming | undefined)?.type === "navigate") {
    try {
      sessionStorage.removeItem(SCROLL_KEY);
    } catch {
      // Storage is blocked, so there is no remembered position either.
    }
  }
}
