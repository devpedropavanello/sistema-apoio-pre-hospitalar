import { request as requisicaoHttp } from "node:http";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";

import { iniciarUpstreamBinario, type UpstreamBinario } from "../helpers/upstream-binario";
import { iniciarServidorNext, type ServidorNext } from "./helpers/servidor-next";

const LIMITE = 2_097_152;
const ORIGEM_PERMITIDA = "http://localhost:3000";
const TEXTO = "Texto sintético da transcrição.";

let backend: UpstreamBinario | undefined;
let habilitado: ServidorNext | undefined;
let desabilitado: ServidorNext | undefined;

function exigir<T>(valor: T | undefined): T {
  if (valor === undefined) {
    throw new Error("Infraestrutura de teste não inicializada.");
  }
  return valor;
}

function audio(tamanho: number): Buffer<ArrayBuffer> {
  const bytes = Buffer.alloc(tamanho);
  for (let i = 0; i < tamanho; i++) {
    bytes[i] = (i * 31 + 7) % 256;
  }
  Buffer.from([0x1a, 0x45, 0xdf, 0xa3]).copy(bytes);
  return bytes;
}

function enviarEmPedacos(
  base: string,
  pedacos: Buffer[],
  headers: Record<string, string>,
): Promise<{ status: number; corpo: string; headers: Record<string, string | string[] | undefined> }> {
  return new Promise((resolver, rejeitar) => {
    const url = new URL("/api/v1/transcricoes", base);
    const req = requisicaoHttp(
      url,
      { method: "POST", headers: { "Transfer-Encoding": "chunked", "Content-Type": "audio/webm", ...headers } },
      (resposta) => {
        const partes: Buffer[] = [];
        resposta.on("data", (parte: Buffer) => partes.push(parte));
        resposta.on("end", () =>
          resolver({ status: resposta.statusCode ?? 0, corpo: Buffer.concat(partes).toString("utf8"), headers: resposta.headers }),
        );
        resposta.on("error", rejeitar);
      },
    );
    req.on("error", rejeitar);
    for (const pedaco of pedacos) {
      req.write(pedaco);
    }
    req.end();
  });
}

beforeAll(async () => {
  backend = await iniciarUpstreamBinario((requisicao, resposta) => {
    if (requisicao.corpo[4] === 0xff) {
      return;
    }
    resposta.writeHead(200, { "Content-Type": "application/json" });
    resposta.end(JSON.stringify({ texto: TEXTO }));
  });
  habilitado = await iniciarServidorNext({
    BACKEND_API_ORIGIN: backend.origem,
    BFF_TRANSCRICAO_ENABLED: "true",
    BFF_TRANSCRICAO_ALLOWED_ORIGINS: ORIGEM_PERMITIDA,
  });
  desabilitado = await iniciarServidorNext({ BACKEND_API_ORIGIN: backend.origem });
});

afterAll(async () => {
  await habilitado?.encerrar();
  await desabilitado?.encerrar();
  await backend?.fechar();
});

