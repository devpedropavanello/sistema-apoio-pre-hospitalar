import "server-only";

import { ArmazenamentoEmMemoria, CapacidadeEsgotadaError, hashIdentificador } from "./armazenamento";
import { compararTokensCsrf, gerarTokenCsrf } from "./csrf";

const MINUTO_MS = 60_000;

export const INATIVIDADE_SESSAO_MS = 15 * MINUTO_MS;
export const DURACAO_ABSOLUTA_SESSAO_MS = 60 * MINUTO_MS;
export const DURACAO_TRANSACAO_MS = 5 * MINUTO_MS;
export const CAPACIDADE_SESSOES = 100;
export const CAPACIDADE_TRANSACOES = 100;
export const CAPACIDADE_CONTEXTOS = 100;
export const CAPACIDADE_PERFIS = 100;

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

type VinculoPerfil = { perfil: string; geracao: number };

export type EstadoPerfil = "vazio" | "pendente" | "ativo";

export type SessaoProfissional = Readonly<DadosSessaoProfissional & VinculoPerfil & { csrfToken: string }>;

export type TransacaoAutorizacao = Readonly<DadosTransacaoAutorizacao & VinculoPerfil & { csrfToken: string }>;

export type ContextoCsrf = Readonly<{ csrfToken: string; perfil: string; geracaoBase: number }>;

export type ContextoCriado = {
  identificador: string;
  csrfToken: string;
};

export type EntradaAceiteLogin = {
  identificadorContexto: string;
  contexto: ContextoCsrf;
  marcador: string;
  identificadorSessao: string | undefined;
  dados: DadosTransacaoAutorizacao;
};

export type ResultadoAceiteLogin =
  | { tipo: "aceito"; identificador: string }
  | { tipo: "contexto-invalido" }
  | { tipo: "sessao-ativa" }
  | { tipo: "capacidade" };

export type ResultadoInstalacaoSessao =
  | { tipo: "instalada"; identificador: string; csrfToken: string }
  | { tipo: "transacao-invalida" }
  | { tipo: "capacidade" };

export type ResultadoAutorizacaoSessao =
  | { tipo: "autorizada"; identificador: string; sessao: SessaoProfissional }
  | { tipo: "ausente" }
  | { tipo: "vinculo-invalido" };

export type OpcoesServicoSessoes = {
  relogio?: () => number;
};

