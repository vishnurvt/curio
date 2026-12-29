import { describe, expect, it, vi } from "vitest";
import { Api, ApiError } from "../src/lib/api";
import { because, facts, millis, nth, price, shared } from "../src/lib/format";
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
      "Because of Red kite",
    );
    expect(because({ type: "related", itemId: 4, itemName: "Red kite" })).toBe(
      "Often seen with Red kite",
    );
    expect(because({ type: "similar" })).toBe("Fits your taste overall");
    expect(because({ type: "popular" })).toBe("Popular with everybody");
  });

  it("counts places the way people do", () => {
    expect([1, 2, 3, 4, 11, 12, 13, 21, 1113].map(nth)).toEqual([
      "1st",
      "2nd",
      "3rd",
      "4th",
      "11th",
      "12th",
      "13th",
      "21st",
      "1,113th",
    ]);
  });

  it("doesn't claim that something took no time", () => {
    expect(millis(0.04)).toBe("under 1 ms");
    expect(millis(12.6)).toBe("13 ms");
  });
});

describe("shared dots", () => {
  it("are big in both patterns", () => {
    expect([...shared([90, 90, 10, 0], [80, 10, 90, 50])]).toEqual([0]);
  });

  it("are the ten strongest at most", () => {
    const taste = Array.from({ length: 64 }, (_, i) => 36 + i);
    const lit = shared(taste, taste);
    expect(lit.size).toBe(10);
    expect(Math.min(...lit)).toBe(54);
  });

  it("need two patterns", () => {
    expect(shared(undefined, [90]).size).toBe(0);
    expect(shared([90], undefined).size).toBe(0);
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
