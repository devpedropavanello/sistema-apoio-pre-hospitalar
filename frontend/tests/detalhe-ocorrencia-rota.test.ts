import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { criarSessaoDeTeste } from "./helpers/sessao-de-teste";

const ORIGEM = "https://painel.exemplo.test";
const ID = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const CAMINHO = `/api/profissional/ocorrencias/${ID}`;
const CHAVE_SERVICO = Symbol.for("prehospitalar.autenticacao.servico-sessoes");

const AMBIENTE_VALIDO = {
  BFF_OIDC_ISSUER: "https://identidade.exemplo.test/realms/pre-hospitalar",
  BFF_PUBLIC_ORIGIN: ORIGEM,
  BFF_OIDC_CLIENT_ID: "pre-hospitalar-bff",
  BFF_OIDC_CLIENT_SECRET: "segredo-ficticio-para-testes",
  BACKEND_API_ORIGIN: "http://127.0.0.1:9",
} as const;

type Contexto = { params: Promise<{ id: string }> };

type RotaDetalhe = {
  GET: (request: Request, contexto: Contexto) => Promise<Response>;
  HEAD: (request: Request) => Promise<Response> | Response;
  OPTIONS: (request: Request) => Promise<Response> | Response;
  POST: (request: Request) => Promise<Response> | Response;
  PUT: (request: Request) => Promise<Response> | Response;
  PATCH: (request: Request) => Promise<Response> | Response;
  DELETE: (request: Request) => Promise<Response> | Response;
  dynamic: string;
  [exportado: string]: unknown;
};

async function carregarRota(): Promise<RotaDetalhe> {
  return (await import("../src/app/api/profissional/ocorrencias/[id]/route")) as unknown as RotaDetalhe;
}

async function servicoGlobal() {
  const { obterServicoSessoes } = await import("../src/lib/autenticacao/sessao");
  return obterServicoSessoes();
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
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
  delete (globalThis as Record<symbol, unknown>)[CHAVE_SERVICO];
});

describe("rota /api/profissional/ocorrencias/[id]", () => {
  it("expõe somente GET e métodos rejeitados explícitos e força renderização dinâmica", async () => {
    const rota = await carregarRota();

    const metodos = Object.keys(rota)
      .filter((chave) => /^[A-Z]+$/.test(chave))
      .sort();

    expect(metodos).toEqual(["DELETE", "GET", "HEAD", "OPTIONS", "PATCH", "POST", "PUT"]);
    expect(rota.dynamic).toBe("force-dynamic");
  });

  it.each(["HEAD", "OPTIONS", "POST", "PUT", "PATCH", "DELETE"] as const)(
    "%s responde 405 com Allow: GET sem ler a sessão, sem renovar tokens e sem consultar a API",
    async (metodo) => {
      const fetchEspiao = vi.spyOn(globalThis, "fetch");
      const servico = await servicoGlobal();
      const sessao = criarSessaoDeTeste(servico, {
        assunto: "profissional-ficticio",
        nivelAutenticacao: 2,
        accessToken: "access-token-ficticio-confidencial",
        accessTokenExpiraEm: Date.now() - 1,
        refreshToken: "refresh-token-ficticio-confidencial",
      });
      const obterSessao = vi.spyOn(servico, "obterSessao");
      const invalidarSessao = vi.spyOn(servico, "invalidarSessao");
      const rota = await carregarRota();

      const resposta = await rota[metodo](
        new Request(`${ORIGEM}${CAMINHO}`, {
          method: metodo,
          headers: {
            cookie: sessao.cookie,
            origin: "https://outra.exemplo.test",
            "access-control-request-method": "GET",
          },
        }),
      );

      expect(resposta.status).toBe(405);
      expect(resposta.headers.get("allow")).toBe("GET");
      expect(resposta.headers.getSetCookie()).toEqual([]);
      expect(resposta.headers.get("cache-control")).toBe("no-store");
      expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
      expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
      expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
      expect(await resposta.text()).toBe("");
      expect(obterSessao).not.toHaveBeenCalled();
      expect(invalidarSessao).not.toHaveBeenCalled();
      expect(fetchEspiao).not.toHaveBeenCalled();
    },
  );

  it("GET sem sessão responde 401 sem realizar requisições", async () => {
    const fetchEspiao = vi.spyOn(globalThis, "fetch");
    const rota = await carregarRota();

    const resposta = await rota.GET(new Request(`${ORIGEM}${CAMINHO}`), { params: Promise.resolve({ id: ID }) });

    expect(resposta.status).toBe(401);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(fetchEspiao).not.toHaveBeenCalled();
  });

  it("GET com identificador inválido responde 400 sem realizar requisições", async () => {
    const fetchEspiao = vi.spyOn(globalThis, "fetch");
    const servico = await servicoGlobal();
    const sessao = criarSessaoDeTeste(servico, {
      assunto: "profissional-ficticio",
      nivelAutenticacao: 2,
      accessToken: "access-token-ficticio-confidencial",
      accessTokenExpiraEm: Date.now() - 1,
      refreshToken: "refresh-token-ficticio-confidencial",
    });
    const rota = await carregarRota();

    const resposta = await rota.GET(
      new Request(`${ORIGEM}/api/profissional/ocorrencias/invalido`, {
        headers: { cookie: sessao.cookie, "x-csrf-token": sessao.csrfToken },
      }),
      { params: Promise.resolve({ id: "invalido" }) },
    );

    expect(resposta.status).toBe(400);
    expect(fetchEspiao).not.toHaveBeenCalled();
  });
});

