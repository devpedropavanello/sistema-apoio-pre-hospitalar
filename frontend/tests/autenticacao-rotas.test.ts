import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";
import { fileURLToPath } from "node:url";

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const RAIZ = fileURLToPath(new URL("..", import.meta.url));
const VARIAVEIS = [
  "BFF_OIDC_ISSUER",
  "BFF_PUBLIC_ORIGIN",
  "BFF_OIDC_CLIENT_ID",
  "BFF_OIDC_CLIENT_SECRET",
  "BFF_OIDC_MINIMUM_ACR",
] as const;

const ROTAS = {
  csrf: "../src/app/api/profissional/auth/csrf/route",
  login: "../src/app/api/profissional/auth/login/route",
  callback: "../src/app/api/profissional/auth/callback/route",
  sessao: "../src/app/api/profissional/auth/sessao/route",
  ocorrencias: "../src/app/api/profissional/ocorrencias/route",
} as const;

function listarArquivos(diretorio: string): string[] {
  return readdirSync(diretorio).flatMap((nome) => {
    const caminho = join(diretorio, nome);
    return statSync(caminho).isDirectory() ? listarArquivos(caminho) : [caminho];
  });
}

beforeEach(() => {
  for (const nome of VARIAVEIS) {
    vi.stubEnv(nome, undefined as unknown as string);
    delete process.env[nome];
  }
  vi.resetModules();
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
  delete (globalThis as Record<symbol, unknown>)[Symbol.for("prehospitalar.autenticacao.servico-sessoes")];
});

describe("rotas profissionais de autenticação", () => {
  it("expõe apenas os métodos autorizados em cada rota e força renderização dinâmica", async () => {
    const csrf = await import(ROTAS.csrf);
    const login = await import(ROTAS.login);
    const callback = await import(ROTAS.callback);
    const sessao = await import(ROTAS.sessao);
    const ocorrencias = await import(ROTAS.ocorrencias);

    const metodos = (modulo: Record<string, unknown>) =>
      Object.keys(modulo)
        .filter((chave) => /^[A-Z]+$/.test(chave))
        .sort();

    expect(metodos(csrf)).toEqual(["GET", "HEAD"]);
    expect(metodos(login)).toEqual(["POST"]);
    expect(metodos(callback)).toEqual(["GET", "HEAD"]);
    expect(metodos(sessao)).toEqual(["GET"]);
    expect(metodos(ocorrencias)).toEqual(["GET", "HEAD"]);
    for (const modulo of [csrf, login, callback, sessao, ocorrencias]) {
      expect(modulo.dynamic).toBe("force-dynamic");
    }
  });

  it("cria somente a rota de listagem de ocorrências além das rotas de autenticação", () => {
    const rotas = listarArquivos(join(RAIZ, "src/app/api/profissional"))
      .map((arquivo) => relative(join(RAIZ, "src/app/api/profissional"), arquivo))
      .sort();

    expect(rotas).toEqual([
      "auth/callback/route.ts",
      "auth/csrf/route.ts",
      "auth/login/route.ts",
      "auth/sessao/route.ts",
      "ocorrencias/route.ts",
    ]);
  });

  it("importa os módulos sem variáveis BFF_OIDC_* e sem realizar requisições", async () => {
    const fetchEspiao = vi.spyOn(globalThis, "fetch");

    await Promise.all(Object.values(ROTAS).map((rota) => import(rota)));

    expect(fetchEspiao).not.toHaveBeenCalled();
  });

  it("responde 503 sem configuração e não consulta o provedor", async () => {
    const fetchEspiao = vi.spyOn(globalThis, "fetch");
    const csrf = await import(ROTAS.csrf);
    const login = await import(ROTAS.login);
    const callback = await import(ROTAS.callback);

    const respostas = [
      await csrf.GET(new Request("https://painel.exemplo.test/api/profissional/auth/csrf")),
      await login.POST(
        new Request("https://painel.exemplo.test/api/profissional/auth/login", {
          method: "POST",
          headers: { origin: "https://painel.exemplo.test" },
        }),
      ),
      await callback.GET(new Request("https://painel.exemplo.test/api/profissional/auth/callback?code=a&state=b")),
    ] as Response[];

    for (const resposta of respostas) {
      expect(resposta.status).toBe(503);
      expect(resposta.headers.get("cache-control")).toBe("no-store");
      expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    }
    expect(fetchEspiao).not.toHaveBeenCalled();
  });

  it("responde 401 à consulta de sessão sem configuração e sem cookie", async () => {
    const sessao = await import(ROTAS.sessao);

    const resposta = (await sessao.GET(
      new Request("https://painel.exemplo.test/api/profissional/auth/sessao"),
    )) as Response;

    expect(resposta.status).toBe(401);
  });

  it("responde 401 à consulta de ocorrências sem configuração e sem cookie, sem realizar requisições", async () => {
    const fetchEspiao = vi.spyOn(globalThis, "fetch");
    const ocorrencias = await import(ROTAS.ocorrencias);

    const resposta = (await ocorrencias.GET(
      new Request("https://painel.exemplo.test/api/profissional/ocorrencias"),
    )) as Response;

    expect(resposta.status).toBe(401);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(fetchEspiao).not.toHaveBeenCalled();
  });

  it("não envia segredos nem variáveis BFF_* ao cliente", () => {
    const arquivos = listarArquivos(join(RAIZ, "src")).filter((arquivo) => /\.(ts|tsx)$/.test(arquivo));
    const clientes = arquivos.filter((arquivo) => /^\s*["']use client["']/m.test(readFileSync(arquivo, "utf8")));

    for (const arquivo of clientes) {
      const conteudo = readFileSync(arquivo, "utf8");
      expect(conteudo, arquivo).not.toMatch(/autenticacao|BFF_OIDC|BFF_PUBLIC_ORIGIN/);
    }
    for (const arquivo of arquivos) {
      expect(readFileSync(arquivo, "utf8"), arquivo).not.toMatch(/NEXT_PUBLIC_\w*(OIDC|SECRET|BFF)/);
    }
    const modulosServidor = arquivos.filter((arquivo) => arquivo.includes(join("src", "lib", "autenticacao")));
    for (const arquivo of modulosServidor) {
      expect(readFileSync(arquivo, "utf8"), arquivo).toMatch(/^import "server-only";/);
    }
  });
});
