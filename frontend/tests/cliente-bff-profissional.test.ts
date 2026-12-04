import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  PAGINA_MAXIMA,
  TAMANHO_PAGINA,
  TEMPO_LIMITE_MS,
  avaliarOcorrencia,
  consultarDetalhe,
  consultarOcorrencias,
  consultarSessao,
  encerrarSessao,
  prepararLogin,
} from "../src/features/profissional/cliente-bff";

const ID = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const ITEM = { id: ID, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" };
const PAGINA = { itens: [ITEM], page: 0, size: 20, totalElementos: 1, totalPaginas: 1 };
const VINCULO = "vinculo-sintetico-da-sessao";

const fetchMock = vi.fn<typeof fetch>();

function json(status: number, corpo: unknown): Response {
  return new Response(JSON.stringify(corpo), { status, headers: { "Content-Type": "application/json" } });
}

function chamada(indice = 0): { url: string; init: RequestInit } {
  const [entrada, init] = fetchMock.mock.calls[indice] ?? [];
  return { url: String(entrada), init: init ?? {} };
}

function sinal(): AbortSignal {
  return new AbortController().signal;
}

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal("fetch", fetchMock);
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("limites de paginação", () => {
  it("usa tamanho fixo 20 e não ultrapassa o deslocamento máximo aceito pela API Java", () => {
    expect(TAMANHO_PAGINA).toBe(20);
    expect(PAGINA_MAXIMA * TAMANHO_PAGINA).toBeLessThanOrEqual(2_147_483_647);
    expect((PAGINA_MAXIMA + 1) * TAMANHO_PAGINA).toBeGreaterThan(2_147_483_647);
  });
});

describe("consultarSessao", () => {
  it("consulta GET /sessao na mesma origem, sem cache e sem corpo", async () => {
    fetchMock.mockResolvedValue(json(200, { autenticado: true, csrfToken: VINCULO }));

    await consultarSessao(sinal());

    const { url, init } = chamada();
    expect(url).toBe("/api/profissional/auth/sessao");
    expect(init.method).toBe("GET");
    expect(init.cache).toBe("no-store");
    expect(init.credentials).toBe("same-origin");
    expect(init.body).toBeUndefined();
    expect(new Headers(init.headers).has("x-csrf-token")).toBe(false);
  });

  it("envia o vínculo somente quando solicitada a confirmação de continuidade", async () => {
    fetchMock.mockResolvedValue(json(200, { autenticado: true, csrfToken: VINCULO }));

    await consultarSessao(sinal(), VINCULO);

    expect(new Headers(chamada().init.headers).get("x-csrf-token")).toBe(VINCULO);
  });

  it("obtém sessão e vínculo da mesma resposta", async () => {
    fetchMock.mockResolvedValue(json(200, { autenticado: true, csrfToken: VINCULO }));

    expect(await consultarSessao(sinal())).toEqual({ tipo: "autenticada", csrfToken: VINCULO });
  });

  it.each([
    ["200 sem vínculo", () => json(200, { autenticado: true }), "indeterminada"],
    ["200 com vínculo vazio", () => json(200, { autenticado: true, csrfToken: "" }), "indeterminada"],
    ["401", () => json(401, { autenticado: false, codigo: "SESSAO_AUSENTE" }), "ausente"],
    ["403 VINCULO_SESSAO_INVALIDO", () => json(403, { codigo: "VINCULO_SESSAO_INVALIDO" }), "vinculo-invalido"],
    ["403 com outro código", () => json(403, { codigo: "CSRF_INVALIDO" }), "indeterminada"],
    ["200 com corpo incompatível", () => json(200, { autenticado: "sim" }), "indeterminada"],
    ["200 com JSON inválido", () => new Response("{", { status: 200 }), "indeterminada"],
    ["500", () => json(500, { codigo: "ERRO_INTERNO" }), "indeterminada"],
    ["503", () => json(503, { codigo: "PROVEDOR_INDISPONIVEL" }), "indeterminada"],
  ])("interpreta %s", async (_caso, resposta, esperado) => {
    fetchMock.mockResolvedValue(resposta());

    expect(await consultarSessao(sinal())).toEqual({ tipo: esperado });
  });

  it("não afirma sessão ausente em falha de rede", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));

    expect(await consultarSessao(sinal())).toEqual({ tipo: "indeterminada" });
  });
});

