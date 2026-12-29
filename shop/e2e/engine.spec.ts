import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

/** What a shopper sees while models break or get replaced. Needs CURIO_FAULTS_ENABLED=true. */
const ADMIN = process.env.CURIO_ADMIN_URL ?? "http://localhost:8081/actuator";

const finds = (page: Page) => page.getByRole("region", { name: "Found for you" });
const hood = (page: Page) => page.getByRole("complementary", { name: "Under the hood" });

async function set(request: APIRequestContext, endpoint: string, data: object) {
  const reply = await request.post(`${ADMIN}/${endpoint}`, { data });
  expect(reply.status(), await reply.text()).toBe(200);
}

async function lookUnderTheHood(page: Page) {
  await page.reload();
  await page.getByRole("button", { name: "Under the hood" }).click();
}

test.beforeEach(async ({ request, page }) => {
  // CI always turns this on, so there it must fail instead of being skipped.
  const faults = await request.get(`${ADMIN}/faults`);
  const off = !process.env.CI && !faults.ok();
  test.skip(off, "start the engine with CURIO_FAULTS_ENABLED=true to run this");
  await set(request, "faults", { step: "RANK", mode: "NONE" });
  await set(request, "releases", { version: "2-collaborative" });
  await set(request, "releases", { version: "4-ranker" });
  await page.goto("/");
  for (const i of [0, 3, 6]) await page.locator(".option .cover").nth(i).click();
  await expect(finds(page)).toBeVisible();
});

test("a broken ranker costs quality, not the page", async ({ page, request }) => {
  await set(request, "faults", { step: "RANK", mode: "FAIL" });
  await lookUnderTheHood(page);
  await expect(finds(page).getByText(/simpler than usual/)).toBeVisible();
  await expect(finds(page).getByRole("heading", { level: 3 })).toHaveCount(9);
  await expect(hood(page).getByText("skipped")).toHaveCount(1);

  await set(request, "faults", { step: "RANK", mode: "NONE" });
  await expect(async () => {
    await lookUnderTheHood(page);
    await expect(hood(page)).toContainText("on 15 signals", { timeout: 1000 });
  }).toPass({ timeout: 30_000 });
});

test("rolling back to a release without patterns shows on the next request", async ({
  page,
  request,
}) => {
  await set(request, "releases", { version: "previous" });
  await lookUnderTheHood(page);
  await expect(page.getByRole("heading", { level: 1, name: "Your picks" })).toBeVisible();
  await expect(finds(page).getByRole("heading", { level: 3 })).toHaveCount(9);
  await expect(page.locator(".dots")).toHaveCount(0);
  await expect(hood(page).getByRole("group", { name: "Chosen by" })).toBeVisible();
  await set(request, "releases", { version: "previous" });
  await lookUnderTheHood(page);
  await expect(hood(page)).toContainText("on 15 signals");
});
