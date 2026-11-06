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

export type DadosSessaoProfissional = {
  assunto: string;
  nivelAutenticacao: number;
  accessToken: string;
  refreshToken?: string;
  idToken?: string;
};

export type DadosTransacaoAutorizacao = {
  state: string;
  nonce: string;
  codeVerifier: string;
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
  invalidarSessao: (identificador: string) => boolean;
  iniciarTransacao: (dados: DadosTransacaoAutorizacao) => ContextoCriado;
  consumirTransacao: (identificador: string) => TransacaoAutorizacao | undefined;
  transacaoPendente: (identificador: string) => boolean;
  iniciarContexto: () => ContextoCriado;
  obterContexto: (identificador: string) => ContextoCsrf | undefined;
  consumirContexto: (identificador: string) => ContextoCsrf | undefined;
  invalidarContexto: (identificador: string) => boolean;
};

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
    invalidarSessao: (identificador) => sessoes.invalidar(identificador),
    iniciarTransacao(dados) {
      const csrfToken = gerarTokenCsrf();
      const identificador = transacoes.inserir(Object.freeze({ ...dados, csrfToken }));
      return { identificador, csrfToken };
    },
    consumirTransacao: (identificador) => transacoes.consumir(identificador),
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
