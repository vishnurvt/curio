/** The last resort when the page itself fails. It relies on nothing else in the shop. */
export function Broken() {
  return (
    <main className="missing">
      <title>Something broke · Curio</title>
      <h1>Something broke</h1>
      <p>
        That's a fault in the shop, not something you did. <a href="/">Start again</a>
      </p>
    </main>
  );
}