describe("POST /api/v1/transcricoes sob next start", () => {
  it("transcreve áudio com Content-Length preservando os bytes e sem cookies nem Authorization", async () => {
    const bytes = audio(LIMITE);
    const antes = exigir(backend).requisicoes.length;

    const resposta = await fetch(`${exigir(habilitado).base}/api/v1/transcricoes`, {
      method: "POST",
      headers: {
        "content-type": "audio/webm;codecs=opus",
        origin: ORIGEM_PERMITIDA,
        cookie: "__Host-aph-sessao=segredo",
        authorization: "Bearer token.sintetico",
        "x-csrf-token": "csrf",
      },
      body: bytes,
    });

    expect(resposta.status).toBe(200);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
    expect(await resposta.json()).toEqual({ texto: TEXTO });
    const recebida = exigir(backend).requisicoes[antes];
    expect(recebida?.corpo.equals(bytes)).toBe(true);
    expect(recebida?.headers["content-type"]).toBe("audio/webm;codecs=opus");
    for (const proibido of ["cookie", "authorization", "x-csrf-token", "origin"]) {
      expect(Object.keys(recebida?.headers ?? {})).not.toContain(proibido);
    }
  });

  it("aceita upload chunked sem Content-Length no limite exato", async () => {
    const bytes = audio(LIMITE);
    const antes = exigir(backend).requisicoes.length;

    const resposta = await enviarEmPedacos(exigir(habilitado).base, [bytes.subarray(0, 1_000_000), bytes.subarray(1_000_000)], {
      Origin: ORIGEM_PERMITIDA,
    });

    expect(resposta.status).toBe(200);
    expect(resposta.headers["content-length"] ?? resposta.headers["transfer-encoding"]).toBeDefined();
    expect(exigir(backend).requisicoes[antes]?.corpo.equals(bytes)).toBe(true);
  });

  it("rejeita upload chunked acima do limite com 413 sem acionar o backend", async () => {
    const bytes = audio(LIMITE + 1);
    const antes = exigir(backend).recebidasIniciadas();

    const resposta = await enviarEmPedacos(exigir(habilitado).base, [bytes.subarray(0, 1_048_576), bytes.subarray(1_048_576)], {
      Origin: ORIGEM_PERMITIDA,
    });

    expect(resposta.status).toBe(413);
    expect(JSON.parse(resposta.corpo)).toMatchObject({ codigo: "TAMANHO_EXCEDIDO" });
    expect(exigir(backend).recebidasIniciadas()).toBe(antes);
  });

  it("rejeita Content-Length acima do limite com 413 sem acionar o backend", async () => {
    const antes = exigir(backend).recebidasIniciadas();

    const resposta = await fetch(`${exigir(habilitado).base}/api/v1/transcricoes`, {
      method: "POST",
      headers: { "content-type": "audio/webm", origin: ORIGEM_PERMITIDA },
      body: audio(LIMITE + 1),
    });

    expect(resposta.status).toBe(413);
    expect(exigir(backend).recebidasIniciadas()).toBe(antes);
  });

  it.each([
    ["ausente", undefined],
    ["diferente", "http://evil.example"],
    ["null", "null"],
  ])("rejeita Origin %s com 403 sem acionar o backend", async (_nome, origem) => {
    const antes = exigir(backend).recebidasIniciadas();
    const headers: Record<string, string> = { "content-type": "audio/webm" };
    if (origem !== undefined) headers.origin = origem;

    const resposta = await fetch(`${exigir(habilitado).base}/api/v1/transcricoes`, {
      method: "POST",
      headers,
      body: audio(100),
    });

    expect(resposta.status).toBe(403);
    expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
    expect(exigir(backend).recebidasIniciadas()).toBe(antes);
  });

  it("rejeita formato inválido com 415 e não expõe métodos além de POST", async () => {
    const base = exigir(habilitado).base;

    const formato = await fetch(`${base}/api/v1/transcricoes`, {
      method: "POST",
      headers: { "content-type": "audio/wav", origin: ORIGEM_PERMITIDA },
      body: audio(100),
    });
    const leitura = await fetch(`${base}/api/v1/transcricoes`);
    const preflight = await fetch(`${base}/api/v1/transcricoes`, {
      method: "OPTIONS",
      headers: { origin: "http://evil.example", "access-control-request-method": "POST" },
    });

    expect(formato.status).toBe(415);
    expect(leitura.status).toBe(405);
    expect(preflight.headers.get("access-control-allow-origin")).toBeNull();
    expect(preflight.headers.get("access-control-allow-credentials")).toBeNull();
  });

  it("propaga ao backend o cancelamento do cliente feito enquanto aguarda a resposta", async () => {
    const controlador = new AbortController();
    const bytes = audio(100);
    bytes[4] = 0xff;
    const antes = exigir(backend).requisicoes.length;

    const pendente = fetch(`${exigir(habilitado).base}/api/v1/transcricoes`, {
      method: "POST",
      headers: { "content-type": "audio/webm", origin: ORIGEM_PERMITIDA },
      body: bytes,
      signal: controlador.signal,
    });
    await vi.waitFor(() => expect(exigir(backend).requisicoes.length).toBe(antes + 1));
    controlador.abort();

    await expect(pendente).rejects.toThrow();
    await exigir(backend).aguardarCancelamento();
    expect(exigir(backend).cancelamentosObservados()).toBe(1);
  });

  it("fica desabilitada por padrão e não aciona o backend", async () => {
    const antes = exigir(backend).recebidasIniciadas();

    const resposta = await fetch(`${exigir(desabilitado).base}/api/v1/transcricoes`, {
      method: "POST",
      headers: { "content-type": "audio/webm", origin: ORIGEM_PERMITIDA },
      body: audio(100),
    });

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(exigir(backend).recebidasIniciadas()).toBe(antes);
  });
});
