import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  PAGINA_MAXIMA,
  TAMANHO_PAGINA,
  TEMPO_LIMITE_MS,
  consultarOcorrencias,
  consultarSessao,
  encerrarSessao,
  obterCsrf,
} from "../src/features/profissional/cliente-bff";

const ID = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const ITEM = { id: ID, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" };
const PAGINA = { itens: [ITEM], page: 0, size: 20, totalElementos: 1, totalPaginas: 1 };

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
    fetchMock.mockResolvedValue(json(200, { autenticado: true }));

    await consultarSessao(sinal());

    const { url, init } = chamada();
    expect(url).toBe("/api/profissional/auth/sessao");
    expect(init.method).toBe("GET");
    expect(init.cache).toBe("no-store");
    expect(init.credentials).toBe("same-origin");
    expect(init.body).toBeUndefined();
  });

  it.each([
    ["200 com autenticado: true", () => json(200, { autenticado: true }), "autenticada"],
    ["401", () => json(401, { autenticado: false, codigo: "SESSAO_AUSENTE" }), "ausente"],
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

describe("obterCsrf", () => {
  it("obtém o token somente do corpo JSON", async () => {
    fetchMock.mockResolvedValue(json(200, { csrfToken: "token-csrf" }));

    expect(await obterCsrf(sinal())).toEqual({ tipo: "obtido", token: "token-csrf" });
    expect(chamada().url).toBe("/api/profissional/auth/csrf");
    expect(chamada().init.credentials).toBe("same-origin");
  });

  it.each([
    ["409 LOGIN_EM_ANDAMENTO", () => json(409, { codigo: "LOGIN_EM_ANDAMENTO" }), { tipo: "login-em-andamento" }],
    ["503", () => json(503, { codigo: "SERVICO_NAO_CONFIGURADO" }), { tipo: "falha" }],
    ["200 sem token", () => json(200, {}), { tipo: "falha" }],
    ["200 com token vazio", () => json(200, { csrfToken: "" }), { tipo: "falha" }],
  ])("interpreta %s", async (_caso, resposta, esperado) => {
    fetchMock.mockResolvedValue(resposta());

    expect(await obterCsrf(sinal())).toEqual(esperado);
  });
});

describe("consultarOcorrencias", () => {
  it("solicita a página informada com tamanho fixo pela rota do BFF", async () => {
    fetchMock.mockResolvedValue(json(200, { ...PAGINA, page: 3, totalElementos: 61, totalPaginas: 4 }));

    const resultado = await consultarOcorrencias(3, sinal());

    expect(chamada().url).toBe("/api/profissional/ocorrencias?page=3&size=20");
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

    const resultado = await consultarOcorrencias(0, sinal());

    expect(resultado).toEqual({ tipo: "pagina", pagina: { ...PAGINA, itens, totalElementos: 2 } });
  });

  it("aceita a página coerente e remove campos fora do resumo", async () => {
    fetchMock.mockResolvedValue(json(200, { ...PAGINA, extra: 1, itens: [{ ...ITEM, descricao: "texto" }] }));

    const resultado = await consultarOcorrencias(0, sinal());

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

    expect(await consultarOcorrencias(0, sinal())).toEqual({ tipo: "falha", motivo: "resposta-invalida" });
  });

  it("trata JSON malformado como resposta inválida", async () => {
    fetchMock.mockResolvedValue(new Response("<html>", { status: 200 }));

    expect(await consultarOcorrencias(0, sinal())).toEqual({ tipo: "falha", motivo: "resposta-invalida" });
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

    expect(await consultarOcorrencias(0, sinal())).toEqual(esperado);
  });

  it("distingue falha de rede", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));

    expect(await consultarOcorrencias(0, sinal())).toEqual({ tipo: "falha", motivo: "rede" });
  });

  it("esgota o tempo mesmo quando o fetch ignora o sinal de aborto", async () => {
    vi.useFakeTimers();
    fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));

    const resultado = consultarOcorrencias(0, sinal());
    await vi.advanceTimersByTimeAsync(TEMPO_LIMITE_MS);

    expect(await resultado).toEqual({ tipo: "falha", motivo: "tempo-esgotado" });
  });

  it("encerra imediatamente quando o chamador aborta, mesmo sem aborto cooperativo do fetch", async () => {
    fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));
    const controlador = new AbortController();

    const resultado = consultarOcorrencias(0, controlador.signal);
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
