import type { ServerResponse } from "node:http";

import { afterEach, describe, expect, it, vi } from "vitest";

import { criarHandlersAutenticacaoProfissional } from "../src/lib/autenticacao/handlers";
import { ANTECEDENCIA_RENOVACAO_MS, criarRenovadorTokens } from "../src/lib/autenticacao/renovacao";
import { criarServicoSessoes } from "../src/lib/autenticacao/sessao";
import { criarConsultaOcorrenciasProfissionalHandler } from "../src/lib/ocorrencias/consulta-profissional-handler";
import {
  CAMINHO_PREPARACAO_LOGIN,
  NOME_COOKIE_SESSAO,
  comPerfil,
  requisicaoCallback,
  requisicaoGet,
  requisicaoLogin,
  requisicaoLogout,
} from "./helpers/ambiente-autenticacao";
import {
  CLIENT_ID,
  CONFIGURACAO,
  ISSUER,
  ORIGEM_PUBLICA,
  assinarIdToken,
  criarProvedorFalso,
  gerarParRs256,
} from "./helpers/provedor-oidc-falso";
import { iniciarUpstream, responderJson, type UpstreamDescartavel } from "./helpers/upstream";

const VALIDADE_ACCESS_TOKEN_MS = 300_000;
const CAMINHO_SESSAO = "/api/profissional/auth/sessao";
const PAGINA = {
  itens: [{ id: "9c634733-8067-4ad6-9ddc-a792a1b95b0f", status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" }],
  page: 0,
  size: 20,
  totalElementos: 1,
  totalPaginas: 1,
};

const upstreamsAbertos: UpstreamDescartavel[] = [];

type Adiado<T> = { promessa: Promise<T>; resolver: (valor: T) => void };

function adiar<T>(): Adiado<T> {
  let resolver!: (valor: T) => void;
  const promessa = new Promise<T>((aceitar) => {
    resolver = aceitar;
  });
  return { promessa, resolver };
}

class Navegador {
  readonly cookies = new Map<string, string>();
  vinculo: string | undefined;

  cabecalho(): string {
    return [...this.cookies].map(([nome, valor]) => `${nome}=${valor}`).join("; ");
  }

  aplicar(resposta: Response): Response {
    for (const linha of resposta.headers.getSetCookie()) {
      const [par = "", ...atributos] = linha.split(";").map((parte) => parte.trim());
      const separador = par.indexOf("=");
      const nome = par.slice(0, separador);
      const valor = par.slice(separador + 1);
      if (atributos.includes("Max-Age=0") || valor === "") {
        this.cookies.delete(nome);
      } else {
        this.cookies.set(nome, valor);
      }
    }
    return resposta;
  }
}

function linhasDeCookie(resposta: Response): string[] {
  return resposta.headers.getSetCookie().map((linha) => linha.slice(0, linha.indexOf("=")));
}

function respostaJsonProvedor(corpo: unknown, status: number): Response {
  return new Response(JSON.stringify(corpo), { status, headers: { "content-type": "application/json" } });
}

async function cenario() {
  let agora = 10_000_000;
  const relogio = () => agora;
  const chaves = gerarParRs256();
  const servico = criarServicoSessoes({ relogio });
  const accessTokensEmitidos: string[] = [];
  const refreshTokensEmitidos: string[] = [];
  let nonceAutorizado = "";
  let refreshRetido: (() => Promise<Response>) | undefined;

  function emitirTokens(adicionais: Record<string, unknown> = {}): Response {
    const sequencia = accessTokensEmitidos.length + 1;
    const accessToken = `access-token-${sequencia}-confidencial`;
    const refreshToken = `refresh-token-${sequencia}-confidencial`;
    accessTokensEmitidos.push(accessToken);
    refreshTokensEmitidos.push(refreshToken);
    return respostaJsonProvedor(
      {
        access_token: accessToken,
        token_type: "Bearer",
        expires_in: VALIDADE_ACCESS_TOKEN_MS / 1000,
        refresh_token: refreshToken,
        refresh_expires_in: 1800,
        ...adicionais,
      },
      200,
    );
  }

  function concederPorCodigo(): Response {
    const agoraSegundos = Math.floor(Date.now() / 1000);
    return emitirTokens({
      id_token: assinarIdToken(chaves, {
        iss: ISSUER,
        aud: CLIENT_ID,
        azp: CLIENT_ID,
        sub: "profissional-ficticio",
        iat: agoraSegundos,
        exp: agoraSegundos + 300,
        nonce: nonceAutorizado,
        acr: "2",
        auth_time: Math.floor(agora / 1000),
      }),
    });
  }

  const provedor = criarProvedorFalso({
    chavesAssinatura: chaves,
    respostaToken: (corpo) => {
      if (corpo.get("grant_type") !== "refresh_token") {
        return concederPorCodigo();
      }
      const retido = refreshRetido;
      refreshRetido = undefined;
      return retido === undefined ? emitirTokens() : retido();
    },
  });
  const obterConfiguracao = () => CONFIGURACAO;
  const obterProvedor = () => provedor.provedor;
  const handlers = criarHandlersAutenticacaoProfissional({ obterConfiguracao, obterProvedor, servico, relogio });
  const renovador = criarRenovadorTokens({ servico, obterConfiguracao, obterProvedor, relogio });
  const retidas: ServerResponse[] = [];
  let reterApi = false;
  const upstream = await iniciarUpstream((_requisicao, resposta) => {
    if (reterApi) {
      reterApi = false;
      retidas.push(resposta);
      return;
    }
    responderJson(resposta, 200, PAGINA);
  });
  upstreamsAbertos.push(upstream);
  const consulta = criarConsultaOcorrenciasProfissionalHandler({
    servico,
    renovador,
    obterOrigem: () => upstream.origem,
    timeoutMs: 10_000,
  });

  async function autenticar(navegador: Navegador) {
    const contexto = navegador.aplicar(await handlers.csrf(requisicaoGet(CAMINHO_PREPARACAO_LOGIN, navegador.cabecalho())));
    const { csrfToken: tokenContexto } = (await contexto.json()) as { csrfToken: string };
    const login = navegador.aplicar(
      await handlers.login(requisicaoLogin({ cookie: navegador.cabecalho(), token: tokenContexto })),
    );
    expect(login.status).toBe(303);
    const parametros = provedor.parametrosAutorizacao(new URL(login.headers.get("location") ?? "about:blank"));
    nonceAutorizado = parametros?.get("nonce") ?? "";
    const callback = navegador.aplicar(
      await handlers.callback(
        requisicaoCallback({ cookie: navegador.cabecalho(), state: parametros?.get("state") ?? "" }),
      ),
    );
    expect(callback.status).toBe(303);
    expect(linhasDeCookie(callback)).toEqual([NOME_COOKIE_SESSAO]);
    const sessao = await handlers.sessao(requisicaoGet(CAMINHO_SESSAO, navegador.cabecalho()));
    const { csrfToken } = (await sessao.json()) as { csrfToken: string };
    navegador.vinculo = csrfToken;
    return { identificador: navegador.cookies.get(NOME_COOKIE_SESSAO) ?? "", csrfToken };
  }

  return {
    servico,
    provedor,
    upstream,
    retidas,
    renovador,
    accessTokensEmitidos,
    refreshTokensEmitidos,
    autenticar,
    reterRefresh: (resposta: () => Promise<Response>) => {
      refreshRetido = resposta;
    },
    reterProximaConsultaNaApi: () => {
      reterApi = true;
    },
    renovacoesRecebidas: () =>
      provedor.requisicoesToken.filter((recebida) => recebida.corpo.get("grant_type") === "refresh_token"),
    consultar: (navegador: Navegador) =>
      consulta(
        new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias?page=0&size=20`, {
          headers: {
            cookie: comPerfil(navegador.cabecalho()) ?? "",
            ...(navegador.vinculo === undefined ? {} : { "x-csrf-token": navegador.vinculo }),
          },
        }),
      ),
    sair: async (navegador: Navegador, csrfToken: string) =>
      navegador.aplicar(await handlers.logout(requisicaoLogout({ cookie: navegador.cabecalho(), token: csrfToken }))),
    consultarSessao: (navegador: Navegador) => handlers.sessao(requisicaoGet(CAMINHO_SESSAO, navegador.cabecalho())),
    aproximarExpiracao: () => {
      agora += VALIDADE_ACCESS_TOKEN_MS - ANTECEDENCIA_RENOVACAO_MS;
    },
  };
}

type Cenario = Awaited<ReturnType<typeof cenario>>;

async function expectarNovaSessaoPreservada(
  ambiente: Cenario,
  navegador: Navegador,
  anterior: string,
  nova: { identificador: string; registro: unknown },
) {
  expect(navegador.cookies.get(NOME_COOKIE_SESSAO)).toBe(nova.identificador);
  expect(ambiente.servico.obterSessao(nova.identificador)).toBe(nova.registro);
  expect(ambiente.servico.obterSessao(anterior)).toBeUndefined();

  const sessao = await ambiente.consultarSessao(navegador);
  expect(sessao.status).toBe(200);
  expect(await sessao.json()).toEqual({ autenticado: true, csrfToken: (nova.registro as { csrfToken: string }).csrfToken });

  const consultasAntes = ambiente.upstream.requisicoes.length;
  const consulta = navegador.aplicar(await ambiente.consultar(navegador));
  expect(consulta.status).toBe(200);
  expect(ambiente.upstream.requisicoes).toHaveLength(consultasAntes + 1);
  expect(ambiente.upstream.requisicoes.at(-1)?.headers.authorization).toBe(
    `Bearer ${(nova.registro as { accessToken: string }).accessToken}`,
  );
  expect(navegador.cookies.get(NOME_COOKIE_SESSAO)).toBe(nova.identificador);
}

afterEach(async () => {
  vi.restoreAllMocks();
  await Promise.all(upstreamsAbertos.splice(0).map((upstream) => upstream.fechar()));
});

describe("respostas tardias de uma sessão encerrada não afetam a nova autenticação do mesmo navegador", () => {
  it("refresh tardio da sessão encerrada responde 401 sem expirar o cookie da nova sessão", async () => {
    const ambiente = await cenario();
    const navegador = new Navegador();
    const anterior = await ambiente.autenticar(navegador);
    ambiente.aproximarExpiracao();
    const refresh = adiar<Response>();
    ambiente.reterRefresh(() => refresh.promessa);

    const consultaAntiga = ambiente.consultar(navegador);
    await vi.waitFor(() => expect(ambiente.renovacoesRecebidas()).toHaveLength(1));
    const logout = await ambiente.sair(navegador, anterior.csrfToken);
    expect(logout.status).toBe(204);
    expect(logout.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(anterior.identificador)).toBeUndefined();

    const nova = await ambiente.autenticar(navegador);
    const registroNovo = ambiente.servico.obterSessao(nova.identificador);
    expect(nova.identificador).not.toBe(anterior.identificador);
    expect(registroNovo).toBeDefined();
    refresh.resolver(
      respostaJsonProvedor(
        {
          access_token: "access-token-tardio-confidencial",
          token_type: "Bearer",
          expires_in: 300,
          refresh_token: "refresh-token-tardio-confidencial",
        },
        200,
      ),
    );
    const tardia = navegador.aplicar(await consultaAntiga);

    expect(tardia.status).toBe(401);
    expect(await tardia.clone().json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    expect(await tardia.clone().text()).not.toContain("tardio");
    expect(ambiente.renovador.renovacoesEmAndamento()).toBe(0);
    await expectarNovaSessaoPreservada(ambiente, navegador, anterior.identificador, {
      identificador: nova.identificador,
      registro: registroNovo,
    });
    expect(tardia.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(nova.identificador)?.refreshToken).not.toBe("refresh-token-tardio-confidencial");
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.headers.authorization)).not.toContain(
      "Bearer access-token-tardio-confidencial",
    );
  });

  it.each([
    ["rejeição invalid_grant", 401, () => respostaJsonProvedor({ error: "invalid_grant" }, 400)],
    ["falha indeterminada 5xx", 401, () => new Response("erro", { status: 502 })],
  ])("refresh tardio com %s responde %s sem expirar o cookie da nova sessão", async (_caso, status, falha) => {
    const ambiente = await cenario();
    const navegador = new Navegador();
    const anterior = await ambiente.autenticar(navegador);
    ambiente.aproximarExpiracao();
    const refresh = adiar<Response>();
    ambiente.reterRefresh(() => refresh.promessa);

    const consultaAntiga = ambiente.consultar(navegador);
    await vi.waitFor(() => expect(ambiente.renovacoesRecebidas()).toHaveLength(1));
    expect((await ambiente.sair(navegador, anterior.csrfToken)).status).toBe(204);
    const nova = await ambiente.autenticar(navegador);
    const registroNovo = ambiente.servico.obterSessao(nova.identificador);
    refresh.resolver(falha());
    const tardia = navegador.aplicar(await consultaAntiga);

    expect(tardia.status).toBe(status);
    await expectarNovaSessaoPreservada(ambiente, navegador, anterior.identificador, {
      identificador: nova.identificador,
      registro: registroNovo,
    });
    expect(tardia.headers.getSetCookie()).toEqual([]);
  });

  it("401 tardio da API para a sessão encerrada responde 401 sem expirar o cookie da nova sessão", async () => {
    const ambiente = await cenario();
    const navegador = new Navegador();
    const anterior = await ambiente.autenticar(navegador);
    const tokenAnterior = ambiente.servico.obterSessao(anterior.identificador)?.accessToken;
    ambiente.reterProximaConsultaNaApi();

    const consultaAntiga = ambiente.consultar(navegador);
    await vi.waitFor(() => expect(ambiente.retidas).toHaveLength(1));
    expect(ambiente.upstream.requisicoes[0]?.headers.authorization).toBe(`Bearer ${tokenAnterior}`);
    expect((await ambiente.sair(navegador, anterior.csrfToken)).status).toBe(204);
    const nova = await ambiente.autenticar(navegador);
    const registroNovo = ambiente.servico.obterSessao(nova.identificador);
    expect(registroNovo?.accessToken).not.toBe(tokenAnterior);
    const retida = ambiente.retidas[0] as ServerResponse;
    retida.writeHead(401, { "WWW-Authenticate": 'Bearer error="invalid_token"' });
    retida.end();
    const tardia = navegador.aplicar(await consultaAntiga);

    expect(tardia.status).toBe(401);
    expect(await tardia.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    await expectarNovaSessaoPreservada(ambiente, navegador, anterior.identificador, {
      identificador: nova.identificador,
      registro: registroNovo,
    });
    expect(tardia.headers.getSetCookie()).toEqual([]);
    expect(ambiente.renovacoesRecebidas()).toHaveLength(0);
  });

  it("consulta iniciada com cookie de sessão já encerrada responde 401 sem emitir cookies e sem consultar a API", async () => {
    const ambiente = await cenario();
    const navegador = new Navegador();
    const anterior = await ambiente.autenticar(navegador);
    const cookieRetido = `${NOME_COOKIE_SESSAO}=${anterior.identificador}`;
    expect((await ambiente.sair(navegador, anterior.csrfToken)).status).toBe(204);
    const retido = new Navegador();
    retido.cookies.set(NOME_COOKIE_SESSAO, anterior.identificador);
    expect(retido.cabecalho()).toBe(cookieRetido);

    const resposta = retido.aplicar(await ambiente.consultar(retido));

    expect(resposta.status).toBe(401);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(retido.cabecalho()).toBe(cookieRetido);
    expect(ambiente.servico.obterSessao(anterior.identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });
});
