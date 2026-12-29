/** Holds the place of cards that are still on their way. */
export function Skeletons({ count, lead = false }: { count: number; lead?: boolean }) {
  return Array.from({ length: count }, (_, i) => (
    <li
      key={i}
      className={lead && i === 0 ? "card skeleton lead" : "card skeleton"}
      aria-hidden="true"
    />
  ));
}
