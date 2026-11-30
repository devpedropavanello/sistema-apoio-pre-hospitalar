import { afterEach, describe, expect, it, vi } from "vitest";

import type { ConfiguracaoProfissional } from "../src/lib/autenticacao/configuracao";
import { criarRenovadorTokens, type RenovadorTokens } from "../src/lib/autenticacao/renovacao";
import { criarServicoSessoes, type DadosSessaoProfissional } from "../src/lib/autenticacao/sessao";
import { criarAvaliacaoOcorrenciaProfissionalHandler } from "../src/lib/ocorrencias/avaliacao-profissional-handler";
import { criarConsultaOcorrenciasProfissionalHandler } from "../src/lib/ocorrencias/consulta-profissional-handler";
import { criarDetalheOcorrenciaProfissionalHandler } from "../src/lib/ocorrencias/detalhe-profissional-handler";
import { CONFIGURACAO, ORIGEM_PUBLICA, criarProvedorFalso, type OpcoesProvedorFalso } from "./helpers/provedor-oidc-falso";
import { comVinculo, criarSessaoDeTeste } from "./helpers/sessao-de-teste";
import {
  iniciarUpstream,
  origemSemServidor,
  responderJson,
  type ComportamentoUpstream,
  type RequisicaoRecebida,
  type UpstreamDescartavel,
} from "./helpers/upstream";

const COOKIE_SESSAO = "__Host-aph-sessao";
const CINCO_MINUTOS = 300_000;
const ID = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const AVALIADA_EM = "2026-11-13T15:00:00.123456Z";
const ACCESS_ATUAL = "access-token-atual-confidencial";
const ACCESS_RENOVADO = "access-token-renovado-confidencial";
const REFRESH_ATUAL = "refresh-token-atual-confidencial";
const OBSERVACOES = "Avaliação manual sintética.";
const LIMITE_CORPO_BYTES = 64 * 1024;
const CAMINHO_API = `/api/v1/ocorrencias/${ID}/avaliacao`;

const CONFIRMACAO = { id: ID, status: "AVALIADA", avaliadaEm: AVALIADA_EM };

const DETALHE = {
  id: ID,
  status: "RECEBIDA",
  registradaEm: "2026-10-20T15:00:00.123456Z",
  descricao: "Descrição sintética de teste.",
  telefoneContato: "+5500000000000",
  localizacao: { latitude: null, longitude: null, enderecoInformado: "Rua Fictícia, 100" },
};

