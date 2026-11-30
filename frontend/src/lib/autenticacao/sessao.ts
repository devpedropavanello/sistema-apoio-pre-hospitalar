import "server-only";

import { ArmazenamentoEmMemoria } from "./armazenamento";
import { gerarTokenCsrf } from "./csrf";

const MINUTO_MS = 60_000;

export const INATIVIDADE_SESSAO_MS = 15 * MINUTO_MS;
export const DURACAO_ABSOLUTA_SESSAO_MS = 60 * MINUTO_MS;
export const DURACAO_TRANSACAO_MS = 5 * MINUTO_MS;
export const CAPACIDADE_SESSOES = 100;
export const CAPACIDADE_TRANSACOES = 100;
export const CAPACIDADE_CONTEXTOS = 100;

const CHAVE_INSTANCIA = Symbol.for("prehospitalar.autenticacao.servico-sessoes");

export type CredenciaisSessao = {
  accessToken: string;
  accessTokenExpiraEm?: number;
  refreshToken?: string;
  refreshTokenExpiraEm?: number;
};

export type DadosSessaoProfissional = CredenciaisSessao & {
  assunto: string;
  nivelAutenticacao: number;
  idToken?: string;
};

export type DadosTransacaoAutorizacao = {
  state: string;
  nonce: string;
  codeVerifier: string;
  iniciadaEm: number;
};

export type SessaoProfissional = Readonly<DadosSessaoProfissional & { csrfToken: string }>;

export type TransacaoAutorizacao = Readonly<DadosTransacaoAutorizacao & { csrfToken: string }>;

export type ContextoCsrf = Readonly<{ csrfToken: string }>;

export type ContextoCriado = {
  identificador: string;
  csrfToken: string;
};

export type OpcoesServicoSessoes = {
  relogio?: () => number;
};

export type ServicoSessoes = {
  criarSessao: (dados: DadosSessaoProfissional) => ContextoCriado;
  obterSessao: (identificador: string) => SessaoProfissional | undefined;
  sessaoVigente: (identificador: string, sessao: SessaoProfissional) => boolean;
  atualizarCredenciais: (
    identificador: string,
    atual: SessaoProfissional,
    credenciais: CredenciaisSessao,
  ) => SessaoProfissional | undefined;
  invalidarSessao: (identificador: string) => boolean;
  iniciarTransacao: (dados: DadosTransacaoAutorizacao) => ContextoCriado;
  reivindicarTransacao: (identificador: string) => TransacaoAutorizacao | undefined;
  reivindicacaoVigente: (identificador: string, reivindicada: TransacaoAutorizacao) => boolean;
  concluirTransacao: (identificador: string, reivindicada: TransacaoAutorizacao) => boolean;
  cancelarTransacao: (identificador: string) => boolean;
  transacaoPendente: (identificador: string) => boolean;
  iniciarContexto: () => ContextoCriado;
  obterContexto: (identificador: string) => ContextoCsrf | undefined;
  consumirContexto: (identificador: string) => ContextoCsrf | undefined;
  invalidarContexto: (identificador: string) => boolean;
};

export type PrazoAccessToken = { aceito: true; expiraEm?: number } | { aceito: false };

export function prazoInformado(segundos: unknown, agora: number): number | undefined {
  if (typeof segundos !== "number" || !Number.isFinite(segundos) || segundos <= 0 || !Number.isFinite(agora)) {
    return undefined;
  }
  const expiraEm = agora + segundos * 1000;
  return Number.isFinite(expiraEm) && expiraEm > agora ? expiraEm : undefined;
}

export function avaliarPrazoAccessToken(segundos: unknown, agora: number): PrazoAccessToken {
  if (segundos === undefined) {
    return { aceito: true };
  }
  const expiraEm = prazoInformado(segundos, agora);
  return expiraEm === undefined ? { aceito: false } : { aceito: true, expiraEm };
}

