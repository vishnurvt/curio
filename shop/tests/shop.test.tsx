import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createMemoryRouter, RouterProvider } from "react-router";
import { describe, expect, it, vi } from "vitest";
import { routes } from "../src/app";
import { Api, type Picks } from "../src/lib/api";
import { fakeEngine, later, listing, pick, picks, Refusal } from "./engine";

function open(path = "/") {
  const router = createMemoryRouter(routes(new Api("me")), { initialEntries: [path] });
  render(<RouterProvider router={router} />);
  return router;
}

const picked = () => screen.getByRole("region", { name: /picked for you|popular right now/i });
const names = (region: HTMLElement) =>
  within(region)
    .getAllByRole("heading", { level: 3 })
    .map((heading) => heading.textContent);

describe("picks", () => {
  it("calls popular listings popular, not personal", async () => {
    fakeEngine({ "GET /v1/recommendations": () => picks([1], { level: "popular" }) });
    open();
    expect(await screen.findByRole("heading", { name: "Popular right now" })).toBeVisible();
    expect(screen.queryByText("Picked for you")).not.toBeInTheDocument();
  });

  it("says when a simpler method answered", async () => {
    fakeEngine({
      "GET /v1/recommendations": () =>
        picks([1], { level: "matched", fallback: "ranker_unavailable" }),
    });
    open();
    expect(await screen.findByText(/simpler than usual/)).toBeVisible();
  });

  it("shows the newest answer even when an older one arrives last", async () => {
    const slow = later<Picks>();
    let asked = 0;
    fakeEngine({
      "GET /v1/recommendations": () => {
        asked += 1;
        if (asked === 1) return picks([1, 2]);
        return asked === 2 ? slow.promise : picks([5, 6]);
      },
    });
    open();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Like Item 1" }));
    await user.click(screen.getByRole("button", { name: "Like Item 2" }));
    await waitFor(() => expect(names(picked())).toEqual(["Item 5", "Item 6"]));
    await act(async () => slow.resolve(picks([3, 4])));
    expect(names(picked())).toEqual(["Item 5", "Item 6"]);
  });

  it("keeps the old picks when an update fails, and can try again", async () => {
    let broken = false;
    fakeEngine({
      "GET /v1/recommendations": () => (broken ? new Refusal(500) : picks([1, 2])),
    });
    open();
    const user = userEvent.setup();
    await screen.findByRole("button", { name: "Like Item 1" });
    broken = true;
    await user.click(screen.getByRole("button", { name: "Like Item 1" }));
    expect(await screen.findByText(/Couldn't update your picks/)).toBeVisible();
    expect(names(picked())).toEqual(["Item 1", "Item 2"]);
    broken = false;
    await user.click(within(picked()).getByRole("button", { name: "Try again" }));
    await waitFor(() => expect(screen.queryByText(/Couldn't update/)).not.toBeInTheDocument());
  });

  it("points a pick back to the thing on the trail that caused it", async () => {
    fakeEngine({
      "GET /v1/recommendations": () =>
        picks([], {
          trail: [{ ...listing(9, { name: "Red kite" }), interest: "viewed" }],
          items: [pick(1, { type: "similar", itemId: 9, itemName: "Red kite" })],
        }),
    });
    open();
    const trail = await screen.findByRole("list", { name: /trail/i });
    const stop = within(trail).getByRole("listitem");
    expect(stop).not.toHaveAttribute("data-traced");
    await userEvent.hover(screen.getByText("Similar to Red kite"));
    expect(stop).toHaveAttribute("data-traced");
  });

  it("clears the trail and every like", async () => {
    let cleared = false;
    fakeEngine({
      "GET /v1/visitor": () => ({ complete: true, liked: [1], inCart: [] }),
      "GET /v1/recommendations": () =>
        cleared
          ? picks([1], { level: "popular" })
          : picks([1], { trail: [{ ...listing(9), interest: "viewed" }] }),
      "DELETE /v1/visitor": () => {
        cleared = true;
      },
    });
    open();
    expect(await screen.findByRole("button", { name: "Like Item 1", pressed: true })).toBeVisible();
    await userEvent.click(screen.getByRole("button", { name: "Clear trail" }));
    expect(await screen.findByRole("heading", { name: "Popular right now" })).toBeVisible();
    expect(screen.getByRole("button", { name: "Like Item 1", pressed: false })).toBeVisible();
  });
});

describe("likes", () => {
  it("fill at once and empty again if saving fails", async () => {
    const answer = later<Refusal>();
    fakeEngine({ "POST /v1/events": () => answer.promise });
    open();
    const heart = await screen.findByRole("button", { name: "Like Item 1" });
    await userEvent.click(heart);
    expect(heart).toHaveAttribute("aria-pressed", "true");
    await act(async () => answer.resolve(new Refusal(400)));
    expect(heart).toHaveAttribute("aria-pressed", "false");
    expect(screen.getByText(/couldn't be saved/)).toBeVisible();
  });

  it("ignores a second click while the first is being saved", async () => {
    const answer = later<object>();
    const engine = fakeEngine({ "POST /v1/events": () => answer.promise });
    open();
    const heart = await screen.findByRole("button", { name: "Like Item 1" });
    await userEvent.dblClick(heart);
    expect(engine.to("POST", "/v1/events")).toHaveLength(1);
    await act(async () => answer.resolve({}));
  });
});

describe("a listing", () => {
  it("is recorded as viewed exactly once per visit", async () => {
    const engine = fakeEngine({
      "GET /v1/items/4": () => ({ ...listing(4), sold: false }),
      "GET /v1/items/5": () => ({ ...listing(5), sold: false }),
    });
    const router = open("/item/4");
    expect(await screen.findByRole("heading", { level: 1, name: "Item 4" })).toBeVisible();
    await waitFor(() => expect(engine.to("POST", "/v1/events")).toHaveLength(1));
    await act(() => router.navigate("/item/5"));
    await waitFor(() => expect(engine.to("POST", "/v1/events")).toHaveLength(2));
    await act(() => router.navigate("/item/4"));
    await waitFor(() =>
      expect(engine.to("POST", "/v1/events").map((call) => call.body?.itemId)).toEqual([4, 5, 4]),
    );
  });

  it("can't be liked once sold", async () => {
    fakeEngine({ "GET /v1/items/4": () => ({ ...listing(4), sold: true }) });
    open("/item/4");
    expect(await screen.findByText("Sold")).toBeVisible();
    expect(screen.queryByRole("button", { name: "Like" })).not.toBeInTheDocument();
  });

  it("doesn't repeat the picks under More like this", async () => {
    fakeEngine({
      "GET /v1/items/4": () => ({ ...listing(4), sold: false }),
      "GET /v1/recommendations": (call) =>
        call.query.has("similarTo") ? picks([1, 2, 3]) : picks([1, 2]),
    });
    open("/item/4");
    const similar = await screen.findByRole("region", { name: "More like this" });
    await waitFor(() => expect(names(similar)).toEqual(["Item 3"]));
  });

  it.each(["/item/404", "/item/abc", "/item/-1", "/nowhere"])(
    "explains that %s is missing",
    async (path) => {
      fakeEngine({});
      open(path);
      expect(await screen.findByRole("heading", { name: "There's nothing here" })).toBeVisible();
    },
  );
});

it("shows a plain page when something unexpected breaks", async () => {
  vi.spyOn(console, "error").mockImplementation(() => undefined);
  fakeEngine({ "GET /v1/recommendations": () => ({ ...picks([1]), trail: null }) });
  open();
  expect(await screen.findByRole("heading", { name: "Something broke" })).toBeVisible();
});

describe("browsing", () => {
  const browse = () => screen.getByRole("region", { name: "Browse" });

  it("carries on where the popular listings end, without repeating them", async () => {
    let level: Picks["level"] = "popular";
    fakeEngine({
      "GET /v1/recommendations": () => picks(level === "popular" ? [1, 2] : [7], { level }),
      "GET /v1/items": () => ({ items: [listing(1), listing(2), listing(3), listing(4)] }),
    });
    open();
    await waitFor(() => expect(names(browse())).toEqual(["Item 3", "Item 4"]));
    level = "ranked";
    await userEvent.click(screen.getByRole("button", { name: "Like Item 1" }));
    await screen.findByRole("heading", { name: "Picked for you" });
    expect(names(browse())).toEqual(["Item 3", "Item 4"]);
  });

  it("adds pages and keeps them when coming back", async () => {
    const engine = fakeEngine({
      "GET /v1/items": (call) =>
        call.query.get("cursor") === "two"
          ? { items: [listing(12), listing(13)] }
          : { items: [listing(11), listing(12)], nextCursor: "two" },
      "GET /v1/items/11": () => ({ ...listing(11), sold: false }),
    });
    const router = open();
    await userEvent.click(await screen.findByRole("button", { name: "Show more" }));
    await waitFor(() => expect(names(browse())).toEqual(["Item 11", "Item 12", "Item 13"]));
    expect(screen.queryByRole("button", { name: "Show more" })).not.toBeInTheDocument();
    await act(() => router.navigate("/item/11"));
    await screen.findByRole("heading", { level: 1, name: "Item 11" });
    await act(() => router.navigate(-1));
    expect(names(browse())).toEqual(["Item 11", "Item 12", "Item 13"]);
    expect(engine.to("GET", "/v1/items")).toHaveLength(2);
  });

  it("filters by category and keeps the choice in the address", async () => {
    fakeEngine({
      "GET /v1/categories": () => [
        { slug: "toys-trading-cards", department: "Toys", name: "Trading Cards", listings: 1 },
      ],
      "GET /v1/items": (call) => ({
        items: [listing(call.query.get("category") === "toys-trading-cards" ? 21 : 22)],
      }),
    });
    const router = open();
    await screen.findByRole("option", { name: "Trading Cards" });
    await userEvent.selectOptions(screen.getByLabelText("Category"), "Trading Cards");
    await waitFor(() => expect(names(browse())).toEqual(["Item 21"]));
    expect(router.state.location.search).toBe("?category=toys-trading-cards");
  });

  it("recovers after the listings fail to load", async () => {
    let broken = true;
    fakeEngine({
      "GET /v1/items": () => (broken ? new Refusal(503) : { items: [listing(31)] }),
    });
    open();
    expect(await screen.findByText(/Couldn't load the listings/)).toBeVisible();
    broken = false;
    await userEvent.click(within(browse()).getByRole("button", { name: "Try again" }));
    await waitFor(() => expect(names(browse())).toEqual(["Item 31"]));
  });
});
