import { afterAll, beforeAll, describe, expect, it } from "vitest";

import { CAMINHO_PREPARACAO_LOGIN, cookiePerfil, novoMarcador } from "./helpers/perfil-http";
import { iniciarServidorNext, type ServidorNext } from "./helpers/servidor-next";

const COOKIE_TRANSACAO = "__Host-aph-transacao";
const CAMINHO_CSRF = "/api/profissional/auth/csrf";
const CAMINHO_CALLBACK = "/api/profissional/auth/callback?code=codigo-ficticio&state=state-ficticio";
const CAMINHO_OCORRENCIAS = "/api/profissional/ocorrencias?page=0&size=20";
const COOKIE_SESSAO = "__Host-aph-sessao";

let servidor: ServidorNext | undefined;
let base = "";

describe("HEAD contra um next start isolado", () => {
  beforeAll(async () => {
    servidor = await iniciarServidorNext({
      BFF_OIDC_ISSUER: "https://identidade.invalid/realms/pre-hospitalar",
      BFF_PUBLIC_ORIGIN: "https://painel.exemplo.test",
      BFF_OIDC_CLIENT_ID: "pre-hospitalar-bff",
      BFF_OIDC_CLIENT_SECRET: "segredo-ficticio-para-testes",
    });
    base = servidor.base;
  }, 90_000);

  afterAll(async () => {
    await servidor?.encerrar();
  });

  it("GET /csrf?finalidade=login emite contexto e cookie de transação; sem finalidade e sem sessão responde 401 sem cookie", async () => {
    const perfil = cookiePerfil(novoMarcador());
    const semFinalidade = await fetch(`${base}${CAMINHO_CSRF}`, { headers: { cookie: perfil } });
    const resposta = await fetch(`${base}${CAMINHO_PREPARACAO_LOGIN}`, { headers: { cookie: perfil } });

    expect(semFinalidade.status).toBe(401);
    expect(semFinalidade.headers.getSetCookie()).toEqual([]);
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
    const perfil = cookiePerfil(novoMarcador());
    const primeira = await fetch(`${base}${CAMINHO_PREPARACAO_LOGIN}`, { headers: { cookie: perfil } });
    const cookie = `${perfil}; ${(primeira.headers.getSetCookie()[0] ?? "").split(";")[0] ?? ""}`;
    const { csrfToken } = (await primeira.json()) as { csrfToken: string };

    await fetch(`${base}${CAMINHO_PREPARACAO_LOGIN}`, { method: "HEAD", headers: { cookie } });
    const repetida = await fetch(`${base}${CAMINHO_PREPARACAO_LOGIN}`, { headers: { cookie } });

    expect(((await repetida.json()) as { csrfToken: string }).csrfToken).toBe(csrfToken);
    expect(repetida.headers.getSetCookie()).toEqual([]);
  });

  it("HEAD /ocorrencias responde 405 sem emitir cookie e com cabeçalhos de segurança", async () => {
    const resposta = await fetch(`${base}${CAMINHO_OCORRENCIAS}`, {
      method: "HEAD",
      headers: { cookie: `${COOKIE_SESSAO}=${"a".repeat(43)}` },
    });

    expect(resposta.status).toBe(405);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.get("allow")).toBe("GET");
  });

  it("GET /ocorrencias exige sessão profissional e não aceita Bearer do navegador", async () => {
    const semSessao = await fetch(`${base}${CAMINHO_OCORRENCIAS}`, {
      headers: { authorization: "Bearer token-forjado-pelo-navegador" },
    });
    const sessaoForjada = await fetch(`${base}${CAMINHO_OCORRENCIAS}`, {
      headers: { cookie: `${COOKIE_SESSAO}=${"a".repeat(43)}` },
    });

    expect(semSessao.status).toBe(401);
    expect(semSessao.headers.get("cache-control")).toBe("no-store");
    expect(await semSessao.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    expect(sessaoForjada.status).toBe(401);
    expect(sessaoForjada.headers.getSetCookie()).toEqual([]);
  });
});
