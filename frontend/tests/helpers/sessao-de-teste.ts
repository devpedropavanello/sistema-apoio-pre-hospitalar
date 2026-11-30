import { randomBytes } from "node:crypto";

import type {
  DadosSessaoProfissional,
  DadosTransacaoAutorizacao,
  ServicoSessoes,
  TransacaoAutorizacao,
} from "../../src/lib/autenticacao/sessao";

const NOME_COOKIE_PERFIL = "__Host-aph-perfil";
const NOME_COOKIE_SESSAO = "__Host-aph-sessao";

const DADOS_TRANSACAO_PADRAO: DadosTransacaoAutorizacao = {
  state: "state-sintetico",
  nonce: "nonce-sintetico",
  codeVerifier: "verificador-sintetico",
  iniciadaEm: 0,
};

const vinculosPorCookie = new Map<string, string>();

export function marcadorDeTeste(): string {
  return randomBytes(32).toString("base64url");
}

export function vinculoRegistrado(cookie: string | undefined): string | undefined {
  return cookie === undefined ? undefined : vinculosPorCookie.get(cookie);
}

export function iniciarTransacaoDeTeste(
  servico: ServicoSessoes,
  dados: Partial<DadosTransacaoAutorizacao> = {},
  marcador: string = marcadorDeTeste(),
) {
  const preparado = servico.iniciarContexto(marcador);
  const contexto = servico.obterContexto(preparado.identificador, marcador);
  if (contexto === undefined) {
    throw new Error("Contexto de teste não preparado.");
  }
  const aceite = servico.aceitarLogin({
    identificadorContexto: preparado.identificador,
    contexto,
    marcador,
    identificadorSessao: undefined,
    dados: { ...DADOS_TRANSACAO_PADRAO, ...dados },
  });
  if (aceite.tipo !== "aceito") {
    throw new Error(`Login de teste não aceito: ${aceite.tipo}.`);
  }
  return { identificador: aceite.identificador, marcador };
}

export function reivindicarTransacaoDeTeste(
  servico: ServicoSessoes,
  identificador: string,
  marcador: string,
): TransacaoAutorizacao {
  const transacao = servico.reivindicarTransacao(identificador, marcador);
  if (transacao === undefined) {
    throw new Error("Transação de teste não reivindicada.");
  }
  return transacao;
}

export function criarSessaoDeTeste(
  servico: ServicoSessoes,
  dados: DadosSessaoProfissional,
  marcador: string = marcadorDeTeste(),
) {
  const transacao = iniciarTransacaoDeTeste(servico, {}, marcador);
  const reivindicada = reivindicarTransacaoDeTeste(servico, transacao.identificador, marcador);
  const instalacao = servico.instalarSessao(transacao.identificador, reivindicada, dados);
  if (instalacao.tipo !== "instalada") {
    throw new Error(`Sessão de teste não instalada: ${instalacao.tipo}.`);
  }
  const cookie = `${NOME_COOKIE_PERFIL}=${marcador}; ${NOME_COOKIE_SESSAO}=${instalacao.identificador}`;
  vinculosPorCookie.set(cookie, instalacao.csrfToken);
  return { identificador: instalacao.identificador, csrfToken: instalacao.csrfToken, marcador, cookie };
}

export function comVinculo(headers: Record<string, string>): Record<string, string> {
  const vinculo = vinculoRegistrado(headers.cookie);
  const informado = Object.keys(headers).some((nome) => nome.toLowerCase() === "x-csrf-token");
  return vinculo === undefined || informado ? headers : { ...headers, "x-csrf-token": vinculo };
}