describe("prepararLogin", () => {
  it("usa a finalidade explícita de login e obtém o token somente do corpo JSON", async () => {
    fetchMock.mockResolvedValue(json(200, { csrfToken: "token-csrf" }));

    expect(await prepararLogin(sinal())).toEqual({ tipo: "obtido", token: "token-csrf" });
    expect(chamada().url).toBe("/api/profissional/auth/csrf?finalidade=login");
    expect(chamada().init.credentials).toBe("same-origin");
    expect(new Headers(chamada().init.headers).has("x-csrf-token")).toBe(false);
  });

  it.each([
    ["409 LOGIN_EM_ANDAMENTO", () => json(409, { codigo: "LOGIN_EM_ANDAMENTO" }), { tipo: "login-em-andamento" }],
    ["409 SESSAO_JA_AUTENTICADA", () => json(409, { codigo: "SESSAO_JA_AUTENTICADA" }), { tipo: "sessao-ja-autenticada" }],
    ["409 PERFIL_NAO_PREPARADO", () => json(409, { codigo: "PERFIL_NAO_PREPARADO" }), { tipo: "perfil-nao-preparado" }],
    ["409 com outro código", () => json(409, { codigo: "OUTRO" }), { tipo: "falha" }],
    ["503", () => json(503, { codigo: "SERVICO_NAO_CONFIGURADO" }), { tipo: "falha" }],
    ["200 sem token", () => json(200, {}), { tipo: "falha" }],
    ["200 com token vazio", () => json(200, { csrfToken: "" }), { tipo: "falha" }],
  ])("interpreta %s", async (_caso, resposta, esperado) => {
    fetchMock.mockResolvedValue(resposta());

    expect(await prepararLogin(sinal())).toEqual(esperado);
  });

  it("não afirma preparação em falha de rede", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));

    expect(await prepararLogin(sinal())).toEqual({ tipo: "falha" });
  });
});

describe("consultarOcorrencias", () => {
  it("solicita a página informada com tamanho fixo pela rota do BFF", async () => {
    fetchMock.mockResolvedValue(json(200, { ...PAGINA, page: 3, totalElementos: 61, totalPaginas: 4 }));

    const resultado = await consultarOcorrencias(3, VINCULO, sinal());

    expect(chamada().url).toBe("/api/profissional/ocorrencias?page=3&size=20");
    expect(new Headers(chamada().init.headers).get("x-csrf-token")).toBe(VINCULO);
    expect(chamada().init.method).toBe("GET");
    expect(chamada().init.cache).toBe("no-store");
    expect(chamada().init.credentials).toBe("same-origin");
    expect(resultado).toMatchObject({ tipo: "pagina", pagina: { page: 3, totalElementos: 61, totalPaginas: 4 } });
  });

  it("aceita os estados RECEBIDA e AVALIADA na mesma página", async () => {
    const itens = [
      { ...ITEM, status: "AVALIADA" },
      { ...ITEM, id: "1b2c3d4e-5f60-4a1b-8c2d-3e4f5a6b7c8d", status: "RECEBIDA" },
    ];
    fetchMock.mockResolvedValue(json(200, { ...PAGINA, itens, totalElementos: 2 }));

    const resultado = await consultarOcorrencias(0, VINCULO, sinal());

    expect(resultado).toEqual({ tipo: "pagina", pagina: { ...PAGINA, itens, totalElementos: 2 } });
  });

  it("aceita a página coerente e remove campos fora do resumo", async () => {
    fetchMock.mockResolvedValue(json(200, { ...PAGINA, extra: 1, itens: [{ ...ITEM, descricao: "texto" }] }));

    const resultado = await consultarOcorrencias(0, VINCULO, sinal());

    expect(resultado).toEqual({ tipo: "pagina", pagina: PAGINA });
    if (resultado.tipo === "pagina") {
      expect(Object.keys(resultado.pagina.itens[0] ?? {})).toEqual(["id", "status", "registradaEm"]);
    }
  });

  it.each([
    ["page diferente da solicitada", { ...PAGINA, page: 1 }],
    ["size diferente de 20", { ...PAGINA, size: 10 }],
    ["itens ausentes", { ...PAGINA, itens: undefined }],
    ["mais itens que o tamanho", { ...PAGINA, itens: Array.from({ length: 21 }, () => ITEM) }],
    ["UUID inválido", { ...PAGINA, itens: [{ ...ITEM, id: "123" }] }],
    ["status desconhecido", { ...PAGINA, itens: [{ ...ITEM, status: "OUTRO" }] }],
    ["status em minúsculas", { ...PAGINA, itens: [{ ...ITEM, status: "avaliada" }] }],
    ["status vazio", { ...PAGINA, itens: [{ ...ITEM, status: "" }] }],
    ["status nulo", { ...PAGINA, itens: [{ ...ITEM, status: null }] }],
    ["status ausente", { ...PAGINA, itens: [{ ...ITEM, status: undefined }] }],
    ["data ausente", { ...PAGINA, itens: [{ ...ITEM, registradaEm: undefined }] }],
    ["total negativo", { ...PAGINA, totalElementos: -1 }],
    ["total fracionário", { ...PAGINA, totalPaginas: 1.5 }],
    ["corpo como lista", [PAGINA]],
  ])("trata como resposta inválida: %s", async (_caso, corpo) => {
    fetchMock.mockResolvedValue(json(200, corpo));

    expect(await consultarOcorrencias(0, VINCULO, sinal())).toEqual({ tipo: "falha", motivo: "resposta-invalida" });
  });

  it("trata JSON malformado como resposta inválida", async () => {
    fetchMock.mockResolvedValue(new Response("<html>", { status: 200 }));

    expect(await consultarOcorrencias(0, VINCULO, sinal())).toEqual({ tipo: "falha", motivo: "resposta-invalida" });
  });

  it.each([
    [400, { codigo: "PAGE_NEGATIVA", campo: "page" }, { tipo: "pagina-invalida" }],
    [401, { autenticado: false, codigo: "SESSAO_AUSENTE" }, { tipo: "sessao-ausente" }],
    [403, { codigo: "ACESSO_NEGADO" }, { tipo: "acesso-negado" }],
    [500, { codigo: "ERRO_INTERNO" }, { tipo: "falha", motivo: "interna" }],
    [502, { codigo: "FALHA_DE_COMUNICACAO" }, { tipo: "falha", motivo: "comunicacao" }],
    [502, { codigo: "RESPOSTA_INVALIDA" }, { tipo: "falha", motivo: "comunicacao" }],
    [503, { codigo: "PROVEDOR_INDISPONIVEL" }, { tipo: "provedor-indisponivel" }],
    [503, { codigo: "SERVICO_INDISPONIVEL" }, { tipo: "falha", motivo: "indisponivel" }],
    [503, { codigo: "CONSULTA_NAO_CONFIGURADA" }, { tipo: "falha", motivo: "indisponivel" }],
    [503, { codigo: "SERVICO_NAO_CONFIGURADO" }, { tipo: "falha", motivo: "indisponivel" }],
    [504, { codigo: "TEMPO_ESGOTADO" }, { tipo: "falha", motivo: "tempo-esgotado" }],
    [404, {}, { tipo: "falha", motivo: "comunicacao" }],
  ])("interpreta HTTP %i (%o)", async (status, corpo, esperado) => {
    fetchMock.mockResolvedValue(json(status, corpo));

    expect(await consultarOcorrencias(0, VINCULO, sinal())).toEqual(esperado);
  });

  it("distingue falha de rede", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));

    expect(await consultarOcorrencias(0, VINCULO, sinal())).toEqual({ tipo: "falha", motivo: "rede" });
  });

  it("esgota o tempo mesmo quando o fetch ignora o sinal de aborto", async () => {
    vi.useFakeTimers();
    fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));

    const resultado = consultarOcorrencias(0, VINCULO, sinal());
    await vi.advanceTimersByTimeAsync(TEMPO_LIMITE_MS);

    expect(await resultado).toEqual({ tipo: "falha", motivo: "tempo-esgotado" });
  });

  it("encerra imediatamente quando o chamador aborta, mesmo sem aborto cooperativo do fetch", async () => {
    fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));
    const controlador = new AbortController();

    const resultado = consultarOcorrencias(0, VINCULO, controlador.signal);
    controlador.abort();

    expect(await resultado).toEqual({ tipo: "falha", motivo: "interrompida" });
  });
});

