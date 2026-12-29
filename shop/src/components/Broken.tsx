import { Component, type ReactNode } from "react";

/** The last resort when the page itself fails. It relies on nothing else in the shop. */
export class Broken extends Component<{ children: ReactNode }, { broken: boolean }> {
  override state = { broken: false };

  static getDerivedStateFromError() {
    return { broken: true };
  }

  override render() {
    if (!this.state.broken) return this.props.children;
    return (
      <main className="page broken">
        <title>Something broke · Curio</title>
        <h1>Something broke</h1>
        <p>
          That&apos;s a fault in the shop, not something you did. <a href="/">Start again</a>
        </p>
      </main>
    );
  }
}
