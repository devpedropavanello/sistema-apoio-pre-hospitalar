import { afterAll, beforeAll, describe, expect, it } from "vitest";

import { iniciarUpstream, responderJson, type UpstreamDescartavel } from "../helpers/upstream";
import {
  ASSUNTO,
  CLIENT_ID,
  CLIENT_SECRET,
  iniciarProvedorOidcHttps,
  type ProvedorOidcHttps,
} from "./helpers/provedor-oidc-https";
import { CAMINHO_PREPARACAO_LOGIN, COOKIE_PERFIL, novoMarcador } from "./helpers/perfil-http";
import { iniciarServidorNext, type ServidorNext } from "./helpers/servidor-next";

const ORIGEM_PUBLICA = "https://painel.exemplo.test";
const COOKIE_TRANSACAO = "__Host-aph-transacao";
const COOKIE_SESSAO = "__Host-aph-sessao";
const CAMINHO_LOGIN = "/api/profissional/auth/login";
const CAMINHO_CALLBACK = "/api/profissional/auth/callback";
const CAMINHO_SESSAO = "/api/profissional/auth/sessao";
const CAMINHO_LOGOUT = "/api/profissional/auth/logout";
const CAMINHO_OCORRENCIAS = "/api/profissional/ocorrencias?page=0&size=20";
const ACCEPT_NAVEGACAO = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8";
const PAGINA = {
  itens: [{ id: "9c634733-8067-4ad6-9ddc-a792a1b95b0f", status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" }],
  page: 0,
  size: 20,
  totalElementos: 1,
  totalPaginas: 1,
};
const CONFIRMACAO = { id: "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90", status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" };

let provedor: ProvedorOidcHttps | undefined;
let api: UpstreamDescartavel | undefined;
let servidor: ServidorNext | undefined;
const respostasObservadas: string[] = [];

function exigir<T>(valor: T | undefined): T {
  if (valor === undefined) {
    throw new Error("Infraestrutura de teste não inicializada.");
  }
  return valor;
}

async function registrar(resposta: Response): Promise<Response> {
  const copia = resposta.clone();
  respostasObservadas.push(
    `${await copia.text()}\n${[...copia.headers.entries()].map(([nome, valor]) => `${nome}: ${valor}`).join("\n")}`,
  );
  return resposta;
}

class Navegador {
  readonly cookies = new Map<string, string>([[COOKIE_PERFIL, novoMarcador()]]);

  async requisitar(caminho: string, init: RequestInit = {}): Promise<Response> {
    const headers = new Headers(init.headers);
    if (this.cookies.size > 0) {
      headers.set("cookie", [...this.cookies].map(([nome, valor]) => `${nome}=${valor}`).join("; "));
    }
    const resposta = await fetch(`${exigir(servidor).base}${caminho}`, { ...init, headers, redirect: "manual" });
    for (const linha of resposta.headers.getSetCookie()) {
      const [par = "", ...atributos] = linha.split(";").map((parte) => parte.trim());
      const nome = par.slice(0, par.indexOf("="));
      const valor = par.slice(par.indexOf("=") + 1);
      if (atributos.includes("Max-Age=0") || valor === "") {
        this.cookies.delete(nome);
      } else {
        this.cookies.set(nome, valor);
      }
    }
    return registrar(resposta);
  }
}

function formularioLogin(csrfToken: string, accept = ACCEPT_NAVEGACAO): RequestInit {
  return {
    method: "POST",
    headers: { origin: ORIGEM_PUBLICA, accept, "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ csrfToken }).toString(),
  };
}

function expectarCabecalhosDeSeguranca(resposta: Response): void {
  expect(resposta.headers.get("cache-control")).toBe("no-store");
  expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
  expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
}

describe("interface profissional na composição real do Next.js", () => {
  beforeAll(async () => {
    provedor = await iniciarProvedorOidcHttps();
    api = await iniciarUpstream((requisicao, resposta) => {
      if (requisicao.metodo === "POST") {
        responderJson(resposta, 201, CONFIRMACAO);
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

  it("GET /profissional entrega a página profissional sem cookies, tokens ou dados de sessão", async () => {
    const resposta = await registrar(await fetch(`${exigir(servidor).base}/profissional`, { headers: { accept: ACCEPT_NAVEGACAO } }));
    const html = await resposta.text();

    expect(resposta.status).toBe(200);
    expect(resposta.headers.get("content-type")).toMatch(/^text\/html/);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(html).toContain('<html lang="pt-BR">');
    expect(html).toContain("<title>Área profissional</title>");
    expect(html).toMatch(/<h1[^>]*>Acesso profissional<\/h1>/);
    expect(html.match(/<h1[\s>]/g)).toHaveLength(1);
    expect(html.match(/<main[\s>]/g)).toHaveLength(1);
    expect(html).toContain('href="/"');
    expect(html).toContain("Verificando a sessão");
    expect(html).not.toContain("ambulancia-entrada-profissional");
    expect(html).not.toMatch(/<form[\s>]/);
    expect(html).not.toContain("csrfToken\":");
  });

  it("preserva a página inicial pública e o manifesto da PWA", async () => {
    const { base } = exigir(servidor);
    const inicial = await fetch(`${base}/`);
    const manifesto = await fetch(`${base}/manifest.webmanifest`);
    const html = await inicial.text();

    expect(inicial.status).toBe(200);
    expect(html).toMatch(/<h1[^>]*>Registrar ocorrência<\/h1>/);
    expect(html).toMatch(/<button[^>]*type="submit"[^>]*>(?:(?!<\/button>)[\s\S])*Enviar ocorrência<\/button>/);
    expect(html).not.toContain("Área profissional");
    expect(manifesto.status).toBe(200);
    expect(await manifesto.json()).toMatchObject({
      id: "/",
      start_url: "/",
      scope: "/",
      display: "standalone",
      name: "Apoio Pré-Hospitalar — Protótipo Acadêmico",
    });
  });

  it("login por formulário nativo, callback para /profissional, listagem e logout local", async () => {
    const oidc = exigir(provedor);
    const navegador = new Navegador();

    const contexto = await navegador.requisitar(CAMINHO_PREPARACAO_LOGIN);
    const { csrfToken } = (await contexto.json()) as { csrfToken: string };
    const login = await navegador.requisitar(CAMINHO_LOGIN, formularioLogin(csrfToken));
    expect(login.status).toBe(303);
    const autorizacao = new URL(login.headers.get("location") ?? "about:blank");
    expect(`${autorizacao.origin}${autorizacao.pathname}`).toBe(`${oidc.issuer}/protocol/openid-connect/auth`);
    expect([...autorizacao.searchParams.keys()].sort()).toEqual(["client_id", "request_uri"]);
    const enviados = oidc.parametrosAutorizacao(autorizacao);
    expect(enviados.get("redirect_uri")).toBe(`${ORIGEM_PUBLICA}${CAMINHO_CALLBACK}`);
    expect(enviados.get("code_challenge_method")).toBe("S256");
    expect(enviados.get("prompt")).toBe("login");
    expect(enviados.get("max_age")).toBe("0");
    expect(enviados.get("acr_values")).toBe("2");

    const parametros = new URLSearchParams({ code: oidc.emitirCodigo(autorizacao), state: enviados.get("state") ?? "" });
    const callback = await navegador.requisitar(`${CAMINHO_CALLBACK}?${parametros.toString()}`, {
      headers: { accept: ACCEPT_NAVEGACAO },
    });
    expect(callback.status).toBe(303);
    expect(callback.headers.get("location")).toBe(`${ORIGEM_PUBLICA}/profissional`);
    expectarCabecalhosDeSeguranca(callback);
    const linhaSessao = callback.headers.getSetCookie().find((linha) => linha.startsWith(`${COOKIE_SESSAO}=`)) ?? "";
    expect(linhaSessao.split(";").map((parte) => parte.trim())).toEqual(
      expect.arrayContaining(["Path=/", "HttpOnly", "Secure", "SameSite=Lax"]),
    );
    expect(callback.headers.getSetCookie()).toEqual([linhaSessao]);

    const destino = await navegador.requisitar("/profissional", { headers: { accept: ACCEPT_NAVEGACAO } });
    expect(destino.status).toBe(200);
    const sessao = await navegador.requisitar(CAMINHO_SESSAO);
    expect(sessao.status).toBe(200);
    const { csrfToken: tokenSessao } = (await sessao.json()) as { csrfToken: string };
    expect((await navegador.requisitar(CAMINHO_OCORRENCIAS)).status).toBe(403);
    const listagem = await navegador.requisitar(CAMINHO_OCORRENCIAS, { headers: { "x-csrf-token": tokenSessao } });
    expect(listagem.status).toBe(200);
    expect(await listagem.json()).toEqual(PAGINA);

    const logout = await navegador.requisitar(CAMINHO_LOGOUT, {
      method: "POST",
      headers: { origin: ORIGEM_PUBLICA, "x-csrf-token": tokenSessao },
    });
    expect(logout.status).toBe(204);
    expect(logout.headers.getSetCookie()).toEqual([]);
    expect((await navegador.requisitar(CAMINHO_SESSAO)).status).toBe(401);
    expect((await navegador.requisitar(CAMINHO_OCORRENCIAS, { headers: { "x-csrf-token": tokenSessao } })).status).toBe(401);
  });

  it("erro de login em navegação HTML preserva status, código, cabeçalhos de segurança e não reflete o token", async () => {
    const navegador = new Navegador();
    await navegador.requisitar(CAMINHO_PREPARACAO_LOGIN);

    const resposta = await navegador.requisitar(CAMINHO_LOGIN, formularioLogin("token-forjado-pela-navegacao"));
    const html = await resposta.text();

    expect(resposta.status).toBe(403);
    expect(resposta.headers.get("content-type")).toBe("text/html; charset=utf-8");
    expectarCabecalhosDeSeguranca(resposta);
    expect(resposta.headers.get("content-security-policy")).toContain("default-src 'none'");
    expect(html).toContain("CSRF_INVALIDO");
    expect(html).toContain('<a href="/profissional">');
    expect(html.toLowerCase()).not.toContain("<script");
    expect(html).not.toContain("token-forjado-pela-navegacao");
  });

  it.each([
    ["application/json", "application/json"],
    ["*/*", "*/*"],
  ])("erro de login com Accept %s mantém o JSON legado", async (_caso, accept) => {
    const navegador = new Navegador();
    await navegador.requisitar(CAMINHO_PREPARACAO_LOGIN);

    const resposta = await navegador.requisitar(CAMINHO_LOGIN, formularioLogin("token-forjado", accept));

    expect(resposta.status).toBe(403);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expect(await resposta.json()).toMatchObject({ codigo: "CSRF_INVALIDO" });
  });

  it("erro do callback em navegação HTML não emite cookies e não reflete parâmetros OIDC", async () => {
    const consulta = new URLSearchParams({
      code: "codigo-sintetico-refletido",
      state: "state-sintetico-refletido",
      error: "access_denied",
      error_description: "<b>descricao-bruta-do-provedor</b>",
    });

    const resposta = await registrar(
      await fetch(`${exigir(servidor).base}${CAMINHO_CALLBACK}?${consulta.toString()}`, {
        redirect: "manual",
        headers: { accept: ACCEPT_NAVEGACAO, cookie: `${COOKIE_TRANSACAO}=${"a".repeat(43)}` },
      }),
    );
    const html = await resposta.text();

    expect(resposta.status).toBe(400);
    expect(resposta.headers.get("content-type")).toBe("text/html; charset=utf-8");
    expectarCabecalhosDeSeguranca(resposta);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(html).toContain("TRANSACAO_INVALIDA");
    for (const refletido of ["codigo-sintetico-refletido", "state-sintetico-refletido", "access_denied", "descricao-bruta-do-provedor", CAMINHO_CALLBACK]) {
      expect(html).not.toContain(refletido);
    }
  });

  it("erro do callback sem negociação HTML mantém o JSON legado", async () => {
    const resposta = await fetch(`${exigir(servidor).base}${CAMINHO_CALLBACK}?code=c&state=s`, {
      redirect: "manual",
      headers: { cookie: `${COOKIE_TRANSACAO}=${"a".repeat(43)}` },
    });

    expect(resposta.status).toBe(400);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expect(await resposta.json()).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
  });

  it("rotas JSON do BFF não mudam de formato com Accept de navegação", async () => {
    const { base } = exigir(servidor);
    const sessao = await fetch(`${base}${CAMINHO_SESSAO}`, { headers: { accept: ACCEPT_NAVEGACAO } });
    const ocorrencias = await fetch(`${base}${CAMINHO_OCORRENCIAS}`, { headers: { accept: ACCEPT_NAVEGACAO } });

    for (const resposta of [sessao, ocorrencias]) {
      expect(resposta.status).toBe(401);
      expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    }
  });

  it("mantém o POST público independente da área profissional", async () => {
    const resposta = await fetch(`${exigir(servidor).base}/api/v1/ocorrencias`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({
        descricao: "Ocorrência sintética para demonstração.",
        telefoneContato: "+5500000000000",
        localizacao: { enderecoInformado: "Local fictício" },
      }),
    });

    expect(resposta.status).toBe(201);
    expect(await resposta.json()).toEqual(CONFIRMACAO);
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });

  it("não expõe tokens, segredo ou assunto em nenhuma resposta observada", () => {
    const oidc = exigir(provedor);
    const sensiveis = [...oidc.accessTokensEmitidos, ...oidc.refreshTokensEmitidos, CLIENT_SECRET, ASSUNTO];
    expect(oidc.accessTokensEmitidos.length).toBeGreaterThan(0);

    for (const exposto of respostasObservadas) {
      for (const sensivel of sensiveis) {
        expect(exposto).not.toContain(sensivel);
      }
    }
  });

  it("nenhuma resposta observada escreve o marcador de perfil, e os cookies publicados permanecem HttpOnly", () => {
    const linhasSetCookie = respostasObservadas.flatMap((exposto) =>
      exposto.split("\n").filter((linha) => linha.toLowerCase().startsWith("set-cookie:")),
    );

    expect(linhasSetCookie.length).toBeGreaterThan(0);
    expect(linhasSetCookie.some((linha) => linha.includes(`${COOKIE_PERFIL}=`))).toBe(false);
    for (const linha of linhasSetCookie) {
      expect(linha).toContain("HttpOnly");
    }
  });
});
