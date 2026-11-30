import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { COOKIE_TRANSACAO } from "../src/lib/autenticacao/cookies";
import { criarSessaoDeTeste, iniciarTransacaoDeTeste } from "./helpers/sessao-de-teste";
import { MARCADOR_PADRAO } from "./helpers/ambiente-autenticacao";

const CAMINHO_CSRF = "/api/profissional/auth/csrf";
const CAMINHO_CALLBACK = "/api/profissional/auth/callback";
const ORIGEM = "https://painel.exemplo.test";

const AMBIENTE_VALIDO = {
  BFF_OIDC_ISSUER: "https://identidade.exemplo.test/realms/pre-hospitalar",
  BFF_PUBLIC_ORIGIN: ORIGEM,
  BFF_OIDC_CLIENT_ID: "pre-hospitalar-bff",
  BFF_OIDC_CLIENT_SECRET: "segredo-ficticio-para-testes",
} as const;

type RotaComHead = { HEAD?: (request: Request) => Promise<Response> | Response; [exportado: string]: unknown };

const ROTAS: Record<string, () => Promise<RotaComHead>> = {
  csrf: () => import("../src/app/api/profissional/auth/csrf/route"),
  callback: () => import("../src/app/api/profissional/auth/callback/route"),
  login: () => import("../src/app/api/profissional/auth/login/route"),
  sessao: () => import("../src/app/api/profissional/auth/sessao/route"),
  ocorrencias: () => import("../src/app/api/profissional/ocorrencias/route"),
};

async function carregar(nome: string): Promise<RotaComHead> {
  return (await ROTAS[nome]?.()) as RotaComHead;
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
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
  delete (globalThis as Record<symbol, unknown>)[Symbol.for("prehospitalar.autenticacao.servico-sessoes")];
});

function expectarRespostaSemEfeitos(resposta: Response) {
  expect(resposta.status).toBe(405);
  expect(resposta.headers.getSetCookie()).toEqual([]);
  expect(resposta.headers.get("cache-control")).toBe("no-store");
  expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
  expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
  expect(resposta.headers.get("allow")).toBe("GET");
}

describe("HEAD nas rotas de autenticação que têm efeitos colaterais", () => {
  it("HEAD /csrf responde 405 sem criar contexto, sem cookie e sem consultar o provedor", async () => {
    const fetchEspiao = vi.spyOn(globalThis, "fetch");
    const servico = await servicoGlobal();
    const iniciarContexto = vi.spyOn(servico, "iniciarContexto");
    const rota = await carregar("csrf");

    const resposta = (await rota.HEAD?.(new Request(`${ORIGEM}${CAMINHO_CSRF}`, { method: "HEAD" }))) as Response;

    expectarRespostaSemEfeitos(resposta);
    expect(iniciarContexto).not.toHaveBeenCalled();
    expect(fetchEspiao).not.toHaveBeenCalled();
  });

  it("HEAD /csrf não invalida nem substitui o contexto ou a transação existentes", async () => {
    const servico = await servicoGlobal();
    const contexto = servico.iniciarContexto(MARCADOR_PADRAO);
    const transacao = iniciarTransacaoDeTeste(servico);
    const rota = await carregar("csrf");

    for (const identificador of [contexto.identificador, transacao.identificador]) {
      const resposta = (await rota.HEAD?.(
        new Request(`${ORIGEM}${CAMINHO_CSRF}?finalidade=login`, {
          method: "HEAD",
          headers: { cookie: `__Host-aph-perfil=${MARCADOR_PADRAO}; ${COOKIE_TRANSACAO}=${identificador}` },
        }),
      )) as Response;
      expectarRespostaSemEfeitos(resposta);
    }

    expect(servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)?.csrfToken).toBe(contexto.csrfToken);
    expect(servico.reivindicarTransacao(transacao.identificador, transacao.marcador)).toBeDefined();
  });

  it("HEAD /callback responde 405 sem consumir a transação, sem cookie e sem troca de código", async () => {
    const fetchEspiao = vi.spyOn(globalThis, "fetch");
    const servico = await servicoGlobal();
    const reivindicarTransacao = vi.spyOn(servico, "reivindicarTransacao");
    const criarSessao = vi.spyOn(servico, "instalarSessao");
    const transacao = iniciarTransacaoDeTeste(servico, { state: "state-ficticio" });
    reivindicarTransacao.mockClear();
    const rota = await carregar("callback");

    const resposta = (await rota.HEAD?.(
      new Request(`${ORIGEM}${CAMINHO_CALLBACK}?code=codigo&state=state-ficticio`, {
        method: "HEAD",
        headers: { cookie: `__Host-aph-perfil=${transacao.marcador}; ${COOKIE_TRANSACAO}=${transacao.identificador}` },
      }),
    )) as Response;

    expectarRespostaSemEfeitos(resposta);
    expect(reivindicarTransacao).not.toHaveBeenCalled();
    expect(criarSessao).not.toHaveBeenCalled();
    expect(fetchEspiao).not.toHaveBeenCalled();
    expect(servico.reivindicarTransacao(transacao.identificador, transacao.marcador)).toBeDefined();
  });

  it("HEAD /ocorrencias responde 405 sem ler a sessão, sem renovar tokens e sem consultar a API", async () => {
    vi.stubEnv("BACKEND_API_ORIGIN", "http://127.0.0.1:9");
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
    const rota = await carregar("ocorrencias");

    const resposta = (await rota.HEAD?.(
      new Request(`${ORIGEM}/api/profissional/ocorrencias?page=0`, {
        method: "HEAD",
        headers: { cookie: `__Host-aph-sessao=${sessao.identificador}` },
      }),
    )) as Response;

    expectarRespostaSemEfeitos(resposta);
    expect(obterSessao).not.toHaveBeenCalled();
    expect(invalidarSessao).not.toHaveBeenCalled();
    expect(fetchEspiao).not.toHaveBeenCalled();
  });

  it("HEAD responde 405 mesmo sem configuração, sem expor estado de configuração", async () => {
    vi.unstubAllEnvs();
    for (const nome of Object.keys(AMBIENTE_VALIDO)) {
      vi.stubEnv(nome, undefined as unknown as string);
      delete process.env[nome];
    }

    for (const caminho of ["csrf", "callback"]) {
      const rota = await carregar(caminho);
      const resposta = (await rota.HEAD?.(new Request(`${ORIGEM}/api/profissional/auth/${caminho}`, { method: "HEAD" }))) as Response;
      expectarRespostaSemEfeitos(resposta);
    }
    const rota = await carregar("ocorrencias");
    expectarRespostaSemEfeitos((await rota.HEAD?.(new Request(`${ORIGEM}/api/profissional/ocorrencias`, { method: "HEAD" }))) as Response);
  });

  it("não define HEAD de forma a alterar login e sessão", async () => {
    expect((await carregar("login")).HEAD).toBeUndefined();
    expect((await carregar("sessao")).HEAD).toBeUndefined();
  });
});