export function criarServicoSessoes(opcoes: OpcoesServicoSessoes = {}): ServicoSessoes {
  const sessoes = new ArmazenamentoEmMemoria<SessaoProfissional>({
    capacidade: CAPACIDADE_SESSOES,
    inatividadeMs: INATIVIDADE_SESSAO_MS,
    absolutoMs: DURACAO_ABSOLUTA_SESSAO_MS,
    relogio: opcoes.relogio,
  });
  const transacoes = new ArmazenamentoEmMemoria<TransacaoAutorizacao>({
    capacidade: CAPACIDADE_TRANSACOES,
    absolutoMs: DURACAO_TRANSACAO_MS,
    relogio: opcoes.relogio,
  });
  const reivindicadas = new WeakSet<TransacaoAutorizacao>();
  const contextos = new ArmazenamentoEmMemoria<ContextoCsrf>({
    capacidade: CAPACIDADE_CONTEXTOS,
    absolutoMs: DURACAO_TRANSACAO_MS,
    relogio: opcoes.relogio,
  });

  return {
    criarSessao(dados) {
      const csrfToken = gerarTokenCsrf();
      const identificador = sessoes.inserir(Object.freeze({ ...dados, csrfToken }));
      return { identificador, csrfToken };
    },
    obterSessao: (identificador) => sessoes.obter(identificador),
    sessaoVigente: (identificador, sessao) => sessoes.vigente(identificador, sessao),
    atualizarCredenciais(identificador, atual, credenciais) {
      const atualizada: SessaoProfissional = Object.freeze({
        assunto: atual.assunto,
        nivelAutenticacao: atual.nivelAutenticacao,
        ...(atual.idToken === undefined ? {} : { idToken: atual.idToken }),
        csrfToken: atual.csrfToken,
        accessToken: credenciais.accessToken,
        ...(credenciais.accessTokenExpiraEm === undefined ? {} : { accessTokenExpiraEm: credenciais.accessTokenExpiraEm }),
        ...(credenciais.refreshToken === undefined ? {} : { refreshToken: credenciais.refreshToken }),
        ...(credenciais.refreshTokenExpiraEm === undefined
          ? {}
          : { refreshTokenExpiraEm: credenciais.refreshTokenExpiraEm }),
      });
      return sessoes.substituir(identificador, atual, atualizada) ? atualizada : undefined;
    },
    invalidarSessao: (identificador) => sessoes.invalidar(identificador),
    iniciarTransacao(dados) {
      const csrfToken = gerarTokenCsrf();
      const identificador = transacoes.inserir(Object.freeze({ ...dados, csrfToken }));
      return { identificador, csrfToken };
    },
    reivindicarTransacao(identificador) {
      const transacao = transacoes.obter(identificador);
      if (transacao === undefined || reivindicadas.has(transacao)) {
        return undefined;
      }
      reivindicadas.add(transacao);
      return transacao;
    },
    reivindicacaoVigente: (identificador, reivindicada) =>
      reivindicadas.has(reivindicada) && transacoes.vigente(identificador, reivindicada),
    concluirTransacao(identificador, reivindicada) {
      return (
        reivindicadas.has(reivindicada) &&
        transacoes.vigente(identificador, reivindicada) &&
        transacoes.invalidar(identificador)
      );
    },
    cancelarTransacao: (identificador) => transacoes.invalidar(identificador),
    transacaoPendente: (identificador) => transacoes.obter(identificador) !== undefined,
    iniciarContexto() {
      const csrfToken = gerarTokenCsrf();
      const identificador = contextos.inserir(Object.freeze({ csrfToken }));
      return { identificador, csrfToken };
    },
    obterContexto: (identificador) => contextos.obter(identificador),
    consumirContexto: (identificador) => contextos.consumir(identificador),
    invalidarContexto: (identificador) => contextos.invalidar(identificador),
  };
}

export function obterServicoSessoes(): ServicoSessoes {
  const global = globalThis as typeof globalThis & { [CHAVE_INSTANCIA]?: ServicoSessoes };
  global[CHAVE_INSTANCIA] ??= criarServicoSessoes();
  return global[CHAVE_INSTANCIA];
}
