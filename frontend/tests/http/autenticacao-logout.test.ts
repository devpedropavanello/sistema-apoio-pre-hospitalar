import type { ServerResponse } from "node:http";

import { afterAll, beforeAll, describe, expect, it } from "vitest";

import { iniciarUpstream, responderJson, type UpstreamDescartavel } from "../helpers/upstream";
import {
  ASSUNTO,
  CLIENT_ID,
  CLIENT_SECRET,
  iniciarProvedorOidcHttps,
  type ProvedorOidcHttps,
} from "./helpers/provedor-oidc-https";
import { CAMINHO_PREPARACAO_LOGIN, COOKIE_PERFIL, cookiePerfil, novoMarcador } from "./helpers/perfil-http";
import { iniciarServidorNext, type ServidorNext } from "./helpers/servidor-next";

const ORIGEM_PUBLICA = "https://painel.exemplo.test";
const COOKIE_TRANSACAO = "__Host-aph-transacao";
const COOKIE_SESSAO = "__Host-aph-sessao";
const CAMINHO_CSRF = "/api/profissional/auth/csrf";
const CAMINHO_LOGOUT = "/api/profissional/auth/logout";
const CAMINHO_SESSAO = "/api/profissional/auth/sessao";
const CAMINHO_OCORRENCIAS = "/api/profissional/ocorrencias?page=0&size=20";
const PAGINA = {
  itens: [{ id: "9c634733-8067-4ad6-9ddc-a792a1b95b0f", status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" }],
  page: 0,
  size: 20,
  totalElementos: 1,
  totalPaginas: 1,
};
const CONFIRMACAO = { id: "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90", status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" };
const OCORRENCIA_PUBLICA = {
  descricao: "Ocorrência sintética para demonstração.",
  telefoneContato: "+5500000000000",
  localizacao: { enderecoInformado: "Local fictício" },
};

let provedor: ProvedorOidcHttps | undefined;
let api: UpstreamDescartavel | undefined;
let servidor: ServidorNext | undefined;
let retencaoDaApi: ((resposta: ServerResponse) => void) | undefined;
const respostasObservadas: string[] = [];

function reterProximaConsultaNaApi(): Promise<ServerResponse> {
  return new Promise((resolver) => {
    retencaoDaApi = resolver;
  });
}

function exigir<T>(valor: T | undefined): T {
  if (valor === undefined) {
    throw new Error("Infraestrutura de teste não inicializada.");
  }
  return valor;
}

class Navegador {
  readonly cookies = new Map<string, string>();
  vinculo: string | undefined;

  constructor(readonly marcador: string = novoMarcador()) {
    this.cookies.set(COOKIE_PERFIL, marcador);
  }

  cabecalho(): string {
    return [...this.cookies].map(([nome, valor]) => `${nome}=${valor}`).join("; ");
  }

  aplicar(resposta: Response): void {
    for (const linha of resposta.headers.getSetCookie()) {
      const [par = "", ...atributos] = linha.split(";").map((parte) => parte.trim());
      const separador = par.indexOf("=");
      const nome = par.slice(0, separador);
      const valor = par.slice(separador + 1);
      if (atributos.includes("Max-Age=0") || valor === "") {
        this.cookies.delete(nome);
      } else {
        this.cookies.set(nome, valor);
      }
    }
  }

  async requisitar(caminho: string, init: RequestInit = {}): Promise<Response> {
    const { base } = exigir(servidor);
    const headers = new Headers(init.headers);
    if (this.cookies.size > 0) {
      headers.set("cookie", this.cabecalho());
    }
    if (caminho.startsWith("/api/profissional/ocorrencias") && !headers.has("x-csrf-token") && this.vinculo !== undefined) {
      headers.set("x-csrf-token", this.vinculo);
    }
    const resposta = await fetch(`${base}${caminho}`, { ...init, headers, redirect: "manual" });
    this.aplicar(resposta);
    respostasObservadas.push(await conteudoExposto(resposta.clone()));
    return resposta;
  }
}

async function conteudoExposto(resposta: Response): Promise<string> {
  return `${await resposta.text()}\n${[...resposta.headers.entries()].map(([nome, valor]) => `${nome}: ${valor}`).join("\n")}`;
}

async function iniciarLoginNoNavegador(navegador: Navegador): Promise<{ state: string; codigo: string }> {
  const oidc = exigir(provedor);
  const contexto = await navegador.requisitar(CAMINHO_PREPARACAO_LOGIN);
  expect(contexto.status).toBe(200);
  const { csrfToken } = (await contexto.json()) as { csrfToken: string };

  const login = await navegador.requisitar("/api/profissional/auth/login", {
    method: "POST",
    headers: { origin: ORIGEM_PUBLICA, "x-csrf-token": csrfToken },
  });
  expect(login.status).toBe(303);
  const autorizacao = new URL(login.headers.get("location") ?? "about:blank");
  const state = oidc.parametrosAutorizacao(autorizacao).get("state") ?? "";
  return { state, codigo: oidc.emitirCodigo(autorizacao) };
}

function caminhoCallback(state: string, codigo: string): string {
  return `/api/profissional/auth/callback?${new URLSearchParams({ code: codigo, state }).toString()}`;
}

async function autenticar(navegador: Navegador): Promise<{ sessao: string; csrfToken: string }> {
  const { state, codigo } = await iniciarLoginNoNavegador(navegador);
  const callback = await navegador.requisitar(caminhoCallback(state, codigo));
  expect(callback.status).toBe(303);
  expect(callback.headers.get("location")).toBe(`${ORIGEM_PUBLICA}/profissional`);
  expect(callback.headers.getSetCookie().map((linha) => linha.slice(0, linha.indexOf("=")))).toEqual([COOKIE_SESSAO]);

  const sessao = await navegador.requisitar(CAMINHO_SESSAO);
  expect(sessao.status).toBe(200);
  expect(sessao.headers.getSetCookie()).toEqual([]);
  const { csrfToken } = (await sessao.json()) as { csrfToken: string };
  navegador.vinculo = csrfToken;
  return { sessao: navegador.cookies.get(COOKIE_SESSAO) ?? "", csrfToken };
}

function sair(navegador: Navegador, csrfToken: string, headers: Record<string, string> = {}): Promise<Response> {
  return navegador.requisitar(CAMINHO_LOGOUT, {
    method: "POST",
    headers: { origin: ORIGEM_PUBLICA, "x-csrf-token": csrfToken, ...headers },
  });
}

function registrarOcorrenciaPublica(): Promise<Response> {
  return fetch(`${exigir(servidor).base}/api/v1/ocorrencias`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(OCORRENCIA_PUBLICA),
  });
}

describe("logout local na composição real do Next.js", () => {
  beforeAll(async () => {
    provedor = await iniciarProvedorOidcHttps();
    api = await iniciarUpstream((requisicao, resposta) => {
      if (requisicao.metodo === "POST") {
        responderJson(resposta, 201, CONFIRMACAO);
        return;
      }
      const reter = retencaoDaApi;
      retencaoDaApi = undefined;
      if (reter !== undefined) {
        reter(resposta);
        return;
      }
      responderJson(resposta, 200, PAGINA);
    });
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

  it("encerra a sessão autenticada sem emitir expiração e rejeita consultas posteriores com o cookie residual", async () => {
    const navegador = new Navegador();
    const { sessao, csrfToken } = await autenticar(navegador);
    const sessaoAtiva = await navegador.requisitar(CAMINHO_SESSAO);
    expect(sessaoAtiva.status).toBe(200);
    expect(await sessaoAtiva.json()).toEqual({ autenticado: true, csrfToken: navegador.vinculo });

    const logout = await sair(navegador, csrfToken);

    expect(logout.status).toBe(204);
    expect(await logout.text()).toBe("");
    expect(logout.headers.get("cache-control")).toBe("no-store");
    expect(logout.headers.get("referrer-policy")).toBe("no-referrer");
    expect(logout.headers.get("x-content-type-options")).toBe("nosniff");
    expect(logout.headers.get("location")).toBeNull();
    expect(logout.headers.get("clear-site-data")).toBeNull();
    expect(logout.headers.getSetCookie()).toEqual([]);
    expect(navegador.cookies.get(COOKIE_SESSAO)).toBe(sessao);

    const consultaSessao = await navegador.requisitar(CAMINHO_SESSAO);
    const consultaOcorrencias = await navegador.requisitar(CAMINHO_OCORRENCIAS);
    expect(consultaSessao.status).toBe(401);
    expect(consultaOcorrencias.status).toBe(401);

    const cookieRetido = { cookie: `${cookiePerfil(navegador.marcador)}; ${COOKIE_SESSAO}=${sessao}` };
    const base = exigir(servidor).base;
    const sessaoComCookieRetido = await fetch(`${base}${CAMINHO_SESSAO}`, { headers: cookieRetido });
    const ocorrenciasComCookieRetido = await fetch(`${base}${CAMINHO_OCORRENCIAS}`, {
      headers: { ...cookieRetido, "x-csrf-token": csrfToken },
    });
    const csrfComCookieRetido = await fetch(`${base}${CAMINHO_CSRF}`, { headers: cookieRetido });
    const preparacaoComCookieRetido = await fetch(`${base}${CAMINHO_PREPARACAO_LOGIN}`, { headers: cookieRetido });
    expect(sessaoComCookieRetido.status).toBe(401);
    expect(ocorrenciasComCookieRetido.status).toBe(401);
    expect(csrfComCookieRetido.status).toBe(401);
    expect(preparacaoComCookieRetido.status).toBe(200);
    expect(((await preparacaoComCookieRetido.json()) as { csrfToken: string }).csrfToken).not.toBe(csrfToken);
  });

  it("responde 405 com Allow: POST a GET e HEAD sem encerrar a sessão", async () => {
    const navegador = new Navegador();
    await autenticar(navegador);

    for (const method of ["GET", "HEAD"]) {
      const resposta = await navegador.requisitar(CAMINHO_LOGOUT, { method });
      expect(resposta.status).toBe(405);
      expect(resposta.headers.get("allow")).toBe("POST");
      expect(resposta.headers.getSetCookie()).toEqual([]);
      expect(resposta.headers.get("cache-control")).toBe("no-store");
    }
    expect((await navegador.requisitar(CAMINHO_SESSAO)).status).toBe(200);
  });

  it.each([
    ["sem Origin", { origin: "" }, undefined],
    ["com Origin divergente", { origin: "https://atacante.exemplo.test" }, undefined],
    ["com CSRF inválido", {}, "token-forjado"],
  ])("rejeita POST %s com 403, sem cookies e preservando a sessão", async (_caso, headers, token) => {
    const navegador = new Navegador();
    const { csrfToken } = await autenticar(navegador);
    const cabecalhos: Record<string, string> = { origin: ORIGEM_PUBLICA, "x-csrf-token": token ?? csrfToken, ...headers };
    if (cabecalhos.origin === "") {
      delete cabecalhos.origin;
    }

    const resposta = await navegador.requisitar(CAMINHO_LOGOUT, { method: "POST", headers: cabecalhos });

    expect(resposta.status).toBe(403);
    expect(await resposta.json()).toMatchObject({ codigo: "CSRF_INVALIDO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect((await navegador.requisitar(CAMINHO_SESSAO)).status).toBe(200);
  });

  it("logout durante refresh retido no provedor responde sem aguardá-lo e impede a publicação das credenciais rotacionadas", async () => {
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const navegador = new Navegador();
    const { csrfToken } = await autenticar(navegador);
    const renovacoesAntes = oidc.renovacoesRecebidas.length;
    const consultasAntes = upstream.requisicoes.length;

    const retencao = oidc.reterRenovacoes();
    const consulta = navegador.requisitar(CAMINHO_OCORRENCIAS);
    await oidc.aguardarRenovacoes(renovacoesAntes + 1);
    const logout = await sair(navegador, csrfToken);
    retencao.liberar();
    const final = await consulta;

    expect(logout.status).toBe(204);
    expect(final.status).toBe(401);
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
    expect(oidc.renovacoesRecebidas).toHaveLength(renovacoesAntes + 1);
    expect((await navegador.requisitar(CAMINHO_SESSAO)).status).toBe(401);
  });

  it("callback retido na troca do código não publica sessão depois que um novo login no mesmo perfil supera a transação; o logout de outro perfil não a afeta", async () => {
    const oidc = exigir(provedor);
    const autenticado = new Navegador();
    const { sessao, csrfToken } = await autenticar(autenticado);
    const iniciante = new Navegador();
    const { state, codigo } = await iniciarLoginNoNavegador(iniciante);
    const transacao = iniciante.cookies.get(COOKIE_TRANSACAO) ?? "";
    expect(transacao).toMatch(/^[A-Za-z0-9_-]{43}$/);

    const retencao = oidc.reterConcessoesPorCodigo();
    const callback = iniciante.requisitar(caminhoCallback(state, codigo));
    await retencao.alcancada;
    autenticado.cookies.set(COOKIE_TRANSACAO, transacao);
    const logout = await sair(autenticado, csrfToken);
    const outraAbaDoMesmoPerfil = new Navegador(iniciante.marcador);
    await iniciarLoginNoNavegador(outraAbaDoMesmoPerfil);
    retencao.liberar();
    const final = await callback;

    expect(logout.status).toBe(204);
    expect(final.status).toBe(400);
    expect(await final.json()).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(final.headers.getSetCookie().some((linha) => linha.startsWith(`${COOKIE_SESSAO}=`))).toBe(false);
    expect(iniciante.cookies.has(COOKIE_SESSAO)).toBe(false);
    const comSessaoAntiga = await fetch(`${exigir(servidor).base}${CAMINHO_SESSAO}`, {
      headers: { cookie: `${cookiePerfil(autenticado.marcador)}; ${COOKIE_SESSAO}=${sessao}` },
    });
    expect(comSessaoAntiga.status).toBe(401);
  });

  it("permite nova autenticação depois do logout, com sessão e CSRF novos", async () => {
    const navegador = new Navegador();
    const primeira = await autenticar(navegador);
    expect((await sair(navegador, primeira.csrfToken)).status).toBe(204);

    const segunda = await autenticar(navegador);

    expect(segunda.sessao).not.toBe(primeira.sessao);
    expect(segunda.csrfToken).not.toBe(primeira.csrfToken);
    expect((await navegador.requisitar(CAMINHO_SESSAO)).status).toBe(200);
    expect((await navegador.requisitar(CAMINHO_OCORRENCIAS)).status).toBe(200);
  });

  it("204 do logout de A entregue depois do login de B não remove do cookie jar a sessão de B", async () => {
    const navegador = new Navegador();
    const primeira = await autenticar(navegador);
    const logoutRetido = await fetch(`${exigir(servidor).base}${CAMINHO_LOGOUT}`, {
      method: "POST",
      redirect: "manual",
      headers: { origin: ORIGEM_PUBLICA, "x-csrf-token": primeira.csrfToken, cookie: navegador.cabecalho() },
    });
    expect(logoutRetido.status).toBe(204);

    const segunda = await autenticar(navegador);
    navegador.aplicar(logoutRetido);

    expect(navegador.cookies.get(COOKIE_SESSAO)).toBe(segunda.sessao);
    expect(logoutRetido.headers.getSetCookie()).toEqual([]);
    expect((await navegador.requisitar(CAMINHO_SESSAO)).status).toBe(200);
    expect((await navegador.requisitar(CAMINHO_OCORRENCIAS)).status).toBe(200);
    const sessaoAnterior = await fetch(`${exigir(servidor).base}${CAMINHO_SESSAO}`, {
      headers: { cookie: `${cookiePerfil(navegador.marcador)}; ${COOKIE_SESSAO}=${primeira.sessao}` },
    });
    expect(sessaoAnterior.status).toBe(401);
  });

  it("mantém o POST público independente de autenticação, antes e depois do logout", async () => {
    const antes = await registrarOcorrenciaPublica();
    expect(antes.status).toBe(201);
    expect(await antes.json()).toEqual(CONFIRMACAO);

    const navegador = new Navegador();
    const { csrfToken } = await autenticar(navegador);
    expect((await sair(navegador, csrfToken)).status).toBe(204);

    const depois = await registrarOcorrenciaPublica();
    expect(depois.status).toBe(201);
    expect(await depois.json()).toEqual(CONFIRMACAO);
    expect(depois.headers.getSetCookie()).toEqual([]);
  });

  it("refresh tardio da sessão encerrada responde 401 sem remover do cookie jar a sessão criada pelo novo login", async () => {
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const navegador = new Navegador();
    const primeira = await autenticar(navegador);
    const renovacoesAntes = oidc.renovacoesRecebidas.length;

    const retencao = oidc.reterRenovacoes();
    const consultaAntiga = navegador.requisitar(CAMINHO_OCORRENCIAS);
    await oidc.aguardarRenovacoes(renovacoesAntes + 1);
    const logout = await sair(navegador, primeira.csrfToken);
    expect(logout.status).toBe(204);
    expect(logout.headers.getSetCookie()).toEqual([]);

    const segunda = await autenticar(navegador);
    expect(segunda.sessao).not.toBe(primeira.sessao);
    const emitidosAntesDaLiberacao = oidc.accessTokensEmitidos.length;
    retencao.liberar();
    const tardia = await consultaAntiga;
    const tokenTardio = oidc.accessTokensEmitidos[emitidosAntesDaLiberacao];

    expect(tardia.status).toBe(401);
    expect(await tardia.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    expect(tardia.headers.getSetCookie()).toEqual([]);
    expect(tokenTardio).toBeDefined();
    expect(navegador.cookies.get(COOKIE_SESSAO)).toBe(segunda.sessao);

    const sessaoAtual = await navegador.requisitar(CAMINHO_SESSAO);
    expect(sessaoAtual.status).toBe(200);
    expect(await sessaoAtual.json()).toEqual({ autenticado: true, csrfToken: navegador.vinculo });
    expect((await navegador.requisitar(CAMINHO_OCORRENCIAS)).status).toBe(200);
    expect(navegador.cookies.get(COOKIE_SESSAO)).toBe(segunda.sessao);
    expect(upstream.requisicoes.map((recebida) => recebida.headers.authorization)).not.toContain(`Bearer ${tokenTardio}`);
    const comSessaoAntiga = await fetch(`${exigir(servidor).base}${CAMINHO_SESSAO}`, {
      headers: { cookie: `${cookiePerfil(navegador.marcador)}; ${COOKIE_SESSAO}=${primeira.sessao}` },
    });
    expect(comSessaoAntiga.status).toBe(401);
  });

  it("401 tardio da API para a sessão encerrada não remove do cookie jar a sessão criada pelo novo login", async () => {
    const upstream = exigir(api);
    const navegador = new Navegador();
    const primeira = await autenticar(navegador);

    const retida = reterProximaConsultaNaApi();
    const consultaAntiga = navegador.requisitar(CAMINHO_OCORRENCIAS);
    const respostaDaApi = await retida;
    const bearerAntigo = upstream.requisicoes.at(-1)?.headers.authorization;
    expect(bearerAntigo).toMatch(/^Bearer access-token-sintetico-http-/);
    expect((await sair(navegador, primeira.csrfToken)).status).toBe(204);
    const segunda = await autenticar(navegador);
    respostaDaApi.writeHead(401, { "WWW-Authenticate": 'Bearer error="invalid_token"' });
    respostaDaApi.end();
    const tardia = await consultaAntiga;

    expect(tardia.status).toBe(401);
    expect(await tardia.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    expect(tardia.headers.getSetCookie()).toEqual([]);
    expect(navegador.cookies.get(COOKIE_SESSAO)).toBe(segunda.sessao);

    const sessaoAtual = await navegador.requisitar(CAMINHO_SESSAO);
    expect(sessaoAtual.status).toBe(200);
    expect(await sessaoAtual.json()).toEqual({ autenticado: true, csrfToken: navegador.vinculo });
    expect((await navegador.requisitar(CAMINHO_OCORRENCIAS)).status).toBe(200);
    expect(upstream.requisicoes.at(-1)?.headers.authorization).not.toBe(bearerAntigo);
    expect(navegador.cookies.get(COOKIE_SESSAO)).toBe(segunda.sessao);
  });

  it("rejeita com 409 o login com sessão vigente e contexto pré-login instalado tardiamente, sem consumir o contexto", async () => {
    const navegador = new Navegador();
    const { sessao, csrfToken } = await autenticar(navegador);
    const contextoTardio = await fetch(`${exigir(servidor).base}${CAMINHO_PREPARACAO_LOGIN}`, {
      headers: { cookie: cookiePerfil(navegador.marcador) },
    });
    const { csrfToken: tokenContexto } = (await contextoTardio.json()) as { csrfToken: string };
    const linhaContexto = contextoTardio.headers.getSetCookie().find((linha) => linha.startsWith(`${COOKIE_TRANSACAO}=`)) ?? "";
    const contexto = (linhaContexto.split(";")[0] ?? "").slice(COOKIE_TRANSACAO.length + 1);
    expect(contexto).toMatch(/^[A-Za-z0-9_-]{43}$/);
    navegador.cookies.set(COOKIE_TRANSACAO, contexto);

    const login = await navegador.requisitar("/api/profissional/auth/login", {
      method: "POST",
      headers: { origin: ORIGEM_PUBLICA, "x-csrf-token": tokenContexto },
    });

    expect(login.status).toBe(409);
    expect(await login.json()).toMatchObject({ codigo: "SESSAO_JA_AUTENTICADA" });
    expect(login.headers.getSetCookie()).toEqual([]);
    expect(login.headers.get("location")).toBeNull();
    expect(login.headers.get("cache-control")).toBe("no-store");
    expect(navegador.cookies.get(COOKIE_SESSAO)).toBe(sessao);
    expect(navegador.cookies.get(COOKIE_TRANSACAO)).toBe(contexto);
    expect((await navegador.requisitar(CAMINHO_SESSAO)).status).toBe(200);
    const contextoPreservado = await fetch(`${exigir(servidor).base}${CAMINHO_PREPARACAO_LOGIN}`, {
      headers: { cookie: `${cookiePerfil(navegador.marcador)}; ${COOKIE_TRANSACAO}=${contexto}` },
    });
    expect(((await contextoPreservado.json()) as { csrfToken: string }).csrfToken).toBe(tokenContexto);
    expect(contextoPreservado.headers.getSetCookie()).toEqual([]);

    const logout = await sair(navegador, csrfToken);
    expect(logout.status).toBe(204);
    expect(logout.headers.getSetCookie()).toEqual([]);
    expect(navegador.cookies.get(COOKIE_SESSAO)).toBe(sessao);
    const nova = await autenticar(navegador);
    expect(nova.sessao).not.toBe(sessao);
    expect((await navegador.requisitar(CAMINHO_SESSAO)).status).toBe(200);
  });

  it("PAR indisponível depois do logout local não cria sessão nem recorre ao fluxo comum, e o login se recupera", async () => {
    const oidc = exigir(provedor);
    const navegador = new Navegador();
    const { sessao, csrfToken } = await autenticar(navegador);
    expect((await sair(navegador, csrfToken)).status).toBe(204);
    expect((await navegador.requisitar(CAMINHO_SESSAO)).status).toBe(401);

    oidc.falharPar(503);
    try {
      const contexto = await navegador.requisitar(CAMINHO_PREPARACAO_LOGIN);
      const { csrfToken: tokenContexto } = (await contexto.json()) as { csrfToken: string };
      const login = await navegador.requisitar("/api/profissional/auth/login", {
        method: "POST",
        headers: { origin: ORIGEM_PUBLICA, "x-csrf-token": tokenContexto },
      });

      expect(login.status).toBe(503);
      expect(await login.json()).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
      expect(login.headers.get("location")).toBeNull();
      expect(login.headers.getSetCookie()).toEqual([]);
      expect(navegador.cookies.get(COOKIE_SESSAO)).toBe(sessao);
      expect((await navegador.requisitar(CAMINHO_SESSAO)).status).toBe(401);
    } finally {
      oidc.falharPar(undefined);
    }

    const recuperada = await autenticar(navegador);
    expect(recuperada.sessao).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect((await navegador.requisitar(CAMINHO_SESSAO)).status).toBe(200);
  });

  it("não expõe tokens, segredo ou assunto em nenhuma resposta observada", () => {
    const oidc = exigir(provedor);
    const sensiveis = [...oidc.accessTokensEmitidos, ...oidc.refreshTokensEmitidos, CLIENT_SECRET, ASSUNTO];
    expect(oidc.accessTokensEmitidos.length).toBeGreaterThan(0);
    expect(respostasObservadas.length).toBeGreaterThan(0);

    for (const exposto of respostasObservadas) {
      for (const sensivel of sensiveis) {
        expect(exposto).not.toContain(sensivel);
      }
    }
  });
});