describe("composição de produção", () => {
  it("cria um único renovador compartilhado pela listagem e pelo detalhe", async () => {
    const renovacao = await vi.importActual<typeof import("../src/lib/autenticacao/renovacao")>(
      "../src/lib/autenticacao/renovacao",
    );
    const consulta = await vi.importActual<typeof import("../src/lib/ocorrencias/consulta-profissional-handler")>(
      "../src/lib/ocorrencias/consulta-profissional-handler",
    );
    const detalhe = await vi.importActual<typeof import("../src/lib/ocorrencias/detalhe-profissional-handler")>(
      "../src/lib/ocorrencias/detalhe-profissional-handler",
    );
    const criarRenovador = vi.fn(renovacao.criarRenovadorTokens);
    const criarConsulta = vi.fn(consulta.criarConsultaOcorrenciasProfissionalHandler);
    const criarDetalhe = vi.fn(detalhe.criarDetalheOcorrenciaProfissionalHandler);
    vi.doMock("../src/lib/autenticacao/renovacao", () => ({ ...renovacao, criarRenovadorTokens: criarRenovador }));
    vi.doMock("../src/lib/ocorrencias/consulta-profissional-handler", () => ({
      ...consulta,
      criarConsultaOcorrenciasProfissionalHandler: criarConsulta,
    }));
    vi.doMock("../src/lib/ocorrencias/detalhe-profissional-handler", () => ({
      ...detalhe,
      criarDetalheOcorrenciaProfissionalHandler: criarDetalhe,
    }));

    const producao = await import("../src/lib/autenticacao/producao");

    expect(criarRenovador).toHaveBeenCalledTimes(1);
    expect(criarConsulta).toHaveBeenCalledTimes(1);
    expect(criarDetalhe).toHaveBeenCalledTimes(1);
    const renovadorCriado = criarRenovador.mock.results[0]?.value;
    expect(renovadorCriado).toBeDefined();
    expect(criarConsulta.mock.calls[0]?.[0].renovador).toBe(renovadorCriado);
    expect(criarDetalhe.mock.calls[0]?.[0].renovador).toBe(renovadorCriado);
    expect(criarDetalhe.mock.calls[0]?.[0].servico).toBe(criarConsulta.mock.calls[0]?.[0].servico);
    expect(criarDetalhe.mock.calls[0]?.[0].timeoutMs).toBe(criarConsulta.mock.calls[0]?.[0].timeoutMs);
    expect(producao.detalheOcorrenciaProfissional).toBe(criarDetalhe.mock.results[0]?.value);
  });
});
