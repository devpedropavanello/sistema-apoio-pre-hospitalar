import { fileURLToPath } from "node:url";

import { configDefaults, defineConfig } from "vitest/config";

const serverOnlyVazio = fileURLToPath(new URL("./tests/helpers/server-only-vazio.ts", import.meta.url));

export default defineConfig({
  test: {
    projects: [
      {
        test: {
          name: "bff",
          environment: "node",
          alias: { "server-only": serverOnlyVazio },
          include: ["tests/**/*.test.ts"],
          exclude: [...configDefaults.exclude, "tests/http/**"],
        },
      },
      {
        test: {
          name: "componentes",
          environment: "jsdom",
          include: ["tests/**/*.test.tsx"],
        },
      },
    ],
  },
});
