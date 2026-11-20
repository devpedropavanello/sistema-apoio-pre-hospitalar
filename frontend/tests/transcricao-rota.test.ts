import { afterEach, describe, expect, it, vi } from "vitest";

import * as rota from "../src/app/api/v1/transcricoes/route";
import { iniciarUpstreamBinario, type UpstreamBinario } from "./helpers/upstream-binario";

const ORIGEM = "http://localhost:3000";
let upstream: UpstreamBinario | undefined;

function postar(): Promise<Response> {
  return rota.POST(
    new Request(`${ORIGEM}/api/v1/transcricoes`, {
      method: "POST",
      headers: { "Content-Type": "audio/webm", Origin: ORIGEM },
      body: new Uint8Array([0x1a, 0x45, 0xdf, 0xa3, 1, 2, 3]),
    }),
  );
}

async function subirBackend(): Promise<UpstreamBinario> {
  upstream = await iniciarUpstreamBinario((_req, resposta) => {
    resposta.writeHead(200, { "Content-Type": "application/json" });
    resposta.end(JSON.stringify({ texto: "Texto sintético." }));
  });
  return upstream;
}

afterEach(async () => {
  vi.unstubAllEnvs();
  await upstream?.fechar();
  upstream = undefined;
});

describe("route.ts de /api/v1/transcricoes", () => {
  it("exporta somente o manipulador POST", () => {
    expect(Object.keys(rota)).toEqual(["POST"]);
  });

  it("fica desabilitada por padrão, mesmo com backend e origens configurados", async () => {
    const backend = await subirBackend();
    vi.stubEnv("BACKEND_API_ORIGIN", backend.origem);
    vi.stubEnv("BFF_TRANSCRICAO_ALLOWED_ORIGINS", ORIGEM);

    const resposta = await postar();

    expect(resposta.status).toBe(503);
    expect(backend.recebidasIniciadas()).toBe(0);
  });

  it.each(["TRUE", "1", "yes", " true", ""])("não habilita com BFF_TRANSCRICAO_ENABLED=%j", async (valor) => {
    const backend = await subirBackend();
    vi.stubEnv("BACKEND_API_ORIGIN", backend.origem);
    vi.stubEnv("BFF_TRANSCRICAO_ALLOWED_ORIGINS", ORIGEM);
    vi.stubEnv("BFF_TRANSCRICAO_ENABLED", valor);

    const resposta = await postar();

    expect(resposta.status).toBe(503);
    expect(backend.recebidasIniciadas()).toBe(0);
  });

  it("habilita somente com o literal true e lê backend e origens do ambiente do servidor", async () => {
    const backend = await subirBackend();
    vi.stubEnv("BACKEND_API_ORIGIN", backend.origem);
    vi.stubEnv("BFF_TRANSCRICAO_ALLOWED_ORIGINS", ORIGEM);
    vi.stubEnv("BFF_TRANSCRICAO_ENABLED", "true");

    const resposta = await postar();

    expect(resposta.status).toBe(200);
    expect(await resposta.json()).toEqual({ texto: "Texto sintético." });
    expect(backend.requisicoes[0]?.caminho).toBe("/api/v1/transcricoes");
  });

  it("responde 503 quando habilitada sem origens permitidas", async () => {
    const backend = await subirBackend();
    vi.stubEnv("BACKEND_API_ORIGIN", backend.origem);
    vi.stubEnv("BFF_TRANSCRICAO_ENABLED", "true");

    const resposta = await postar();

    expect(resposta.status).toBe(503);
    expect(backend.recebidasIniciadas()).toBe(0);
  });
});
