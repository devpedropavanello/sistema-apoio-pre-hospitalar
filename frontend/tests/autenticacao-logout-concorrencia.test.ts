import type { ServerResponse } from "node:http";

import { afterEach, describe, expect, it, vi } from "vitest";

import { criarHandlersAutenticacaoProfissional } from "../src/lib/autenticacao/handlers";
import { ANTECEDENCIA_RENOVACAO_MS, criarRenovadorTokens } from "../src/lib/autenticacao/renovacao";
import { criarServicoSessoes } from "../src/lib/autenticacao/sessao";
import { criarConsultaOcorrenciasProfissionalHandler } from "../src/lib/ocorrencias/consulta-profissional-handler";
import { NOME_COOKIE_SESSAO, requisicaoLogout } from "./helpers/ambiente-autenticacao";
import {
  CLIENT_ID,
  CONFIGURACAO,
  ISSUER,
  ORIGEM_PUBLICA,
  assinarIdToken,
  criarProvedorFalso,
  gerarParRs256,
  type OpcoesProvedorFalso,
} from "./helpers/provedor-oidc-falso";
import { iniciarUpstream, responderJson, type UpstreamDescartavel } from "./helpers/upstream";
import { comVinculo, criarSessaoDeTeste } from "./helpers/sessao-de-teste";

const CINCO_MINUTOS = 300_000;
const ACCESS_ATUAL = "access-token-atual-confidencial";
const ACCESS_RENOVADO = "access-token-renovado-confidencial";
const REFRESH_ATUAL = "refresh-token-atual-confidencial";
const REFRESH_ROTACIONADO = "refresh-token-rotacionado-confidencial";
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

function tokensRenovados(adicionais: Record<string, unknown> = {}): Response {
  return new Response(
    JSON.stringify({
      access_token: ACCESS_RENOVADO,
      token_type: "Bearer",
      expires_in: 300,
      refresh_token: REFRESH_ROTACIONADO,
      refresh_expires_in: 1800,
      ...adicionais,
    }),
    { status: 200, headers: { "content-type": "application/json" } },
  );
}

function respostaJsonProvedor(corpo: unknown, status: number): Response {
  return new Response(JSON.stringify(corpo), { status, headers: { "content-type": "application/json" } });
}

