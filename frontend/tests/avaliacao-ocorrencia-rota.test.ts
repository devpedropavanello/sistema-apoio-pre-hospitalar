import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const ORIGEM = "https://painel.exemplo.test";
const ID = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const CAMINHO = `/api/profissional/ocorrencias/${ID}/avaliacao`;
const CHAVE_SERVICO = Symbol.for("prehospitalar.autenticacao.servico-sessoes");

const AMBIENTE_VALIDO = {
  BFF_OIDC_ISSUER: "https://identidade.exemplo.test/realms/pre-hospitalar",
  BFF_PUBLIC_ORIGIN: ORIGEM,
  BFF_OIDC_CLIENT_ID: "pre-hospitalar-bff",
  BFF_OIDC_CLIENT_SECRET: "segredo-ficticio-para-testes",
  BACKEND_API_ORIGIN: "http://127.0.0.1:9",
} as const;

type Contexto = { params: Promise<{ id: string }> };

type MetodoRejeitado = (request: Request) => Promise<Response> | Response;

type RotaAvaliacao = {
  POST: (request: Request, contexto: Contexto) => Promise<Response>;
  GET: MetodoRejeitado;
  HEAD: MetodoRejeitado;
  OPTIONS: MetodoRejeitado;
  PUT: MetodoRejeitado;
  PATCH: MetodoRejeitado;
  DELETE: MetodoRejeitado;
  dynamic: string;
  [exportado: string]: unknown;
};

async function carregarRota(): Promise<RotaAvaliacao> {
  return (await import("../src/app/api/profissional/ocorrencias/[id]/avaliacao/route")) as unknown as RotaAvaliacao;
}

async function servicoGlobal() {
  const { obterServicoSessoes } = await import("../src/lib/autenticacao/sessao");
  return obterServicoSessoes();
}

async function criarSessaoGlobal() {
  const servico = await servicoGlobal();
  const sessao = servico.criarSessao({
    assunto: "profissional-ficticio",
    nivelAutenticacao: 2,
    accessToken: "access-token-ficticio-confidencial",
    accessTokenExpiraEm: Date.now() - 1,
    refreshToken: "refresh-token-ficticio-confidencial",
  });
  return { servico, sessao };
}

beforeEach(() => {
  vi.resetModules();
  for (const [nome, valor] of Object.entries(AMBIENTE_VALIDO)) {
    vi.stubEnv(nome, valor);
  }
});

afterEach(() => {
  vi.doUnmock("../src/lib/autenticacao/renovacao");
  vi.doUnmock("../src/lib/ocorrencias/consulta-profissional-handler");
  vi.doUnmock("../src/lib/ocorrencias/detalhe-profissional-handler");
  vi.doUnmock("../src/lib/ocorrencias/avaliacao-profissional-handler");
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
  delete (globalThis as Record<symbol, unknown>)[CHAVE_SERVICO];
});

describe("rota /api/profissional/ocorrencias/[id]/avaliacao", () => {
  it("expõe somente POST e métodos rejeitados explícitos e força renderização dinâmica", async () => {
    const rota = await carregarRota();

    const metodos = Object.keys(rota)
      .filter((chave) => /^[A-Z]+$/.test(chave))
      .sort();

    expect(metodos).toEqual(["DELETE", "GET", "HEAD", "OPTIONS", "PATCH", "POST", "PUT"]);
    expect(rota.dynamic).toBe("force-dynamic");
  });

  it.each(["GET", "HEAD", "OPTIONS", "PUT", "PATCH", "DELETE"] as const)(
    "%s responde 405 com Allow: POST sem ler a sessão, sem renovar tokens e sem consultar a API",
    async (metodo) => {
      const fetchEspiao = vi.spyOn(globalThis, "fetch");
      const { servico, sessao } = await criarSessaoGlobal();
      const obterSessao = vi.spyOn(servico, "obterSessao");
      const invalidarSessao = vi.spyOn(servico, "invalidarSessao");
      const rota = await carregarRota();

      const comCorpo = metodo === "PUT" || metodo === "PATCH" || metodo === "DELETE";
      const resposta = await rota[metodo](
        new Request(`${ORIGEM}${CAMINHO}`, {
          method: metodo,
          headers: {
            cookie: `__Host-aph-sessao=${sessao.identificador}`,
            origin: ORIGEM,
            "x-csrf-token": sessao.csrfToken,
            "content-type": "application/json",
            "access-control-request-method": "POST",
          },
          body: comCorpo ? JSON.stringify({ observacoes: "Avaliação sintética." }) : null,
        }),
      );

      expect(resposta.status).toBe(405);
      expect(resposta.headers.get("allow")).toBe("POST");
      expect(resposta.headers.getSetCookie()).toEqual([]);
      expect(resposta.headers.get("cache-control")).toBe("no-store");
      expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
      expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
      expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
      expect(resposta.headers.get("access-control-allow-methods")).toBeNull();
      expect(await resposta.text()).toBe("");
      expect(obterSessao).not.toHaveBeenCalled();
      expect(invalidarSessao).not.toHaveBeenCalled();
      expect(fetchEspiao).not.toHaveBeenCalled();
    },
  );

  it("POST sem sessão responde 401 sem realizar requisições", async () => {
    const fetchEspiao = vi.spyOn(globalThis, "fetch");
    const rota = await carregarRota();

    const resposta = await rota.POST(
      new Request(`${ORIGEM}${CAMINHO}`, {
        method: "POST",
        headers: { origin: ORIGEM, "content-type": "application/json" },
        body: JSON.stringify({ observacoes: "Avaliação sintética." }),
      }),
      { params: Promise.resolve({ id: ID }) },
    );

    expect(resposta.status).toBe(401);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(fetchEspiao).not.toHaveBeenCalled();
  });

  it("POST sem configuração OIDC responde 503 sem ler a sessão nem realizar requisições", async () => {
    vi.stubEnv("BFF_OIDC_CLIENT_SECRET", "");
    const fetchEspiao = vi.spyOn(globalThis, "fetch");
    const { servico, sessao } = await criarSessaoGlobal();
    const obterSessao = vi.spyOn(servico, "obterSessao");
    const rota = await carregarRota();

    const resposta = await rota.POST(
      new Request(`${ORIGEM}${CAMINHO}`, {
        method: "POST",
        headers: {
          cookie: `__Host-aph-sessao=${sessao.identificador}`,
          origin: ORIGEM,
          "x-csrf-token": sessao.csrfToken,
          "content-type": "application/json",
        },
        body: JSON.stringify({ observacoes: "Avaliação sintética." }),
      }),
      { params: Promise.resolve({ id: ID }) },
    );

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(obterSessao).not.toHaveBeenCalled();
    expect(fetchEspiao).not.toHaveBeenCalled();
  });

  it("POST com Origin divergente responde 403 sem ler a sessão", async () => {
    const fetchEspiao = vi.spyOn(globalThis, "fetch");
    const { servico, sessao } = await criarSessaoGlobal();
    const obterSessao = vi.spyOn(servico, "obterSessao");
    const rota = await carregarRota();

    const resposta = await rota.POST(
      new Request(`${ORIGEM}${CAMINHO}`, {
        method: "POST",
        headers: {
          cookie: `__Host-aph-sessao=${sessao.identificador}`,
          origin: "https://outra.exemplo.test",
          "x-csrf-token": sessao.csrfToken,
          "content-type": "application/json",
        },
        body: JSON.stringify({ observacoes: "Avaliação sintética." }),
      }),
      { params: Promise.resolve({ id: ID }) },
    );

    expect(resposta.status).toBe(403);
    expect(obterSessao).not.toHaveBeenCalled();
    expect(fetchEspiao).not.toHaveBeenCalled();
  });
});

