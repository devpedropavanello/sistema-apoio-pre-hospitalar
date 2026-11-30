import { afterAll, beforeAll, describe, expect, it } from "vitest";

import { iniciarUpstream, responderJson, type UpstreamDescartavel } from "../helpers/upstream";
import {
  ASSUNTO,
  CLIENT_ID,
  CLIENT_SECRET,
  iniciarProvedorOidcHttps,
  type ProvedorOidcHttps,
} from "./helpers/provedor-oidc-https";
import { CAMINHO_PREPARACAO_LOGIN, comVinculo, cookiePerfil, novoMarcador, registrarVinculo } from "./helpers/perfil-http";
import { iniciarServidorNext, type ServidorNext } from "./helpers/servidor-next";

const ORIGEM_PUBLICA = "https://painel.exemplo.test";
const COOKIE_TRANSACAO = "__Host-aph-transacao";
const COOKIE_SESSAO = "__Host-aph-sessao";
const CAMINHO_OCORRENCIAS = "/api/profissional/ocorrencias?page=0&size=20";
const PAGINA = {
  itens: [{ id: "9c634733-8067-4ad6-9ddc-a792a1b95b0f", status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" }],
  page: 0,
  size: 20,
  totalElementos: 1,
  totalPaginas: 1,
};

let provedor: ProvedorOidcHttps | undefined;
let api: UpstreamDescartavel | undefined;
let servidor: ServidorNext | undefined;

function exigir<T>(valor: T | undefined): T {
  if (valor === undefined) {
    throw new Error("Infraestrutura de teste não inicializada.");
  }
  return valor;
}

function cookieDe(resposta: Response, nome: string): string {
  const linha = resposta.headers.getSetCookie().find((cookie) => cookie.startsWith(`${nome}=`));
  const par = linha?.split(";")[0];
  if (par === undefined || par === `${nome}=`) {
    throw new Error(`Cookie ${nome} ausente na resposta.`);
  }
  return par;
}

async function autenticar(base: string, oidc: ProvedorOidcHttps): Promise<string> {
  const perfil = cookiePerfil(novoMarcador());
  const contexto = await fetch(`${base}${CAMINHO_PREPARACAO_LOGIN}`, { headers: { cookie: perfil } });
  expect(contexto.status).toBe(200);
  const { csrfToken } = (await contexto.json()) as { csrfToken: string };

  const login = await fetch(`${base}/api/profissional/auth/login`, {
    method: "POST",
    redirect: "manual",
    headers: { origin: ORIGEM_PUBLICA, cookie: `${perfil}; ${cookieDe(contexto, COOKIE_TRANSACAO)}`, "x-csrf-token": csrfToken },
  });
  expect(login.status).toBe(303);
  const autorizacao = new URL(login.headers.get("location") ?? "about:blank");
  const state = oidc.parametrosAutorizacao(autorizacao).get("state") ?? "";
  const codigo = oidc.emitirCodigo(autorizacao);
  const parametros = new URLSearchParams({ code: codigo, state });

  const callback = await fetch(`${base}/api/profissional/auth/callback?${parametros.toString()}`, {
    redirect: "manual",
    headers: { cookie: `${perfil}; ${cookieDe(login, COOKIE_TRANSACAO)}` },
  });
  expect(callback.status).toBe(303);
  expect(callback.headers.get("location")).toBe(`${ORIGEM_PUBLICA}/profissional`);
  const cookie = `${perfil}; ${cookieDe(callback, COOKIE_SESSAO)}`;
  const sessao = await fetch(`${base}/api/profissional/auth/sessao`, { headers: comVinculo(cookie) });
  expect(sessao.status).toBe(200);
  registrarVinculo(cookie, ((await sessao.json()) as { csrfToken: string }).csrfToken);
  return cookie;
}

async function conteudoExposto(resposta: Response): Promise<string> {
  return `${await resposta.text()}\n${[...resposta.headers.entries()].map(([nome, valor]) => `${nome}: ${valor}`).join("\n")}`;
}

describe("renovação concorrente na composição real do Next.js", () => {
  beforeAll(async () => {
    provedor = await iniciarProvedorOidcHttps();
    api = await iniciarUpstream((_requisicao, resposta) => responderJson(resposta, 200, PAGINA));
    servidor = await iniciarServidorNext({
      BFF_OIDC_ISSUER: provedor.issuer,
      BFF_PUBLIC_ORIGIN: ORIGEM_PUBLICA,
      BFF_OIDC_CLIENT_ID: CLIENT_ID,
      BFF_OIDC_CLIENT_SECRET: CLIENT_SECRET,
      BACKEND_API_ORIGIN: api.origem,
      NODE_EXTRA_CA_CERTS: provedor.caminhoCertificado,
    });
  }, 120_000);

  afterAll(async () => {
    await servidor?.encerrar();
    await api?.fechar();
    await provedor?.encerrar();
  });

  it("duas requisições HTTP simultâneas da mesma sessão compartilham uma única renovação", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const cookie = await autenticar(base, oidc);
    const [accessInicial] = oidc.accessTokensEmitidos;
    const [refreshInicial] = oidc.refreshTokensEmitidos;
    expect(oidc.renovacoesRecebidas).toEqual([]);

    const retencao = oidc.reterRenovacoes();
    const primeira = fetch(`${base}${CAMINHO_OCORRENCIAS}`, { headers: comVinculo(cookie) });
    await oidc.aguardarRenovacoes(1);
    const segunda = fetch(`${base}${CAMINHO_OCORRENCIAS}`, { headers: comVinculo(cookie) });
    const drenagem = await fetch(`${base}/api/profissional/auth/sessao`, { headers: comVinculo(cookie) });
    expect(drenagem.status).toBe(200);
    expect(upstream.requisicoes).toHaveLength(0);
    retencao.liberar();
    const respostas = await Promise.all([primeira, segunda]);

    expect(respostas.map((resposta) => resposta.status)).toEqual([200, 200]);
    expect(oidc.renovacoesRecebidas).toEqual([refreshInicial]);
    expect(oidc.reutilizacoesRejeitadas).toEqual([]);
    const [, accessRenovado] = oidc.accessTokensEmitidos;
    const [, refreshRenovado] = oidc.refreshTokensEmitidos;
    expect(oidc.accessTokensEmitidos).toHaveLength(2);
    expect(upstream.requisicoes.map((recebida) => recebida.headers.authorization)).toEqual([
      `Bearer ${accessRenovado}`,
      `Bearer ${accessRenovado}`,
    ]);
    expect(upstream.requisicoes.map((recebida) => recebida.headers.cookie)).toEqual([undefined, undefined]);

    for (const resposta of respostas) {
      expect(resposta.headers.getSetCookie()).toEqual([]);
      expect(resposta.headers.get("cache-control")).toBe("no-store");
      const exposto = await conteudoExposto(resposta);
      expect(JSON.parse(exposto.split("\n")[0] ?? "")).toEqual(PAGINA);
      for (const sensivel of [accessInicial, accessRenovado, refreshInicial, refreshRenovado, CLIENT_SECRET, ASSUNTO, "Bearer"]) {
        expect(exposto).not.toContain(sensivel);
      }
    }

    const posterior = await fetch(`${base}${CAMINHO_OCORRENCIAS}`, { headers: comVinculo(cookie) });
    expect(posterior.status).toBe(200);
    expect(oidc.renovacoesRecebidas).toEqual([refreshInicial, refreshRenovado]);
    expect(oidc.reutilizacoesRejeitadas).toEqual([]);
    expect(upstream.requisicoes.at(-1)?.headers.authorization).toBe(`Bearer ${oidc.accessTokensEmitidos[2]}`);
  });
});
