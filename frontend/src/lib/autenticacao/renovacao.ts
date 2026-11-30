import "server-only";

import * as client from "openid-client";

import { hashIdentificador } from "./armazenamento";
import type { ConfiguracaoProfissional } from "./configuracao";
import type { ProvedorOidc } from "./oidc";
import {
  avaliarPrazoAccessToken,
  prazoInformado,
  type CredenciaisSessao,
  type ServicoSessoes,
  type SessaoProfissional,
} from "./sessao";

export const ANTECEDENCIA_RENOVACAO_MS = 30_000;

export type ResultadoAccessToken =
  | { situacao: "AUTORIZADO"; accessToken: string }
  | { situacao: "SESSAO_ENCERRADA" }
  | { situacao: "PROVEDOR_INDISPONIVEL"; sessaoEncerrada: boolean }
  | { situacao: "SERVICO_NAO_CONFIGURADO" };

export type DependenciasRenovacao = {
  servico: ServicoSessoes;
  obterConfiguracao: () => ConfiguracaoProfissional;
  obterProvedor: (configuracao: ConfiguracaoProfissional) => ProvedorOidc;
  relogio?: () => number;
};

export type RenovadorTokens = {
  obterAccessToken: (identificador: string) => Promise<ResultadoAccessToken>;
  renovacoesEmAndamento: () => number;
};

type TokensRenovados = Awaited<ReturnType<typeof client.refreshTokenGrant>>;

const SESSAO_ENCERRADA: ResultadoAccessToken = { situacao: "SESSAO_ENCERRADA" };
const INDETERMINADO: ResultadoAccessToken = { situacao: "PROVEDOR_INDISPONIVEL", sessaoEncerrada: true };

function concessaoRejeitada(erro: unknown): boolean {
  return (
    erro instanceof client.ResponseBodyError &&
    (erro.status === 400 || erro.status === 401) &&
    erro.error === "invalid_grant"
  );
}

function textoPreenchido(valor: unknown): valor is string {
  return typeof valor === "string" && valor !== "";
}

function credenciaisRenovadas(
  tokens: TokensRenovados,
  sessao: SessaoProfissional,
  agora: number,
): CredenciaisSessao | undefined {
  if (!textoPreenchido(tokens.access_token) || tokens.token_type !== "bearer") {
    return undefined;
  }
  const prazoAccessToken = avaliarPrazoAccessToken(tokens.expires_in, agora);
  if (!prazoAccessToken.aceito) {
    return undefined;
  }
  const accessTokenExpiraEm = prazoAccessToken.expiraEm;
  const rotacionado = tokens.refresh_token !== undefined;
  if (rotacionado && !textoPreenchido(tokens.refresh_token)) {
    return undefined;
  }
  const claims = tokens.claims();
  if (claims !== undefined && claims.sub !== sessao.assunto) {
    return undefined;
  }
  const refreshToken = rotacionado ? tokens.refresh_token : sessao.refreshToken;
  const refreshTokenExpiraEm = rotacionado
    ? prazoInformado(tokens.refresh_expires_in, agora)
    : sessao.refreshTokenExpiraEm;
  return {
    accessToken: tokens.access_token,
    ...(accessTokenExpiraEm === undefined ? {} : { accessTokenExpiraEm }),
    ...(refreshToken === undefined ? {} : { refreshToken }),
    ...(refreshTokenExpiraEm === undefined ? {} : { refreshTokenExpiraEm }),
  };
}

export function criarRenovadorTokens(dependencias: DependenciasRenovacao): RenovadorTokens {
  const { servico } = dependencias;
  const relogio = dependencias.relogio ?? Date.now;
  const emAndamento = new Map<string, Promise<ResultadoAccessToken>>();

  function encerrar(identificador: string, resultado: ResultadoAccessToken): ResultadoAccessToken {
    servico.invalidarSessao(identificador);
    return resultado;
  }

  async function renovar(identificador: string, sessao: SessaoProfissional, refreshToken: string) {
    let configuracao: ConfiguracaoProfissional;
    try {
      configuracao = dependencias.obterConfiguracao();
    } catch {
      return { situacao: "SERVICO_NAO_CONFIGURADO" } as const;
    }

    let configuracaoOidc: client.Configuration;
    try {
      configuracaoOidc = await dependencias.obterProvedor(configuracao).obterConfiguracao();
    } catch {
      return { situacao: "PROVEDOR_INDISPONIVEL", sessaoEncerrada: false } as const;
    }
    if (!servico.sessaoVigente(identificador, sessao)) {
      return encerrar(identificador, SESSAO_ENCERRADA);
    }

    let tokens: TokensRenovados;
    try {
      tokens = await client.refreshTokenGrant(configuracaoOidc, refreshToken);
    } catch (erro) {
      const vigente = servico.sessaoVigente(identificador, sessao);
      return encerrar(identificador, !vigente || concessaoRejeitada(erro) ? SESSAO_ENCERRADA : INDETERMINADO);
    }
    if (!servico.sessaoVigente(identificador, sessao)) {
      return encerrar(identificador, SESSAO_ENCERRADA);
    }

    const credenciais = credenciaisRenovadas(tokens, sessao, relogio());
    if (credenciais === undefined) {
      return encerrar(identificador, INDETERMINADO);
    }
    const atualizada = servico.atualizarCredenciais(identificador, sessao, credenciais);
    if (atualizada === undefined) {
      return encerrar(identificador, SESSAO_ENCERRADA);
    }
    return { situacao: "AUTORIZADO", accessToken: atualizada.accessToken } as const;
  }

  async function renovarSemFalhar(identificador: string, sessao: SessaoProfissional, refreshToken: string) {
    try {
      return await renovar(identificador, sessao, refreshToken);
    } catch {
      return encerrar(identificador, INDETERMINADO);
    }
  }

  function obterAccessToken(identificador: string): Promise<ResultadoAccessToken> {
    const sessao = servico.obterSessao(identificador);
    if (sessao === undefined) {
      return Promise.resolve(SESSAO_ENCERRADA);
    }
    const agora = relogio();
    const expiraEm = sessao.accessTokenExpiraEm;
    if (expiraEm === undefined || agora < expiraEm - ANTECEDENCIA_RENOVACAO_MS) {
      return Promise.resolve({ situacao: "AUTORIZADO", accessToken: sessao.accessToken });
    }

    const chave = hashIdentificador(identificador);
    const existente = emAndamento.get(chave);
    if (existente !== undefined) {
      return existente;
    }

    const refreshToken = sessao.refreshToken;
    const refreshUtilizavel =
      refreshToken !== undefined && (sessao.refreshTokenExpiraEm === undefined || agora < sessao.refreshTokenExpiraEm);
    if (!refreshUtilizavel) {
      return Promise.resolve(
        agora < expiraEm
          ? { situacao: "AUTORIZADO", accessToken: sessao.accessToken }
          : encerrar(identificador, SESSAO_ENCERRADA),
      );
    }

    const renovacao = renovarSemFalhar(identificador, sessao, refreshToken);
    emAndamento.set(chave, renovacao);
    const liberar = () => {
      if (emAndamento.get(chave) === renovacao) {
        emAndamento.delete(chave);
      }
    };
    renovacao.then(liberar, liberar);
    return renovacao;
  }

  return {
    obterAccessToken,
    renovacoesEmAndamento: () => emAndamento.size,
  };
}
