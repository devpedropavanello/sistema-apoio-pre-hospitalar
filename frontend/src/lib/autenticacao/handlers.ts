import "server-only";

import * as client from "openid-client";

import { lerTextoLimitado } from "../ocorrencias/leitura-limitada";
import { CapacidadeEsgotadaError } from "./armazenamento";
import type { ConfiguracaoProfissional } from "./configuracao";
import { COOKIE_SESSAO, COOKIE_TRANSACAO, expirarCookie, lerCookie, serializarCookie } from "./cookies";
import { compararTokensCsrf, validarOrigem, validarRequisicaoCsrf } from "./csrf";
import type { ProvedorOidc } from "./oidc";
import {
  preferenciaPorHtml,
  respostaErro,
  respostaErroEmHtml,
  respostaJson,
  respostaRedirecionamento,
  respostaSemConteudo,
  type CodigoErroAutenticacao,
} from "./respostas";
import {
  DURACAO_ABSOLUTA_SESSAO_MS,
  DURACAO_TRANSACAO_MS,
  avaliarPrazoAccessToken,
  prazoInformado,
  type ServicoSessoes,
  type TransacaoAutorizacao,
} from "./sessao";

const CABECALHO_CSRF = "x-csrf-token";
const CAMPO_CSRF = "csrfToken";
const LIMITE_CORPO_LOGIN_BYTES = 4096;
const NIVEL_NUMERICO = /^\d{1,9}$/;
const CAMINHO_AREA_PROFISSIONAL = "/profissional";
const PROMPT_AUTENTICACAO_RECENTE = "login";
const MAX_AGE_AUTENTICACAO_RECENTE = "0";
const TOLERANCIA_FUTURO_AUTH_TIME_SEGUNDOS = 5;

export type DependenciasAutenticacao = {
  obterConfiguracao: () => ConfiguracaoProfissional;
  obterProvedor: (configuracao: ConfiguracaoProfissional) => ProvedorOidc;
  servico: ServicoSessoes;
  relogio?: () => number;
};

export type HandlerAutenticacao = (request: Request) => Promise<Response>;

export type HandlersAutenticacaoProfissional = {
  csrf: HandlerAutenticacao;
  login: HandlerAutenticacao;
  callback: HandlerAutenticacao;
  sessao: HandlerAutenticacao;
  logout: HandlerAutenticacao;
};

function parametroUnico(parametros: URLSearchParams, nome: string): string | undefined {
  const valores = parametros.getAll(nome);
  const valor = valores[0];
  return valores.length === 1 && valor ? valor : undefined;
}

async function lerTokenCsrf(request: Request): Promise<string | undefined> {
  const cabecalho = request.headers.get(CABECALHO_CSRF);
  if (cabecalho !== null) {
    return cabecalho;
  }
  if (!request.headers.get("content-type")?.toLowerCase().startsWith("application/x-www-form-urlencoded")) {
    return undefined;
  }
  try {
    const corpo = await lerTextoLimitado(request.body, LIMITE_CORPO_LOGIN_BYTES);
    return new URLSearchParams(corpo).get(CAMPO_CSRF) ?? undefined;
  } catch {
    return undefined;
  }
}

function nivelDeAutenticacao(acr: unknown): number | undefined {
  return typeof acr === "string" && NIVEL_NUMERICO.test(acr) ? Number(acr) : undefined;
}

function autenticacaoRecente(authTime: unknown, iniciadaEm: number, agora: number): boolean {
  if (typeof authTime !== "number" || !Number.isFinite(authTime) || authTime < 0) {
    return false;
  }
  const segundoDeInicio = Math.floor(iniciadaEm / 1000);
  const limiteSuperior = Math.min(
    Math.floor(agora / 1000) + TOLERANCIA_FUTURO_AUTH_TIME_SEGUNDOS,
    Math.floor((iniciadaEm + DURACAO_TRANSACAO_MS) / 1000),
  );
  return authTime >= segundoDeInicio && authTime <= limiteSuperior;
}

