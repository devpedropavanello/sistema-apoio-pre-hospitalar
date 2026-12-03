import { afterEach, describe, expect, it, vi } from "vitest";

import * as rota from "../src/app/api/v1/ocorrencias/route";
import { iniciarUpstream, responderJson, type UpstreamDescartavel } from "./helpers/upstream";

const ID = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";
const REGISTRADA_EM = "2026-10-20T15:00:00Z";

const PAYLOAD = {
  descricao: "Ocorrência sintética para demonstração.",
  telefoneContato: "+5500000000000",
  localizacao: { enderecoInformado: "Local fictício" },
};

let upstream: UpstreamDescartavel | undefined;

function postar(): Promise<Response> {
  return rota.POST(
    new Request("http://localhost:3000/api/v1/ocorrencias", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(PAYLOAD),
    }),
  );
}

afterEach(async () => {
  vi.unstubAllEnvs();
  await upstream?.fechar();
  upstream = undefined;
});

describe("route.ts de /api/v1/ocorrencias", () => {
  it("exporta somente o manipulador POST", () => {
    expect(Object.keys(rota)).toEqual(["POST"]);
  });

  it("lê a origem do backend da variável de ambiente exclusiva do servidor", async () => {
    upstream = await iniciarUpstream((_req, resposta) =>
      responderJson(resposta, 201, { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM }),
    );
    vi.stubEnv("BACKEND_API_ORIGIN", upstream.origem);

    const resposta = await postar();

    expect(resposta.status).toBe(201);
    expect(upstream.requisicoes).toHaveLength(1);
    expect(upstream.requisicoes[0]?.caminho).toBe("/api/v1/ocorrencias");
  });

  it("responde 503 quando BACKEND_API_ORIGIN não está definida", async () => {
    vi.stubEnv("BACKEND_API_ORIGIN", "");

    const resposta = await postar();

    expect(resposta.status).toBe(503);
  });

  it("mantém o modo remoto desabilitado por padrão e rejeita os cabeçalhos reservados", async () => {
    vi.stubEnv("BFF_CIDADAO_REMOTE_ENABLED", "");
    const resposta = await rota.POST(
      new Request("http://localhost:3000/api/v1/ocorrencias", {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-BFF-Ingresso-Remoto": "1" },
        body: JSON.stringify(PAYLOAD),
      }),
    );

    expect(resposta.status).toBe(403);
    expect(await resposta.json()).toMatchObject({ codigo: "INGRESSO_NAO_AUTORIZADO" });
  });

  it("lê a configuração remota exclusiva do servidor e exige a chave no ingresso remoto", async () => {
    upstream = await iniciarUpstream((_req, resposta) =>
      responderJson(resposta, 201, { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM }),
    );
    const segredo = "segredo-sintetico-de-teste-0123456789abcdef";
    vi.stubEnv("BACKEND_API_ORIGIN", upstream.origem);
    vi.stubEnv("BFF_CIDADAO_REMOTE_ENABLED", "true");
    vi.stubEnv("BFF_CIDADAO_REMOTE_ORIGIN", "https://demo.exemplo.test");
    vi.stubEnv("BFF_CIDADAO_PROXY_PROOF", segredo);
    const headers = {
      "Content-Type": "application/json",
      Origin: "https://demo.exemplo.test",
      "X-BFF-Ingresso-Remoto": "1",
      "X-BFF-Proxy-Proof": `remoto:${segredo}`,
    };
    const enviar = (extras: Record<string, string>): Promise<Response> =>
      rota.POST(
        new Request("http://localhost:3000/api/v1/ocorrencias", {
          method: "POST",
          headers: { ...headers, ...extras },
          body: JSON.stringify(PAYLOAD),
        }),
      );

    const semChave = await enviar({});
    const comChave = await enviar({ "Idempotency-Key": "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90" });

    expect(semChave.status).toBe(400);
    expect(await semChave.json()).toMatchObject({ codigo: "CHAVE_IDEMPOTENCIA_AUSENTE" });
    expect(comChave.status).toBe(201);
    expect(upstream.requisicoes).toHaveLength(1);
    expect(upstream.requisicoes[0]?.headers["idempotency-key"]).toBe("6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90");
  });
});
