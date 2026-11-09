import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

import { describe, expect, it } from "vitest";

const DIRETORIO_AUTENTICACAO = join(__dirname, "..", "src", "lib", "autenticacao");
const MODULOS = readdirSync(DIRETORIO_AUTENTICACAO).filter((arquivo) => arquivo.endsWith(".ts"));

describe("barreira server-only dos módulos de autenticação", () => {
  it("encontra os módulos de autenticação existentes", () => {
    expect(MODULOS.sort()).toEqual([
      "armazenamento.ts",
      "configuracao.ts",
      "cookies.ts",
      "csrf.ts",
      "handlers.ts",
      "oidc.ts",
      "producao.ts",
      "renovacao.ts",
      "respostas.ts",
      "sessao.ts",
    ]);
  });

  it.each(MODULOS)("%s declara import \"server-only\" como primeira instrução", (modulo) => {
    const fonte = readFileSync(join(DIRETORIO_AUTENTICACAO, modulo), "utf8");

    expect(fonte.startsWith('import "server-only";\n')).toBe(true);
  });

  it("mantém o handler de consulta profissional exclusivo do servidor", () => {
    const fonte = readFileSync(join(__dirname, "..", "src", "lib", "ocorrencias", "consulta-profissional-handler.ts"), "utf8");

    expect(fonte.startsWith('import "server-only";\n')).toBe(true);
  });
});