const PAGINA = {
  itens: [{ id: ID, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" }],
  page: 0,
  size: 20,
  totalElementos: 1,
  totalPaginas: 1,
};

const upstreamsAbertos: UpstreamDescartavel[] = [];

async function subir(comportamento: ComportamentoUpstream): Promise<UpstreamDescartavel> {
  const upstream = await iniciarUpstream(comportamento);
  upstreamsAbertos.push(upstream);
  return upstream;
}

function confirmar(corpo: unknown = CONFIRMACAO): ComportamentoUpstream {
  return (_requisicao, resposta) => responderJson(resposta, 200, corpo);
}

function problema(status: number, campos: Record<string, unknown>): ComportamentoUpstream {
  return (requisicao, resposta) =>
    responderJson(
      resposta,
      status,
      { type: "about:blank", title: "Problema", status, detail: "detalhe interno da API", instance: requisicao.caminho, ...campos },
      "application/problem+json",
    );
}

function tokensRenovados(access = ACCESS_RENOVADO): Response {
  return new Response(
    JSON.stringify({
      access_token: access,
      token_type: "Bearer",
      expires_in: 300,
      refresh_token: "refresh-token-rotacionado-confidencial",
    }),
    { status: 200, headers: { "content-type": "application/json" } },
  );
}

type OpcoesAvaliacao = {
  cookie?: string;
  origem?: string | null;
  csrf?: string | null;
  corpo?: BodyInit | null;
  tipo?: string | null;
  headers?: Record<string, string>;
  consulta?: string;
};

async function cenario(
  comportamento: ComportamentoUpstream = confirmar(),
  opcoes: {
    provedor?: OpcoesProvedorFalso;
    origem?: string | null;
    timeoutMs?: number;
    obterConfiguracao?: () => ConfiguracaoProfissional;
    renovador?: (padrao: RenovadorTokens, servico: ReturnType<typeof criarServicoSessoes>) => RenovadorTokens;
  } = {},
) {
  let agora = 10_000_000;
  const relogio = () => agora;
  const servico = criarServicoSessoes({ relogio });
  const provedor = criarProvedorFalso({ respostaToken: () => tokensRenovados(), ...opcoes.provedor });
  const renovadorPadrao = criarRenovadorTokens({
    servico,
    obterConfiguracao: () => CONFIGURACAO,
    obterProvedor: () => provedor.provedor,
    relogio,
  });
  const renovador = opcoes.renovador ? opcoes.renovador(renovadorPadrao, servico) : renovadorPadrao;
  const upstream = await subir(comportamento);
  const origem = opcoes.origem === undefined ? upstream.origem : (opcoes.origem ?? undefined);
  const dependencias = {
    servico,
    renovador,
    obterOrigem: () => origem,
    timeoutMs: opcoes.timeoutMs ?? 2000,
  };
  const avaliacao = criarAvaliacaoOcorrenciaProfissionalHandler({
    ...dependencias,
    obterConfiguracao: opcoes.obterConfiguracao ?? (() => CONFIGURACAO),
  });
  const detalhe = criarDetalheOcorrenciaProfissionalHandler(dependencias);
  const listagem = criarConsultaOcorrenciasProfissionalHandler(dependencias);

  function criarSessao(dados: Partial<DadosSessaoProfissional> = {}) {
    const criada = criarSessaoDeTeste(servico, {
      assunto: "profissional-ficticio",
      nivelAutenticacao: 2,
      accessToken: ACCESS_ATUAL,
      accessTokenExpiraEm: agora + CINCO_MINUTOS,
      refreshToken: REFRESH_ATUAL,
      ...dados,
    });
    return criada;
  }

  function avaliar(id: string, opcoesRequisicao: OpcoesAvaliacao = {}): Promise<Response> {
    const headers: Record<string, string> = { ...opcoesRequisicao.headers };
    const origemRequisicao = opcoesRequisicao.origem === undefined ? ORIGEM_PUBLICA : opcoesRequisicao.origem;
    if (origemRequisicao !== null) {
      headers.origin = origemRequisicao;
    }
    if (opcoesRequisicao.cookie !== undefined) {
      headers.cookie = opcoesRequisicao.cookie;
    }
    if (opcoesRequisicao.csrf !== undefined && opcoesRequisicao.csrf !== null) {
      headers["x-csrf-token"] = opcoesRequisicao.csrf;
    }
    const tipo = opcoesRequisicao.tipo === undefined ? "application/json" : opcoesRequisicao.tipo;
    if (tipo !== null) {
      headers["content-type"] = tipo;
    }
    const corpo =
      opcoesRequisicao.corpo === undefined ? JSON.stringify({ observacoes: OBSERVACOES }) : opcoesRequisicao.corpo;
    const request = new Request(
      `${ORIGEM_PUBLICA}/api/profissional/ocorrencias/${encodeURIComponent(id)}/avaliacao${opcoesRequisicao.consulta ?? ""}`,
      { method: "POST", headers, body: corpo },
    );
    return avaliacao(request, { params: Promise.resolve({ id }) });
  }

  function avaliarComSessao(
    sessao: { cookie: string; csrfToken: string },
    opcoesRequisicao: OpcoesAvaliacao = {},
    id = ID,
  ): Promise<Response> {
    return avaliar(id, { cookie: sessao.cookie, csrf: sessao.csrfToken, ...opcoesRequisicao });
  }

  return {
    servico,
    provedor,
    upstream,
    detalhe,
    listagem,
    avaliar,
    avaliarComSessao,
    criarSessao,
    avancar: (ms: number) => {
      agora += ms;
    },
  };
}

function cabecalhosDeSeguranca(resposta: Response): void {
  expect(resposta.headers.get("cache-control")).toBe("no-store");
  expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
  expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
  expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
}

function avaliacoesEnviadas(upstream: UpstreamDescartavel): RequisicaoRecebida[] {
  return upstream.requisicoes.filter((recebida) => recebida.metodo === "POST");
}

afterEach(async () => {
  vi.restoreAllMocks();
  await Promise.all(upstreamsAbertos.splice(0).map((upstream) => upstream.fechar()));
});

describe("POST /api/profissional/ocorrencias/{id}/avaliacao — configuração e Origin", () => {
  it("configuração OIDC inválida responde 503 sem ler a sessão nem enviar a avaliação", async () => {
    const ambiente = await cenario(confirmar(), {
      obterConfiguracao: () => {
        throw new Error("configuração ausente");
      },
    });
    const sessao = ambiente.criarSessao();
    const obterSessao = vi.spyOn(ambiente.servico, "obterSessao");

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(obterSessao).not.toHaveBeenCalled();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it.each([null, "", "javascript:alert(1)", "ftp://api.invalid", "nao-e-url"])(
    "BACKEND_API_ORIGIN %s responde 503 sem renovar tokens nem enviar a avaliação",
    async (origem) => {
      const ambiente = await cenario(confirmar(), { origem });
      const sessao = ambiente.criarSessao({ accessTokenExpiraEm: 10_000_000 });

      const resposta = await ambiente.avaliarComSessao(sessao);
      const corpo = (await resposta.json()) as Record<string, unknown>;

      expect(resposta.status).toBe(503);
      expect(corpo).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
      expect(corpo).not.toHaveProperty("avaliacaoIncerta");
      expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
      expect(ambiente.upstream.requisicoes).toHaveLength(0);
    },
  );

  it.each([
    ["ausente", null],
    ["null", "null"],
    ["divergente", "https://outra.exemplo.test"],
    ["com barra final", `${ORIGEM_PUBLICA}/`],
    ["com outra porta", `${ORIGEM_PUBLICA}:8443`],
    ["em HTTP", "http://painel.exemplo.test"],
    ["com caixa diferente", "https://PAINEL.exemplo.test"],
  ])("Origin %s responde 403 CSRF_INVALIDO sem ler a sessão nem enviar a avaliação", async (_caso, origem) => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();
    const obterSessao = vi.spyOn(ambiente.servico, "obterSessao");

    const resposta = await ambiente.avaliarComSessao(sessao, { origem });

    expect(resposta.status).toBe(403);
    expect(await resposta.json()).toEqual({
      codigo: "CSRF_INVALIDO",
      mensagem: "A requisição não passou na validação de segurança.",
    });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    cabecalhosDeSeguranca(resposta);
    expect(obterSessao).not.toHaveBeenCalled();
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("não considera Host nem X-Forwarded-Host para validar a Origin", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao, {
      origem: "https://atacante.exemplo.test",
      headers: { host: "atacante.exemplo.test", "x-forwarded-host": "atacante.exemplo.test" },
    });

    expect(resposta.status).toBe(403);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });
});

describe("POST /api/profissional/ocorrencias/{id}/avaliacao — sessão e CSRF", () => {
  it("responde 401 sem cookie de sessão, sem Set-Cookie e sem enviar a avaliação", async () => {
    const ambiente = await cenario();

    const resposta = await ambiente.avaliar(ID, { csrf: "token-qualquer" });

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    cabecalhosDeSeguranca(resposta);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it.each([
    ["forjado", `${COOKIE_SESSAO}=${"d".repeat(43)}`],
    ["malformado", `${COOKIE_SESSAO}=invalido`],
  ])("responde 401 sem emitir cookies para o cookie %s e sem enviar a avaliação", async (_caso, cookie) => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliar(ID, { cookie, csrf: sessao.csrfToken });

    expect(resposta.status).toBe(401);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("responde 401 para cookie de sessão duplicado", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliar(ID, { cookie: `${sessao.cookie}; ${sessao.cookie}`, csrf: sessao.csrfToken });

    expect(resposta.status).toBe(401);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("responde 401 para sessão expirada por inatividade sem renovar tokens", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();
    ambiente.avancar(15 * 60_000);

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(401);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.provedor.urlsConsultadas).toEqual([]);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("responde 401 para sessão já encerrada pelo logout", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();
    ambiente.servico.invalidarSessao(sessao.identificador);

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(401);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("não aceita Bearer enviado pelo navegador como substituto da sessão", async () => {
    const ambiente = await cenario();

    const resposta = await ambiente.avaliar(ID, { headers: { authorization: "Bearer token-do-navegador" }, csrf: "x" });

    expect(resposta.status).toBe(401);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it.each([
    ["ausente", null],
    ["vazio", ""],
    ["incorreto", "token-csrf-incorreto"],
  ])("token CSRF %s responde 403 preservando a sessão e sem enviar a avaliação", async (_caso, csrf) => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliar(ID, { cookie: sessao.cookie, csrf });

    expect(resposta.status).toBe(403);
    expect(await resposta.json()).toMatchObject({ codigo: "CSRF_INVALIDO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("token CSRF de outra sessão responde 403", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();
    const outra = ambiente.criarSessao();

    const resposta = await ambiente.avaliar(ID, { cookie: sessao.cookie, csrf: outra.csrfToken });

    expect(resposta.status).toBe(403);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("token CSRF do contexto pré-login responde 403", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();
    const contexto = ambiente.servico.iniciarContexto(sessao.marcador);

    const resposta = await ambiente.avaliar(ID, { cookie: sessao.cookie, csrf: contexto.csrfToken });

    expect(resposta.status).toBe(403);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("aceita o token CSRF somente no cabeçalho X-CSRF-Token", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliar(ID, {
      cookie: sessao.cookie,
      consulta: `?csrfToken=${sessao.csrfToken}`,
      corpo: JSON.stringify({ observacoes: OBSERVACOES, csrfToken: sessao.csrfToken }),
      headers: { authorization: sessao.csrfToken },
    });

    expect(resposta.status).toBe(403);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("não consome o token CSRF: a mesma sessão pode enviar outra avaliação depois de uma rejeição", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const rejeitada = await ambiente.avaliar(ID, { cookie: sessao.cookie, csrf: "incorreto" });
    const aceita = await ambiente.avaliarComSessao(sessao);

    expect(rejeitada.status).toBe(403);
    expect(aceita.status).toBe(200);
  });

  it("sem sessão responde 401 mesmo com identificador e corpo inválidos", async () => {
    const ambiente = await cenario();

    const resposta = await ambiente.avaliar("invalido", { corpo: "{", csrf: "x" });

    expect(resposta.status).toBe(401);
  });

  it("CSRF inválido responde 403 mesmo com identificador e corpo inválidos", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliar("invalido", { cookie: sessao.cookie, csrf: "x", corpo: "{" });

    expect(resposta.status).toBe(403);
  });
});

describe("POST /api/profissional/ocorrencias/{id}/avaliacao — identificador", () => {
  it.each([
    ["vazio", ""],
    ["curto", "123"],
    ["sem hífens", ID.replaceAll("-", "")],
    ["com chaves", `{${ID}}`],
    ["com espaço final", `${ID} `],
    ["com caractere não hexadecimal", `${ID.slice(0, -1)}g`],
    ["abreviado aceito por UUID.fromString", "1-1-1-1-1"],
    ["com urn", `urn:uuid:${ID}`],
    ["com barra", `${ID}/avaliacao`],
    ["com travessia", `../${ID}`],
    ["com quebra de linha", `${ID}\n`],
    ["com dígitos Unicode", ID.replace("9", "٩")],
  ])("identificador %s responde 400 sem renovar tokens nem enviar a avaliação", async (_caso, id) => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao({ accessTokenExpiraEm: 10_000_000 });

    const resposta = await ambiente.avaliarComSessao(sessao, {}, id);

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toEqual({
      codigo: "PARAMETRO_INVALIDO",
      campo: "id",
      mensagem: "O identificador da ocorrência é inválido.",
    });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("aceita UUID canônico em maiúsculas e o encaminha sem alteração", async () => {
    const maiusculo = ID.toUpperCase();
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao, {}, maiusculo);

    expect(resposta.status).toBe(200);
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.caminho)).toEqual([
      `/api/v1/ocorrencias/${maiusculo}/avaliacao`,
    ]);
  });
});

describe("POST /api/profissional/ocorrencias/{id}/avaliacao — payload", () => {
  it.each([
    ["ausente", null],
    ["text/plain", "text/plain"],
    ["formulário", "application/x-www-form-urlencoded"],
    ["multipart", "multipart/form-data; boundary=x"],
    ["application/problem+json", "application/problem+json"],
    ["application/jsonx", "application/jsonx"],
  ])("Content-Type %s responde 415 sem renovar tokens nem enviar a avaliação", async (_caso, tipo) => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao({ accessTokenExpiraEm: 10_000_000 });

    const resposta = await ambiente.avaliarComSessao(sessao, { tipo });

    expect(resposta.status).toBe(415);
    expect(await resposta.json()).toMatchObject({ codigo: "TIPO_DE_CONTEUDO_NAO_SUPORTADO" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it.each(["application/json; charset=utf-8", "Application/JSON", " application/json ;charset=UTF-8"])(
    "aceita Content-Type %s",
    async (tipo) => {
      const ambiente = await cenario();
      const sessao = ambiente.criarSessao();

      const resposta = await ambiente.avaliarComSessao(sessao, { tipo });

      expect(resposta.status).toBe(200);
    },
  );

  it("corpo acima de 64 KiB responde 413 sem renovar tokens nem enviar a avaliação", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao({ accessTokenExpiraEm: 10_000_000 });
    const corpo = JSON.stringify({ observacoes: "a".repeat(LIMITE_CORPO_BYTES) });

    const resposta = await ambiente.avaliarComSessao(sessao, { corpo });

    expect(resposta.status).toBe(413);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_MUITO_GRANDE" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it.each([
    ["vazio", ""],
    ["malformado", "{"],
    ["JSON com vírgula final", '{"observacoes":"a",}'],
    ["array", "[]"],
    ["texto", '"observações"'],
    ["número", "1"],
    ["null", "null"],
    ["observações numéricas", '{"observacoes":1}'],
    ["observações booleanas", '{"observacoes":true}'],
    ["observações em objeto", '{"observacoes":{"texto":"a"}}'],
    ["observações em array", '{"observacoes":["a"]}'],
    ["caractere de controle cru", '{"observacoes":"a\u0001b"}'],
    ["UTF-8 inválido", new Uint8Array([0x7b, 0x22, 0x6f, 0x22, 0x3a, 0x22, 0xff, 0x22, 0x7d])],
  ])("corpo %s responde 400 sem enviar a avaliação", async (_caso, corpo) => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao, { corpo });

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toEqual({
      codigo: "CORPO_INVALIDO",
      mensagem: "O corpo da requisição é inválido ou incompatível com o contrato.",
    });
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it.each([
    ["issuer", '"issuer":"https://identidade.falsa"'],
    ["subject", '"subject":"outro-profissional"'],
    ["sub", '"sub":"outro-profissional"'],
    ["autor", '"autor":{"issuer":"x","subject":"y"}'],
    ["papel", '"papel":"REGULADOR"'],
    ["roles", '"roles":["REGULADOR"]'],
    ["status", '"status":"AVALIADA"'],
    ["avaliadaEm", `"avaliadaEm":"${AVALIADA_EM}"`],
    ["id", `"id":"${ID}"`],
    ["__proto__", '"__proto__":{"papel":"REGULADOR"}'],
    ["constructor", '"constructor":{"prototype":{"papel":"REGULADOR"}}'],
  ])("propriedade adicional %s responde 400 sem enviar a avaliação", async (_caso, extra) => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao, { corpo: `{"observacoes":"${OBSERVACOES}",${extra}}` });

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_INVALIDO" });
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it.each([
    ["ausentes", "{}"],
    ["nulas", '{"observacoes":null}'],
  ])("observações %s respondem 422 OBRIGATORIO sem renovar tokens nem enviar a avaliação", async (_caso, corpo) => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao({ accessTokenExpiraEm: 10_000_000 });

    const resposta = await ambiente.avaliarComSessao(sessao, { corpo });

    expect(resposta.status).toBe(422);
    expect(await resposta.json()).toEqual({
      codigo: "OBRIGATORIO",
      campo: "observacoes",
      mensagem: "As observações são obrigatórias.",
    });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it.each([
    ["vazias", ""],
    ["somente espaços", "   "],
    ["somente whitespace Unicode", "  \t\n"],
  ])("observações %s são encaminhadas para validação de domínio na API", async (_caso, observacoes) => {
    const ambiente = await cenario(problema(422, { codigo: "OBRIGATORIO", campo: "observacoes" }));
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao, { corpo: JSON.stringify({ observacoes }) });

    expect(resposta.status).toBe(422);
    expect(await resposta.json()).toEqual({
      codigo: "OBRIGATORIO",
      campo: "observacoes",
      mensagem: "As observações são obrigatórias.",
    });
    expect(avaliacoesEnviadas(ambiente.upstream).map((recebida) => JSON.parse(recebida.corpo))).toEqual([{ observacoes }]);
  });

  it.each([
    ["whitespace nas bordas", "  \t Observação com bordas \n "],
    ["NFD sem normalização", "Avaliação"],
    ["NFC", "Avaliação"],
    ["caracteres suplementares", "𝄞 😀 𠀀"],
    ["espaço não separável e ideográfico", " texto　"],
    ["aspas, barras e escapes", 'texto "citado" \\ / </script>'],
    ["quebras de linha", "linha 1\r\nlinha 2 linha 3"],
  ])("preserva %s exatamente como recebido", async (_caso, observacoes) => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao, { corpo: JSON.stringify({ observacoes }) });

    expect(resposta.status).toBe(200);
    const [enviada] = avaliacoesEnviadas(ambiente.upstream);
    expect((JSON.parse(enviada?.corpo ?? "null") as { observacoes: string }).observacoes).toBe(observacoes);
  });

  it.each([
    ["NUL", '{"observacoes":"a\\u0000b"}', "a\u0000b"],
    ["surrogate isolado", '{"observacoes":"a\\ud800b"}', "a\ud800b"],
  ])("encaminha %s escapado para que a API aplique a regra de domínio", async (_caso, corpo, esperado) => {
    const ambiente = await cenario(problema(422, { codigo: "FORMATO_INVALIDO", campo: "observacoes" }));
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao, { corpo });

    expect(resposta.status).toBe(422);
    expect(await resposta.json()).toMatchObject({ codigo: "FORMATO_INVALIDO", campo: "observacoes" });
    const [enviada] = avaliacoesEnviadas(ambiente.upstream);
    expect(enviada?.corpo).not.toMatch(/[\u0000-\u001f]/);
    expect((JSON.parse(enviada?.corpo ?? "null") as { observacoes: string }).observacoes).toBe(esperado);
  });

  const limiteDaApi: ComportamentoUpstream = (requisicao, resposta) => {
    const { observacoes } = JSON.parse(requisicao.corpo) as { observacoes: string };
    if ([...observacoes.trim()].length > 4000) {
      problema(422, { codigo: "TAMANHO_EXCEDIDO", campo: "observacoes" })(requisicao, resposta, undefined as never);
      return;
    }
    responderJson(resposta, 200, CONFIRMACAO);
  };

  it.each([
    ["literais", (texto: string) => JSON.stringify({ observacoes: texto })],
    ["escapados", (texto: string) => `{"observacoes":"${[...texto].map(() => "\\ud834\\udd1e").join("")}"}`],
  ])("4000 pontos de código suplementares %s são encaminhados integralmente e confirmados", async (_caso, serializar) => {
    const observacoes = "𝄞".repeat(4000);
    const ambiente = await cenario(limiteDaApi);
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao, { corpo: serializar(observacoes) });

    expect(resposta.status).toBe(200);
    const [enviada] = avaliacoesEnviadas(ambiente.upstream);
    expect((JSON.parse(enviada?.corpo ?? "null") as { observacoes: string }).observacoes).toBe(observacoes);
  });

  it("4001 pontos de código suplementares são encaminhados e o 422 TAMANHO_EXCEDIDO da API é preservado", async () => {
    const observacoes = "𝄞".repeat(4001);
    const ambiente = await cenario(limiteDaApi);
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao, { corpo: JSON.stringify({ observacoes }) });

    expect(resposta.status).toBe(422);
    expect(await resposta.json()).toEqual({
      codigo: "TAMANHO_EXCEDIDO",
      campo: "observacoes",
      mensagem: "As observações excedem o tamanho máximo permitido.",
    });
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
  });
});

describe("POST /api/profissional/ocorrencias/{id}/avaliacao — encaminhamento e confirmação", () => {
  it("confirma a avaliação somente com id, status e avaliadaEm", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(200);
    expect(await resposta.json()).toEqual(CONFIRMACAO);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expect(resposta.headers.getSetCookie()).toEqual([]);
    cabecalhosDeSeguranca(resposta);
  });

  it("encaminha um único POST fixo com o Bearer da sessão, cabeçalhos próprios e somente as observações", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    await ambiente.avaliarComSessao(sessao, {
      consulta: "?destino=https://atacante.exemplo.test&issuer=x",
      headers: {
        authorization: "Bearer token-forjado-pelo-navegador",
        referer: `${ORIGEM_PUBLICA}/profissional`,
        "x-forwarded-for": "203.0.113.10",
        "x-forwarded-host": "atacante.exemplo.test",
        "x-forwarded-user": "outro-profissional",
        "x-role": "REGULADOR",
        "x-subject": "outro-profissional",
        accept: "text/html",
      },
    });

    const enviadas = ambiente.upstream.requisicoes;
    expect(enviadas).toHaveLength(1);
    const [enviada] = enviadas;
    expect(enviada?.metodo).toBe("POST");
    expect(enviada?.caminho).toBe(CAMINHO_API);
    expect(enviada?.corpo).toBe(JSON.stringify({ observacoes: OBSERVACOES }));
    expect(enviada?.headers.authorization).toBe(`Bearer ${ACCESS_ATUAL}`);
    expect(enviada?.headers["content-type"]).toBe("application/json");
    expect(enviada?.headers.accept).toBe("application/json");
    for (const proibido of [
      "cookie",
      "origin",
      "referer",
      "x-csrf-token",
      "x-forwarded-for",
      "x-forwarded-host",
      "x-forwarded-user",
      "x-role",
      "x-subject",
    ]) {
      expect(enviada?.headers[proibido], proibido).toBeUndefined();
    }
  });

  it("usa somente a origem configurada, descartando caminho e query da variável", async () => {
    const upstream = await subir(confirmar());
    const ambiente = await cenario(confirmar(), { origem: `${upstream.origem}/prefixo?x=1#f` });
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(200);
    expect(upstream.requisicoes.map((recebida) => recebida.caminho)).toEqual([CAMINHO_API]);
  });

  it("aceita id da API em minúsculas quando a avaliação usou maiúsculas", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao, {}, ID.toUpperCase());

    expect(resposta.status).toBe(200);
    expect(await resposta.json()).toEqual(CONFIRMACAO);
  });

  it.each(["2026-11-13T15:00:00Z", "2026-11-13T15:00:00.1Z", "2026-11-13T15:00:00.123Z", "2024-02-29T23:59:59.999999Z"])(
    "aceita avaliadaEm %s",
    async (avaliadaEm) => {
      const ambiente = await cenario(confirmar({ ...CONFIRMACAO, avaliadaEm }));
      const sessao = ambiente.criarSessao();

      const resposta = await ambiente.avaliarComSessao(sessao);

      expect(resposta.status).toBe(200);
      expect(await resposta.json()).toEqual({ ...CONFIRMACAO, avaliadaEm });
    },
  );

  it("descarta campos inesperados da confirmação", async () => {
    const ambiente = await cenario(
      confirmar({
        ...CONFIRMACAO,
        observacoes: "texto persistido",
        avaliadorIssuer: "https://identidade.exemplo.test",
        avaliadorSubject: "profissional-ficticio",
        avaliadorPapel: "REGULADOR",
        accessToken: ACCESS_ATUAL,
      }),
    );
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);
    const texto = await resposta.text();

    expect(resposta.status).toBe(200);
    expect(JSON.parse(texto)).toEqual(CONFIRMACAO);
    for (const sensivel of ["texto persistido", "avaliador", "profissional-ficticio", ACCESS_ATUAL, REFRESH_ATUAL]) {
      expect(texto).not.toContain(sensivel);
    }
  });

  it.each([
    ["id divergente", { ...CONFIRMACAO, id: "00000000-0000-4000-8000-000000000000" }],
    ["id ausente", { status: "AVALIADA", avaliadaEm: AVALIADA_EM }],
    ["id não UUID", { ...CONFIRMACAO, id: "1-1-1-1-1" }],
    ["status RECEBIDA", { ...CONFIRMACAO, status: "RECEBIDA" }],
    ["status em minúsculas", { ...CONFIRMACAO, status: "avaliada" }],
    ["status ausente", { id: ID, avaliadaEm: AVALIADA_EM }],
    ["avaliadaEm ausente", { id: ID, status: "AVALIADA" }],
    ["avaliadaEm numérica", { ...CONFIRMACAO, avaliadaEm: 1_763_046_000 }],
    ["avaliadaEm sem fuso", { ...CONFIRMACAO, avaliadaEm: "2026-11-13T15:00:00.123456" }],
    ["avaliadaEm com deslocamento", { ...CONFIRMACAO, avaliadaEm: "2026-11-13T12:00:00.123456-03:00" }],
    ["avaliadaEm com nanossegundos", { ...CONFIRMACAO, avaliadaEm: "2026-11-13T15:00:00.123456789Z" }],
    ["avaliadaEm com data inexistente", { ...CONFIRMACAO, avaliadaEm: "2026-02-30T15:00:00Z" }],
    ["avaliadaEm com hora inválida", { ...CONFIRMACAO, avaliadaEm: "2026-11-13T25:00:00Z" }],
    ["avaliadaEm em texto livre", { ...CONFIRMACAO, avaliadaEm: "ontem" }],
    ["array", [CONFIRMACAO]],
    ["null", null],
  ])("confirmação 200 com %s responde 502 RESPOSTA_INVALIDA com avaliação incerta", async (_caso, corpo) => {
    const ambiente = await cenario(confirmar(corpo));
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);
    const texto = await resposta.text();

    expect(resposta.status).toBe(502);
    expect(JSON.parse(texto)).toEqual({
      codigo: "RESPOSTA_INVALIDA",
      mensagem: expect.stringContaining("pode ter sido registrada") as unknown as string,
      avaliacaoIncerta: true,
    });
    expect(texto).not.toContain(AVALIADA_EM);
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
  });

  it("não escreve no console durante a avaliação", async () => {
    const espioes = (["log", "info", "warn", "error", "debug"] as const).map((metodo) =>
      vi.spyOn(console, metodo).mockImplementation(() => undefined),
    );
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(500);
      resposta.end();
    });
    const sessao = ambiente.criarSessao();

    await ambiente.avaliarComSessao(sessao);
    await ambiente.avaliarComSessao(sessao, { corpo: "{" });

    for (const espiao of espioes) {
      expect(espiao).not.toHaveBeenCalled();
    }
  });
});

