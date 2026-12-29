import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";

const engine = process.env.CURIO_ENGINE_URL ?? "http://localhost:8080";

export default defineConfig({
  plugins: [react()],
  server: { port: 5173, proxy: { "/v1": engine } },
  preview: { port: 4173, proxy: { "/v1": engine } },
  test: {
    environment: "jsdom",
    include: ["tests/**/*.test.{ts,tsx}"],
    setupFiles: ["tests/setup.ts"],
    restoreMocks: true,
  },
});
