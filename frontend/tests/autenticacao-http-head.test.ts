import { spawn, type ChildProcess } from "node:child_process";
import { existsSync } from "node:fs";
import { createServer } from "node:net";
import { fileURLToPath } from "node:url";

import { afterAll, beforeAll, describe, expect, it } from "vitest";

const RAIZ = fileURLToPath(new URL("..", import.meta.url));
const BUILD_DISPONIVEL = existsSync(`${RAIZ}.next/BUILD_ID`);
const COOKIE_TRANSACAO = "__Host-aph-transacao";
const CAMINHO_CSRF = "/api/profissional/auth/csrf";
const CAMINHO_CALLBACK = "/api/profissional/auth/callback?code=codigo-ficticio&state=state-ficticio";

let servidor: ChildProcess | undefined;
let base = "";

function portaLivre(): Promise<number> {
  return new Promise((resolver, rejeitar) => {
    const temporario = createServer();
    temporario.once("error", rejeitar);
    temporario.listen(0, "127.0.0.1", () => {
      const endereco = temporario.address();
      const porta = typeof endereco === "object" && endereco !== null ? endereco.port : 0;
      temporario.close(() => resolver(porta));
    });
  });
}

async function aguardarProntidao(url: string): Promise<void> {
  const limite = Date.now() + 60_000;
  while (Date.now() < limite) {
    try {
      await fetch(url, { method: "OPTIONS" });
      return;
    } catch {
      await new Promise((resolver) => setTimeout(resolver, 200));
    }
  }
  throw new Error("O servidor Next isolado não ficou pronto a tempo.");
}

describe.skipIf(!BUILD_DISPONIVEL)("HEAD contra um next start isolado", () => {
  beforeAll(async () => {
    const porta = await portaLivre();
    base = `http://127.0.0.1:${porta}`;
    servidor = spawn(
      process.execPath,
      ["node_modules/next/dist/bin/next", "start", "--hostname", "127.0.0.1", "--port", String(porta)],
      {
        cwd: RAIZ,
        stdio: "ignore",
        env: {
          PATH: process.env.PATH,
          NODE_ENV: "production",
          NEXT_TELEMETRY_DISABLED: "1",
          BFF_OIDC_ISSUER: "https://identidade.invalid/realms/pre-hospitalar",
          BFF_PUBLIC_ORIGIN: "https://painel.exemplo.test",
          BFF_OIDC_CLIENT_ID: "pre-hospitalar-bff",
          BFF_OIDC_CLIENT_SECRET: "segredo-ficticio-para-testes",
        },
      },
    );
    await aguardarProntidao(`${base}${CAMINHO_CSRF}`);
  }, 90_000);

  afterAll(async () => {
    if (servidor && servidor.exitCode === null) {
      const encerrado = new Promise((resolver) => servidor?.once("exit", resolver));
      servidor.kill("SIGTERM");
      await encerrado;
    }
  });

  it("GET /csrf continua emitindo contexto e cookie de transação", async () => {
    const resposta = await fetch(`${base}${CAMINHO_CSRF}`);

    expect(resposta.status).toBe(200);
    expect(resposta.headers.getSetCookie().some((cookie) => cookie.startsWith(`${COOKIE_TRANSACAO}=`))).toBe(true);
    expect(Object.keys((await resposta.json()) as object)).toEqual(["csrfToken"]);
  });

  it("HEAD /csrf responde 405 sem emitir cookie e mantém os cabeçalhos de segurança", async () => {
    const resposta = await fetch(`${base}${CAMINHO_CSRF}`, { method: "HEAD" });

    expect(resposta.status).toBe(405);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
    expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
    expect(resposta.headers.get("allow")).toBe("GET");
  });

  it("HEAD /callback com cookie de transação responde 405 sem executar o callback nem limpar cookies", async () => {
    const resposta = await fetch(`${base}${CAMINHO_CALLBACK}`, {
      method: "HEAD",
      headers: { cookie: `${COOKIE_TRANSACAO}=${"a".repeat(43)}` },
    });

    expect(resposta.status).toBe(405);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
  });

  it("GET /callback continua executando o fluxo e responde 400 para transação desconhecida", async () => {
    const resposta = await fetch(`${base}${CAMINHO_CALLBACK}`, {
      headers: { cookie: `${COOKIE_TRANSACAO}=${"a".repeat(43)}` },
    });

    expect(resposta.status).toBe(400);
  });

  it("HEAD /csrf não ocupa capacidade: contexto criado antes continua utilizável", async () => {
    const primeira = await fetch(`${base}${CAMINHO_CSRF}`);
    const cookie = (primeira.headers.getSetCookie()[0] ?? "").split(";")[0] ?? "";
    const { csrfToken } = (await primeira.json()) as { csrfToken: string };

    await fetch(`${base}${CAMINHO_CSRF}`, { method: "HEAD", headers: { cookie } });
    const repetida = await fetch(`${base}${CAMINHO_CSRF}`, { headers: { cookie } });

    expect(((await repetida.json()) as { csrfToken: string }).csrfToken).toBe(csrfToken);
    expect(repetida.headers.getSetCookie()).toEqual([]);
  });
});
