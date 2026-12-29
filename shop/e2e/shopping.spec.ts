import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";

const picks = (page: Page) =>
  page.getByRole("region", { name: /picked for you|popular right now/i });
const cards = (page: Page) => picks(page).getByRole("heading", { level: 3 });
const trail = (page: Page) => page.getByRole("list", { name: /your trail/i });

async function open(page: Page, path = "/") {
  await page.goto(path);
  await expect(cards(page).first()).toBeVisible();
}

test("looking at something changes what is picked", async ({ page }) => {
  await open(page);
  await expect(page.getByRole("heading", { name: "Popular right now" })).toBeVisible();
  const before = await cards(page).allTextContents();
  const name = before[2] ?? "";
  const browse = page.getByRole("region", { name: "Browse" }).getByRole("heading", { level: 3 });
  await expect(browse.first()).toBeVisible();
  const below = await browse.allTextContents();
  expect(below.slice(0, 8)).not.toEqual(before);

  await cards(page).nth(2).getByRole("link").click();
  await expect(page.getByRole("heading", { level: 1, name })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Picked for you" })).toBeVisible();
  await expect(trail(page).getByRole("listitem")).toHaveCount(1);

  const after = await cards(page).allTextContents();
  expect(after).not.toEqual(before);

  // The history lives in the engine, so it survives a reload.
  await page.reload();
  await expect(page.getByRole("heading", { name: "Picked for you" })).toBeVisible();
  await expect(trail(page)).toContainText(name);
});

test("likes last and clearing the trail forgets everything", async ({ page }) => {
  await open(page);
  const heart = picks(page).getByRole("button", { name: /^Like/ }).first();
  const label = (await heart.getAttribute("aria-label")) ?? "";
  await heart.click();
  await expect(page.getByRole("heading", { name: "Picked for you" })).toBeVisible();
  await page.reload();
  const browse = page.getByRole("region", { name: "Browse" });
  await expect(browse.getByRole("button", { name: label, exact: true }).first()).toHaveAttribute(
    "aria-pressed",
    "true",
  );
  await page.getByRole("button", { name: "Clear trail" }).click();
  await expect(page.getByRole("heading", { name: "Popular right now" })).toBeVisible();
  await expect(trail(page)).toHaveCount(0);
});

test("browsing can be filtered, sorted and continued", async ({ page }) => {
  await open(page);
  const browse = page.getByRole("region", { name: "Browse" });
  await page.getByLabel("Category").selectOption({ index: 1 });
  await page.getByLabel("Sort by").selectOption("price_low");
  await expect(page).toHaveURL(/category=.+sort=price_low/);
  await expect(browse.getByRole("heading", { level: 3 })).toHaveCount(24);
  await browse.getByRole("button", { name: "Show more" }).click();
  await expect(browse.getByRole("heading", { level: 3 })).toHaveCount(48);
  const prices = await browse.locator(".price").allTextContents();
  const amounts = prices.map((text) => Number(text.replace(/[$,]/g, "")));
  expect(amounts).toEqual([...amounts].sort((a, b) => a - b));

  await browse.getByRole("heading", { level: 3 }).nth(30).getByRole("link").click();
  await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
  await page.goBack();
  await expect(browse.getByRole("heading", { level: 3 })).toHaveCount(48);
});

test("going back returns to the same place, and a new visit starts at the top", async ({
  page,
}) => {
  const top = () => page.evaluate(() => Math.round(window.scrollY));
  await open(page);
  const browse = page.getByRole("region", { name: "Browse" });
  const target = browse.getByRole("heading", { level: 3 }).nth(12);
  await target.scrollIntoViewIfNeeded();
  const before = await top();
  expect(before).toBeGreaterThan(200);
  await target.getByRole("link").click();
  await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
  expect(await top()).toBe(0);
  await page.goBack();
  await expect.poll(top).toBeGreaterThan(200);

  await page.goto("/");
  await expect(cards(page).first()).toBeVisible();
  await expect(browse.getByRole("heading", { level: 3 }).first()).toBeVisible();
  expect(await top()).toBe(0);
});

test("everything works from the keyboard", async ({ page }) => {
  await open(page);
  await page.keyboard.press("Tab");
  await expect(page.getByRole("link", { name: "Skip to content" })).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.locator("main")).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(cards(page).first().getByRole("link")).toBeFocused();
  await page.keyboard.press("Tab");
  await page.keyboard.press("Space");
  await expect(trail(page).getByRole("listitem")).toHaveCount(1);
  await trail(page).getByRole("link").first().focus();
  await page.keyboard.press("Enter");
  await expect(page).toHaveURL(/\/item\/\d+/);
});

test("the shop explains itself when the engine can't be reached", async ({ page }) => {
  let down = true;
  await page.route("**/v1/**", (route) => (down ? route.abort() : route.fallback()));
  await page.goto("/");
  await expect(page.getByText("Couldn't load any picks.")).toBeVisible();
  await expect(page.getByText("Couldn't load the listings.")).toBeVisible();
  down = false;
  for (const button of await page.getByRole("button", { name: "Try again" }).all()) {
    await button.click();
  }
  await expect(cards(page).first()).toBeVisible();
  await expect(page.getByRole("button", { name: "Try again" })).toHaveCount(0);
});

test("no page breaks an accessibility rule", async ({ page }) => {
  await open(page);
  await cards(page).first().getByRole("link").click();
  await expect(page.getByRole("heading", { name: "Picked for you" })).toBeVisible();
  for (const path of [page.url(), "/", "/nowhere"]) {
    await page.goto(path);
    await expect(page.getByRole("heading").first()).toBeAttached();
    await page.waitForLoadState("networkidle");
    const { violations } = await new AxeBuilder({ page })
      .withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa", "best-practice"])
      .analyze();
    expect(violations.map((v) => `${path}: ${v.id} ${v.nodes[0]?.html ?? ""}`)).toEqual([]);
  }
});

test("nothing scrolls sideways and nothing is too small to tap", async ({ page }) => {
  await open(page);
  await cards(page).first().getByRole("link").click();
  await expect(page.getByRole("heading", { name: "Picked for you" })).toBeVisible();
  for (const path of [page.url(), "/"]) {
    for (const width of [320, 375, 768, 1024, 1440]) {
      await page.setViewportSize({ width, height: 900 });
      await open(page, path);
      const spill = await page.evaluate(
        () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
      );
      expect(spill, `${path} at ${width}px`).toBeLessThanOrEqual(0);
    }
    const small = await page.locator("button:visible, select:visible").evaluateAll((all) =>
      all
        .map((el) => ({ text: el.textContent, box: el.getBoundingClientRect() }))
        .filter(({ box }) => box.height < 44 || box.width < 44)
        .map(({ text }) => text),
    );
    expect(small).toEqual([]);
  }
});

test("picks don't move for people who prefer less motion", async ({ page }) => {
  await page.emulateMedia({ reducedMotion: "reduce" });
  await open(page);
  await picks(page).getByRole("button", { name: /^Like/ }).first().click();
  const fresh = picks(page).locator("[data-fresh]").first();
  await expect(fresh).toBeVisible();
  expect(await fresh.evaluate((el) => getComputedStyle(el).animationName)).toBe("none");
});
