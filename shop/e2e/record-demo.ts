// Records the pictures used in the README: three searches, the finds, and a look under the hood.
//
//   node e2e/record-demo.ts <folder for the frames>
//
// It needs a running shop with real releases. ops/make_demo.py turns the frames into an animation.
import { mkdirSync, writeFileSync } from "node:fs";
import { chromium } from "@playwright/test";

const folder = process.argv[2] ?? "demo-frames";
const shop = process.env.CURIO_SHOP_URL ?? "http://localhost:3000";
/** Three interests that have nothing to do with each other. */
const searches = ["yashica", "warhammer 40k", "vintage pyrex"];
mkdirSync(folder, { recursive: true });

const browser = await chromium.launch();
const page = await browser.newPage({
  viewport: { width: 1280, height: 800 },
  colorScheme: "dark",
  deviceScaleFactor: 1,
});
const frames: { file: string; seconds: number }[] = [];
async function frame(seconds: number) {
  const file = `${String(frames.length).padStart(2, "0")}.png`;
  await page.screenshot({ path: `${folder}/${file}`, caret: "initial" });
  frames.push({ file, seconds });
}
/** Long enough for everything to have settled. */
const settle = () => page.waitForTimeout(900);

const box = page.getByRole("searchbox");
const options = page.locator(".option .cover");
await page.goto(shop);
await options.first().waitFor();
await settle();
await frame(1.8);

for (const words of searches) {
  // A few letters at a time, the way it looks when somebody types.
  for (const part of [words.slice(0, 3), words]) {
    await box.fill(part);
    await page.getByText(`for “${part}”`).waitFor();
    await settle();
    await frame(part === words ? 1.1 : 0.4);
  }
  await options.first().click();
  await box.fill("");
  await settle();
  if (words !== searches.at(-1)) await frame(1);
}

const hood = page.getByRole("complementary", { name: "Under the hood" });
await page.locator(".lead").waitFor();
await settle();
await frame(3.2);
await page.getByRole("button", { name: "Under the hood" }).click();
await page.waitForTimeout(1500);
await frame(3.6);
await hood.evaluate((panel) => panel.scrollTo(0, panel.scrollHeight));
await settle();
await frame(3);
await hood.getByRole("button", { name: "Popular", exact: true }).click();
await page.getByRole("heading", { name: "Popular right now" }).waitFor();
await settle();
await frame(2.6);
await hood.getByRole("button", { name: "Everything" }).click();
await page.getByRole("heading", { name: "Found for you" }).waitFor();
await settle();
await frame(1.6);

writeFileSync(`${folder}/frames.json`, JSON.stringify(frames));
await browser.close();
