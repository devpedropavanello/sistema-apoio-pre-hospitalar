import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    name: "http",
    environment: "node",
    include: ["tests/http/**/*.test.ts"],
    fileParallelism: false,
    hookTimeout: 120_000,
    testTimeout: 60_000,
  },
});