describe("composição de produção", () => {
  it("cria um único renovador compartilhado pela listagem, pelo detalhe e pela avaliação", async () => {
    const renovacao = await vi.importActual<typeof import("../src/lib/autenticacao/renovacao")>(
      "../src/lib/autenticacao/renovacao",
    );
    const consulta = await vi.importActual<typeof import("../src/lib/ocorrencias/consulta-profissional-handler")>(
      "../src/lib/ocorrencias/consulta-profissional-handler",
    );
    const detalhe = await vi.importActual<typeof import("../src/lib/ocorrencias/detalhe-profissional-handler")>(
      "../src/lib/ocorrencias/detalhe-profissional-handler",
    );
    const avaliacao = await vi.importActual<typeof import("../src/lib/ocorrencias/avaliacao-profissional-handler")>(
      "../src/lib/ocorrencias/avaliacao-profissional-handler",
    );
    const criarRenovador = vi.fn(renovacao.criarRenovadorTokens);
    const criarConsulta = vi.fn(consulta.criarConsultaOcorrenciasProfissionalHandler);
    const criarDetalhe = vi.fn(detalhe.criarDetalheOcorrenciaProfissionalHandler);
    const criarAvaliacao = vi.fn(avaliacao.criarAvaliacaoOcorrenciaProfissionalHandler);
    vi.doMock("../src/lib/autenticacao/renovacao", () => ({ ...renovacao, criarRenovadorTokens: criarRenovador }));
    vi.doMock("../src/lib/ocorrencias/consulta-profissional-handler", () => ({
      ...consulta,
      criarConsultaOcorrenciasProfissionalHandler: criarConsulta,
    }));
    vi.doMock("../src/lib/ocorrencias/detalhe-profissional-handler", () => ({
      ...detalhe,
      criarDetalheOcorrenciaProfissionalHandler: criarDetalhe,
    }));
    vi.doMock("../src/lib/ocorrencias/avaliacao-profissional-handler", () => ({
      ...avaliacao,
      criarAvaliacaoOcorrenciaProfissionalHandler: criarAvaliacao,
    }));

    const producao = await import("../src/lib/autenticacao/producao");

    expect(criarRenovador).toHaveBeenCalledTimes(1);
    expect(criarAvaliacao).toHaveBeenCalledTimes(1);
    const renovadorCriado = criarRenovador.mock.results[0]?.value;
    const dependencias = criarAvaliacao.mock.calls[0]?.[0];
    expect(renovadorCriado).toBeDefined();
    expect(dependencias?.renovador).toBe(renovadorCriado);
    expect(criarConsulta.mock.calls[0]?.[0].renovador).toBe(renovadorCriado);
    expect(criarDetalhe.mock.calls[0]?.[0].renovador).toBe(renovadorCriado);
    expect(dependencias?.servico).toBe(criarConsulta.mock.calls[0]?.[0].servico);
    expect(dependencias?.timeoutMs).toBe(criarConsulta.mock.calls[0]?.[0].timeoutMs);
    expect(dependencias?.obterOrigem()).toBe(AMBIENTE_VALIDO.BACKEND_API_ORIGIN);
    expect(dependencias?.obterConfiguracao().origemPublica).toBe(ORIGEM);
    expect(producao.avaliacaoOcorrenciaProfissional).toBe(criarAvaliacao.mock.results[0]?.value);
  });
});
