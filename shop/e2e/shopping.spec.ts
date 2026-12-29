import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";

const finds = (page: Page) => page.getByRole("region", { name: "Found for you" });
const titles = (page: Page) => finds(page).getByRole("heading", { level: 3 });
const options = (page: Page) => page.locator(".option .cover");
const taste = (page: Page) => page.getByRole("list", { name: "What you chose, newest first" });
const hood = (page: Page) => page.getByRole("complementary", { name: "Under the hood" });

async function open(page: Page) {
  await page.goto("/");
  await expect(options(page).first()).toBeVisible();
}

/** Three starters that have little to do with each other. */
async function pickThree(page: Page) {
  await open(page);
  for (const i of [0, 3, 6]) await options(page).nth(i).click();
  await expect(finds(page)).toBeVisible();
}

test("three picks turn into finds that explain themselves", async ({ page }) => {
  await open(page);
  await expect(page.getByText(/Find three things you like/)).toBeVisible();
  const picked: string[] = [];
  for (const i of [0, 3, 6]) {
    picked.push((await options(page).nth(i).textContent()) ?? "");
    await options(page).nth(i).click();
  }
  await expect(titles(page)).toHaveCount(9);
  await expect(taste(page).getByRole("listitem")).toHaveCount(3);
  await expect(finds(page).getByText("Best find")).toHaveCount(1);
  for (const title of await titles(page).allTextContents()) expect(title).not.toBe("");

  // Every one of the three interests is on the page, and the panel says how many of each.
  await page.getByRole("button", { name: "Under the hood" }).click();
  await expect(hood(page)).toContainText("You liked 3");
  const places = hood(page)
    .getByRole("listitem")
    .filter({ hasText: /^Laid out/ })
    .locator("dd");
  const counts = (await places.allTextContents()).map(Number);
  expect(counts.reduce((a, b) => a + b, 0)).toBe(9);
  expect(Math.min(...counts)).toBeGreaterThan(0);

  // The history lives in the engine, so it survives a reload.
  await page.reload();
  await expect(taste(page).getByRole("listitem")).toHaveCount(3);
  for (const name of picked) {
    await expect(taste(page).getByRole("button", { name: `Remove ${name}` })).toBeVisible();
  }
});

test("a search leads to finds", async ({ page }) => {
  await open(page);
  const box = page.getByRole("searchbox");
  for (const words of ["camera", "brooch", "puzzle"]) {
    await box.fill(words);
    await expect(page.getByText(new RegExp(`match(es)? for “${words}”`))).toBeVisible();
    await options(page).first().click();
  }
  await expect(titles(page)).toHaveCount(9);
  await expect(box).toHaveValue("");

  await box.fill("camera strap for my teapot");
  await expect(page.getByText(/^Nothing matches/)).toBeVisible();
  await box.fill("");
  await expect(titles(page)).toHaveCount(9);
});

test("likes, dislikes and removals change the finds", async ({ page }) => {
  await pickThree(page);
  const unwanted = (await titles(page).first().textContent()) ?? "";
  const card = finds(page).locator("[data-id]").first();
  const id = await card.getAttribute("data-id");
  await card.getByRole("button", { name: `Not for me: ${unwanted}` }).click();
  await expect(finds(page).locator(`[data-id="${id}"]`)).toHaveCount(0);
  await expect(taste(page).getByRole("listitem")).toHaveCount(3);

  await finds(page).getByRole("button", { name: /^Like/ }).nth(1).click();
  await expect(taste(page).getByRole("listitem")).toHaveCount(4);
  await taste(page)
    .getByRole("button", { name: /^Remove/ })
    .first()
    .click();
  await expect(taste(page).getByRole("listitem")).toHaveCount(3);
  await page.reload();
  await expect(taste(page).getByRole("listitem")).toHaveCount(3);
  await expect(finds(page).locator(`[data-id="${id}"]`)).toHaveCount(0);

  await page.getByRole("button", { name: "Start over" }).click();
  await expect(page.getByRole("heading", { name: "What are you into?" })).toBeVisible();
  await page.reload();
  await expect(page.getByText(/Find three things you like/)).toBeVisible();
});

test("opening a find counts as interest once it is closed", async ({ page }) => {
  await pickThree(page);
  const name = (await titles(page).first().textContent()) ?? "";
  await titles(page).first().getByRole("button").click();
  const dialog = page.getByRole("dialog", { name });
  await expect(dialog).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(dialog).toHaveCount(0);
  await expect(taste(page).getByRole("listitem")).toHaveCount(4);
  await expect(taste(page).locator('[data-interest="viewed"]')).toHaveCount(1);
});

test("simpler methods really answer differently", async ({ page }) => {
  await pickThree(page);
  await page.getByRole("button", { name: "Under the hood" }).click();
  await expect(hood(page)).toContainText(/Ranked \d+ on 15 signals/);
  const everything = await titles(page).allTextContents();
  await hood(page).getByRole("button", { name: "Shoppers like you" }).click();
  await expect(hood(page)).toContainText("Asked what similar shoppers looked at");
  await expect(hood(page).getByText("skipped")).toHaveCount(2);
  expect(await titles(page).allTextContents()).not.toEqual(everything);
  await hood(page).getByRole("button", { name: "Popular", exact: true }).click();
  await expect(page.getByRole("heading", { name: "Popular right now" })).toBeVisible();
  await hood(page).getByRole("button", { name: "Everything" }).click();
  await expect(titles(page)).toHaveText(everything);
});

