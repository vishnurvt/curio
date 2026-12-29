const KEY = "curio.visitor";
const UUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

/** A random id kept in this browser. It is the only thing that identifies a visitor. */
export function visitorId(): string {
  try {
    const known = localStorage.getItem(KEY);
    if (known && UUID.test(known)) return known;
    const fresh = crypto.randomUUID();
    localStorage.setItem(KEY, fresh);
    return fresh;
  } catch {
    // Storage is blocked, so this visit is remembered only until the tab closes.
    return crypto.randomUUID();
  }
}