export type ServicoSessoes = {
  autorizarSessao: (identificador: string, marcador: string) => SessaoProfissional | undefined;
  inspecionarSessao: (identificador: string, marcador: string) => SessaoProfissional | undefined;
  autorizarComVinculo: (
    identificador: string | undefined,
    marcador: string | undefined,
    vinculo: string | null,
    exigido: boolean,
  ) => ResultadoAutorizacaoSessao;
  obterSessao: (identificador: string) => SessaoProfissional | undefined;
  sessaoVigente: (identificador: string, sessao: SessaoProfissional) => boolean;
  autoridadeVigente: (identificador: string, sessao: SessaoProfissional) => boolean;
  atualizarCredenciais: (
    identificador: string,
    atual: SessaoProfissional,
    credenciais: CredenciaisSessao,
  ) => SessaoProfissional | undefined;
  invalidarSessao: (identificador: string) => boolean;
  encerrarSessao: (identificador: string, sessao: SessaoProfissional) => boolean;
  iniciarContexto: (marcador: string) => ContextoCriado;
  obterContexto: (identificador: string, marcador: string) => ContextoCsrf | undefined;
  transacaoPendente: (identificador: string, marcador: string) => boolean;
  aceitarLogin: (entrada: EntradaAceiteLogin) => ResultadoAceiteLogin;
  reivindicarTransacao: (identificador: string, marcador: string) => TransacaoAutorizacao | undefined;
  reivindicacaoVigente: (identificador: string, reivindicada: TransacaoAutorizacao) => boolean;
  instalarSessao: (
    identificador: string,
    reivindicada: TransacaoAutorizacao,
    dados: DadosSessaoProfissional,
  ) => ResultadoInstalacaoSessao;
  concluirTransacao: (identificador: string, reivindicada: TransacaoAutorizacao) => boolean;
  estadoDoPerfil: (marcador: string) => EstadoPerfil | undefined;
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
  const perfis = new Map<string, { geracao: number; estado: EstadoPerfil }>();
  let ultimaGeracao = 0;

  const proximaGeracao = () => {
    ultimaGeracao += 1;
    return ultimaGeracao;
  };

  const perfilDoMarcador = (marcador: string) => hashIdentificador(marcador);

  const geracaoVigente = (vinculo: VinculoPerfil) => perfis.get(vinculo.perfil)?.geracao === vinculo.geracao;

  const contextoVigente = (contexto: ContextoCsrf) => perfis.get(contexto.perfil)?.geracao === contexto.geracaoBase;

  function referenciado(perfil: string): boolean {
    return (
      sessoes.algum((sessao) => sessao.perfil === perfil && geracaoVigente(sessao)) ||
      transacoes.algum((transacao) => transacao.perfil === perfil && geracaoVigente(transacao)) ||
      contextos.algum((contexto) => contexto.perfil === perfil && contextoVigente(contexto))
    );
  }

  function admitirPerfil(perfil: string): { geracao: number; estado: EstadoPerfil } {
    const existente = perfis.get(perfil);
    if (existente !== undefined) {
      return existente;
    }
    for (const candidato of [...perfis.keys()]) {
      if (!referenciado(candidato)) {
        perfis.delete(candidato);
      }
    }
    if (perfis.size >= CAPACIDADE_PERFIS) {
      throw new CapacidadeEsgotadaError();
    }
    const registro = { geracao: proximaGeracao(), estado: "vazio" as EstadoPerfil };
    perfis.set(perfil, registro);
    return registro;
  }

  function sessaoDoPerfil(identificador: string, marcador: string): SessaoProfissional | undefined {
    const sessao = sessoes.inspecionar(identificador);
    if (sessao === undefined || sessao.perfil !== perfilDoMarcador(marcador) || !geracaoVigente(sessao)) {
      return undefined;
    }
    return sessao;
  }

  function autoridadeVigente(identificador: string, sessao: SessaoProfissional): boolean {
    const atual = sessoes.inspecionar(identificador);
    return (
      atual !== undefined && atual.perfil === sessao.perfil && atual.geracao === sessao.geracao && geracaoVigente(atual)
    );
  }

  function reivindicacaoVigente(identificador: string, reivindicada: TransacaoAutorizacao): boolean {
    return reivindicadas.has(reivindicada) && transacoes.vigente(identificador, reivindicada) && geracaoVigente(reivindicada);
  }

  return {
    autorizarSessao(identificador, marcador) {
      return sessaoDoPerfil(identificador, marcador) === undefined ? undefined : sessoes.obter(identificador);
    },
    inspecionarSessao: sessaoDoPerfil,
    autorizarComVinculo(identificador, marcador, vinculo, exigido) {
      const sessao =
        identificador === undefined || marcador === undefined ? undefined : sessaoDoPerfil(identificador, marcador);
      if (identificador === undefined || sessao === undefined) {
        return { tipo: "ausente" };
      }
      if ((exigido || vinculo !== null) && !compararTokensCsrf(sessao.csrfToken, vinculo)) {
        return { tipo: "vinculo-invalido" };
      }
      const autorizada = sessoes.obter(identificador);
      return autorizada === undefined ? { tipo: "ausente" } : { tipo: "autorizada", identificador, sessao: autorizada };
    },
    obterSessao(identificador) {
      const sessao = sessoes.inspecionar(identificador);
      return sessao === undefined || !geracaoVigente(sessao) ? undefined : sessoes.obter(identificador);
    },
    sessaoVigente: (identificador, sessao) => sessoes.vigente(identificador, sessao) && geracaoVigente(sessao),
    autoridadeVigente,
    atualizarCredenciais(identificador, atual, credenciais) {
      if (!geracaoVigente(atual)) {
        return undefined;
      }
      const atualizada: SessaoProfissional = Object.freeze({
        assunto: atual.assunto,
        nivelAutenticacao: atual.nivelAutenticacao,
        ...(atual.idToken === undefined ? {} : { idToken: atual.idToken }),
        csrfToken: atual.csrfToken,
        perfil: atual.perfil,
        geracao: atual.geracao,
        accessToken: credenciais.accessToken,
        ...(credenciais.accessTokenExpiraEm === undefined ? {} : { accessTokenExpiraEm: credenciais.accessTokenExpiraEm }),
        ...(credenciais.refreshToken === undefined ? {} : { refreshToken: credenciais.refreshToken }),
        ...(credenciais.refreshTokenExpiraEm === undefined
          ? {}
          : { refreshTokenExpiraEm: credenciais.refreshTokenExpiraEm }),
      });
      return sessoes.substituir(identificador, atual, atualizada) ? atualizada : undefined;
    },
    invalidarSessao(identificador) {
      const sessao = sessoes.inspecionar(identificador);
      const removida = sessoes.invalidar(identificador);
      const registro = sessao === undefined ? undefined : perfis.get(sessao.perfil);
      if (removida && sessao !== undefined && registro !== undefined && registro.geracao === sessao.geracao) {
        registro.estado = "vazio";
      }
      return removida;
    },
    encerrarSessao(identificador, sessao) {
      const registro = perfis.get(sessao.perfil);
      if (registro === undefined || !autoridadeVigente(identificador, sessao) || !sessoes.invalidar(identificador)) {
        return false;
      }
      registro.geracao = proximaGeracao();
      registro.estado = "vazio";
      contextos.removerSe((contexto) => contexto.perfil === sessao.perfil);
      transacoes.removerSe((transacao) => transacao.perfil === sessao.perfil);
      return true;
    },
    iniciarContexto(marcador) {
      if (!contextos.possuiVaga()) {
        throw new CapacidadeEsgotadaError();
      }
      const perfil = perfilDoMarcador(marcador);
      const registro = admitirPerfil(perfil);
      const csrfToken = gerarTokenCsrf();
      const identificador = contextos.inserir(Object.freeze({ csrfToken, perfil, geracaoBase: registro.geracao }));
      return { identificador, csrfToken };
    },
    obterContexto(identificador, marcador) {
      const contexto = contextos.inspecionar(identificador);
      return contexto !== undefined && contexto.perfil === perfilDoMarcador(marcador) && contextoVigente(contexto)
        ? contexto
        : undefined;
    },
    transacaoPendente(identificador, marcador) {
      const transacao = transacoes.inspecionar(identificador);
      return transacao !== undefined && transacao.perfil === perfilDoMarcador(marcador) && geracaoVigente(transacao);
    },
    aceitarLogin({ identificadorContexto, contexto, marcador, identificadorSessao, dados }) {
      const perfil = perfilDoMarcador(marcador);
      const registro = perfis.get(perfil);
      if (
        registro === undefined ||
        contexto.perfil !== perfil ||
        contexto.geracaoBase !== registro.geracao ||
        !contextos.vigente(identificadorContexto, contexto)
      ) {
        return { tipo: "contexto-invalido" };
      }
      if (identificadorSessao !== undefined && sessaoDoPerfil(identificadorSessao, marcador) !== undefined) {
        return { tipo: "sessao-ativa" };
      }
      const doPerfil = (vinculo: { perfil: string }) => vinculo.perfil === perfil;
      if (!transacoes.possuiVaga() && !transacoes.algum(doPerfil)) {
        return { tipo: "capacidade" };
      }
      transacoes.removerSe(doPerfil);
      const geracao = proximaGeracao();
      const identificador = transacoes.inserir(Object.freeze({ ...dados, csrfToken: gerarTokenCsrf(), perfil, geracao }));
      contextos.consumir(identificadorContexto);
      registro.geracao = geracao;
      registro.estado = "pendente";
      sessoes.removerSe(doPerfil);
      contextos.removerSe(doPerfil);
      return { tipo: "aceito", identificador };
    },
    reivindicarTransacao(identificador, marcador) {
      const transacao = transacoes.inspecionar(identificador);
      if (
        transacao === undefined ||
        transacao.perfil !== perfilDoMarcador(marcador) ||
        !geracaoVigente(transacao) ||
        reivindicadas.has(transacao)
      ) {
        return undefined;
      }
      reivindicadas.add(transacao);
      return transacao;
    },
    reivindicacaoVigente,
    instalarSessao(identificador, reivindicada, dados) {
      const registro = perfis.get(reivindicada.perfil);
      if (registro === undefined || !reivindicacaoVigente(identificador, reivindicada)) {
        return { tipo: "transacao-invalida" };
      }
      if (!sessoes.possuiVaga()) {
        return { tipo: "capacidade" };
      }
      const csrfToken = gerarTokenCsrf();
      const sessao = sessoes.inserir(
        Object.freeze({ ...dados, csrfToken, perfil: reivindicada.perfil, geracao: reivindicada.geracao }),
      );
      transacoes.invalidar(identificador);
      registro.estado = "ativo";
      return { tipo: "instalada", identificador: sessao, csrfToken };
    },
    concluirTransacao(identificador, reivindicada) {
      return (
        reivindicadas.has(reivindicada) &&
        transacoes.vigente(identificador, reivindicada) &&
        transacoes.invalidar(identificador)
      );
    },
    estadoDoPerfil: (marcador) => perfis.get(perfilDoMarcador(marcador))?.estado,
  };
}

export function obterServicoSessoes(): ServicoSessoes {
  const global = globalThis as typeof globalThis & { [CHAVE_INSTANCIA]?: ServicoSessoes };
  global[CHAVE_INSTANCIA] ??= criarServicoSessoes();
  return global[CHAVE_INSTANCIA];
}
