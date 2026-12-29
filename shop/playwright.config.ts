import { defineConfig, devices } from "@playwright/test";

/** Runs against the whole system: CURIO_FAULTS_ENABLED=true docker compose up --build --wait */
export default defineConfig({
  testDir: "e2e",
  // The engine's faults and live release are shared, so tests that change them can't overlap.
  workers: 1,
  forbidOnly: Boolean(process.env.CI),
  retries: 0,
  reporter: process.env.CI ? [["list"], ["html", { open: "never" }]] : "list",
  use: {
    baseURL: process.env.CURIO_SHOP_URL ?? "http://localhost:3000",
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
  },
  projects: [
    {
      name: "desktop",
      use: { ...devices["Desktop Chrome"], viewport: { width: 1440, height: 900 } },
    },
    { name: "phone", use: { ...devices["Pixel 7"] }, testIgnore: /engine\.spec/ },
  ],
});
