import { X } from "lucide-react";
import { Link, Outlet, ScrollRestoration } from "react-router";
import { SCROLL_KEY } from "../lib/scroll";
import { useShopper } from "../lib/shopper";

export function Shell() {
  const { notice, dismiss } = useShopper();
  return (
    <>
      <a className="skip" href="#main">
        Skip to content
      </a>
      <header className="top">
        <Link to="/" className="wordmark">
          curio
        </Link>
        <p>A secondhand shop that learns as you look</p>
      </header>
      <main id="main" tabIndex={-1}>
        <Outlet />
      </main>
      <footer className="bottom">
        <p>
          A demo of a recommendation engine. Nothing here is really for sale, and the only thing
          kept about you is a random id.
        </p>
      </footer>
      <div className="notice" role="status">
        {notice && (
          <p>
            {notice}
            <button type="button" className="icon-button" aria-label="Dismiss" onClick={dismiss}>
              <X size={16} strokeWidth={1.5} aria-hidden="true" />
            </button>
          </p>
        )}
      </div>
      <ScrollRestoration storageKey={SCROLL_KEY} />
    </>
  );
}
