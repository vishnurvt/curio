import { expect, test, type APIRequestContext } from "@playwright/test";

/** What a shopper sees while models break or get replaced. Needs CURIO_FAULTS_ENABLED=true. */
const ADMIN = process.env.CURIO_ADMIN_URL ?? "http://localhost:8081/actuator";

async function set(request: APIRequestContext, endpoint: string, data: object) {
  const reply = await request.post(`${ADMIN}/${endpoint}`, { data });
  expect(reply.status(), await reply.text()).toBe(200);
}

test.beforeEach(async ({ request, page }) => {
  // CI always turns this on, so there it must fail instead of being skipped.
  const faults = await request.get(`${ADMIN}/faults`);
  const off = !process.env.CI && !faults.ok();
  test.skip(off, "start the engine with CURIO_FAULTS_ENABLED=true to run this");
  await set(request, "faults", { step: "RANK", mode: "NONE" });
  await set(request, "releases", { version: "3-two-tower" });
  await set(request, "releases", { version: "4-ranker" });
  await page.goto("/");
  await page.getByRole("button", { name: /^Like/ }).first().click();
  await expect(page.getByText(/^Two-tower and ranker/)).toBeVisible();
});

test("a broken ranker costs quality, not the page", async ({ page, request }) => {
  await set(request, "faults", { step: "RANK", mode: "FAIL" });
  await page.reload();
  await expect(page.getByText(/simpler than usual/)).toBeVisible();
  await expect(page.getByRole("heading", { name: "Picked for you" })).toBeVisible();
  await expect(
    page.getByRole("region", { name: "Picked for you" }).getByRole("heading", { level: 3 }),
  ).toHaveCount(8);

  await set(request, "faults", { step: "RANK", mode: "NONE" });
  await expect(async () => {
    await page.reload();
    await expect(page.getByText(/^Two-tower and ranker/)).toBeVisible({ timeout: 1000 });
  }).toPass({ timeout: 30_000 });
});

test("rolling back shows on the next request", async ({ page, request }) => {
  await set(request, "releases", { version: "previous" });
  await page.reload();
  await expect(page.getByText(/^Two-tower ·/)).toBeVisible();
  await set(request, "releases", { version: "previous" });
  await page.reload();
  await expect(page.getByText(/^Two-tower and ranker/)).toBeVisible();
});
