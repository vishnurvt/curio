import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { App } from "../src/app";
import { Api, type Answer, type Results, type TrailItem } from "../src/lib/api";
import {
  answer,
  chosen,
  explanation,
  fakeEngine,
  later,
  listing,
  newcomer,
  pick,
  Refusal,
} from "./engine";

const open = () => render(<App api={new Api("me")} />);
const finds = () => screen.findByRole("region", { name: /found for you|popular right now/i });
const names = (region: HTMLElement) =>
  within(region)
    .getAllByRole("heading", { level: 3 })
    .map((heading) => heading.textContent);

/** An engine that remembers what it is told, like the real one. */
function rememberingEngine(extra: Parameters<typeof fakeEngine>[0] = {}) {
  let trail: TrailItem[] = [];
  return fakeEngine({
    "GET /v1/recommendations": () =>
      trail.length ? answer([11, 12, 13], { trail: [...trail] }) : newcomer(),
    "POST /v1/events": (call) => {
      const { itemId = 0, action } = call.body ?? {};
      trail = trail.filter((item) => item.id !== itemId);
      if (action === "like") trail.unshift(chosen(itemId));
      if (action === "view") trail.unshift(chosen(itemId, "viewed"));
      return {};
    },
    "DELETE /v1/visitor": () => {
      trail = [];
    },
    ...extra,
  });
}

describe("starting", () => {
  it("shows recommendations after three picks and not before", async () => {
    rememberingEngine();
    open();
    const user = userEvent.setup();
    expect(await screen.findByText(/Find three things/)).toBeVisible();
    await user.click(await screen.findByRole("button", { name: "Item 1" }));
    expect(screen.getByText("Two more.")).toBeVisible();
    await user.click(screen.getByRole("button", { name: "Item 2" }));
    expect(screen.getByText("One more.")).toBeVisible();
    expect(screen.queryByText("Found for you")).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Item 3" }));
    expect(names(await finds())).toEqual(["Item 11", "Item 12", "Item 13"]);
    expect(screen.queryByText(/start with one of these/)).not.toBeInTheDocument();
  });

  it("lets a pick be taken back, from its card or its circle", async () => {
    const engine = rememberingEngine();
    open();
    const user = userEvent.setup();
    const card = await screen.findByRole("button", { name: "Item 1" });
    await user.click(card);
    expect(card).toHaveAttribute("aria-pressed", "true");
    await user.click(card);
    expect(card).toHaveAttribute("aria-pressed", "false");
    await user.click(card);
    await user.click(screen.getByRole("button", { name: "Remove Item 1" }));
    expect(screen.getByText(/Find three things/)).toBeVisible();
    await waitFor(() =>
      expect(engine.to("POST", "/v1/events").map((call) => call.body?.action)).toEqual([
        "like",
        "forget",
        "like",
        "forget",
      ]),
    );
  });

  it("carries on where somebody left off", async () => {
    fakeEngine({ "GET /v1/recommendations": () => answer([11, 12]) });
    open();
    expect(names(await finds())).toEqual(["Item 11", "Item 12"]);
    expect(screen.getByRole("heading", { level: 1, name: "Your taste" })).toBeVisible();
  });

  it("goes back to the start when everything is cleared", async () => {
    let cleared = false;
    fakeEngine({
      "GET /v1/recommendations": () => (cleared ? newcomer() : answer([11])),
      "DELETE /v1/visitor": () => {
        cleared = true;
      },
    });
    open();
    await userEvent.click(await screen.findByRole("button", { name: "Start over" }));
    expect(await screen.findByRole("heading", { name: "What are you into?" })).toBeVisible();
  });

  it("stays on the finds when some picks are removed, and starts again without any", async () => {
    let trail = [chosen(101), chosen(102), chosen(103)];
    fakeEngine({
      "GET /v1/recommendations": () => (trail.length ? answer([11], { trail }) : newcomer()),
      "POST /v1/events": (call) => {
        trail = trail.filter((item) => item.id !== call.body?.itemId);
        return {};
      },
    });
    open();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Remove Item 101" }));
    await user.click(screen.getByRole("button", { name: "Remove Item 102" }));
    expect(await finds()).toBeVisible();
    await user.click(screen.getByRole("button", { name: "Remove Item 103" }));
    expect(await screen.findByRole("heading", { name: "What are you into?" })).toBeVisible();
  });
});

