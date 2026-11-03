import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    // Ambiente padrão: node (BFF). Testes de componentes declaram `// @vitest-environment jsdom`.
    environment: "node",
    include: ["tests/**/*.test.{ts,tsx}"],
  },
});
