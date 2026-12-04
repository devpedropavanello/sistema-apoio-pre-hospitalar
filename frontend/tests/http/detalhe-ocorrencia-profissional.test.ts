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
const ID_RECEBIDA = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const ID_AVALIADA = "1b2c3d4e-5f60-4a1b-8c2d-3e4f5a6b7c8d";
const ID_INEXISTENTE = "00000000-0000-4000-8000-000000000000";
const CAMINHO_DETALHE = "/api/profissional/ocorrencias/";
const CAMINHO_LISTAGEM = "/api/profissional/ocorrencias?page=0&size=20";

const DETALHE_RECEBIDA = {
  id: ID_RECEBIDA,
  status: "RECEBIDA",
  registradaEm: "2026-10-20T15:00:00.123456Z",
  descricao: "Descrição sintética.",
  telefoneContato: "+5500000000000",
  localizacao: { latitude: 0, longitude: 0, enderecoInformado: null },
};

const DETALHE_AVALIADA = {
  id: ID_AVALIADA,
  status: "AVALIADA",
  registradaEm: "2026-10-20T14:00:00Z",
  descricao: "Outra descrição sintética.",
  telefoneContato: "+5500000000001",
  localizacao: { latitude: null, longitude: null, enderecoInformado: "Endereço fictício" },
};

const AVALIACAO_REGISTRADA = {
  observacoes: "Observações sintéticas com acentuação: ação.\nSegunda linha <b>literal</b> 𝄞",
  avaliadaEm: "2026-10-20T16:30:00.654321Z",
};