describe("encerrarSessao", () => {
  it("envia POST sem corpo, com X-CSRF-Token, sem definir Origin nem cookies", async () => {
    fetchMock.mockResolvedValue(new Response(null, { status: 204 }));

    await encerrarSessao("token-da-sessao", sinal());

    const { url, init } = chamada();
    const cabecalhos = new Headers(init.headers);
    expect(url).toBe("/api/profissional/auth/logout");
    expect(init.method).toBe("POST");
    expect(init.body).toBeUndefined();
    expect(init.credentials).toBe("same-origin");
    expect(cabecalhos.get("x-csrf-token")).toBe("token-da-sessao");
    expect(cabecalhos.has("origin")).toBe(false);
    expect(cabecalhos.has("cookie")).toBe(false);
  });

  it("não lê o corpo da resposta 204", async () => {
    const resposta = new Response(null, { status: 204 });
    const leitura = vi.spyOn(resposta, "json");
    const texto = vi.spyOn(resposta, "text");
    fetchMock.mockResolvedValue(resposta);

    expect(await encerrarSessao("token", sinal())).toEqual({ tipo: "encerrada" });
    expect(leitura).not.toHaveBeenCalled();
    expect(texto).not.toHaveBeenCalled();
  });

  it.each([
    [401, { tipo: "sessao-ausente" }],
    [403, { tipo: "csrf-recusado" }],
    [500, { tipo: "indeterminado" }],
    [503, { tipo: "indeterminado" }],
    [200, { tipo: "indeterminado" }],
  ])("interpreta HTTP %i", async (status, esperado) => {
    fetchMock.mockResolvedValue(json(status, {}));

    expect(await encerrarSessao("token", sinal())).toEqual(esperado);
  });

  it("trata falha de rede como resultado indeterminado", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));

    expect(await encerrarSessao("token", sinal())).toEqual({ tipo: "indeterminado" });
  });
});