describe("POST /api/profissional/ocorrencias/{id}/avaliacao — respostas determinísticas da API", () => {
  it("401 da API invalida a sessão e responde AUTENTICACAO_REJEITADA sem Set-Cookie e sem incerteza", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(401, { "WWW-Authenticate": 'Bearer error="invalid_token"' });
      resposta.end();
    });
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toEqual({
      autenticado: false,
      codigo: "AUTENTICACAO_REJEITADA",
      mensagem: "O serviço de ocorrências rejeitou a credencial da sessão; a avaliação não foi registrada.",
    });
    expect(resposta.headers.get("www-authenticate")).toBeNull();
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
  });

  it("403 da API responde ACESSO_NEGADO preservando a sessão", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(403, { "WWW-Authenticate": 'Bearer error="insufficient_scope"' });
      resposta.end();
    });
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(403);
    expect(await resposta.json()).toEqual({
      codigo: "ACESSO_NEGADO",
      mensagem: "O perfil autenticado não tem permissão para avaliar ocorrências.",
    });
    expect(resposta.headers.get("www-authenticate")).toBeNull();
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
  });

  it("404 com OCORRENCIA_NAO_ENCONTRADA responde 404 somente com código e mensagem", async () => {
    const ambiente = await cenario(problema(404, { codigo: "OCORRENCIA_NAO_ENCONTRADA" }));
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);
    const texto = await resposta.text();

    expect(resposta.status).toBe(404);
    expect(JSON.parse(texto)).toEqual({ codigo: "OCORRENCIA_NAO_ENCONTRADA", mensagem: "A ocorrência não foi encontrada." });
    expect(texto).not.toContain("detalhe interno");
    expect(texto).not.toContain("/api/v1");
  });

  it("409 com OCORRENCIA_JA_AVALIADA responde 409 sem sobrescrita nem retry", async () => {
    const ambiente = await cenario(problema(409, { codigo: "OCORRENCIA_JA_AVALIADA" }));
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);
    const texto = await resposta.text();

    expect(resposta.status).toBe(409);
    expect(JSON.parse(texto)).toEqual({ codigo: "OCORRENCIA_JA_AVALIADA", mensagem: "A ocorrência já foi avaliada." });
    expect(texto).not.toContain("detalhe interno");
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
  });

  it.each([
    ["OBRIGATORIO", "As observações são obrigatórias."],
    ["TAMANHO_EXCEDIDO", "As observações excedem o tamanho máximo permitido."],
    ["FORMATO_INVALIDO", "As observações contêm caracteres não permitidos."],
  ])("422 %s da API é preservado com mensagem do BFF", async (codigo, mensagem) => {
    const ambiente = await cenario(problema(422, { codigo, campo: "observacoes" }));
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);
    const texto = await resposta.text();

    expect(resposta.status).toBe(422);
    expect(JSON.parse(texto)).toEqual({ codigo, campo: "observacoes", mensagem });
    expect(texto).not.toContain("detalhe interno");
  });

  it.each([
    ["404 sem código", 404, problema(404, {})],
    ["404 com outro código", 404, problema(404, { codigo: "OUTRO" })],
    ["409 sem código", 409, problema(409, {})],
    ["422 de outro campo", 422, problema(422, { codigo: "OBRIGATORIO", campo: "descricao" })],
    ["422 com código desconhecido", 422, problema(422, { codigo: "<script>", campo: "observacoes" })],
    ["422 sem corpo JSON", 422, (_r: RequisicaoRecebida, resposta: Parameters<ComportamentoUpstream>[1]) => {
      resposta.writeHead(422);
      resposta.end("erro");
    }],
    ["400 da API", 400, problema(400, { codigo: "CORPO_INVALIDO" })],
  ] as const)("%s responde 502 RESPOSTA_INVALIDA com avaliação incerta", async (_caso, _status, comportamento) => {
    const ambiente = await cenario(comportamento as ComportamentoUpstream);
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA", avaliacaoIncerta: true });
  });
});