const PAGINA = {
  itens: [{ id: ID_RECEBIDA, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" }],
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
  const cookie = `${perfil}; ${cookieDe(callback, COOKIE_SESSAO)}`;
  const sessao = await fetch(`${base}/api/profissional/auth/sessao`, { headers: comVinculo(cookie) });
  expect(sessao.status).toBe(200);
  registrarVinculo(cookie, ((await sessao.json()) as { csrfToken: string }).csrfToken);
  return cookie;
}

async function conteudoExposto(resposta: Response): Promise<string> {
  return `${await resposta.text()}\n${[...resposta.headers.entries()].map(([nome, valor]) => `${nome}: ${valor}`).join("\n")}`;
}

function sensiveis(oidc: ProvedorOidcHttps): string[] {
  return [...oidc.accessTokensEmitidos, ...oidc.refreshTokensEmitidos, CLIENT_SECRET, ASSUNTO, "Bearer", "resource_access"];
}

function consultarDetalhe(base: string, id: string, init: RequestInit = {}): Promise<Response> {
  return fetch(`${base}${CAMINHO_DETALHE}${id}`, { redirect: "manual", ...init });
}

describe("GET /api/profissional/ocorrencias/{id} na composição real do Next.js", () => {
  beforeAll(async () => {
    provedor = await iniciarProvedorOidcHttps();
    provedor.definirPapeisAccessToken(["REGULADOR"]);
    api = await iniciarUpstream((requisicao, resposta) => {
      switch (requisicao.caminho) {
        case "/api/v1/ocorrencias?page=0&size=20":
          responderJson(resposta, 200, PAGINA);
          return;
        case `/api/v1/ocorrencias/${ID_RECEBIDA}`:
          responderJson(resposta, 200, DETALHE_RECEBIDA);
          return;
        case `/api/v1/ocorrencias/${ID_AVALIADA}`:
          responderJson(
            resposta,
            200,
            requisicao.headers["x-incluir-avaliacao"] === "true"
              ? { ...DETALHE_AVALIADA, avaliacao: { ...AVALIACAO_REGISTRADA, avaliadorSubject: "sub-confidencial" } }
              : DETALHE_AVALIADA,
          );
          return;
        case `/api/v1/ocorrencias/${ID_INEXISTENTE}`:
          responderJson(
            resposta,
            404,
            { status: 404, detail: "detalhe interno", instance: requisicao.caminho, codigo: "OCORRENCIA_NAO_ENCONTRADA" },
            "application/problem+json",
          );
          return;
        default:
          resposta.writeHead(500);
          resposta.end();
      }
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

  it("sem sessão ou com sessão forjada responde 401 sem consultar a API", async () => {
    const { base } = exigir(servidor);
    const upstream = exigir(api);
    const consultasAntes = upstream.requisicoes.length;

    const semSessao = await consultarDetalhe(base, ID_RECEBIDA, {
      headers: { authorization: "Bearer token-forjado-pelo-navegador" },
    });
    const forjada = await consultarDetalhe(base, ID_RECEBIDA, { headers: { cookie: `${COOKIE_SESSAO}=${"a".repeat(43)}` } });

    expect(semSessao.status).toBe(401);
    expect(await semSessao.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    expect(semSessao.headers.get("cache-control")).toBe("no-store");
    expect(forjada.status).toBe(401);
    expect(forjada.headers.getSetCookie()).toEqual([]);
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
  });

  it("REGULADOR recebe o detalhe validado com podeAvaliar conforme o status, sem credenciais na resposta", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const cookie = await autenticar(base, oidc);
    const consultasAntes = upstream.requisicoes.length;

    const recebida = await consultarDetalhe(base, ID_RECEBIDA, {
      headers: comVinculo(cookie, { "x-role": "CENTRAL", origin: "https://outra.exemplo.test" }),
    });
    const avaliada = await consultarDetalhe(base, ID_AVALIADA, { headers: comVinculo(cookie) });

    expect(recebida.status).toBe(200);
    expect(avaliada.status).toBe(200);
    for (const resposta of [recebida, avaliada]) {
      expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
      expect(resposta.headers.get("cache-control")).toBe("no-store");
      expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
      expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
      expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
      expect(resposta.headers.getSetCookie()).toEqual([]);
    }
    const expostoRecebida = await conteudoExposto(recebida);
    const expostoAvaliada = await conteudoExposto(avaliada);
    expect(JSON.parse(expostoRecebida.split("\n")[0] ?? "")).toEqual({ ocorrencia: DETALHE_RECEBIDA, podeAvaliar: true });
    expect(JSON.parse(expostoAvaliada.split("\n")[0] ?? "")).toEqual({ ocorrencia: DETALHE_AVALIADA, podeAvaliar: false });
    expect(expostoRecebida).toContain('"localizacao":{"latitude":0,"longitude":0,"enderecoInformado":null}');
    for (const sensivel of sensiveis(oidc)) {
      expect(expostoRecebida).not.toContain(sensivel);
      expect(expostoAvaliada).not.toContain(sensivel);
    }

    const encaminhadas = upstream.requisicoes.slice(consultasAntes);
    expect(encaminhadas.map((recebidaNaApi) => [recebidaNaApi.metodo, recebidaNaApi.caminho])).toEqual([
      ["GET", `/api/v1/ocorrencias/${ID_RECEBIDA}`],
      ["GET", `/api/v1/ocorrencias/${ID_AVALIADA}`],
    ]);
    for (const recebidaNaApi of encaminhadas) {
      expect(recebidaNaApi.headers.authorization).toMatch(/^Bearer /);
      expect(oidc.accessTokensEmitidos).toContain(recebidaNaApi.headers.authorization?.slice("Bearer ".length));
      expect(recebidaNaApi.headers.cookie).toBeUndefined();
      expect(recebidaNaApi.headers.origin).toBeUndefined();
      expect(recebidaNaApi.headers["x-role"]).toBeUndefined();
    }
  });

  it("CENTRAL recebe o detalhe sem capacidade de avaliação", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    oidc.definirPapeisAccessToken(["CENTRAL"]);
    try {
      const cookie = await autenticar(base, oidc);

      const resposta = await consultarDetalhe(base, ID_RECEBIDA, { headers: comVinculo(cookie) });

      expect(resposta.status).toBe(200);
      expect(await resposta.json()).toEqual({ ocorrencia: DETALHE_RECEBIDA, podeAvaliar: false });
    } finally {
      oidc.definirPapeisAccessToken(["REGULADOR"]);
    }
  });

  it("CENTRAL e REGULADOR consultam a avaliação registrada somente com o cabeçalho aprovado", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    for (const papel of ["CENTRAL", "REGULADOR"]) {
      oidc.definirPapeisAccessToken([papel]);
      try {
        const cookie = await autenticar(base, oidc);
        const consultasAntes = upstream.requisicoes.length;

        const estendida = await consultarDetalhe(base, ID_AVALIADA, {
          headers: comVinculo(cookie, { "x-incluir-avaliacao": "true" }),
        });
        const padrao = await consultarDetalhe(base, ID_AVALIADA, { headers: comVinculo(cookie) });
        const invalida = await consultarDetalhe(base, ID_AVALIADA, {
          headers: comVinculo(cookie, { "x-incluir-avaliacao": "TRUE" }),
        });
        const repetidos = new Headers(comVinculo(cookie));
        repetidos.append("x-incluir-avaliacao", "true");
        repetidos.append("x-incluir-avaliacao", "true");
        const repetida = await consultarDetalhe(base, ID_AVALIADA, { headers: repetidos });

        expect(estendida.status).toBe(200);
        expect(estendida.headers.get("cache-control")).toBe("no-store");
        const textoEstendido = await estendida.text();
        expect(JSON.parse(textoEstendido)).toEqual({
          ocorrencia: { ...DETALHE_AVALIADA, avaliacao: AVALIACAO_REGISTRADA },
          podeAvaliar: false,
        });
        expect(textoEstendido).not.toContain("sub-confidencial");
        for (const resposta of [padrao, invalida, repetida]) {
          expect(resposta.status).toBe(200);
          expect(await resposta.json()).toEqual({ ocorrencia: DETALHE_AVALIADA, podeAvaliar: false });
        }
        const encaminhadas = upstream.requisicoes.slice(consultasAntes);
        expect(encaminhadas.map((recebida) => recebida.headers["x-incluir-avaliacao"])).toEqual([
          "true",
          undefined,
          undefined,
          undefined,
        ]);
      } finally {
        oidc.definirPapeisAccessToken(["REGULADOR"]);
      }
    }
  });

  it("ocorrência inexistente responde 404 somente com código e mensagem", async () => {
    const { base } = exigir(servidor);
    const cookie = await autenticar(base, exigir(provedor));

    const resposta = await consultarDetalhe(base, ID_INEXISTENTE, { headers: comVinculo(cookie) });
    const texto = await resposta.text();

    expect(resposta.status).toBe(404);
    expect(JSON.parse(texto)).toEqual({ codigo: "OCORRENCIA_NAO_ENCONTRADA", mensagem: "A ocorrência não foi encontrada." });
    expect(texto).not.toContain("detalhe interno");
    expect(resposta.headers.get("cache-control")).toBe("no-store");
  });

  it.each([
    ["curto", "123", 400],
    ["sem hífens", ID_RECEBIDA.replaceAll("-", ""), 400],
    ["com chaves codificadas", `%7B${ID_RECEBIDA}%7D`, 400],
    ["com espaço codificado", `${ID_RECEBIDA}%20`, 400],
    ["com barra codificada", `${ID_RECEBIDA}%2Favaliacao`, 400],
    ["com travessia codificada", `..%2F..%2Fv1%2Focorrencias%2F${ID_RECEBIDA}`, 400],
    ["com subrota de avaliação", `${ID_RECEBIDA}/avaliacao`, 405],
  ])("identificador %s não chega à API", async (_caso, segmento, status) => {
    const { base } = exigir(servidor);
    const upstream = exigir(api);
    const cookie = await autenticar(base, exigir(provedor));
    const consultasAntes = upstream.requisicoes.length;

    const resposta = await consultarDetalhe(base, segmento, { headers: comVinculo(cookie) });

    expect(resposta.status).toBe(status);
    if (status === 400) {
      expect(await resposta.json()).toMatchObject({ codigo: "PARAMETRO_INVALIDO", campo: "id" });
    }
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
  });

  it.each(["HEAD", "OPTIONS"])("%s responde 405 com Allow: GET e cabeçalhos de segurança, sem consultar a API", async (metodo) => {
    const { base } = exigir(servidor);
    const upstream = exigir(api);
    const oidc = exigir(provedor);
    const cookie = await autenticar(base, oidc);
    const consultasAntes = upstream.requisicoes.length;
    const renovacoesAntes = oidc.renovacoesRecebidas.length;

    const resposta = await consultarDetalhe(base, ID_RECEBIDA, {
      method: metodo,
      headers: { cookie, origin: "https://outra.exemplo.test", "access-control-request-method": "GET" },
    });

    expect(resposta.status).toBe(405);
    expect(resposta.headers.get("allow")).toBe("GET");
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
    expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
    expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
    expect(oidc.renovacoesRecebidas).toHaveLength(renovacoesAntes);
  });

  it.each(["POST", "PUT", "PATCH", "DELETE"])("%s responde 405 sem consultar a API nem renovar tokens", async (metodo) => {
    const { base } = exigir(servidor);
    const upstream = exigir(api);
    const oidc = exigir(provedor);
    const cookie = await autenticar(base, oidc);
    const consultasAntes = upstream.requisicoes.length;
    const renovacoesAntes = oidc.renovacoesRecebidas.length;

    const resposta = await consultarDetalhe(base, ID_RECEBIDA, {
      method: metodo,
      headers: { cookie, origin: ORIGEM_PUBLICA, "content-type": "application/json" },
      body: "{}",
    });

    expect(resposta.status).toBe(405);
    expect(resposta.headers.get("allow")).toBe("GET");
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
    expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
    expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
    expect(await resposta.text()).toBe("");
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
    expect(oidc.renovacoesRecebidas).toHaveLength(renovacoesAntes);
  });

  it("detalhe e listagem simultâneos da mesma sessão compartilham uma única renovação", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const cookie = await autenticar(base, oidc);
    const renovacoesAntes = oidc.renovacoesRecebidas.length;
    const emitidosAntes = oidc.accessTokensEmitidos.length;
    const refreshDaSessao = oidc.refreshTokensEmitidos.at(-1);
    const consultasAntes = upstream.requisicoes.length;

    const retencao = oidc.reterRenovacoes();
    const detalhe = consultarDetalhe(base, ID_RECEBIDA, { headers: comVinculo(cookie) });
    await oidc.aguardarRenovacoes(renovacoesAntes + 1);
    const listagem = fetch(`${base}${CAMINHO_LISTAGEM}`, { headers: comVinculo(cookie) });
    const drenagem = await fetch(`${base}/api/profissional/auth/sessao`, { headers: comVinculo(cookie) });
    expect(drenagem.status).toBe(200);
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
    retencao.liberar();
    const [respostaDetalhe, respostaListagem] = await Promise.all([detalhe, listagem]);

    expect([respostaDetalhe.status, respostaListagem.status]).toEqual([200, 200]);
    expect(oidc.renovacoesRecebidas.slice(renovacoesAntes)).toEqual([refreshDaSessao]);
    expect(oidc.reutilizacoesRejeitadas).toEqual([]);
    expect(oidc.accessTokensEmitidos).toHaveLength(emitidosAntes + 1);
    const accessRenovado = oidc.accessTokensEmitidos.at(-1);
    expect(upstream.requisicoes.slice(consultasAntes).map((recebida) => recebida.headers.authorization)).toEqual([
      `Bearer ${accessRenovado}`,
      `Bearer ${accessRenovado}`,
    ]);
    expect(await respostaDetalhe.json()).toEqual({ ocorrencia: DETALHE_RECEBIDA, podeAvaliar: true });
    expect(await respostaListagem.json()).toEqual(PAGINA);
  });

  it("logout durante a renovação do detalhe responde 401 sem consultar a API e sem expirar cookie tardiamente", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const cookie = await autenticar(base, oidc);
    const csrf = await fetch(`${base}/api/profissional/auth/csrf`, { headers: comVinculo(cookie) });
    const { csrfToken } = (await csrf.json()) as { csrfToken: string };
    const renovacoesAntes = oidc.renovacoesRecebidas.length;
    const consultasAntes = upstream.requisicoes.length;

    const retencao = oidc.reterRenovacoes();
    const pendente = consultarDetalhe(base, ID_RECEBIDA, { headers: comVinculo(cookie) });
    await oidc.aguardarRenovacoes(renovacoesAntes + 1);
    const logout = await fetch(`${base}/api/profissional/auth/logout`, {
      method: "POST",
      headers: { cookie, origin: ORIGEM_PUBLICA, "x-csrf-token": csrfToken },
    });
    expect(logout.status).toBe(204);
    retencao.liberar();
    const resposta = await pendente;

    expect(resposta.status).toBe(401);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
    const posterior = await consultarDetalhe(base, ID_RECEBIDA, { headers: comVinculo(cookie) });
    expect(posterior.status).toBe(401);
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
  });
});
