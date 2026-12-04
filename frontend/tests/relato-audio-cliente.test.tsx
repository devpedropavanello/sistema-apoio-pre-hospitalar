import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { transcreverAudio } from "../src/features/ocorrencias/relato-por-audio/cliente-transcricao";
import { lerBytes } from "./helpers/midia-falsa";

const WEBM = "audio/webm;codecs=opus";
const LIMITE_BYTES = 2_097_152;

const fetchMock = vi.fn<typeof fetch>();

function audio(bytes: number | Uint8Array = 8, tipo = WEBM): Blob {
  const conteudo = typeof bytes === "number" ? new Uint8Array(bytes).fill(3) : bytes;
  return new Blob([conteudo as BlobPart], { type: tipo });
}

function json(status: number, corpo: unknown, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(corpo), {
    status,
    headers: { "Content-Type": "application/json", ...headers },
  });
}

function abortarAoSinalizar(_url: RequestInfo | URL, init?: RequestInit): Promise<Response> {
  return new Promise((_resolver, rejeitar) => {
    const sinal = init?.signal;
    const falhar = () => rejeitar(new DOMException("abortado", "AbortError"));
    if (sinal?.aborted) {
      falhar();
      return;
    }
    sinal?.addEventListener("abort", falhar, { once: true });
  });
}

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal("fetch", fetchMock);
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("transcreverAudio — requisição", () => {
  it("envia o Blob original, sem JSON, Base64 ou multipart, com Content-Type compatível e sem retry", async () => {
    const gravacao = audio(Uint8Array.of(1, 2, 3, 4));
    fetchMock.mockResolvedValue(json(200, { texto: "olá" }));

    await transcreverAudio({ blob: gravacao, mime: WEBM, signal: new AbortController().signal });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0] ?? [];
    expect(url).toBe("/api/v1/transcricoes");
    expect(init?.method).toBe("POST");
    expect(init?.headers).toEqual({ "Content-Type": WEBM });
    expect(init?.body).toBe(gravacao);
    expect(Array.from(await lerBytes(init?.body as Blob))).toEqual([1, 2, 3, 4]);
    expect(init?.credentials).toBe("same-origin");
    expect(init?.cache).toBe("no-store");
    expect(init?.redirect).toBe("error");
  });

  it("repassa o sinal de cancelamento recebido ao fetch", async () => {
    const controlador = new AbortController();
    fetchMock.mockResolvedValue(json(200, { texto: "x" }));

    await transcreverAudio({ blob: audio(), mime: WEBM, signal: controlador.signal });

    expect(fetchMock.mock.calls[0]?.[1]?.signal).toBe(controlador.signal);
  });

  it.each([
    ["vazio", audio(0)],
    ["acima de 2 MiB", audio(LIMITE_BYTES + 1)],
  ])("não envia áudio %s", async (_nome, gravacao) => {
    const resultado = await transcreverAudio({ blob: gravacao, mime: WEBM, signal: new AbortController().signal });

    expect(resultado).toEqual({ tipo: "audio-invalido" });
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("aceita áudio exatamente no limite de 2 MiB", async () => {
    fetchMock.mockResolvedValue(json(200, { texto: "x" }));

    const resultado = await transcreverAudio({
      blob: audio(LIMITE_BYTES),
      mime: WEBM,
      signal: new AbortController().signal,
    });

    expect(resultado.tipo).toBe("texto");
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it.each(["audio/wav", "video/webm", "audio/webm;bitrate=64", "texto", ""])(
    "não envia com formato incompatível %j",
    async (formato) => {
      const resultado = await transcreverAudio({
        blob: audio(8, formato),
        mime: formato,
        signal: new AbortController().signal,
      });

      expect(resultado).toEqual({ tipo: "audio-invalido" });
      expect(fetchMock).not.toHaveBeenCalled();
    },
  );

  it("não chama o fetch quando o sinal já está abortado", async () => {
    const controlador = new AbortController();
    controlador.abort();

    const resultado = await transcreverAudio({ blob: audio(), mime: WEBM, signal: controlador.signal });

    expect(resultado).toEqual({ tipo: "abortada" });
    expect(fetchMock).not.toHaveBeenCalled();
  });
});

describe("transcreverAudio — resposta de sucesso", () => {
  it("devolve o texto exatamente como recebido, sem normalizar", async () => {
    fetchMock.mockResolvedValue(json(200, { texto: "  Paciente consciente.\nSem sangramento.  " }));

    const resultado = await transcreverAudio({ blob: audio(), mime: WEBM, signal: new AbortController().signal });

    expect(resultado).toEqual({ tipo: "texto", texto: "  Paciente consciente.\nSem sangramento.  " });
  });

  it.each([
    ["texto ausente", json(200, {})],
    ["texto vazio", json(200, { texto: "" })],
    ["texto só com espaços", json(200, { texto: "  \n " })],
    ["texto não textual", json(200, { texto: 12 })],
    ["texto nulo", json(200, { texto: null })],
    ["corpo que não é objeto", json(200, ["texto"])],
    ["JSON inválido", new Response("{texto", { status: 200 })],
    ["corpo vazio", new Response(null, { status: 200 })],
    ["status 2xx diferente de 200", json(201, { texto: "x" })],
    ["status 204", new Response(null, { status: 204 })],
  ])("rejeita resposta inesperada: %s", async (_nome, resposta) => {
    fetchMock.mockResolvedValue(resposta);

    const resultado = await transcreverAudio({ blob: audio(), mime: WEBM, signal: new AbortController().signal });

    expect(resultado).toEqual({ tipo: "resposta-invalida" });
  });

  it("trata corpo de sucesso interrompido como falha de conexão", async () => {
    const corpoQuebrado = new ReadableStream<Uint8Array>({
      start(controlador) {
        controlador.error(new TypeError("conexão encerrada"));
      },
    });
    fetchMock.mockResolvedValue(new Response(corpoQuebrado, { status: 200 }));

    const resultado = await transcreverAudio({ blob: audio(), mime: WEBM, signal: new AbortController().signal });

    expect(resultado).toEqual({ tipo: "falha-de-conexao" });
  });
});

describe("transcreverAudio — erros HTTP", () => {
  it.each([400, 403, 408, 413, 415, 422, 429, 499, 502, 503, 504, 401, 404, 500])(
    "repassa o status %i sem interpretar o corpo como sucesso",
    async (status) => {
      fetchMock.mockResolvedValue(json(status, { codigo: "CODIGO_QUALQUER", mensagem: "texto interno" }));

      const resultado = await transcreverAudio({ blob: audio(), mime: WEBM, signal: new AbortController().signal });

      expect(resultado).toEqual({ tipo: "erro-http", status, codigo: "CODIGO_QUALQUER", esperarSegundos: undefined });
    },
  );

  it("ignora código ausente, não textual ou fora do formato esperado", async () => {
    for (const corpo of [{}, { codigo: 5 }, { codigo: "com espaço" }, { codigo: "a".repeat(80) }, null]) {
      fetchMock.mockResolvedValueOnce(json(503, corpo));

      const resultado = await transcreverAudio({ blob: audio(), mime: WEBM, signal: new AbortController().signal });

      expect(resultado).toEqual({ tipo: "erro-http", status: 503, codigo: undefined, esperarSegundos: undefined });
    }
  });

  it("tolera corpo de erro que não é JSON", async () => {
    fetchMock.mockResolvedValue(new Response("<html>erro</html>", { status: 502 }));

    const resultado = await transcreverAudio({ blob: audio(), mime: WEBM, signal: new AbortController().signal });

    expect(resultado).toEqual({ tipo: "erro-http", status: 502, codigo: undefined, esperarSegundos: undefined });
  });

  it.each([
    ["30", 30],
    ["1", 1],
    ["86400", 86_400],
  ])("interpreta Retry-After %s como %i segundos em 429", async (cabecalho, esperado) => {
    fetchMock.mockResolvedValue(json(429, { codigo: "QUOTA_EXCEDIDA" }, { "Retry-After": cabecalho }));

    const resultado = await transcreverAudio({ blob: audio(), mime: WEBM, signal: new AbortController().signal });

    expect(resultado).toEqual({ tipo: "erro-http", status: 429, codigo: "QUOTA_EXCEDIDA", esperarSegundos: esperado });
  });

  it.each(["0", "-5", "86401", "abc", "1.5", "Wed, 21 Oct 2026 07:28:00 GMT", ""])(
    "ignora Retry-After inválido %j",
    async (cabecalho) => {
      fetchMock.mockResolvedValue(json(429, { codigo: "QUOTA_EXCEDIDA" }, { "Retry-After": cabecalho }));

      const resultado = await transcreverAudio({ blob: audio(), mime: WEBM, signal: new AbortController().signal });

      expect(resultado).toMatchObject({ tipo: "erro-http", status: 429, esperarSegundos: undefined });
    },
  );

  it("não usa Retry-After fora do status 429", async () => {
    fetchMock.mockResolvedValue(json(503, { codigo: "TRANSCRICAO_INDISPONIVEL" }, { "Retry-After": "10" }));

    const resultado = await transcreverAudio({ blob: audio(), mime: WEBM, signal: new AbortController().signal });

    expect(resultado).toMatchObject({ status: 503, esperarSegundos: undefined });
  });
});

describe("transcreverAudio — cancelamento e falhas de rede", () => {
  it("distingue cancelamento durante o fetch de falha de conexão", async () => {
    fetchMock.mockImplementation(abortarAoSinalizar);
    const controlador = new AbortController();

    const pendente = transcreverAudio({ blob: audio(), mime: WEBM, signal: controlador.signal });
    controlador.abort();

    expect(await pendente).toEqual({ tipo: "abortada" });
  });

  it("trata rejeição do fetch sem cancelamento como falha de conexão", async () => {
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));

    const resultado = await transcreverAudio({ blob: audio(), mime: WEBM, signal: new AbortController().signal });

    expect(resultado).toEqual({ tipo: "falha-de-conexao" });
  });

  it("não acumula listeners de abort no sinal recebido", async () => {
    const controlador = new AbortController();
    const adicionar = vi.spyOn(controlador.signal, "addEventListener");
    fetchMock.mockResolvedValue(json(200, { texto: "x" }));

    await transcreverAudio({ blob: audio(), mime: WEBM, signal: controlador.signal });

    expect(adicionar).not.toHaveBeenCalled();
  });
});