describe("POST /api/profissional/ocorrencias/{id}/avaliacao — resultados indeterminados", () => {
  function semResposta(status: number): ComportamentoUpstream {
    return (_requisicao, resposta) => {
      resposta.writeHead(status);
      resposta.end();
    };
  }

  it("500 da API responde 502 FALHA_DE_COMUNICACAO com avaliação incerta, sem afirmar rollback nem repetir", async () => {
    const ambiente = await cenario(problema(500, { codigo: "ERRO_INTERNO" }));
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);
    const corpo = (await resposta.json()) as { codigo: string; mensagem: string; avaliacaoIncerta: boolean };

    expect(resposta.status).toBe(502);
    expect(corpo).toEqual({
      codigo: "FALHA_DE_COMUNICACAO",
      mensagem: expect.stringContaining("pode ter sido registrada") as unknown as string,
      avaliacaoIncerta: true,
    });
    expect(corpo.mensagem).not.toMatch(/não foi registrada|desfeita|rollback/i);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
  });

  it("503 da API responde SERVICO_INDISPONIVEL com avaliação incerta", async () => {
    const ambiente = await cenario(semResposta(503));
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_INDISPONIVEL", avaliacaoIncerta: true });
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
  });

  it.each([201, 202, 204, 302, 405, 406, 415, 429, 502, 504])(
    "status %s inesperado responde 502 com avaliação incerta",
    async (status) => {
      const ambiente = await cenario(semResposta(status));
      const sessao = ambiente.criarSessao();

      const resposta = await ambiente.avaliarComSessao(sessao);

      expect(resposta.status).toBe(502);
      expect(await resposta.json()).toMatchObject({ avaliacaoIncerta: true });
      expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
    },
  );

  it("não segue redirecionamentos da API", async () => {
    const ambiente = await cenario((requisicao, resposta) => {
      if (requisicao.caminho === "/destino") {
        responderJson(resposta, 200, CONFIRMACAO);
        return;
      }
      resposta.writeHead(307, { Location: "/destino" });
      resposta.end();
    });
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "FALHA_DE_COMUNICACAO", avaliacaoIncerta: true });
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.caminho)).toEqual([CAMINHO_API]);
  });

  it("falha de conexão responde 502 com avaliação incerta", async () => {
    const ambiente = await cenario(confirmar(), { origem: await origemSemServidor() });
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "FALHA_DE_COMUNICACAO", avaliacaoIncerta: true });
  });

  it("conexão encerrada depois do recebimento do POST responde 502 com avaliação incerta e sem repetir", async () => {
    const ambiente = await cenario((_requisicao, resposta) => resposta.destroy());
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "FALHA_DE_COMUNICACAO", avaliacaoIncerta: true });
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
  });

  it("timeout responde 504 com avaliação incerta e sem repetir", async () => {
    const ambiente = await cenario(() => undefined, { timeoutMs: 100 });
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(504);
    expect(await resposta.json()).toMatchObject({ codigo: "TEMPO_ESGOTADO", avaliacaoIncerta: true });
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
  });

  it("timeout durante a leitura da confirmação responde 504 com avaliação incerta", async () => {
    const ambiente = await cenario(
      (_requisicao, resposta) => {
        resposta.writeHead(200, { "Content-Type": "application/json" });
        resposta.write('{"id":');
      },
      { timeoutMs: 100 },
    );
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(504);
    expect(await resposta.json()).toMatchObject({ avaliacaoIncerta: true });
  });

  it("confirmação truncada responde 502 com avaliação incerta sem expor dados parciais", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      const texto = JSON.stringify(CONFIRMACAO);
      resposta.writeHead(200, { "Content-Type": "application/json", "Content-Length": String(texto.length) });
      resposta.write(texto.slice(0, 30));
      setTimeout(() => resposta.destroy(), 10);
    });
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);
    const texto = await resposta.text();

    expect(resposta.status).toBe(502);
    expect(JSON.parse(texto)).toMatchObject({ avaliacaoIncerta: true });
    expect(texto).not.toContain(ID);
  });

  it("JSON incompleto entregue por completo responde 502 RESPOSTA_INVALIDA com avaliação incerta", async () => {
    const ambiente = await cenario(confirmar(JSON.stringify(CONFIRMACAO).slice(0, -2)));
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA", avaliacaoIncerta: true });
  });

  it("confirmação acima de 64 KiB responde 502 RESPOSTA_INVALIDA com avaliação incerta", async () => {
    const ambiente = await cenario(confirmar({ ...CONFIRMACAO, preenchimento: "x".repeat(LIMITE_CORPO_BYTES) }));
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA", avaliacaoIncerta: true });
  });

  it("confirmação com UTF-8 inválido responde 502 RESPOSTA_INVALIDA com avaliação incerta", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(200, { "Content-Type": "application/json" });
      resposta.end(Buffer.from([0x7b, 0x22, 0xff, 0x22, 0x3a, 0x31, 0x7d]));
    });
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA", avaliacaoIncerta: true });
  });

  it("falha inesperada antes do envio responde 500 sem incerteza", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();
    vi.spyOn(ambiente.servico, "obterSessao").mockImplementation(() => {
      throw new Error("falha interna com dado sensível");
    });

    const resposta = await ambiente.avaliarComSessao(sessao);
    const texto = await resposta.text();

    expect(resposta.status).toBe(500);
    expect(JSON.parse(texto)).toEqual({ codigo: "ERRO_INTERNO", mensagem: "Não foi possível processar a requisição." });
    expect(texto).not.toContain("dado sensível");
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("falha inesperada depois do envio responde 500 com avaliação incerta", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      responderJson(resposta, 401, {});
    });
    const sessao = ambiente.criarSessao();
    vi.spyOn(ambiente.servico, "invalidarSessao").mockImplementation(() => {
      throw new Error("falha interna com dado sensível");
    });

    const resposta = await ambiente.avaliarComSessao(sessao);
    const texto = await resposta.text();

    expect(resposta.status).toBe(500);
    expect(JSON.parse(texto)).toEqual({
      codigo: "ERRO_INTERNO",
      mensagem: expect.stringContaining("pode ter sido registrada") as unknown as string,
      avaliacaoIncerta: true,
    });
    expect(texto).not.toContain("dado sensível");
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
  });
});