async function cenario(
  opcoes: {
    provedor?: OpcoesProvedorFalso;
    descoberta?: () => Promise<void>;
    reterUpstream?: boolean;
  } = {},
) {
  let agora = 10_000_000;
  const relogio = () => agora;
  const servico = criarServicoSessoes({ relogio });
  const provedor = criarProvedorFalso({ respostaToken: () => tokensRenovados(), ...opcoes.provedor });
  const obterConfiguracao = () => CONFIGURACAO;
  const obterProvedor = () => ({
    obterConfiguracao: async () => {
      await opcoes.descoberta?.();
      return provedor.provedor.obterConfiguracao();
    },
  });
  const handlers = criarHandlersAutenticacaoProfissional({ obterConfiguracao, obterProvedor, servico, relogio });
  const renovador = criarRenovadorTokens({ servico, obterConfiguracao, obterProvedor, relogio });
  const retidas: ServerResponse[] = [];
  const upstream = await iniciarUpstream((_requisicao, resposta) => {
    if (opcoes.reterUpstream) {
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
    timeoutMs: 2000,
  });

  function criarSessao(accessToken = ACCESS_ATUAL) {
    const criada = criarSessaoDeTeste(servico, {
      assunto: "profissional-ficticio",
      nivelAutenticacao: 2,
      accessToken,
      accessTokenExpiraEm: agora + CINCO_MINUTOS,
      refreshToken: REFRESH_ATUAL,
      refreshTokenExpiraEm: agora + 30 * 60_000,
    });
    return criada;
  }

  return {
    servico,
    provedor,
    handlers,
    renovador,
    upstream,
    retidas,
    criarSessao,
    consultar: (cookie: string) =>
      consulta(new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias?page=0&size=20`, { headers: comVinculo({ cookie }) })),
    sair: (sessao: { cookie: string; csrfToken: string }) =>
      handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken })),
    aproximarExpiracao: () => {
      agora += CINCO_MINUTOS - ANTECEDENCIA_RENOVACAO_MS;
    },
  };
}

function cookieDeSessaoExpirado(resposta: Response): boolean {
  return resposta.headers.getSetCookie().some((linha) => linha.startsWith(`${NOME_COOKIE_SESSAO}=;`));
}

async function esperarRequisicoesToken(ambiente: Awaited<ReturnType<typeof cenario>>, quantidade: number) {
  await vi.waitFor(() => expect(ambiente.provedor.requisicoesToken).toHaveLength(quantidade));
}

async function esperarUpstream(ambiente: Awaited<ReturnType<typeof cenario>>, quantidade: number) {
  await vi.waitFor(() => expect(ambiente.retidas).toHaveLength(quantidade));
}

afterEach(async () => {
  vi.restoreAllMocks();
  await Promise.all(upstreamsAbertos.splice(0).map((upstream) => upstream.fechar()));
});

describe("logout concorrente com a consulta profissional e a renovação de tokens", () => {
  it("logout sem renovação encerra a sessão e a consulta seguinte responde 401 sem acessar API nem provedor", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();

    expect((await ambiente.sair(sessao)).status).toBe(204);
    const consulta = await ambiente.consultar(sessao.cookie);

    expect(consulta.status).toBe(401);
    expect(await consulta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
    expect(ambiente.provedor.urlsConsultadas).toEqual([]);
  });

  it("logout durante a descoberta não aguarda o provedor e impede o envio do refresh token", async () => {
    const descoberta = adiar<void>();
    const alcancada = adiar<void>();
    let reter = false;
    const ambiente = await cenario({
      descoberta: async () => {
        if (reter) {
          alcancada.resolver();
          await descoberta.promessa;
        }
      },
    });
    const sessao = ambiente.criarSessao();
    ambiente.aproximarExpiracao();
    reter = true;

    const consulta = ambiente.consultar(sessao.cookie);
    await alcancada.promessa;
    const logout = await ambiente.sair(sessao);
    descoberta.resolver();
    const resposta = await consulta;

    expect(logout.status).toBe(204);
    expect(resposta.status).toBe(401);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.renovador.renovacoesEmAndamento()).toBe(0);
  });

  it("logout durante o refresh não aguarda o provedor e descarta as credenciais rotacionadas recebidas depois", async () => {
    const resposta = adiar<Response>();
    const ambiente = await cenario({ provedor: { respostaToken: () => resposta.promessa } });
    const sessao = ambiente.criarSessao();
    ambiente.aproximarExpiracao();

    const consulta = ambiente.consultar(sessao.cookie);
    await esperarRequisicoesToken(ambiente, 1);
    const logout = await ambiente.sair(sessao);
    resposta.resolver(tokensRenovados());
    const final = await consulta;

    expect(logout.status).toBe(204);
    expect(final.status).toBe(401);
    expect(cookieDeSessaoExpirado(final)).toBe(false);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
    expect(await final.clone().text()).not.toContain(ACCESS_RENOVADO);
    expect(ambiente.renovador.renovacoesEmAndamento()).toBe(0);
  });

  it("logout após a rotação remota, durante a validação do ID token renovado, impede a publicação", async () => {
    const chaves = gerarParRs256();
    const jwks = adiar<void>();
    const jwksAlcancado = adiar<void>();
    const agoraSegundos = Math.floor(Date.now() / 1000);
    const ambiente = await cenario({
      provedor: {
        chavesAssinatura: chaves,
        respostaJwks: async () => {
          jwksAlcancado.resolver();
          await jwks.promessa;
          return respostaJsonProvedor({ keys: [chaves.jwk] }, 200);
        },
        respostaToken: () =>
          tokensRenovados({
            id_token: assinarIdToken(chaves, {
              iss: ISSUER,
              aud: CLIENT_ID,
              azp: CLIENT_ID,
              sub: "profissional-ficticio",
              iat: agoraSegundos,
              exp: agoraSegundos + 300,
            }),
          }),
      },
    });
    const sessao = ambiente.criarSessao();
    ambiente.aproximarExpiracao();

    const consulta = ambiente.consultar(sessao.cookie);
    await jwksAlcancado.promessa;
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    const logout = await ambiente.sair(sessao);
    jwks.resolver();
    const final = await consulta;

    expect(logout.status).toBe(204);
    expect(final.status).toBe(401);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("logout imediatamente antes da publicação das credenciais renovadas faz o compare-and-swap rejeitá-las", async () => {
    const ambiente = await cenario();
    const sessao = ambiente.criarSessao();
    ambiente.aproximarExpiracao();
    const atualizarOriginal = ambiente.servico.atualizarCredenciais.bind(ambiente.servico);
    const logouts: Promise<Response>[] = [];
    vi.spyOn(ambiente.servico, "atualizarCredenciais").mockImplementation((identificador, atual, credenciais) => {
      logouts.push(ambiente.sair(sessao));
      return atualizarOriginal(identificador, atual, credenciais);
    });

    const final = await ambiente.consultar(sessao.cookie);

    expect(logouts).toHaveLength(1);
    expect((await logouts[0])?.status).toBe(204);
    expect(final.status).toBe(401);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("logout depois da publicação encerra a sessão e a resposta da consulta já encaminhada não é exposta", async () => {
    const ambiente = await cenario({ reterUpstream: true });
    const sessao = ambiente.criarSessao();
    ambiente.aproximarExpiracao();

    const consulta = ambiente.consultar(sessao.cookie);
    await esperarUpstream(ambiente, 1);
    expect(ambiente.upstream.requisicoes[0]?.headers.authorization).toBe(`Bearer ${ACCESS_RENOVADO}`);
    const logout = await ambiente.sair(sessao);
    responderJson(ambiente.retidas[0] as ServerResponse, 200, PAGINA);
    const final = await consulta;
    const posterior = await ambiente.consultar(sessao.cookie);

    expect(logout.status).toBe(204);
    expect(final.status).toBe(401);
    expect(await final.text()).not.toContain(PAGINA.itens[0]?.id ?? "");
    expect(posterior.status).toBe(401);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("duas solicitações de logout simultâneas durante o refresh encerram uma única vez", async () => {
    const resposta = adiar<Response>();
    const ambiente = await cenario({ provedor: { respostaToken: () => resposta.promessa } });
    const sessao = ambiente.criarSessao();
    ambiente.aproximarExpiracao();

    const consulta = ambiente.consultar(sessao.cookie);
    await esperarRequisicoesToken(ambiente, 1);
    const logouts = await Promise.all([ambiente.sair(sessao), ambiente.sair(sessao)]);
    resposta.resolver(tokensRenovados());

    expect(logouts.map((logout) => logout.status).sort()).toEqual([204, 401]);
    expect((await consulta).status).toBe(401);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
  });

  it("logout durante consulta sem renovação não expõe a resposta tardia e bloqueia as seguintes", async () => {
    const ambiente = await cenario({ reterUpstream: true });
    const sessao = ambiente.criarSessao();

    const consulta = ambiente.consultar(sessao.cookie);
    await esperarUpstream(ambiente, 1);
    const logout = await ambiente.sair(sessao);
    responderJson(ambiente.retidas[0] as ServerResponse, 200, PAGINA);

    expect(logout.status).toBe(204);
    expect((await consulta).status).toBe(401);
    expect((await ambiente.consultar(sessao.cookie)).status).toBe(401);
    expect(ambiente.upstream.requisicoes).toHaveLength(1);
  });

  it("logout durante resposta 401 da API mantém a invalidação, não expira o cookie e preserva outra sessão", async () => {
    const ambiente = await cenario({ reterUpstream: true });
    const sessao = ambiente.criarSessao();
    const outra = ambiente.criarSessao("access-token-outra-sessao");

    const consulta = ambiente.consultar(sessao.cookie);
    await esperarUpstream(ambiente, 1);
    const logout = await ambiente.sair(sessao);
    responderJson(ambiente.retidas[0] as ServerResponse, 401, { codigo: "NAO_AUTENTICADO" });
    const final = await consulta;

    expect(logout.status).toBe(204);
    expect(final.status).toBe(401);
    expect(await final.clone().json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expect(cookieDeSessaoExpirado(final)).toBe(false);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.servico.obterSessao(outra.identificador)).toBeDefined();
  });

  it("nova sessão independente criada após o logout não é afetada pelo refresh tardio da sessão encerrada", async () => {
    const resposta = adiar<Response>();
    const ambiente = await cenario({ provedor: { respostaToken: () => resposta.promessa } });
    const encerrada = ambiente.criarSessao();
    ambiente.aproximarExpiracao();

    const consultaEncerrada = ambiente.consultar(encerrada.cookie);
    await esperarRequisicoesToken(ambiente, 1);
    await ambiente.sair(encerrada);
    const nova = ambiente.criarSessao("access-token-nova-sessao");
    resposta.resolver(tokensRenovados());

    expect((await consultaEncerrada).status).toBe(401);
    const consultaNova = await ambiente.consultar(nova.cookie);
    expect(consultaNova.status).toBe(200);
    expect(ambiente.upstream.requisicoes.at(-1)?.headers.authorization).toBe("Bearer access-token-nova-sessao");
    expect(ambiente.servico.obterSessao(nova.identificador)?.refreshToken).toBe(REFRESH_ATUAL);
    expect(ambiente.servico.obterSessao(encerrada.identificador)).toBeUndefined();
  });

  it.each([
    ["rejeição invalid_grant", () => respostaJsonProvedor({ error: "invalid_grant" }, 400), 401],
    ["falha 5xx", () => new Response("erro", { status: 500 }), 401],
  ])("refresh que termina com %s depois do logout não restaura a sessão", async (_caso, falha, status) => {
    const resposta = adiar<Response>();
    const ambiente = await cenario({ provedor: { respostaToken: () => resposta.promessa } });
    const sessao = ambiente.criarSessao();
    const outra = ambiente.criarSessao("access-token-outra-sessao");
    ambiente.aproximarExpiracao();

    const consulta = ambiente.consultar(sessao.cookie);
    await esperarRequisicoesToken(ambiente, 1);
    expect((await ambiente.sair(sessao)).status).toBe(204);
    resposta.resolver(falha());
    const final = await consulta;

    expect(final.status).toBe(status);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.servico.obterSessao(outra.identificador)).toBeDefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
    expect(ambiente.renovador.renovacoesEmAndamento()).toBe(0);
  });

  it("consultas que compartilham a renovação são todas encerradas pelo logout, com um único refresh", async () => {
    const resposta = adiar<Response>();
    const ambiente = await cenario({ provedor: { respostaToken: () => resposta.promessa } });
    const sessao = ambiente.criarSessao();
    ambiente.aproximarExpiracao();

    const primeira = ambiente.consultar(sessao.cookie);
    await esperarRequisicoesToken(ambiente, 1);
    const segunda = ambiente.consultar(sessao.cookie);
    expect((await ambiente.sair(sessao)).status).toBe(204);
    resposta.resolver(tokensRenovados());

    expect((await Promise.all([primeira, segunda])).map((final) => final.status)).toEqual([401, 401]);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });
});