describe("searching", () => {
  it("shows what was found, and the starters again once cleared", async () => {
    fakeEngine({
      "GET /v1/search": (call) => ({
        items: [listing(21, { name: `A ${call.query.get("q")}` })],
        total: 1200,
      }),
    });
    open();
    const user = userEvent.setup();
    await user.type(screen.getByRole("searchbox"), " lamp ");
    expect(await screen.findByRole("button", { name: "A lamp" })).toBeVisible();
    expect(screen.getByText("1,200 matches for “lamp”")).toBeVisible();
    await user.click(screen.getByRole("button", { name: "Clear search" }));
    expect(await screen.findByRole("button", { name: "Item 1" })).toBeVisible();
    expect(screen.getByRole("searchbox")).toHaveFocus();
  });

  it("shows the newest search even when an older one arrives last", async () => {
    const slow = later<Results>();
    fakeEngine({
      "GET /v1/search": (call) =>
        call.query.get("q") === "la"
          ? slow.promise
          : { items: [listing(22, { name: "Newest" })], total: 1 },
    });
    open();
    const box = screen.getByRole("searchbox");
    await userEvent.type(box, "la");
    await act(() => new Promise((done) => setTimeout(done, 200)));
    await userEvent.type(box, "mp");
    expect(await screen.findByRole("button", { name: "Newest" })).toBeVisible();
    await act(async () => slow.resolve({ items: [listing(23, { name: "Older" })], total: 1 }));
    expect(screen.getByRole("button", { name: "Newest" })).toBeVisible();
    expect(screen.queryByRole("button", { name: "Older" })).not.toBeInTheDocument();
  });

  it("says when nothing matches", async () => {
    fakeEngine({});
    open();
    await userEvent.type(screen.getByRole("searchbox"), "zzz");
    expect(await screen.findByText("Nothing matches “zzz”. Try fewer words.")).toBeVisible();
  });

  it("can try again after a failure", async () => {
    let broken = true;
    fakeEngine({
      "GET /v1/search": () => (broken ? new Refusal(503) : { items: [listing(21)], total: 1 }),
    });
    open();
    await userEvent.type(screen.getByRole("searchbox"), "lamp");
    expect(await screen.findByText("Couldn't search right now.")).toBeVisible();
    broken = false;
    await userEvent.click(screen.getByRole("button", { name: "Try again" }));
    expect(await screen.findByRole("button", { name: "Item 21" })).toBeVisible();
  });

  it("adds to the taste and returns to the finds", async () => {
    const engine = fakeEngine({
      "GET /v1/recommendations": () => answer([11]),
      "GET /v1/search": () => ({ items: [listing(21)], total: 1 }),
    });
    open();
    await finds();
    const user = userEvent.setup();
    await user.type(screen.getByRole("searchbox"), "lamp");
    await user.click(await screen.findByRole("button", { name: "Item 21" }));
    expect(await finds()).toBeVisible();
    expect(screen.getByRole("searchbox")).toHaveValue("");
    expect(engine.to("POST", "/v1/events")[0]?.body).toMatchObject({ itemId: 21, action: "like" });
  });
});