describe("POST /api/profissional/ocorrencias/{id}/avaliacao — renovação de tokens", () => {
  it("avalia com o access token renovado quando o atual está prestes a expirar", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(200);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.headers.authorization)).toEqual([
      `Bearer ${ACCESS_RENOVADO}`,
    ]);
  });

  it("invalid_grant na renovação responde 401 sem Set-Cookie e sem enviar a avaliação", async () => {
    const ambiente = await cenario(confirmar(), {
      provedor: {
        respostaToken: () =>
          new Response(JSON.stringify({ error: "invalid_grant" }), {
            status: 400,
            headers: { "content-type": "application/json" },
          }),
      },
    });
    const sessao = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("falha indeterminada da renovação responde 503 PROVEDOR_INDISPONIVEL sem enviar a avaliação", async () => {
    const ambiente = await cenario(confirmar(), {
      provedor: { respostaToken: () => new Response("falha", { status: 500 }) },
    });
    const sessao = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.avaliarComSessao(sessao);
    const corpo = (await resposta.json()) as Record<string, unknown>;

    expect(resposta.status).toBe(503);
    expect(corpo).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expect(corpo).not.toHaveProperty("avaliacaoIncerta");
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("configuração OIDC indisponível durante a renovação responde 503 SERVICO_NAO_CONFIGURADO sem enviar", async () => {
    const ambiente = await cenario(confirmar(), {
      renovador: () => ({
        obterAccessToken: async () => ({ situacao: "SERVICO_NAO_CONFIGURADO" }),
        renovacoesEmAndamento: () => 0,
      }),
    });
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });
});

describe("POST /api/profissional/ocorrencias/{id}/avaliacao — concorrência", () => {
  const responderPorRota: ComportamentoUpstream = (requisicao, resposta) => {
    if (requisicao.metodo === "POST") {
      responderJson(resposta, 200, CONFIRMACAO);
      return;
    }
    responderJson(resposta, 200, requisicao.caminho.startsWith("/api/v1/ocorrencias/") ? DETALHE : PAGINA);
  };

  function renovacaoRetida() {
    let liberar!: (resposta: Response) => void;
    const respostaToken = () =>
      new Promise<Response>((resolver) => {
        liberar = resolver;
      });
    return { respostaToken, liberar: (resposta: Response) => liberar(resposta) };
  }

  it("avaliação, detalhe e listagem simultâneos compartilham uma única renovação", async () => {
    const retida = renovacaoRetida();
    const ambiente = await cenario(responderPorRota, { provedor: { respostaToken: retida.respostaToken } });
    const sessao = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const avaliacao = ambiente.avaliarComSessao(sessao);
    await vi.waitFor(() => expect(ambiente.provedor.requisicoesToken).toHaveLength(1));
    const detalhe = ambiente.detalhe(
      new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias/${ID}`, { headers: comVinculo({ cookie: sessao.cookie }) }),
      { params: Promise.resolve({ id: ID }) },
    );
    const listagem = ambiente.listagem(
      new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias`, { headers: comVinculo({ cookie: sessao.cookie }) }),
    );
    retida.liberar(tokensRenovados());
    const respostas = await Promise.all([avaliacao, detalhe, listagem]);

    expect(respostas.map((resposta) => resposta.status)).toEqual([200, 200, 200]);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.headers.authorization)).toEqual([
      `Bearer ${ACCESS_RENOVADO}`,
      `Bearer ${ACCESS_RENOVADO}`,
      `Bearer ${ACCESS_RENOVADO}`,
    ]);
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
    expect(ambiente.servico.obterSessao(sessao.identificador)?.accessToken).toBe(ACCESS_RENOVADO);
  });

  it("duas avaliações simultâneas da mesma sessão compartilham a renovação e enviam um POST cada, sem bloqueio global", async () => {
    const retida = renovacaoRetida();
    const ambiente = await cenario(responderPorRota, { provedor: { respostaToken: retida.respostaToken } });
    const sessao = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const primeira = ambiente.avaliarComSessao(sessao);
    await vi.waitFor(() => expect(ambiente.provedor.requisicoesToken).toHaveLength(1));
    const segunda = ambiente.avaliarComSessao(sessao);
    retida.liberar(tokensRenovados());
    const respostas = await Promise.all([primeira, segunda]);

    expect(respostas.map((resposta) => resposta.status)).toEqual([200, 200]);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(2);
  });

  it("logout durante a renovação responde 401 sem Set-Cookie e sem enviar a avaliação", async () => {
    const retida = renovacaoRetida();
    const ambiente = await cenario(responderPorRota, { provedor: { respostaToken: retida.respostaToken } });
    const sessao = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const pendente = ambiente.avaliarComSessao(sessao);
    await vi.waitFor(() => expect(ambiente.provedor.requisicoesToken).toHaveLength(1));
    ambiente.servico.invalidarSessao(sessao.identificador);
    retida.liberar(tokensRenovados());
    const resposta = await pendente;

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("sessão invalidada depois da obtenção do token e antes do envio responde 401 sem enviar a avaliação", async () => {
    const ambiente = await cenario(confirmar(), {
      renovador: (padrao, servico) => ({
        obterAccessToken: async (identificador) => {
          const resultado = await padrao.obterAccessToken(identificador);
          servico.invalidarSessao(identificador);
          return resultado;
        },
        renovacoesEmAndamento: padrao.renovacoesEmAndamento,
      }),
    });
    const sessao = ambiente.criarSessao();

    const resposta = await ambiente.avaliarComSessao(sessao);

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("resposta tardia de sessão substituída durante a renovação não expira o cookie nem afeta a nova sessão", async () => {
    const retida = renovacaoRetida();
    const ambiente = await cenario(responderPorRota, { provedor: { respostaToken: retida.respostaToken } });
    const antiga = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const pendente = ambiente.avaliarComSessao(antiga);
    await vi.waitFor(() => expect(ambiente.provedor.requisicoesToken).toHaveLength(1));
    ambiente.servico.invalidarSessao(antiga.identificador);
    const nova = ambiente.criarSessao({ accessToken: "access-token-nova-sessao" });
    retida.liberar(tokensRenovados());
    const respostaAntiga = await pendente;

    expect(respostaAntiga.status).toBe(401);
    expect(respostaAntiga.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(nova.identificador)?.accessToken).toBe("access-token-nova-sessao");
    expect(ambiente.upstream.requisicoes).toHaveLength(0);

    const respostaNova = await ambiente.avaliarComSessao(nova);
    expect(respostaNova.status).toBe(200);
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.headers.authorization)).toEqual([
      "Bearer access-token-nova-sessao",
    ]);
  });

  it("avaliação já enviada antes do logout responde 409 SESSAO_ALTERADA incerta, sem expor a confirmação e sem Set-Cookie", async () => {
    let liberarApi!: () => void;
    const ambiente = await cenario((_requisicao, resposta) => {
      liberarApi = () => responderJson(resposta, 200, CONFIRMACAO);
    });
    const sessao = ambiente.criarSessao();

    const pendente = ambiente.avaliarComSessao(sessao);
    await vi.waitFor(() => expect(ambiente.upstream.requisicoes).toHaveLength(1));
    ambiente.servico.invalidarSessao(sessao.identificador);
    liberarApi();
    const resposta = await pendente;

    expect(resposta.status).toBe(409);
    const corpo = (await resposta.json()) as Record<string, unknown>;
    expect(corpo).toMatchObject({ codigo: "SESSAO_ALTERADA", avaliacaoIncerta: true });
    expect(corpo).not.toHaveProperty("avaliadaEm");
    expect(resposta.headers.getSetCookie()).toEqual([]);
    const posterior = await ambiente.avaliarComSessao(sessao);
    expect(posterior.status).toBe(401);
    expect(avaliacoesEnviadas(ambiente.upstream)).toHaveLength(1);
  });

  it("401 tardio da API depois de logout e novo login responde SESSAO_ALTERADA sem expirar o cookie nem invalidar a nova sessão", async () => {
    let liberarApi!: () => void;
    const ambiente = await cenario((_requisicao, resposta) => {
      liberarApi = () => {
        resposta.writeHead(401);
        resposta.end();
      };
    });
    const antiga = ambiente.criarSessao();

    const pendente = ambiente.avaliarComSessao(antiga);
    await vi.waitFor(() => expect(ambiente.upstream.requisicoes).toHaveLength(1));
    ambiente.servico.invalidarSessao(antiga.identificador);
    const nova = ambiente.criarSessao();
    liberarApi();
    const resposta = await pendente;

    expect(resposta.status).toBe(409);
    expect(await resposta.json()).toMatchObject({ codigo: "SESSAO_ALTERADA", avaliacaoIncerta: true });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(nova.identificador)).toBeDefined();
  });
});