const DETALHE = {
  ocorrencia: {
    id: ID,
    status: "RECEBIDA",
    registradaEm: "2026-10-20T15:00:00.123456Z",
    descricao: "Descrição sintética.",
    telefoneContato: "+5500000000000",
    localizacao: { latitude: 0, longitude: 0, enderecoInformado: null },
  },
  podeAvaliar: true,
};

describe("consultarDetalhe", () => {
  it("consulta GET na rota do BFF, sem cache, na mesma origem e sem corpo", async () => {
    fetchMock.mockResolvedValue(json(200, DETALHE));

    const resultado = await consultarDetalhe(ID, VINCULO, sinal());

    const { url, init } = chamada();
    expect(url).toBe(`/api/profissional/ocorrencias/${ID}`);
    expect(init.method).toBe("GET");
    expect(init.cache).toBe("no-store");
    expect(init.credentials).toBe("same-origin");
    expect(init.body).toBeUndefined();
    expect(resultado).toEqual({ tipo: "detalhe", consulta: DETALHE });
  });

  it("preserva coordenadas zero e campos opcionais nulos", async () => {
    fetchMock.mockResolvedValue(json(200, DETALHE));

    const resultado = await consultarDetalhe(ID, VINCULO, sinal());

    expect(resultado).toMatchObject({
      consulta: { ocorrencia: { localizacao: { latitude: 0, longitude: 0, enderecoInformado: null } } },
    });
  });

  it("descarta campos extras", async () => {
    fetchMock.mockResolvedValue(
      json(200, { ...DETALHE, extra: 1, ocorrencia: { ...DETALHE.ocorrencia, autor: "x", localizacao: { ...DETALHE.ocorrencia.localizacao, y: 2 } } }),
    );

    expect(await consultarDetalhe(ID, VINCULO, sinal())).toEqual({ tipo: "detalhe", consulta: DETALHE });
  });

  it.each([
    ["ausente", { ocorrencia: DETALHE.ocorrencia }],
    ["falso", { ...DETALHE, podeAvaliar: false }],
    ["não booleano", { ...DETALHE, podeAvaliar: "true" }],
  ])("trata podeAvaliar %s como não avaliável quando não é exatamente true", async (_caso, corpo) => {
    fetchMock.mockResolvedValue(json(200, corpo));

    expect(await consultarDetalhe(ID, VINCULO, sinal())).toMatchObject({ consulta: { podeAvaliar: false } });
  });

  it.each([
    ["id divergente", { ...DETALHE, ocorrencia: { ...DETALHE.ocorrencia, id: "0b0e1f62-6b0a-4f4e-8a3c-1d2e3f4a5b6c" } }],
    ["status desconhecido", { ...DETALHE, ocorrencia: { ...DETALHE.ocorrencia, status: "EM_ATENDIMENTO" } }],
    ["descrição ausente", { ...DETALHE, ocorrencia: { ...DETALHE.ocorrencia, descricao: undefined } }],
    ["telefone ausente", { ...DETALHE, ocorrencia: { ...DETALHE.ocorrencia, telefoneContato: undefined } }],
    ["localização ausente", { ...DETALHE, ocorrencia: { ...DETALHE.ocorrencia, localizacao: undefined } }],
    ["coordenada não numérica", { ...DETALHE, ocorrencia: { ...DETALHE.ocorrencia, localizacao: { latitude: "0", longitude: 0, enderecoInformado: null } } }],
    ["sem objeto ocorrencia", { podeAvaliar: true }],
  ])("rejeita 200 incompatível: %s", async (_caso, corpo) => {
    fetchMock.mockResolvedValue(json(200, corpo));

    expect(await consultarDetalhe(ID, VINCULO, sinal())).toEqual({ tipo: "falha", motivo: "resposta-invalida" });
  });

  it("aceita o id da resposta em caixa diferente da solicitada", async () => {
    fetchMock.mockResolvedValue(json(200, { ...DETALHE, ocorrencia: { ...DETALHE.ocorrencia, id: ID.toUpperCase() } }));

    expect(await consultarDetalhe(ID, VINCULO, sinal())).toMatchObject({ tipo: "detalhe" });
  });

  it.each([
    [401, { codigo: "SESSAO_AUSENTE" }, { tipo: "sessao-ausente" }],
    [403, { codigo: "ACESSO_NEGADO" }, { tipo: "acesso-negado" }],
    [404, { codigo: "OCORRENCIA_NAO_ENCONTRADA" }, { tipo: "nao-encontrada" }],
    [400, { codigo: "PARAMETRO_INVALIDO" }, { tipo: "falha", motivo: "comunicacao" }],
    [500, { codigo: "ERRO_INTERNO" }, { tipo: "falha", motivo: "interna" }],
    [502, { codigo: "FALHA_DE_COMUNICACAO" }, { tipo: "falha", motivo: "comunicacao" }],
    [503, { codigo: "PROVEDOR_INDISPONIVEL" }, { tipo: "provedor-indisponivel" }],
    [503, { codigo: "SERVICO_INDISPONIVEL" }, { tipo: "falha", motivo: "indisponivel" }],
    [504, { codigo: "TEMPO_ESGOTADO" }, { tipo: "falha", motivo: "tempo-esgotado" }],
  ])("interpreta HTTP %i (%o)", async (status, corpo, esperado) => {
    fetchMock.mockResolvedValue(json(status, corpo));

    expect(await consultarDetalhe(ID, VINCULO, sinal())).toEqual(esperado);
  });

  it("distingue falha de rede e aborto do chamador", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));
    expect(await consultarDetalhe(ID, VINCULO, sinal())).toEqual({ tipo: "falha", motivo: "rede" });

    fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));
    const controlador = new AbortController();
    const pendente = consultarDetalhe(ID, VINCULO, controlador.signal);
    controlador.abort();
    expect(await pendente).toEqual({ tipo: "falha", motivo: "interrompida" });
  });
});