describe("finds", () => {
  it("calls popular listings popular, not personal", async () => {
    fakeEngine({
      "GET /v1/recommendations": () => answer([1], { level: "popular", fallback: "overloaded" }),
    });
    open();
    expect(await screen.findByRole("heading", { name: "Popular right now" })).toBeVisible();
    expect(screen.queryByText("Found for you")).not.toBeInTheDocument();
    expect(screen.getByText(/busy right now/)).toBeVisible();
  });

  it("says when a simpler method answered", async () => {
    fakeEngine({
      "GET /v1/recommendations": () =>
        answer([1], { level: "matched", fallback: "ranker_unavailable" }),
    });
    open();
    expect(await screen.findByText(/simpler than usual/)).toBeVisible();
  });

  it("asks once after several quick clicks, and only when all are saved", async () => {
    const saving = later<object>();
    let asked = 0;
    const engine = fakeEngine({
      "GET /v1/recommendations": () => answer(++asked === 1 ? [1, 2, 3] : [5, 6]),
      "POST /v1/events": () => saving.promise,
    });
    open();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Like Item 1" }));
    await user.click(screen.getByRole("button", { name: "Not for me: Item 2" }));
    expect(engine.to("POST", "/v1/events"), "one at a time, in order").toHaveLength(1);
    expect(asked).toBe(1);
    await act(async () => saving.resolve({}));
    await waitFor(async () => expect(names(await finds())).toEqual(["Item 5", "Item 6"]));
    expect(asked).toBe(2);
    expect(engine.to("POST", "/v1/events").map((call) => call.body?.action)).toEqual([
      "like",
      "dismiss",
    ]);
  });

  it("shows the newest answer even when an older one arrives last", async () => {
    const slow = later<Answer>();
    let asked = 0;
    fakeEngine({
      "GET /v1/recommendations": () => {
        asked += 1;
        if (asked === 1) return answer([1, 2]);
        return asked === 2 ? slow.promise : answer([5, 6]);
      },
    });
    open();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Like Item 1" }));
    await waitFor(() => expect(asked).toBe(2));
    await user.click(screen.getByRole("button", { name: "Like Item 2" }));
    await waitFor(async () => expect(names(await finds())).toEqual(["Item 5", "Item 6"]));
    await act(async () => slow.resolve(answer([3, 4])));
    expect(names(await finds())).toEqual(["Item 5", "Item 6"]);
  });

  it("keeps the old finds when an update fails, and can try again", async () => {
    let broken = false;
    fakeEngine({
      "GET /v1/recommendations": () => (broken ? new Refusal(500) : answer([1, 2])),
    });
    open();
    const user = userEvent.setup();
    const heart = await screen.findByRole("button", { name: "Like Item 1" });
    broken = true;
    await user.click(heart);
    expect(await screen.findByText(/Couldn't update your finds/)).toBeVisible();
    expect(names(await finds())).toEqual(["Item 1", "Item 2"]);
    broken = false;
    await user.click(screen.getByRole("button", { name: "Try again" }));
    await waitFor(() => expect(screen.queryByText(/Couldn't update/)).not.toBeInTheDocument());
  });

  it("shows a pick at once and takes it back if saving fails", async () => {
    const saving = later<Refusal>();
    fakeEngine({
      "GET /v1/recommendations": () => answer([1]),
      "POST /v1/events": () => saving.promise,
    });
    open();
    await userEvent.click(await screen.findByRole("button", { name: "Like Item 1" }));
    expect(screen.getByRole("button", { name: "Remove Item 1" })).toBeVisible();
    await act(async () => saving.resolve(new Refusal(400)));
    expect(await screen.findByText(/couldn't be saved/)).toBeVisible();
    expect(screen.queryByRole("button", { name: "Remove Item 1" })).not.toBeInTheDocument();
  });

  it("only compares with things that are still on the trail", async () => {
    fakeEngine({
      "GET /v1/recommendations": () =>
        answer([], {
          items: [
            pick(1, {
              alike: [
                { itemId: 101, score: 0.914 },
                { itemId: 999, score: 0.5 },
                { itemId: 102, score: -0.2 },
              ],
            }),
          ],
        }),
    });
    open();
    const bars = await screen.findByRole("list", { name: /how alike/i });
    expect(
      within(bars)
        .getAllByRole("listitem")
        .map((row) => row.textContent),
    ).toEqual(["Item 10191", "Item 1020"]);
  });

  it("uses symbols when the live release has no patterns", async () => {
    const plain = listing(1);
    delete plain.pattern;
    const explained = explanation();
    delete explained.taste;
    fakeEngine({
      "GET /v1/recommendations": () =>
        answer([], {
          level: "related",
          items: [{ ...plain, reason: { type: "related" } }],
          trail: [{ ...plain, id: 7, interest: "liked" }, chosen(8), chosen(9)],
          explanation: explained,
        }),
    });
    open();
    expect(await screen.findByRole("heading", { level: 1, name: "Your picks" })).toBeVisible();
    const region = await finds();
    expect(region.querySelector(".dots")).toBeNull();
    expect(region.querySelector(".thumb svg")).not.toBeNull();
  });
});

describe("a closer look", () => {
  it("counts as one view and refreshes the finds only once closed", async () => {
    let asked = 0;
    const engine = fakeEngine({
      "GET /v1/recommendations": () => answer(++asked === 1 ? [1, 2] : [5, 6]),
    });
    open();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Item 2" }));
    const dialog = screen.getByRole("dialog", { name: "Item 2" });
    await waitFor(() => expect(engine.to("POST", "/v1/events")).toHaveLength(1));
    expect(engine.to("POST", "/v1/events")[0]?.body).toMatchObject({ itemId: 2, action: "view" });
    expect(asked).toBe(1);
    await user.click(within(dialog).getByRole("button", { name: "Close" }));
    await waitFor(async () => expect(names(await finds())).toEqual(["Item 5", "Item 6"]));
    expect(asked).toBe(2);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("can end in a like or a no", async () => {
    const engine = fakeEngine({ "GET /v1/recommendations": () => answer([1, 2]) });
    open();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Item 1" }));
    await user.click(
      within(screen.getByRole("dialog")).getByRole("button", { name: "Not for me" }),
    );
    await waitFor(() =>
      expect(engine.to("POST", "/v1/events").map((call) => call.body?.action)).toEqual([
        "view",
        "dismiss",
      ]),
    );
  });
});

describe("under the hood", () => {
  const show = () => userEvent.click(screen.getByRole("button", { name: "Under the hood" }));
  const panel = () => screen.getByRole("complementary", { name: "Under the hood" });

  it("tells newcomers what is going to happen", async () => {
    fakeEngine({});
    open();
    await screen.findByRole("button", { name: "Item 1" });
    await show();
    expect(panel()).toHaveTextContent("checked against all 5,000 listings");
    expect(within(panel()).queryByText("What if it knew less?")).not.toBeInTheDocument();
  });

  it("shows the numbers of the answer on screen", async () => {
    fakeEngine({
      "GET /v1/recommendations": () =>
        answer([], {
          items: [pick(1, { tastePlace: 113, rankedPlace: 2 }), pick(2, { rankedPlace: 5 })],
          trail: [chosen(103, "viewed"), chosen(102), chosen(101)],
        }),
    });
    open();
    await finds();
    await show();
    for (const text of [
      "You liked 2 and opened 1",
      "Compared with 5,000 listings",
      "12 ms",
      "under 1 ms",
      "Ranked 240 on 15 signals",
      "113th → 2nd",
      "200+ → 5th",
      "Your picks fall into 3 interests. Each gets a place.",
      "it matches your taste overall; it's a brand you chose before",
    ]) {
      expect(panel()).toHaveTextContent(text);
    }
  });

  it("marks steps that didn't run as skipped", async () => {
    const explained = explanation({
      sources: { match: null, group: 100, popular: 50, together: 130 },
      millis: { taste: null, compare: 3, rank: null },
      interests: [],
      signals: [],
    });
    delete explained.taste;
    fakeEngine({
      "GET /v1/recommendations": () =>
        answer([1], { level: "related", fallback: "models_unavailable", explanation: explained }),
    });
    open();
    await finds();
    await show();
    expect(within(panel()).getAllByText("skipped")).toHaveLength(2);
    expect(panel()).not.toHaveTextContent("Closest to your taste");
    expect(panel()).toHaveTextContent("The models are resting");
  });

  it("can show the same picks through a simpler method", async () => {
    const engine = fakeEngine({
      "GET /v1/recommendations": (call) =>
        call.query.get("method") === "matched" ? answer([7], { level: "matched" }) : answer([1]),
    });
    open();
    await finds();
    await show();
    expect(panel()).toHaveTextContent(
      "went on to like 24.0% of the time, before laying out the page",
    );
    await userEvent.click(within(panel()).getByRole("button", { name: "Taste only" }));
    await waitFor(async () => expect(names(await finds())).toEqual(["Item 7"]));
    expect(panel()).toHaveTextContent("went on to like 21.0% of the time");
    expect(engine.to("GET", "/v1/recommendations")).toHaveLength(2);
  });

  it("shows the same list again after comparing, until something is chosen", async () => {
    let asked = 0;
    fakeEngine({
      "GET /v1/recommendations": (call) => {
        asked += 1;
        const level = call.query.get("method") === "popular" ? "popular" : "ranked";
        return answer([asked], { level });
      },
    });
    open();
    await finds();
    await show();
    const user = userEvent.setup();
    await user.click(within(panel()).getByRole("button", { name: "Popular" }));
    await waitFor(async () => expect(names(await finds())).toEqual(["Item 2"]));
    expect(screen.getByText("Most popular")).toBeVisible();
    await user.click(within(panel()).getByRole("button", { name: "Everything" }));
    expect(names(await finds())).toEqual(["Item 1"]);
    expect(asked).toBe(2);
    await user.click(screen.getByRole("button", { name: "Like Item 1" }));
    await waitFor(async () => expect(names(await finds())).toEqual(["Item 3"]));
  });

  it("offers only what the live release can do", async () => {
    const testScores = { related: 0.068, popular: 0.0007 };
    fakeEngine({
      "GET /v1/recommendations": () =>
        answer([1], { level: "related", explanation: explanation({ testScores }) }),
    });
    open();
    await finds();
    await show();
    const methods = within(panel()).getByRole("group", { name: "Chosen by" });
    expect(
      within(methods)
        .getAllByRole("button")
        .map((button) => button.textContent),
    ).toEqual(["Shoppers like you", "Popular"]);
    expect(within(methods).getByRole("button", { pressed: true })).toHaveTextContent("Shoppers");
  });

  it("opens and closes from the keyboard", async () => {
    fakeEngine({ "GET /v1/recommendations": () => answer([1]) });
    open();
    await finds();
    await show();
    expect(within(panel()).getByRole("button", { name: "Close" })).toHaveFocus();
    await userEvent.keyboard("{Escape}");
    expect(screen.getByRole("button", { name: "Under the hood" })).toHaveFocus();
  });
});

it("explains itself when nothing can be loaded", async () => {
  let broken = true;
  fakeEngine({
    "GET /v1/recommendations": () => (broken ? new Refusal(503) : newcomer()),
    "GET /v1/starters": () => (broken ? new Refusal(503) : { items: [listing(1)], listings: 5000 }),
  });
  open();
  expect(await screen.findByText("Couldn't load the listings.")).toBeVisible();
  expect(await screen.findByText(/Couldn't load your finds/)).toBeVisible();
  broken = false;
  for (const button of screen.getAllByRole("button", { name: "Try again" })) {
    await userEvent.click(button);
  }
  expect(await screen.findByRole("button", { name: "Item 1" })).toBeVisible();
  expect(screen.queryByRole("button", { name: "Try again" })).not.toBeInTheDocument();
});

it("shows a plain page when something unexpected breaks", async () => {
  vi.spyOn(console, "error").mockImplementation(() => undefined);
  fakeEngine({ "GET /v1/recommendations": () => ({ ...answer([1]), items: null }) });
  open();
  expect(await screen.findByRole("heading", { name: "Something broke" })).toBeVisible();
});
