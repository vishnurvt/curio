import { describe, expect, it, vi } from "vitest";
import { Api, ApiError } from "../src/lib/api";
import { because, facts, price } from "../src/lib/format";
import { visitorId } from "../src/lib/visitor";
import { fakeEngine, listing, Refusal } from "./engine";

describe("wording", () => {
  it("shows cents only when there are any", () => {
    expect(price(12)).toBe("$12");
    expect(price(12.5)).toBe("$12.50");
    expect(price(1200)).toBe("$1,200");
  });

  it("leaves out missing facts", () => {
    expect(facts(listing(1))).toBe("Acme · Good");
    const unbranded = listing(1);
    delete unbranded.brand;
    expect(facts(unbranded)).toBe("Good");
  });

  it("never claims a link to an item the engine didn't name", () => {
    expect(because({ type: "similar", itemId: 4, itemName: "Red kite" })).toBe(
      "Similar to Red kite",
    );
    expect(because({ type: "similar" })).toBeNull();
    expect(because({ type: "popular" })).toBeNull();
  });
});

describe("visitor id", () => {
  it("stays the same between visits", () => {
    expect(visitorId()).toBe(visitorId());
  });

  it("replaces a damaged id", () => {
    localStorage.setItem("curio.visitor", "oops");
    expect(visitorId()).toMatch(/^[0-9a-f-]{36}$/);
  });

  it("works when storage is blocked", () => {
    vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new Error("blocked");
    });
    expect(visitorId()).toMatch(/^[0-9a-f-]{36}$/);
  });
});

describe("recording an event", () => {
  it("retries once with the same event id", async () => {
    let tries = 0;
    const engine = fakeEngine({
      "POST /v1/events": () => (++tries === 1 ? new Refusal(503) : {}),
    });
    await new Api("me").record(7, "view", 0);
    const sent = engine.to("POST", "/v1/events").map((call) => call.body?.eventId);
    expect(sent).toHaveLength(2);
    expect(sent[0]).toBe(sent[1]);
  });

  it("doesn't retry something the engine refused", async () => {
    const engine = fakeEngine({ "POST /v1/events": () => new Refusal(404) });
    await expect(new Api("me").record(7, "view", 0)).rejects.toBeInstanceOf(ApiError);
    expect(engine.to("POST", "/v1/events")).toHaveLength(1);
  });
});