describe("consultarDetalhe — avaliação registrada", () => {
  const AVALIADA_EM = "2026-10-20T16:30:00.654321Z";
  const OBSERVACOES = "Observações com acentuação: ação.\nSegunda linha <b>literal</b> 𝄞";
  const AVALIADA = { ...DETALHE.ocorrencia, status: "AVALIADA" };

  function comAvaliacao(avaliacao: unknown, ocorrencia: Record<string, unknown> = AVALIADA) {
    return { ocorrencia: { ...ocorrencia, avaliacao }, podeAvaliar: false };
  }

  it("solicita a avaliação somente pelo cabeçalho aprovado, preservando vínculo, método, URL e no-store", async () => {
    fetchMock.mockResolvedValue(json(200, DETALHE));

    await consultarDetalhe(ID, VINCULO, sinal());

    const { url, init } = chamada();
    expect(url).toBe(`/api/profissional/ocorrencias/${ID}`);
    expect(init.method).toBe("GET");
    expect(init.cache).toBe("no-store");
    expect(init.headers).toEqual({ Accept: "application/json", "X-CSRF-Token": VINCULO, "X-Incluir-Avaliacao": "true" });
  });

  it("não envia o cabeçalho de avaliação na listagem nem na sessão", async () => {
    fetchMock.mockImplementation(() => Promise.resolve(json(200, PAGINA)));

    await consultarOcorrencias(0, VINCULO, sinal());
    await consultarSessao(sinal(), VINCULO);

    for (const indice of [0, 1]) {
      expect(JSON.stringify(chamada(indice).init.headers)).not.toContain("X-Incluir-Avaliacao");
    }
  });

  it("projeta somente observações e instante da avaliação registrada", async () => {
    fetchMock.mockResolvedValue(
      json(200, comAvaliacao({ observacoes: OBSERVACOES, avaliadaEm: AVALIADA_EM, avaliadorSubject: "sub-confidencial" })),
    );

    expect(await consultarDetalhe(ID, VINCULO, sinal())).toEqual({
      tipo: "detalhe",
      consulta: {
        ocorrencia: { ...AVALIADA, avaliacao: { observacoes: OBSERVACOES, avaliadaEm: AVALIADA_EM } },
        podeAvaliar: false,
      },
    });
  });

  it("aceita observações com 4.000 pontos de código", async () => {
    const observacoes = "𝄞".repeat(4000);
    fetchMock.mockResolvedValue(json(200, comAvaliacao({ observacoes, avaliadaEm: AVALIADA_EM })));

    expect(await consultarDetalhe(ID, VINCULO, sinal())).toMatchObject({
      consulta: { ocorrencia: { avaliacao: { observacoes } } },
    });
  });

  it("aceita BFF anterior que não devolve o campo de avaliação", async () => {
    fetchMock.mockResolvedValue(json(200, { ocorrencia: AVALIADA, podeAvaliar: false }));

    expect(await consultarDetalhe(ID, VINCULO, sinal())).toEqual({
      tipo: "detalhe",
      consulta: { ocorrencia: AVALIADA, podeAvaliar: false },
    });
  });

  it.each([
    ["avaliação nula", comAvaliacao(null)],
    ["observações vazias", comAvaliacao({ observacoes: "", avaliadaEm: AVALIADA_EM })],
    ["observações com NUL", comAvaliacao({ observacoes: "a\u0000b", avaliadaEm: AVALIADA_EM })],
    ["surrogate isolado", comAvaliacao({ observacoes: "a\ud834", avaliadaEm: AVALIADA_EM })],
    ["acima de 4.000 pontos de código", comAvaliacao({ observacoes: "a".repeat(4001), avaliadaEm: AVALIADA_EM })],
    ["instante inválido", comAvaliacao({ observacoes: OBSERVACOES, avaliadaEm: "ontem" })],
    ["avaliação em ocorrência RECEBIDA", comAvaliacao({ observacoes: OBSERVACOES, avaliadaEm: AVALIADA_EM }, DETALHE.ocorrencia)],
  ])("rejeita 200 incompatível: %s", async (_caso, corpo) => {
    fetchMock.mockResolvedValue(json(200, corpo));

    expect(await consultarDetalhe(ID, VINCULO, sinal())).toEqual({ tipo: "falha", motivo: "resposta-invalida" });
  });
});