test("everything works from the keyboard", async ({ page }) => {
  await open(page);
  await page.locator("body").focus();
  await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
  await page.keyboard.press("Tab");
  await page.getByRole("link", { name: "Skip to content" }).focus();
  await page.keyboard.press("Enter");
  await expect(page.locator("main")).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(page.getByRole("searchbox")).toBeFocused();
  await page.keyboard.press("Tab");
  for (let i = 0; i < 3; i++) {
    await expect(options(page).nth(i)).toBeFocused();
    await page.keyboard.press("Space");
    // The new circle comes before the cards, so the focus stays on the card.
    if (i < 2) await page.keyboard.press("Tab");
  }
  // The card is gone now. The keyboard goes on from the finds, not from the top of the page.
  await expect(page.getByRole("heading", { name: "Found for you" })).toBeFocused();
  await titles(page).first().getByRole("button").focus();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).toHaveCount(0);

  await page.getByRole("button", { name: "Under the hood" }).focus();
  await page.keyboard.press("Enter");
  await expect(hood(page).getByRole("button", { name: "Close" })).toBeFocused();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("button", { name: "Under the hood" })).toBeFocused();
});

test("the shop explains itself when the engine can't be reached", async ({ page }) => {
  let down = true;
  await page.route("**/v1/**", (route) => (down ? route.abort() : route.fallback()));
  await page.goto("/");
  await expect(page.getByText("Couldn't load the listings.")).toBeVisible();
  await expect(page.getByText("Couldn't load your finds.")).toBeVisible();
  down = false;
  for (const button of await page.getByRole("button", { name: "Try again" }).all()) {
    await button.click();
  }
  await expect(options(page).first()).toBeVisible();
  await expect(page.getByRole("button", { name: "Try again" })).toHaveCount(0);
});

/** Every state the page can be in, one after the other. */
const STATES: [string, (page: Page) => Promise<unknown>][] = [
  ["start", (page) => page.waitForLoadState("networkidle")],
  ["start with the panel", (page) => page.getByRole("button", { name: "Under the hood" }).click()],
  [
    "search",
    async (page) => {
      await page.keyboard.press("Escape");
      await page.getByRole("searchbox").fill("camera");
      await page.getByText(/for “camera”/).waitFor();
    },
  ],
  ["finds", (page) => pickThree(page)],
  ["finds with the panel", (page) => page.getByRole("button", { name: "Under the hood" }).click()],
  [
    "a closer look",
    async (page) => {
      await page.keyboard.press("Escape");
      await titles(page).first().getByRole("button").click();
      await page.getByRole("dialog").waitFor();
    },
  ],
];

test("no state breaks an accessibility rule", async ({ page }) => {
  // Colours in the middle of a fade can't be judged.
  await page.emulateMedia({ reducedMotion: "reduce" });
  await open(page);
  for (const [name, reach] of STATES) {
    await reach(page);
    const { violations } = await new AxeBuilder({ page })
      .withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa", "best-practice"])
      .analyze();
    expect(violations.map((v) => `${name}: ${v.id} ${v.nodes[0]?.html ?? ""}`)).toEqual([]);
  }
});

test("nothing scrolls sideways and nothing is too small to tap", async ({ page }) => {
  await page.emulateMedia({ reducedMotion: "reduce" });
  await open(page);
  for (const [name, reach] of STATES) {
    await reach(page);
    for (const width of [320, 375, 768, 1024, 1440]) {
      await page.setViewportSize({ width, height: 900 });
      const { spill, small } = await page.evaluate(() => ({
        spill: [document.documentElement, ...document.querySelectorAll("dialog, .hood[data-open]")]
          .map((box) => box.scrollWidth - box.clientWidth)
          .reduce((a, b) => Math.max(a, b)),
        small: [...document.querySelectorAll("button, input")]
          .filter((el) => el.checkVisibility({ visibilityProperty: true }))
          .map((el) => {
            // A card's title fills its whole card.
            const target = el.matches(".cover") ? el.closest(".card") : el;
            return { text: el.textContent, box: (target ?? el).getBoundingClientRect() };
          })
          .filter(({ box }) => box.height < 44 || box.width < 44)
          .map(({ text }) => text),
      }));
      expect(spill, `${name} at ${width}px`).toBeLessThanOrEqual(0);
      expect(small, `${name} at ${width}px`).toEqual([]);
    }
  }
});

test("nothing moves for people who prefer less motion", async ({ page }) => {
  await page.emulateMedia({ reducedMotion: "reduce" });
  await pickThree(page);
  await finds(page).getByRole("button", { name: /^Like/ }).nth(1).click();
  await expect(taste(page).getByRole("listitem")).toHaveCount(4);
  await page.getByRole("button", { name: "Under the hood" }).click();
  expect(await page.evaluate(() => document.getAnimations().length)).toBe(0);
});
