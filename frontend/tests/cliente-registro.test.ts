import { afterEach, describe, expect, it, vi } from "vitest";

import { criarTentativaRegistro, enviarTentativaRegistro } from "../src/features/ocorrencias/cliente-registro";

const ID = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";
const REGISTRADA_EM = "2026-10-20T15:00:00Z";
const PAYLOAD = {
  descricao: "Ocorrência sintética para demonstração.",
  telefoneContato: "+5500000000000",
  localizacao: { enderecoInformado: "Local fictício" },
};
const UUID_V4 = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/;

const fetchMock = vi.fn<typeof fetch>();

function resposta(status: number, corpo?: unknown, headers: Record<string, string> = {}): Response {
  return new Response(corpo === undefined ? null : JSON.stringify(corpo), {
    status,
    headers: { "Content-Type": "application/json", ...headers },
  });
}

afterEach(() => {
  fetchMock.mockReset();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

function tentativa() {
  const criada = criarTentativaRegistro(PAYLOAD);
  if (criada === undefined) throw new Error("tentativa esperada");
  vi.stubGlobal("fetch", fetchMock);
  return criada;
}

describe("criarTentativaRegistro", () => {
  it("gera uma chave UUID v4 e serializa o payload uma única vez", () => {
    const criada = criarTentativaRegistro(PAYLOAD);

    expect(criada?.chave).toMatch(UUID_V4);
    expect(criada?.corpo).toBe(JSON.stringify(PAYLOAD));
  });

  it("gera chaves distintas e devolve um par imutável", () => {
    const primeira = criarTentativaRegistro(PAYLOAD);
    const segunda = criarTentativaRegistro(PAYLOAD);

    expect(primeira?.chave).not.toBe(segunda?.chave);
    expect(Object.isFrozen(primeira)).toBe(true);
  });

  it("não cria tentativa sem crypto.randomUUID e não recorre a Math.random", () => {
    vi.stubGlobal("crypto", {});
    const aleatorio = vi.spyOn(Math, "random");

    expect(criarTentativaRegistro(PAYLOAD)).toBeUndefined();
    expect(aleatorio).not.toHaveBeenCalled();
  });

  it("não cria tentativa quando randomUUID lança exceção", () => {
    vi.stubGlobal("crypto", {
      randomUUID: () => {
        throw new Error("indisponível");
      },
    });

    expect(criarTentativaRegistro(PAYLOAD)).toBeUndefined();
  });
});

describe("enviarTentativaRegistro", () => {
  it("envia a chave, o corpo original, URL relativa, same-origin e redirect error", async () => {
    const t = tentativa();
    fetchMock.mockResolvedValueOnce(resposta(201, { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM }));

    const resultado = await enviarTentativaRegistro(t);

    expect(resultado).toEqual({ tipo: "confirmado", comprovante: { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM } });
    const [url, init] = fetchMock.mock.calls[0] ?? [];
    expect(url).toBe("/api/v1/ocorrencias");
    expect(init?.body).toBe(t.corpo);
    expect(new Headers(init?.headers).get("idempotency-key")).toBe(t.chave);
    expect(init?.credentials).toBe("same-origin");
    expect(init?.redirect).toBe("error");
    expect(init?.cache).toBe("no-store");
  });

  it.each([
    ["201 com propriedade adicional", resposta(201, { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM, x: 1 })],
    ["201 com status diferente", resposta(201, { id: ID, status: "AVALIADA", registradaEm: REGISTRADA_EM })],
    ["201 com id inválido", resposta(201, { id: "x", status: "RECEBIDA", registradaEm: REGISTRADA_EM })],
    ["201 com data inválida", resposta(201, { id: ID, status: "RECEBIDA", registradaEm: "ontem" })],
    ["201 sem corpo", resposta(201)],
    ["400 desconhecido", resposta(400, { codigo: "X" })],
    ["403 sem código", resposta(403)],
    ["409 desconhecido", resposta(409, { codigo: "X" })],
    ["422 sem campo", resposta(422, { codigo: "X" })],
    ["429 desconhecido", resposta(429, { codigo: "X" })],
    ["500", resposta(500, { codigo: "X" })],
    ["502", resposta(502, { codigo: "RESPOSTA_INVALIDA", registroIncerto: true })],
    ["504", resposta(504, { codigo: "TEMPO_ESGOTADO", registroIncerto: true })],
    ["503 desconhecido", resposta(503, { codigo: "OUTRO" })],
  ])("classifica %s como incerto", async (_nome, recebida) => {
    const t = tentativa();
    fetchMock.mockResolvedValueOnce(recebida);

    expect(await enviarTentativaRegistro(t)).toEqual({ tipo: "incerto" });
  });

  it.each([
    [resposta(400, { codigo: "CORPO_INVALIDO" }), { tipo: "recusado", motivo: "CORPO_INVALIDO" }],
    [resposta(400, { codigo: "CHAVE_IDEMPOTENCIA_AUSENTE" }), { tipo: "recusado", motivo: "CHAVE_INVALIDA" }],
    [resposta(400, { codigo: "CHAVE_IDEMPOTENCIA_INVALIDA" }), { tipo: "recusado", motivo: "CHAVE_INVALIDA" }],
    [resposta(413, { codigo: "CORPO_MUITO_GRANDE" }), { tipo: "recusado", motivo: "CORPO_MUITO_GRANDE" }],
    [resposta(415, { codigo: "TIPO_DE_CONTEUDO_NAO_SUPORTADO" }), { tipo: "recusado", motivo: "FORMATO_NAO_SUPORTADO" }],
    [resposta(409, { codigo: "CHAVE_IDEMPOTENCIA_CONFLITANTE" }), { tipo: "conflito" }],
    [resposta(422, { campo: "descricao", codigo: "OBRIGATORIO" }), { tipo: "campo", campo: "descricao", codigo: "OBRIGATORIO" }],
    [resposta(403, { codigo: "ORIGEM_NAO_PERMITIDA" }), { tipo: "reenviavel", motivo: "ORIGEM_RECUSADA" }],
    [resposta(403, { codigo: "INGRESSO_NAO_AUTORIZADO" }), { tipo: "reenviavel", motivo: "ORIGEM_RECUSADA" }],
    [resposta(408, { codigo: "ENVIO_EXPIRADO" }), { tipo: "reenviavel", motivo: "ENVIO_EXPIRADO" }],
    [resposta(503, { codigo: "SERVICO_NAO_CONFIGURADO" }), { tipo: "reenviavel", motivo: "SERVICO_INDISPONIVEL" }],
  ])("classifica respostas reconhecidas de forma conclusiva (%#)", async (recebida, esperado) => {
    const t = tentativa();
    fetchMock.mockResolvedValueOnce(recebida);

    expect(await enviarTentativaRegistro(t)).toEqual(esperado);
  });

  it.each([
    ["17", { tipo: "reenviavel", motivo: "LIMITE_DE_ENVIOS", retryAfterSegundos: 17 }],
    ["999999999", { tipo: "reenviavel", motivo: "LIMITE_DE_ENVIOS", retryAfterSegundos: 86_400 }],
    ["0", { tipo: "reenviavel", motivo: "LIMITE_DE_ENVIOS" }],
    ["-3", { tipo: "reenviavel", motivo: "LIMITE_DE_ENVIOS" }],
    ["1.5", { tipo: "reenviavel", motivo: "LIMITE_DE_ENVIOS" }],
    ["Wed, 21 Oct 2026 07:28:00 GMT", { tipo: "reenviavel", motivo: "LIMITE_DE_ENVIOS" }],
  ])("interpreta Retry-After %s somente quando é um inteiro positivo", async (retryAfter, esperado) => {
    const t = tentativa();
    fetchMock.mockResolvedValueOnce(resposta(429, { codigo: "QUOTA_EXCEDIDA" }, { "Retry-After": retryAfter }));

    expect(await enviarTentativaRegistro(t)).toEqual(esperado);
  });

  it.each([
    ["422 com campo desconhecido", resposta(422, { campo: "campoInexistente", codigo: "FORMATO_INVALIDO" })],
    ["422 com código desconhecido", resposta(422, { campo: "descricao", codigo: "CODIGO_INEXISTENTE" })],
    ["422 com combinação inválida de campo e código conhecidos", resposta(422, { campo: "descricao", codigo: "METADADOS_INCOMPATIVEIS" })],
    ["422 com campo herdado de Object", resposta(422, { campo: "constructor", codigo: "FORMATO_INVALIDO" })],
    ["422 com tipos incorretos", resposta(422, { campo: 1, codigo: 2 })],
    ["201 com data inexistente", resposta(201, { id: ID, status: "RECEBIDA", registradaEm: "2026-02-30T00:00:00Z" })],
    ["201 com mês inexistente", resposta(201, { id: ID, status: "RECEBIDA", registradaEm: "2026-13-01T00:00:00Z" })],
    ["201 com 29 de fevereiro em ano comum", resposta(201, { id: ID, status: "RECEBIDA", registradaEm: "2026-02-29T00:00:00Z" })],
  ])("classifica %s como incerto", async (_nome, recebida) => {
    const t = tentativa();
    fetchMock.mockResolvedValueOnce(recebida);

    expect(await enviarTentativaRegistro(t)).toEqual({ tipo: "incerto" });
  });

  it.each([
    ["2026-10-20T15:00:00Z"],
    ["2026-10-20T15:00:00.123456Z"],
    ["2026-10-20T12:00:00.123456789-03:00"],
    ["2028-02-29T23:59:59Z"],
  ])("confirma o 201 com comprovante válido e preserva registradaEm %s", async (registradaEm) => {
    const t = tentativa();
    fetchMock.mockResolvedValueOnce(resposta(201, { id: ID, status: "RECEBIDA", registradaEm }));

    expect(await enviarTentativaRegistro(t)).toEqual({
      tipo: "confirmado",
      comprovante: { id: ID, status: "RECEBIDA", registradaEm },
    });
  });

  it.each([
    ["descricao", "OBRIGATORIO"],
    ["telefoneContato", "FORMATO_INVALIDO"],
    ["localizacao", "COORDENADAS_INCOMPLETAS"],
    ["latitude", "FORA_DO_INTERVALO"],
    ["dispositivoNoLocal", "METADADOS_INCOMPATIVEIS"],
  ])("classifica o par %s/%s do contrato como rejeição de campo", async (campo, codigo) => {
    const t = tentativa();
    fetchMock.mockResolvedValueOnce(resposta(422, { campo, codigo }));

    expect(await enviarTentativaRegistro(t)).toEqual({ tipo: "campo", campo, codigo });
  });

  it("classifica falha de rede como incerto", async () => {
    const t = tentativa();
    fetchMock.mockRejectedValueOnce(new TypeError("falha"));

    expect(await enviarTentativaRegistro(t)).toEqual({ tipo: "incerto" });
  });

  it("aborta após 15 s e classifica como incerto, limpando o temporizador", async () => {
    vi.useFakeTimers();
    const t = tentativa();
    fetchMock.mockImplementation(
      (_url, init) =>
        new Promise<Response>((_resolver, rejeitar) => {
          init?.signal?.addEventListener("abort", () => rejeitar(new DOMException("abortado", "AbortError")));
        }),
    );

    const pendente = enviarTentativaRegistro(t);
    await vi.advanceTimersByTimeAsync(14_999);
    expect(fetchMock.mock.calls[0]?.[1]?.signal?.aborted).toBe(false);
    await vi.advanceTimersByTimeAsync(1);

    expect(await pendente).toEqual({ tipo: "incerto" });
    expect(vi.getTimerCount()).toBe(0);
  });

  it("aborta o envio quando o sinal externo é acionado e remove o listener", async () => {
    const t = tentativa();
    const externo = new AbortController();
    fetchMock.mockImplementation(
      (_url, init) =>
        new Promise<Response>((_resolver, rejeitar) => {
          init?.signal?.addEventListener("abort", () => rejeitar(new DOMException("abortado", "AbortError")));
        }),
    );

    const pendente = enviarTentativaRegistro(t, externo.signal);
    externo.abort();

    expect(await pendente).toEqual({ tipo: "incerto" });
  });

  it("não reenvia automaticamente após resultado incerto", async () => {
    const t = tentativa();
    fetchMock.mockRejectedValue(new TypeError("falha"));

    await enviarTentativaRegistro(t);
    await new Promise((resolver) => setTimeout(resolver, 20));

    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});