const CONFIRMACAO = { id: ID, status: "AVALIADA", avaliadaEm: "2026-11-14T15:00:00.123456Z" };

describe("avaliarOcorrencia", () => {
  it("envia um único POST com somente observacoes, X-CSRF-Token e JSON, sem Origin nem cookies manuais", async () => {
    fetchMock.mockResolvedValue(json(200, CONFIRMACAO));

    const resultado = await avaliarOcorrencia(ID, "  Texto\ncom bordas  ", "token-da-sessao", sinal());

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const { url, init } = chamada();
    const cabecalhos = new Headers(init.headers);
    expect(url).toBe(`/api/profissional/ocorrencias/${ID}/avaliacao`);
    expect(init.method).toBe("POST");
    expect(init.cache).toBe("no-store");
    expect(init.credentials).toBe("same-origin");
    expect(cabecalhos.get("x-csrf-token")).toBe("token-da-sessao");
    expect(cabecalhos.get("content-type")).toBe("application/json");
    expect(cabecalhos.has("origin")).toBe(false);
    expect(cabecalhos.has("cookie")).toBe(false);
    expect(cabecalhos.has("authorization")).toBe(false);
    expect(init.body).toBe(JSON.stringify({ observacoes: "  Texto\ncom bordas  " }));
    expect(Object.keys(JSON.parse(String(init.body)) as object)).toEqual(["observacoes"]);
    expect(resultado).toEqual({ tipo: "confirmada", confirmacao: CONFIRMACAO });
  });

  it("preserva o texto sem normalização, inclusive suplementares e NUL", async () => {
    fetchMock.mockResolvedValue(json(200, CONFIRMACAO));
    const texto = "\t😀 e\u0301 \u0000 fim \n";

    await avaliarOcorrencia(ID, texto, "t", sinal());

    expect((JSON.parse(String(chamada().init.body)) as { observacoes: string }).observacoes).toBe(texto);
  });

  it.each([
    ["id divergente", { ...CONFIRMACAO, id: "0b0e1f62-6b0a-4f4e-8a3c-1d2e3f4a5b6c" }],
    ["status diferente de AVALIADA", { ...CONFIRMACAO, status: "RECEBIDA" }],
    ["avaliadaEm ausente", { id: ID, status: "AVALIADA" }],
    ["avaliadaEm vazio", { ...CONFIRMACAO, avaliadaEm: "" }],
    ["corpo não objeto", []],
  ])("trata 200 incompatível (%s) como resultado incerto", async (_caso, corpo) => {
    fetchMock.mockResolvedValue(json(200, corpo));

    expect(await avaliarOcorrencia(ID, "x", "t", sinal())).toEqual({ tipo: "incerto" });
  });

  it.each([
    ["texto livre", "ontem"],
    ["somente espaços", "   "],
    ["dia inexistente em fevereiro", "2026-02-30T15:00:00Z"],
    ["29 de fevereiro em ano não bissexto (século)", "1900-02-29T15:00:00Z"],
    ["hora 25", "2026-11-13T25:00:00Z"],
    ["data sem horário", "2026-11-13"],
    ["horário sem segundos", "2026-11-13T15:00Z"],
    ["timestamp sem Z", "2026-11-13T15:00:00"],
    ["offset +00:00 em vez de Z", "2026-11-13T15:00:00+00:00"],
    ["fração com sete dígitos", "2026-11-13T15:00:00.1234567Z"],
  ])("trata 200 com avaliadaEm temporalmente inválido (%s) como incerto, com um único POST", async (_caso, avaliadaEm) => {
    fetchMock.mockResolvedValue(json(200, { ...CONFIRMACAO, avaliadaEm }));

    expect(await avaliarOcorrencia(ID, "x", "t", sinal())).toEqual({ tipo: "incerto" });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it.each([
    ["sem fração", "2026-11-13T15:00:00Z"],
    ["fração de um dígito", "2026-11-13T15:00:00.1Z"],
    ["fração de três dígitos", "2026-11-13T15:00:00.123Z"],
    ["fração de seis dígitos", "2026-11-13T15:00:00.123456Z"],
    ["29 de fevereiro em ano bissexto", "2028-02-29T15:00:00Z"],
    ["29 de fevereiro em ano divisível por 400", "2000-02-29T15:00:00Z"],
  ])("aceita 200 com avaliadaEm válido (%s) preservando a string original", async (_caso, avaliadaEm) => {
    const corpo = { ...CONFIRMACAO, avaliadaEm };
    fetchMock.mockResolvedValue(json(200, corpo));

    expect(await avaliarOcorrencia(ID, "x", "t", sinal())).toEqual({ tipo: "confirmada", confirmacao: corpo });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it.each([
    [401, { codigo: "SESSAO_AUSENTE", autenticado: false }, { tipo: "sessao-ausente" }],
    [401, { codigo: "AUTENTICACAO_REJEITADA", autenticado: false }, { tipo: "credencial-rejeitada" }],
    [403, { codigo: "CSRF_INVALIDO" }, { tipo: "csrf-recusado" }],
    [403, { codigo: "ACESSO_NEGADO" }, { tipo: "acesso-negado" }],
    [404, { codigo: "OCORRENCIA_NAO_ENCONTRADA" }, { tipo: "nao-encontrada" }],
    [409, { codigo: "OCORRENCIA_JA_AVALIADA" }, { tipo: "ja-avaliada" }],
    [400, { codigo: "PARAMETRO_INVALIDO", campo: "id" }, { tipo: "requisicao-invalida" }],
    [400, { codigo: "CORPO_INVALIDO" }, { tipo: "requisicao-invalida" }],
    [415, { codigo: "TIPO_DE_CONTEUDO_NAO_SUPORTADO" }, { tipo: "requisicao-invalida" }],
    [413, { codigo: "CORPO_MUITO_GRANDE" }, { tipo: "observacoes-invalidas", codigo: "TAMANHO_EXCEDIDO" }],
    [422, { codigo: "OBRIGATORIO", campo: "observacoes" }, { tipo: "observacoes-invalidas", codigo: "OBRIGATORIO" }],
    [422, { codigo: "TAMANHO_EXCEDIDO", campo: "observacoes" }, { tipo: "observacoes-invalidas", codigo: "TAMANHO_EXCEDIDO" }],
    [422, { codigo: "FORMATO_INVALIDO", campo: "observacoes" }, { tipo: "observacoes-invalidas", codigo: "FORMATO_INVALIDO" }],
    [500, { codigo: "ERRO_INTERNO" }, { tipo: "nao-enviada", motivo: "interna" }],
    [503, { codigo: "SERVICO_NAO_CONFIGURADO" }, { tipo: "nao-enviada", motivo: "nao-configurada" }],
    [503, { codigo: "PROVEDOR_INDISPONIVEL" }, { tipo: "nao-enviada", motivo: "provedor-indisponivel" }],
  ])("interpreta determinísticamente HTTP %i (%o)", async (status, corpo, esperado) => {
    fetchMock.mockResolvedValue(json(status, corpo));

    expect(await avaliarOcorrencia(ID, "x", "t", sinal())).toEqual(esperado);
  });

  it.each([
    [500, { codigo: "ERRO_INTERNO", avaliacaoIncerta: true }],
    [502, { codigo: "FALHA_DE_COMUNICACAO", avaliacaoIncerta: true }],
    [502, { codigo: "RESPOSTA_INVALIDA", avaliacaoIncerta: true }],
    [503, { codigo: "SERVICO_INDISPONIVEL", avaliacaoIncerta: true }],
    [504, { codigo: "TEMPO_ESGOTADO", avaliacaoIncerta: true }],
    [502, { codigo: "FALHA_DE_COMUNICACAO" }],
    [504, {}],
    [418, {}],
    [403, { codigo: "OUTRO" }],
    [422, { codigo: "OBRIGATORIO", campo: "outro" }],
    [409, { codigo: "OUTRO" }],
  ])("trata HTTP %i (%o) como resultado incerto", async (status, corpo) => {
    fetchMock.mockResolvedValue(json(status, corpo));

    expect(await avaliarOcorrencia(ID, "x", "t", sinal())).toEqual({ tipo: "incerto" });
  });

  it("marca como incerto qualquer status com avaliacaoIncerta true, mesmo fora da lista", async () => {
    fetchMock.mockResolvedValue(json(503, { codigo: "PROVEDOR_INDISPONIVEL", avaliacaoIncerta: true }));

    expect(await avaliarOcorrencia(ID, "x", "t", sinal())).toEqual({ tipo: "incerto" });
  });

  it("trata corpo ilegível em 409 como incerto", async () => {
    fetchMock.mockResolvedValue(new Response("{", { status: 409 }));

    expect(await avaliarOcorrencia(ID, "x", "t", sinal())).toEqual({ tipo: "incerto" });
  });

  it.each([
    ["corpo HTML", new Response("<html><body>Unauthorized</body></html>", { status: 401, headers: { "Content-Type": "text/html" } })],
    ["corpo vazio", new Response(null, { status: 401 })],
    ["JSON malformado", new Response("{", { status: 401 })],
    ["JSON sem código", json(401, { autenticado: false, mensagem: "Detalhe arbitrário do upstream" })],
    ["código desconhecido", json(401, { autenticado: false, codigo: "OUTRO_CODIGO" })],
    ["código de tipo inválido", json(401, { autenticado: false, codigo: 401 })],
    ["corpo que não é objeto", json(401, ["SESSAO_AUSENTE"])],
  ])("trata HTTP 401 incompatível com o contrato (%s) como resultado incerto, sem repetir o POST", async (_caso, resposta) => {
    fetchMock.mockResolvedValue(resposta);

    expect(await avaliarOcorrencia(ID, "x", "t", sinal())).toEqual({ tipo: "incerto" });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("trata falha de rede como resultado incerto, sem repetir o POST", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));

    expect(await avaliarOcorrencia(ID, "x", "t", sinal())).toEqual({ tipo: "incerto" });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("sinaliza o início do POST imediatamente antes do fetch e uma única vez", async () => {
    const ordem: string[] = [];
    fetchMock.mockImplementation(() => {
      ordem.push("fetch");
      return Promise.resolve(json(200, CONFIRMACAO));
    });

    await avaliarOcorrencia(ID, "x", "t", sinal(), () => ordem.push("inicio"));

    expect(ordem).toEqual(["inicio", "fetch"]);
  });

  it("não inicia o POST nem sinaliza o início quando o sinal já está abortado", async () => {
    const aoIniciar = vi.fn();
    const controlador = new AbortController();
    controlador.abort();

    const resultado = await avaliarOcorrencia(ID, "x", "t", controlador.signal, aoIniciar);

    expect(resultado).toEqual({ tipo: "incerto" });
    expect(fetchMock).not.toHaveBeenCalled();
    expect(aoIniciar).not.toHaveBeenCalled();
  });

  it("esgota o tempo como resultado incerto, mesmo quando o fetch ignora o aborto, sem repetir o POST", async () => {
    vi.useFakeTimers();
    fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));

    const resultado = avaliarOcorrencia(ID, "x", "t", sinal());
    await vi.advanceTimersByTimeAsync(TEMPO_LIMITE_MS);

    expect(await resultado).toEqual({ tipo: "incerto" });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("devolve incerto quando o chamador aborta, sem afirmar cancelamento da transação", async () => {
    fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));
    const controlador = new AbortController();

    const resultado = avaliarOcorrencia(ID, "x", "t", controlador.signal);
    controlador.abort();

    expect(await resultado).toEqual({ tipo: "incerto" });
  });
});

describe("vínculo da sessão nas operações protegidas", () => {
  it.each([
    ["listagem", () => consultarOcorrencias(0, VINCULO, sinal())],
    ["detalhe", () => consultarDetalhe(ID, VINCULO, sinal())],
  ])("%s distingue vínculo inválido de falta de papel", async (_rota, consultar) => {
    fetchMock.mockResolvedValueOnce(json(403, { codigo: "VINCULO_SESSAO_INVALIDO" }));
    fetchMock.mockResolvedValueOnce(json(403, { codigo: "ACESSO_NEGADO" }));

    expect(await consultar()).toEqual({ tipo: "vinculo-invalido" });
    expect(await consultar()).toEqual({ tipo: "acesso-negado" });
    expect(new Headers(chamada(0).init.headers).get("x-csrf-token")).toBe(VINCULO);
  });

  it("avaliação distingue sessão alterada após o despacho do conflito de ocorrência já avaliada", async () => {
    fetchMock.mockResolvedValueOnce(json(409, { codigo: "SESSAO_ALTERADA", avaliacaoIncerta: true }));
    fetchMock.mockResolvedValueOnce(json(409, { codigo: "OCORRENCIA_JA_AVALIADA" }));

    expect(await avaliarOcorrencia(ID, "Observação sintética.", VINCULO, sinal())).toEqual({ tipo: "sessao-alterada" });
    expect(await avaliarOcorrencia(ID, "Observação sintética.", VINCULO, sinal())).toEqual({ tipo: "ja-avaliada" });
  });
});
