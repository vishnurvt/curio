// Records the pictures used in the README: a short walk through the shop, one frame per step.
//
//   node e2e/record-demo.ts <folder for the frames>
//
// It needs a running shop with real releases. ops/make_demo.py turns the frames into an animation.
import { mkdirSync, writeFileSync } from "node:fs";
import { chromium } from "@playwright/test";

const folder = process.argv[2] ?? "demo-frames";
const shop = process.env.CURIO_SHOP_URL ?? "http://localhost:3000";
// Three different interests: a camera, building toys, and vintage kitchen things.
const visits = [
  { category: "vintage-electronics", title: /yashica|camera|minolta/i },
  { category: "toys-building-toys", title: /lego/i },
  { category: "vintage-serving", title: /pyrex|teacup|bowl|glass/i },
];
mkdirSync(folder, { recursive: true });

const browser = await chromium.launch();
const page = await browser.newPage({
  viewport: { width: 1200, height: 750 },
  colorScheme: "dark",
  deviceScaleFactor: 1,
});
const frames: { file: string; seconds: number }[] = [];
async function frame(seconds: number) {
  const file = `${String(frames.length).padStart(2, "0")}.png`;
  await page.screenshot({ path: `${folder}/${file}` });
  frames.push({ file, seconds });
}

const picks = page.getByRole("region", { name: /picked for you|popular right now/i });
await page.goto(shop);
await picks.getByRole("heading", { level: 3 }).first().waitFor();
await page.waitForTimeout(500);
await frame(2);

for (const { category, title } of visits) {
  await page.goto(`${shop}/?category=${category}`);
  const browse = page.getByRole("region", { name: "Browse" });
  const card = browse.getByRole("heading", { level: 3, name: title }).first();
  await card.waitFor();
  await browse.evaluate((region) => region.scrollIntoView());
  await card.getByRole("link").hover();
  await page.waitForTimeout(400);
  await frame(1.6);
  await card.getByRole("link").click();
  await page.getByRole("heading", { level: 1 }).waitFor();
  await page.waitForTimeout(700);
  await frame(2.2);
  await page.goto(shop);
  await page.getByRole("heading", { name: "Picked for you" }).waitFor();
  await page.waitForTimeout(700);
  await frame(3);
}
writeFileSync(`${folder}/frames.json`, JSON.stringify(frames));
await browser.close();