function classificarFalhaOidc(erro: unknown): CodigoErroAutenticacao {
  if (erro instanceof client.ResponseBodyError) {
    return erro.status >= 500 ? "PROVEDOR_INDISPONIVEL" : "AUTENTICACAO_REJEITADA";
  }
  if (erro instanceof client.ClientError) {
    const respostaDoProvedor = erro.cause instanceof Response ? erro.cause : undefined;
    if (erro.code === "OAUTH_TIMEOUT" || erro.code === "OAUTH_ABORT" || (respostaDoProvedor?.status ?? 0) >= 500) {
      return "PROVEDOR_INDISPONIVEL";
    }
    return "AUTENTICACAO_REJEITADA";
  }
  return erro instanceof TypeError ? "PROVEDOR_INDISPONIVEL" : "AUTENTICACAO_REJEITADA";
}

function protegido(handler: HandlerAutenticacao): HandlerAutenticacao {
  return async (request) => {
    try {
      return await handler(request);
    } catch {
      return respostaErro("ERRO_INTERNO");
    }
  };
}

function navegavel(handler: HandlerAutenticacao): HandlerAutenticacao {
  return async (request) => {
    const resposta = await handler(request);
    return preferenciaPorHtml(request.headers.get("accept")) ? respostaErroEmHtml(resposta) : resposta;
  };
}

