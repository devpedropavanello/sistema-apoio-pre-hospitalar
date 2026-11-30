import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";

import { iniciarUpstream, responderJson, type RequisicaoRecebida, type UpstreamDescartavel } from "../helpers/upstream";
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
const AVALIADA_EM = "2026-11-13T15:00:00.123456Z";
const OBSERVACOES = "Avaliação manual sintética.";

const ID = {
  confirmavel: "9c634733-8067-4ad6-9ddc-a792a1b95b0f",
  limite: "2b2c3d4e-5f60-4a1b-8c2d-3e4f5a6b7c8d",
  inexistente: "00000000-0000-4000-8000-000000000000",
  semPermissao: "30000000-0000-4000-8000-000000000003",
  bearerRejeitado: "40000000-0000-4000-8000-000000000004",
  erroInterno: "50000000-0000-4000-8000-000000000005",
  conexaoEncerrada: "60000000-0000-4000-8000-000000000006",
  redirecionamento: "70000000-0000-4000-8000-000000000007",
  confirmacaoDivergente: "80000000-0000-4000-8000-000000000008",
  concorrencia: "90000000-0000-4000-8000-000000000009",
  logout: "a0000000-0000-4000-8000-00000000000a",
  retida: "b0000000-0000-4000-8000-00000000000b",
} as const;

const DETALHE = {
  id: ID.concorrencia,
  status: "RECEBIDA",
  registradaEm: "2026-10-20T15:00:00.123456Z",
  descricao: "Descrição sintética.",
  telefoneContato: "+5500000000000",
  localizacao: { latitude: null, longitude: null, enderecoInformado: "Endereço fictício" },
};

