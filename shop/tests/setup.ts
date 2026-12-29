import "@testing-library/jest-dom/vitest";
import { cleanup } from "@testing-library/react";
import { afterEach, vi } from "vitest";
import { forgetListings } from "../src/lib/useListings";

// The page scrolls in a browser; jsdom has no layout to scroll.
window.scrollTo = vi.fn();

afterEach(() => {
  cleanup();
  forgetListings();
  localStorage.clear();
});