export function criarHandlersAutenticacaoProfissional(
  dependencias: DependenciasAutenticacao,
): HandlersAutenticacaoProfissional {
  const { servico } = dependencias;
  const relogio = dependencias.relogio ?? Date.now;

  function lerConfiguracao(): ConfiguracaoProfissional | undefined {
    try {
      return dependencias.obterConfiguracao();
    } catch {
      return undefined;
    }
  }

  async function lerProvedor(configuracao: ConfiguracaoProfissional): Promise<client.Configuration | undefined> {
    try {
      return await dependencias.obterProvedor(configuracao).obterConfiguracao();
    } catch {
      return undefined;
    }
  }

  const csrf: HandlerAutenticacao = async (request) => {
    if (lerConfiguracao() === undefined) {
      return respostaErro("SERVICO_NAO_CONFIGURADO");
    }
    const identificadorSessao = lerCookie(request, COOKIE_SESSAO);
    const sessaoAtual = identificadorSessao === undefined ? undefined : servico.obterSessao(identificadorSessao);
    if (sessaoAtual !== undefined) {
      return respostaJson(200, { csrfToken: sessaoAtual.csrfToken });
    }
    const existente = lerCookie(request, COOKIE_TRANSACAO);
    if (existente !== undefined) {
      const contextoExistente = servico.obterContexto(existente);
      if (contextoExistente !== undefined) {
        return respostaJson(200, { csrfToken: contextoExistente.csrfToken });
      }
      if (servico.transacaoPendente(existente)) {
        return respostaErro("LOGIN_EM_ANDAMENTO");
      }
    }
    try {
      const { identificador, csrfToken } = servico.iniciarContexto();
      return respostaJson(200, { csrfToken }, [
        serializarCookie(COOKIE_TRANSACAO, identificador, DURACAO_TRANSACAO_MS / 1000),
      ]);
    } catch (erro) {
      if (erro instanceof CapacidadeEsgotadaError) {
        return respostaErro("CAPACIDADE_ESGOTADA");
      }
      throw erro;
    }
  };

  const login: HandlerAutenticacao = async (request) => {
    const configuracao = lerConfiguracao();
    if (configuracao === undefined) {
      return respostaErro("SERVICO_NAO_CONFIGURADO");
    }

    const identificadorContexto = lerCookie(request, COOKIE_TRANSACAO);
    const contexto = identificadorContexto === undefined ? undefined : servico.obterContexto(identificadorContexto);
    const validacao = validarRequisicaoCsrf(request, {
      origemEsperada: configuracao.origemPublica,
      tokenEsperado: contexto?.csrfToken,
      tokenRecebido: await lerTokenCsrf(request),
    });
    if (!validacao.valido) {
      const origemInvalida = validacao.motivo === "ORIGEM_AUSENTE" || validacao.motivo === "ORIGEM_DIVERGENTE";
      return respostaErro(!origemInvalida && contexto === undefined ? "TRANSACAO_INVALIDA" : "CSRF_INVALIDO");
    }
    const identificadorSessao = lerCookie(request, COOKIE_SESSAO);
    if (identificadorSessao !== undefined && servico.obterSessao(identificadorSessao) !== undefined) {
      return respostaErro("SESSAO_JA_AUTENTICADA");
    }

    const configuracaoOidc = await lerProvedor(configuracao);
    if (configuracaoOidc === undefined) {
      return respostaErro("PROVEDOR_INDISPONIVEL");
    }

    const state = client.randomState();
    const nonce = client.randomNonce();
    const codeVerifier = client.randomPKCECodeVerifier();
    const iniciadaEm = relogio();
    let destino: URL;
    try {
      destino = await client.buildAuthorizationUrlWithPAR(configuracaoOidc, {
        redirect_uri: configuracao.urlCallback,
        scope: "openid",
        state,
        nonce,
        code_challenge: await client.calculatePKCECodeChallenge(codeVerifier),
        code_challenge_method: "S256",
        acr_values: String(configuracao.acrMinimo),
        prompt: PROMPT_AUTENTICACAO_RECENTE,
        max_age: MAX_AGE_AUTENTICACAO_RECENTE,
      });
    } catch {
      return respostaErro("PROVEDOR_INDISPONIVEL");
    }

    if (identificadorContexto === undefined || servico.consumirContexto(identificadorContexto) === undefined) {
      return respostaErro("TRANSACAO_INVALIDA");
    }
    try {
      const transacao = servico.iniciarTransacao({ state, nonce, codeVerifier, iniciadaEm });
      return respostaRedirecionamento(destino.href, [
        serializarCookie(COOKIE_TRANSACAO, transacao.identificador, DURACAO_TRANSACAO_MS / 1000),
      ]);
    } catch (erro) {
      if (erro instanceof CapacidadeEsgotadaError) {
        return respostaErro("CAPACIDADE_ESGOTADA");
      }
      throw erro;
    }
  };

  async function trocarCodigo(
    request: Request,
    configuracao: ConfiguracaoProfissional,
    identificadorTransacao: string,
    transacao: TransacaoAutorizacao,
  ): Promise<Response> {
    const limpeza = [expirarCookie(COOKIE_TRANSACAO)];
    const parametros = new URL(request.url).searchParams;
    const state = parametroUnico(parametros, "state");
    if (state === undefined || !compararTokensCsrf(transacao.state, state)) {
      return respostaErro("TRANSACAO_INVALIDA", limpeza);
    }
    if (parametros.has("error")) {
      return respostaErro("AUTENTICACAO_REJEITADA", limpeza);
    }
    if (parametroUnico(parametros, "code") === undefined) {
      return respostaErro("TRANSACAO_INVALIDA", limpeza);
    }

    const configuracaoOidc = await lerProvedor(configuracao);
    if (configuracaoOidc === undefined) {
      return respostaErro("PROVEDOR_INDISPONIVEL", limpeza);
    }
    if (!servico.reivindicacaoVigente(identificadorTransacao, transacao)) {
      return respostaErro("TRANSACAO_INVALIDA", limpeza);
    }

    const urlAutorizacao = new URL(configuracao.urlCallback);
    urlAutorizacao.search = parametros.toString();
    let tokens: Awaited<ReturnType<typeof client.authorizationCodeGrant>>;
    try {
      tokens = await client.authorizationCodeGrant(configuracaoOidc, urlAutorizacao, {
        expectedState: transacao.state,
        expectedNonce: transacao.nonce,
        pkceCodeVerifier: transacao.codeVerifier,
        idTokenExpected: true,
      });
    } catch (erro) {
      return respostaErro(classificarFalhaOidc(erro), limpeza);
    }

    const claims = tokens.claims();
    const nivel = nivelDeAutenticacao(claims?.acr);
    if (
      claims === undefined ||
      typeof claims.sub !== "string" ||
      claims.sub === "" ||
      nivel === undefined ||
      nivel < configuracao.acrMinimo ||
      !tokens.access_token ||
      tokens.token_type !== "bearer"
    ) {
      return respostaErro("AUTENTICACAO_REJEITADA", limpeza);
    }

    const agora = relogio();
    if (!autenticacaoRecente(claims.auth_time, transacao.iniciadaEm, agora)) {
      return respostaErro("AUTENTICACAO_REJEITADA", limpeza);
    }
    const prazoAccessToken = avaliarPrazoAccessToken(tokens.expires_in, agora);
    if (!prazoAccessToken.aceito) {
      return respostaErro("AUTENTICACAO_REJEITADA", limpeza);
    }
    const accessTokenExpiraEm = prazoAccessToken.expiraEm;
    const refreshTokenExpiraEm = tokens.refresh_token ? prazoInformado(tokens.refresh_expires_in, agora) : undefined;
    if (!servico.concluirTransacao(identificadorTransacao, transacao)) {
      return respostaErro("TRANSACAO_INVALIDA", limpeza);
    }
    try {
      const sessao = servico.criarSessao({
        assunto: claims.sub,
        nivelAutenticacao: nivel,
        accessToken: tokens.access_token,
        ...(accessTokenExpiraEm === undefined ? {} : { accessTokenExpiraEm }),
        ...(tokens.refresh_token ? { refreshToken: tokens.refresh_token } : {}),
        ...(refreshTokenExpiraEm === undefined ? {} : { refreshTokenExpiraEm }),
      });
      return respostaRedirecionamento(`${configuracao.origemPublica}${CAMINHO_AREA_PROFISSIONAL}`, [
        serializarCookie(COOKIE_SESSAO, sessao.identificador, DURACAO_ABSOLUTA_SESSAO_MS / 1000),
        ...limpeza,
      ]);
    } catch (erro) {
      if (erro instanceof CapacidadeEsgotadaError) {
        return respostaErro("CAPACIDADE_ESGOTADA", limpeza);
      }
      throw erro;
    }
  }

  const callback: HandlerAutenticacao = async (request) => {
    const configuracao = lerConfiguracao();
    if (configuracao === undefined) {
      return respostaErro("SERVICO_NAO_CONFIGURADO");
    }
    const identificadorTransacao = lerCookie(request, COOKIE_TRANSACAO);
    const transacao =
      identificadorTransacao === undefined ? undefined : servico.reivindicarTransacao(identificadorTransacao);
    if (identificadorTransacao === undefined || transacao === undefined) {
      return respostaErro("TRANSACAO_INVALIDA", [expirarCookie(COOKIE_TRANSACAO)]);
    }
    try {
      return await trocarCodigo(request, configuracao, identificadorTransacao, transacao);
    } finally {
      servico.concluirTransacao(identificadorTransacao, transacao);
    }
  };

  const sessao: HandlerAutenticacao = async (request) => {
    const identificador = lerCookie(request, COOKIE_SESSAO);
    const registro = identificador === undefined ? undefined : servico.obterSessao(identificador);
    if (registro === undefined) {
      return respostaErro("SESSAO_AUSENTE", identificador === undefined ? [] : [expirarCookie(COOKIE_SESSAO)]);
    }
    return respostaJson(200, { autenticado: true });
  };

  const logout: HandlerAutenticacao = async (request) => {
    const configuracao = lerConfiguracao();
    if (configuracao === undefined) {
      return respostaErro("SERVICO_NAO_CONFIGURADO");
    }
    if (!validarOrigem(request, configuracao.origemPublica).valido) {
      return respostaErro("CSRF_INVALIDO");
    }
    const identificador = lerCookie(request, COOKIE_SESSAO);
    const registro = identificador === undefined ? undefined : servico.obterSessao(identificador);
    if (identificador === undefined || registro === undefined) {
      return respostaErro("SESSAO_AUSENTE", identificador === undefined ? [] : [expirarCookie(COOKIE_SESSAO)]);
    }
    if (!compararTokensCsrf(registro.csrfToken, request.headers.get(CABECALHO_CSRF))) {
      return respostaErro("CSRF_INVALIDO");
    }
    if (!servico.invalidarSessao(identificador)) {
      return respostaErro("SESSAO_AUSENTE", [expirarCookie(COOKIE_SESSAO)]);
    }
    const identificadorTransacao = lerCookie(request, COOKIE_TRANSACAO);
    if (identificadorTransacao !== undefined) {
      servico.cancelarTransacao(identificadorTransacao);
      servico.invalidarContexto(identificadorTransacao);
    }
    return respostaSemConteudo([expirarCookie(COOKIE_SESSAO), expirarCookie(COOKIE_TRANSACAO)]);
  };

  return {
    csrf: protegido(csrf),
    login: navegavel(protegido(login)),
    callback: navegavel(protegido(callback)),
    sessao: protegido(sessao),
    logout: protegido(logout),
  };
}