const PAGINA = {
  itens: [{ id: ID.concorrencia, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" }],
  page: 0,
  size: 20,
  totalElementos: 1,
  totalPaginas: 1,
};

let provedor: ProvedorOidcHttps | undefined;
let api: UpstreamDescartavel | undefined;
let servidor: ServidorNext | undefined;
const avaliadas = new Set<string>();
let liberarAvaliacaoRetida: (() => void) | undefined;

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

type SessaoHttp = { cookie: string; csrfToken: string };

async function autenticar(base: string, oidc: ProvedorOidcHttps): Promise<SessaoHttp> {
  const perfil = cookiePerfil(novoMarcador());
  const contexto = await fetch(`${base}${CAMINHO_PREPARACAO_LOGIN}`, { headers: { cookie: perfil } });
  expect(contexto.status).toBe(200);
  const { csrfToken: tokenContexto } = (await contexto.json()) as { csrfToken: string };

  const login = await fetch(`${base}/api/profissional/auth/login`, {
    method: "POST",
    redirect: "manual",
    headers: { origin: ORIGEM_PUBLICA, cookie: `${perfil}; ${cookieDe(contexto, COOKIE_TRANSACAO)}`, "x-csrf-token": tokenContexto },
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

  const sessao = await fetch(`${base}/api/profissional/auth/sessao`, { headers: { cookie } });
  expect(sessao.status).toBe(200);
  expect(sessao.headers.getSetCookie()).toEqual([]);
  const { csrfToken } = (await sessao.json()) as { csrfToken: string };
  registrarVinculo(cookie, csrfToken);
  return { cookie, csrfToken };
}

type OpcoesAvaliacao = {
  cookie?: string;
  csrf?: string | null;
  origem?: string | null;
  corpo?: BodyInit;
  tipo?: string;
  headers?: Record<string, string>;
  metodo?: string;
};

function avaliar(base: string, id: string, opcoes: OpcoesAvaliacao = {}): Promise<Response> {
  const headers: Record<string, string> = {
    "content-type": opcoes.tipo ?? "application/json",
    ...opcoes.headers,
  };
  const origem = opcoes.origem === undefined ? ORIGEM_PUBLICA : opcoes.origem;
  if (origem !== null) {
    headers.origin = origem;
  }
  if (opcoes.cookie !== undefined) {
    headers.cookie = opcoes.cookie;
  }
  if (opcoes.csrf !== undefined && opcoes.csrf !== null) {
    headers["x-csrf-token"] = opcoes.csrf;
  }
  return fetch(`${base}/api/profissional/ocorrencias/${id}/avaliacao`, {
    method: opcoes.metodo ?? "POST",
    redirect: "manual",
    headers,
    body: opcoes.corpo ?? JSON.stringify({ observacoes: OBSERVACOES }),
  });
}

function avaliarComSessao(base: string, sessao: SessaoHttp, id: string, opcoes: OpcoesAvaliacao = {}): Promise<Response> {
  return avaliar(base, id, { cookie: sessao.cookie, csrf: sessao.csrfToken, ...opcoes });
}

async function conteudoExposto(resposta: Response): Promise<string> {
  return `${await resposta.text()}\n${[...resposta.headers.entries()].map(([nome, valor]) => `${nome}: ${valor}`).join("\n")}`;
}

function sensiveis(oidc: ProvedorOidcHttps): string[] {
  return [...oidc.accessTokensEmitidos, ...oidc.refreshTokensEmitidos, CLIENT_SECRET, ASSUNTO, "Bearer", "resource_access"];
}

function cabecalhosDeSeguranca(resposta: Response): void {
  expect(resposta.headers.get("cache-control")).toBe("no-store");
  expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
  expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
  expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
}

function avaliacoesRecebidas(upstream: UpstreamDescartavel, desde = 0): RequisicaoRecebida[] {
  return upstream.requisicoes.slice(desde).filter((recebida) => recebida.metodo === "POST");
}

async function sessaoAtiva(base: string, cookie: string): Promise<number> {
  return (await fetch(`${base}/api/profissional/auth/sessao`, { headers: { cookie } })).status;
}

describe("POST /api/profissional/ocorrencias/{id}/avaliacao na composição real do Next.js", () => {
  beforeAll(async () => {
    provedor = await iniciarProvedorOidcHttps();
    provedor.definirPapeisAccessToken(["REGULADOR"]);
    api = await iniciarUpstream((requisicao, resposta) => {
      const problema = (status: number, campos: Record<string, unknown>) =>
        responderJson(
          resposta,
          status,
          { type: "about:blank", status, detail: "detalhe interno", instance: requisicao.caminho, ...campos },
          "application/problem+json",
        );
      if (requisicao.metodo === "GET") {
        if (requisicao.caminho === `/api/v1/ocorrencias/${ID.concorrencia}`) {
          responderJson(resposta, 200, DETALHE);
        } else if (requisicao.caminho === "/api/v1/ocorrencias?page=0&size=20") {
          responderJson(resposta, 200, PAGINA);
        } else {
          resposta.writeHead(500);
          resposta.end();
        }
        return;
      }
      const id = /^\/api\/v1\/ocorrencias\/([^/]+)\/avaliacao$/.exec(requisicao.caminho)?.[1] ?? "";
      switch (id) {
        case ID.inexistente:
          problema(404, { codigo: "OCORRENCIA_NAO_ENCONTRADA" });
          return;
        case ID.semPermissao:
          resposta.writeHead(403, { "WWW-Authenticate": 'Bearer error="insufficient_scope"' });
          resposta.end();
          return;
        case ID.bearerRejeitado:
          resposta.writeHead(401, { "WWW-Authenticate": 'Bearer error="invalid_token"' });
          resposta.end();
          return;
        case ID.erroInterno:
          problema(500, { codigo: "ERRO_INTERNO" });
          return;
        case ID.conexaoEncerrada:
          resposta.destroy();
          return;
        case ID.redirecionamento:
          resposta.writeHead(307, { Location: `/api/v1/ocorrencias/${ID.confirmavel}/avaliacao` });
          resposta.end();
          return;
        case ID.confirmacaoDivergente:
          responderJson(resposta, 200, { id: ID.confirmavel, status: "AVALIADA", avaliadaEm: AVALIADA_EM });
          return;
        case ID.retida:
          liberarAvaliacaoRetida = () =>
            responderJson(resposta, 200, { id, status: "AVALIADA", avaliadaEm: AVALIADA_EM, observacoes: "texto persistido" });
          return;
        case ID.limite: {
          const { observacoes } = JSON.parse(requisicao.corpo) as { observacoes: string };
          if ([...observacoes.trim()].length > 4000) {
            problema(422, { codigo: "TAMANHO_EXCEDIDO", campo: "observacoes" });
            return;
          }
          responderJson(resposta, 200, { id, status: "AVALIADA", avaliadaEm: AVALIADA_EM });
          return;
        }
        default:
          if (avaliadas.has(id)) {
            problema(409, { codigo: "OCORRENCIA_JA_AVALIADA" });
            return;
          }
          avaliadas.add(id);
          responderJson(resposta, 200, {
            id,
            status: "AVALIADA",
            avaliadaEm: AVALIADA_EM,
            avaliadorSubject: ASSUNTO,
            observacoes: "texto persistido",
          });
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

  it("confirma a avaliação com um único POST autenticado e devolve somente id, status e avaliadaEm", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const sessao = await autenticar(base, oidc);
    const consultasAntes = upstream.requisicoes.length;

    const resposta = await avaliarComSessao(base, sessao, ID.confirmavel, {
      headers: {
        authorization: "Bearer token-forjado-pelo-navegador",
        "x-role": "REGULADOR",
        "x-forwarded-user": "outro-profissional",
        "x-forwarded-host": "atacante.exemplo.test",
      },
    });

    expect(resposta.status).toBe(200);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expect(resposta.headers.getSetCookie()).toEqual([]);
    cabecalhosDeSeguranca(resposta);
    const exposto = await conteudoExposto(resposta);
    expect(JSON.parse(exposto.split("\n")[0] ?? "")).toEqual({
      id: ID.confirmavel,
      status: "AVALIADA",
      avaliadaEm: AVALIADA_EM,
    });
    for (const sensivel of [...sensiveis(oidc), sessao.csrfToken, sessao.cookie.split("=")[1] ?? "", "texto persistido"]) {
      expect(exposto).not.toContain(sensivel);
    }

    const encaminhadas = upstream.requisicoes.slice(consultasAntes);
    expect(encaminhadas.map((recebida) => [recebida.metodo, recebida.caminho])).toEqual([
      ["POST", `/api/v1/ocorrencias/${ID.confirmavel}/avaliacao`],
    ]);
    const [enviada] = encaminhadas;
    expect(enviada?.corpo).toBe(JSON.stringify({ observacoes: OBSERVACOES }));
    expect(enviada?.headers["content-type"]).toBe("application/json");
    expect(enviada?.headers.accept).toBe("application/json");
    expect(oidc.accessTokensEmitidos).toContain(enviada?.headers.authorization?.slice("Bearer ".length));
    for (const proibido of ["cookie", "origin", "x-csrf-token", "x-role", "x-forwarded-user"]) {
      expect(enviada?.headers[proibido], proibido).toBeUndefined();
    }
    expect(enviada?.headers["x-forwarded-host"]).not.toBe("atacante.exemplo.test");
  });

  it("repetição sobre ocorrência já avaliada responde 409 sem sobrescrita", async () => {
    const { base } = exigir(servidor);
    const sessao = await autenticar(base, exigir(provedor));

    const resposta = await avaliarComSessao(base, sessao, ID.confirmavel, {
      corpo: JSON.stringify({ observacoes: "Tentativa de sobrescrita." }),
    });
    const texto = await resposta.text();

    expect(resposta.status).toBe(409);
    expect(JSON.parse(texto)).toEqual({ codigo: "OCORRENCIA_JA_AVALIADA", mensagem: "A ocorrência já foi avaliada." });
    expect(texto).not.toContain("detalhe interno");
  });

  it("sem sessão, com Origin inválida ou CSRF inválido não envia a avaliação e preserva a sessão", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const sessao = await autenticar(base, oidc);
    const outra = await autenticar(base, oidc);
    const consultasAntes = upstream.requisicoes.length;
    const renovacoesAntes = oidc.renovacoesRecebidas.length;

    const semSessao = await avaliar(base, ID.confirmavel, { csrf: sessao.csrfToken });
    const forjada = await avaliar(base, ID.confirmavel, { cookie: `${COOKIE_SESSAO}=${"a".repeat(43)}`, csrf: "x" });
    const rejeitadas = await Promise.all([
      avaliarComSessao(base, sessao, ID.confirmavel, { origem: null }),
      avaliarComSessao(base, sessao, ID.confirmavel, { origem: "null" }),
      avaliarComSessao(base, sessao, ID.confirmavel, { origem: "https://outra.exemplo.test" }),
      avaliarComSessao(base, sessao, ID.confirmavel, { csrf: null }),
      avaliarComSessao(base, sessao, ID.confirmavel, { csrf: "token-incorreto" }),
      avaliarComSessao(base, sessao, ID.confirmavel, { csrf: outra.csrfToken }),
    ]);

    expect(semSessao.status).toBe(401);
    expect(await semSessao.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    expect(semSessao.headers.getSetCookie()).toEqual([]);
    expect(forjada.status).toBe(401);
    expect(forjada.headers.getSetCookie()).toEqual([]);
    for (const resposta of rejeitadas) {
      expect(resposta.status).toBe(403);
      expect(await resposta.json()).toMatchObject({ codigo: "CSRF_INVALIDO" });
      expect(resposta.headers.getSetCookie()).toEqual([]);
      cabecalhosDeSeguranca(resposta);
    }
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
    expect(oidc.renovacoesRecebidas).toHaveLength(renovacoesAntes);
    expect(await sessaoAtiva(base, sessao.cookie)).toBe(200);
    expect(await sessaoAtiva(base, outra.cookie)).toBe(200);
  });

  it.each([
    ["identificador malformado", "123", {}, 400, "PARAMETRO_INVALIDO"],
    ["identificador com chaves codificadas", `%7B${ID.confirmavel}%7D`, {}, 400, "PARAMETRO_INVALIDO"],
    ["Content-Type incorreto", ID.confirmavel, { tipo: "text/plain" }, 415, "TIPO_DE_CONTEUDO_NAO_SUPORTADO"],
    ["JSON inválido", ID.confirmavel, { corpo: "{" }, 400, "CORPO_INVALIDO"],
    ["observações não textuais", ID.confirmavel, { corpo: '{"observacoes":42}' }, 400, "CORPO_INVALIDO"],
    [
      "autoria falsificada",
      ID.confirmavel,
      { corpo: JSON.stringify({ observacoes: OBSERVACOES, issuer: "https://falso", subject: "outro", papel: "REGULADOR" }) },
      400,
      "CORPO_INVALIDO",
    ],
    ["observações ausentes", ID.confirmavel, { corpo: "{}" }, 422, "OBRIGATORIO"],
    ["observações nulas", ID.confirmavel, { corpo: '{"observacoes":null}' }, 422, "OBRIGATORIO"],
    [
      "corpo excedente",
      ID.confirmavel,
      { corpo: JSON.stringify({ observacoes: "a".repeat(64 * 1024) }) },
      413,
      "CORPO_MUITO_GRANDE",
    ],
  ] as const)("%s é rejeitado sem renovar tokens nem enviar a avaliação", async (_caso, id, opcoes, status, codigo) => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const sessao = await autenticar(base, oidc);
    const consultasAntes = upstream.requisicoes.length;
    const renovacoesAntes = oidc.renovacoesRecebidas.length;

    const resposta = await avaliarComSessao(base, sessao, id, opcoes);

    expect(resposta.status).toBe(status);
    expect(await resposta.json()).toMatchObject({ codigo });
    cabecalhosDeSeguranca(resposta);
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
    expect(oidc.renovacoesRecebidas).toHaveLength(renovacoesAntes);
  });

  it("preserva Unicode, whitespace e caracteres suplementares e respeita o limite de 4000 pontos de código da API", async () => {
    const { base } = exigir(servidor);
    const upstream = exigir(api);
    const sessao = await autenticar(base, exigir(provedor));
    const consultasAntes = upstream.requisicoes.length;
    const unicode = "  \tAvaliação 𝄞 😀 \r\nfim　 ";
    const limite = "𝄞".repeat(4000);
    const excedente = "𝄞".repeat(4001);

    const respostaUnicode = await avaliarComSessao(base, sessao, ID.limite, { corpo: JSON.stringify({ observacoes: unicode }) });
    const respostaLimite = await avaliarComSessao(base, sessao, ID.limite, { corpo: JSON.stringify({ observacoes: limite }) });
    const respostaExcedente = await avaliarComSessao(base, sessao, ID.limite, {
      corpo: JSON.stringify({ observacoes: excedente }),
    });

    expect(respostaUnicode.status).toBe(200);
    expect(respostaLimite.status).toBe(200);
    expect(respostaExcedente.status).toBe(422);
    expect(await respostaExcedente.json()).toEqual({
      codigo: "TAMANHO_EXCEDIDO",
      campo: "observacoes",
      mensagem: "As observações excedem o tamanho máximo permitido.",
    });
    const recebidas = avaliacoesRecebidas(upstream, consultasAntes).map(
      (recebida) => (JSON.parse(recebida.corpo) as { observacoes: string }).observacoes,
    );
    expect(recebidas).toEqual([unicode, limite, excedente]);
  });

  it.each([
    ["404", ID.inexistente, 404, { codigo: "OCORRENCIA_NAO_ENCONTRADA", mensagem: "A ocorrência não foi encontrada." }],
    [
      "403",
      ID.semPermissao,
      403,
      { codigo: "ACESSO_NEGADO", mensagem: "O perfil autenticado não tem permissão para avaliar ocorrências." },
    ],
  ] as const)("%s da API é traduzido sem detalhes internos, sem incerteza e sem repetição", async (_caso, id, status, corpo) => {
    const { base } = exigir(servidor);
    const upstream = exigir(api);
    const sessao = await autenticar(base, exigir(provedor));
    const consultasAntes = upstream.requisicoes.length;

    const resposta = await avaliarComSessao(base, sessao, id);
    const texto = await resposta.text();

    expect(resposta.status).toBe(status);
    expect(JSON.parse(texto)).toEqual(corpo);
    expect(resposta.headers.get("www-authenticate")).toBeNull();
    expect(texto).not.toContain("detalhe interno");
    expect(avaliacoesRecebidas(upstream, consultasAntes)).toHaveLength(1);
    expect(await sessaoAtiva(base, sessao.cookie)).toBe(200);
  });

  it("401 da API encerra a sessão no servidor sem Set-Cookie e sem repetir o POST", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const sessao = await autenticar(base, oidc);
    const consultasAntes = upstream.requisicoes.length;
    const renovacoesAntes = oidc.renovacoesRecebidas.length;

    const resposta = await avaliarComSessao(base, sessao, ID.bearerRejeitado);

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ autenticado: false, codigo: "AUTENTICACAO_REJEITADA" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(resposta.headers.get("www-authenticate")).toBeNull();
    expect(avaliacoesRecebidas(upstream, consultasAntes)).toHaveLength(1);
    expect(oidc.renovacoesRecebidas).toHaveLength(renovacoesAntes + 1);
    expect(await sessaoAtiva(base, sessao.cookie)).toBe(401);
  });

  it.each([
    ["500 da API", ID.erroInterno, 502, "FALHA_DE_COMUNICACAO"],
    ["conexão encerrada", ID.conexaoEncerrada, 502, "FALHA_DE_COMUNICACAO"],
    ["redirecionamento", ID.redirecionamento, 502, "FALHA_DE_COMUNICACAO"],
    ["confirmação com id divergente", ID.confirmacaoDivergente, 502, "RESPOSTA_INVALIDA"],
  ] as const)("%s responde com avaliação incerta e exatamente um POST", async (_caso, id, status, codigo) => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const sessao = await autenticar(base, oidc);
    const consultasAntes = upstream.requisicoes.length;

    const resposta = await avaliarComSessao(base, sessao, id);
    const exposto = await conteudoExposto(resposta);

    expect(resposta.status).toBe(status);
    const corpo = JSON.parse(exposto.split("\n")[0] ?? "") as Record<string, unknown>;
    expect(corpo).toMatchObject({ codigo, avaliacaoIncerta: true });
    expect(Object.keys(corpo).sort()).toEqual(["avaliacaoIncerta", "codigo", "mensagem"]);
    expect(exposto).not.toContain("detalhe interno");
    for (const sensivel of sensiveis(oidc)) {
      expect(exposto).not.toContain(sensivel);
    }
    expect(upstream.requisicoes.slice(consultasAntes).map((recebida) => [recebida.metodo, recebida.caminho])).toEqual([
      ["POST", `/api/v1/ocorrencias/${id}/avaliacao`],
    ]);
    expect(await sessaoAtiva(base, sessao.cookie)).toBe(200);
  });

  it.each(["GET", "HEAD", "OPTIONS", "PUT", "PATCH", "DELETE"])(
    "%s responde 405 com Allow: POST sem consultar a API nem renovar tokens",
    async (metodo) => {
      const { base } = exigir(servidor);
      const oidc = exigir(provedor);
      const upstream = exigir(api);
      const sessao = await autenticar(base, oidc);
      const consultasAntes = upstream.requisicoes.length;
      const renovacoesAntes = oidc.renovacoesRecebidas.length;
      const semCorpo = metodo === "GET" || metodo === "HEAD";

      const resposta = await fetch(`${base}/api/profissional/ocorrencias/${ID.confirmavel}/avaliacao`, {
        method: metodo,
        redirect: "manual",
        headers: {
          cookie: sessao.cookie,
          origin: ORIGEM_PUBLICA,
          "x-csrf-token": sessao.csrfToken,
          "content-type": "application/json",
          "access-control-request-method": "POST",
        },
        body: semCorpo ? undefined : JSON.stringify({ observacoes: OBSERVACOES }),
      });

      expect(resposta.status).toBe(405);
      expect(resposta.headers.get("allow")).toBe("POST");
      cabecalhosDeSeguranca(resposta);
      expect(resposta.headers.get("access-control-allow-methods")).toBeNull();
      expect(await resposta.text()).toBe("");
      expect(resposta.headers.getSetCookie()).toEqual([]);
      expect(upstream.requisicoes).toHaveLength(consultasAntes);
      expect(oidc.renovacoesRecebidas).toHaveLength(renovacoesAntes);
    },
  );

  it("avaliação, detalhe e listagem simultâneos da mesma sessão compartilham uma única renovação", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const sessao = await autenticar(base, oidc);
    const renovacoesAntes = oidc.renovacoesRecebidas.length;
    const emitidosAntes = oidc.accessTokensEmitidos.length;
    const refreshDaSessao = oidc.refreshTokensEmitidos.at(-1);
    const consultasAntes = upstream.requisicoes.length;

    const retencao = oidc.reterRenovacoes();
    const avaliacao = avaliarComSessao(base, sessao, ID.concorrencia);
    await oidc.aguardarRenovacoes(renovacoesAntes + 1);
    const detalhe = fetch(`${base}/api/profissional/ocorrencias/${ID.concorrencia}`, { headers: comVinculo(sessao.cookie) });
    const listagem = fetch(`${base}/api/profissional/ocorrencias?page=0&size=20`, { headers: comVinculo(sessao.cookie) });
    expect(await sessaoAtiva(base, sessao.cookie)).toBe(200);
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
    retencao.liberar();
    const respostas = await Promise.all([avaliacao, detalhe, listagem]);

    expect(respostas.map((resposta) => resposta.status)).toEqual([200, 200, 200]);
    expect(oidc.renovacoesRecebidas.slice(renovacoesAntes)).toEqual([refreshDaSessao]);
    expect(oidc.reutilizacoesRejeitadas).toEqual([]);
    expect(oidc.accessTokensEmitidos).toHaveLength(emitidosAntes + 1);
    const accessRenovado = oidc.accessTokensEmitidos.at(-1);
    const encaminhadas = upstream.requisicoes.slice(consultasAntes);
    expect(encaminhadas).toHaveLength(3);
    for (const recebida of encaminhadas) {
      expect(recebida.headers.authorization).toBe(`Bearer ${accessRenovado}`);
    }
    expect(avaliacoesRecebidas(upstream, consultasAntes)).toHaveLength(1);
    expect(await (respostas[0] as Response).json()).toEqual({
      id: ID.concorrencia,
      status: "AVALIADA",
      avaliadaEm: AVALIADA_EM,
    });
  });

  it("logout durante a renovação responde 401 sem enviar a avaliação e sem expirar cookie tardiamente", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const sessao = await autenticar(base, oidc);
    const renovacoesAntes = oidc.renovacoesRecebidas.length;
    const consultasAntes = upstream.requisicoes.length;

    const retencao = oidc.reterRenovacoes();
    const pendente = avaliarComSessao(base, sessao, ID.logout);
    await oidc.aguardarRenovacoes(renovacoesAntes + 1);
    const logout = await fetch(`${base}/api/profissional/auth/logout`, {
      method: "POST",
      headers: { cookie: sessao.cookie, origin: ORIGEM_PUBLICA, "x-csrf-token": sessao.csrfToken },
    });
    expect(logout.status).toBe(204);
    const nova = await autenticar(base, oidc);
    retencao.liberar();
    const resposta = await pendente;

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
    const posterior = await avaliarComSessao(base, sessao, ID.logout);
    expect(posterior.status).toBe(401);
    expect(upstream.requisicoes).toHaveLength(consultasAntes);
    expect(await sessaoAtiva(base, nova.cookie)).toBe(200);
  });

  it("perda da autoridade depois do despacho responde 409 SESSAO_ALTERADA incerta, sem expor a confirmação da API", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const sessao = await autenticar(base, oidc);
    const antes = avaliacoesRecebidas(upstream).length;

    const pendente = avaliarComSessao(base, sessao, ID.retida);
    await vi.waitFor(() => expect(avaliacoesRecebidas(upstream)).toHaveLength(antes + 1));
    const logout = await fetch(`${base}/api/profissional/auth/logout`, {
      method: "POST",
      headers: { cookie: sessao.cookie, origin: ORIGEM_PUBLICA, "x-csrf-token": sessao.csrfToken },
    });
    liberarAvaliacaoRetida?.();
    const resposta = await pendente;
    const texto = await resposta.text();

    expect(logout.status).toBe(204);
    expect(resposta.status).toBe(409);
    expect(JSON.parse(texto)).toMatchObject({ codigo: "SESSAO_ALTERADA", avaliacaoIncerta: true });
    expect(texto).not.toContain(AVALIADA_EM);
    expect(texto).not.toContain("texto persistido");
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(avaliacoesRecebidas(upstream)).toHaveLength(antes + 1);
  });

  it("leituras exigem o vínculo da sessão apresentada e distinguem VINCULO_SESSAO_INVALIDO de ACESSO_NEGADO antes da API", async () => {
    const { base } = exigir(servidor);
    const oidc = exigir(provedor);
    const upstream = exigir(api);
    const sessao = await autenticar(base, oidc);
    const outra = await autenticar(base, oidc);
    const antes = upstream.requisicoes.length;

    const semVinculo = await fetch(`${base}/api/profissional/ocorrencias?page=0&size=20`, { headers: { cookie: sessao.cookie } });
    const vinculoDeOutra = await fetch(`${base}/api/profissional/ocorrencias/${ID.concorrencia}`, {
      headers: { cookie: sessao.cookie, "x-csrf-token": outra.csrfToken },
    });

    expect(semVinculo.status).toBe(403);
    expect(await semVinculo.json()).toMatchObject({ codigo: "VINCULO_SESSAO_INVALIDO" });
    expect(vinculoDeOutra.status).toBe(403);
    expect(await vinculoDeOutra.json()).toMatchObject({ codigo: "VINCULO_SESSAO_INVALIDO" });
    expect(upstream.requisicoes).toHaveLength(antes);
    const comVinculoCorreto = await fetch(`${base}/api/profissional/ocorrencias?page=0&size=20`, { headers: comVinculo(sessao.cookie) });
    expect(comVinculoCorreto.status).toBe(200);
    const semPapel = await avaliarComSessao(base, sessao, ID.semPermissao);
    expect(semPapel.status).toBe(403);
    expect(await semPapel.json()).toMatchObject({ codigo: "ACESSO_NEGADO" });
  });

});
