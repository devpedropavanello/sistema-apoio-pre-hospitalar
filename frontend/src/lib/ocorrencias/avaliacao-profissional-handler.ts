import "server-only";

import type { ConfiguracaoProfissional } from "../autenticacao/configuracao";
import { COOKIE_SESSAO, lerCookie, lerMarcadorPerfil } from "../autenticacao/cookies";
import { validarOrigem } from "../autenticacao/csrf";
import type { RenovadorTokens } from "../autenticacao/renovacao";
import { respostaErro, respostaJson } from "../autenticacao/respostas";
import type { ServicoSessoes } from "../autenticacao/sessao";
import { CorpoIlegivelError, LimiteExcedidoError, lerTextoLimitado } from "./leitura-limitada";
import { ehInstanteAvaliacaoValido } from "./instante-avaliacao";
import { UUID, resolverDestino } from "./registro-handler";
import type { AvaliacaoOcorrenciaConfirmada } from "./tipos";

const CABECALHO_CSRF = "x-csrf-token";
const LIMITE_CORPO_BYTES = 64 * 1024;
const CAMPO_OBSERVACOES = "observacoes";
const INCERTEZA = "A avaliação pode ter sido registrada; consulte a ocorrência antes de tentar novamente.";

type CodigoErroAvaliacao =
  | "PARAMETRO_INVALIDO"
  | "CORPO_INVALIDO"
  | "CORPO_MUITO_GRANDE"
  | "TIPO_DE_CONTEUDO_NAO_SUPORTADO"
  | "AUTENTICACAO_REJEITADA"
  | "ACESSO_NEGADO"
  | "OCORRENCIA_NAO_ENCONTRADA"
  | "OCORRENCIA_JA_AVALIADA"
  | "SERVICO_NAO_CONFIGURADO";

type CodigoErroIncerto =
  | "SESSAO_ALTERADA"
  | "ERRO_INTERNO"
  | "FALHA_DE_COMUNICACAO"
  | "RESPOSTA_INVALIDA"
  | "SERVICO_INDISPONIVEL"
  | "TEMPO_ESGOTADO";

type CodigoRejeicaoObservacoes = "OBRIGATORIO" | "TAMANHO_EXCEDIDO" | "FORMATO_INVALIDO";

const ERROS: Record<CodigoErroAvaliacao, { status: number; mensagem: string }> = {
  PARAMETRO_INVALIDO: { status: 400, mensagem: "O identificador da ocorrência é inválido." },
  CORPO_INVALIDO: { status: 400, mensagem: "O corpo da requisição é inválido ou incompatível com o contrato." },
  CORPO_MUITO_GRANDE: { status: 413, mensagem: "O corpo da requisição excede o tamanho permitido." },
  TIPO_DE_CONTEUDO_NAO_SUPORTADO: { status: 415, mensagem: "O Content-Type deve ser application/json." },
  AUTENTICACAO_REJEITADA: {
    status: 401,
    mensagem: "O serviço de ocorrências rejeitou a credencial da sessão; a avaliação não foi registrada.",
  },
  ACESSO_NEGADO: { status: 403, mensagem: "O perfil autenticado não tem permissão para avaliar ocorrências." },
  OCORRENCIA_NAO_ENCONTRADA: { status: 404, mensagem: "A ocorrência não foi encontrada." },
  OCORRENCIA_JA_AVALIADA: { status: 409, mensagem: "A ocorrência já foi avaliada." },
  SERVICO_NAO_CONFIGURADO: { status: 503, mensagem: "A avaliação de ocorrências não está configurada." },
};

const ERROS_INCERTOS: Record<CodigoErroIncerto, { status: number; mensagem: string }> = {
  SESSAO_ALTERADA: {
    status: 409,
    mensagem: `A sessão profissional que enviou a avaliação perdeu a vigência antes da confirmação. ${INCERTEZA}`,
  },
  ERRO_INTERNO: { status: 500, mensagem: `Não foi possível processar a resposta da avaliação. ${INCERTEZA}` },
  FALHA_DE_COMUNICACAO: {
    status: 502,
    mensagem: `Não foi possível confirmar a avaliação com o serviço de ocorrências. ${INCERTEZA}`,
  },
  RESPOSTA_INVALIDA: {
    status: 502,
    mensagem: `O serviço de ocorrências respondeu de forma inesperada e a avaliação não pôde ser confirmada. ${INCERTEZA}`,
  },
  SERVICO_INDISPONIVEL: {
    status: 503,
    mensagem: `O serviço de ocorrências informou indisponibilidade e a avaliação não pôde ser confirmada. ${INCERTEZA}`,
  },
  TEMPO_ESGOTADO: {
    status: 504,
    mensagem: `O serviço de ocorrências não confirmou a avaliação dentro do tempo limite. ${INCERTEZA}`,
  },
};

const REJEICOES_OBSERVACOES: Record<CodigoRejeicaoObservacoes, string> = {
  OBRIGATORIO: "As observações são obrigatórias.",
  TAMANHO_EXCEDIDO: "As observações excedem o tamanho máximo permitido.",
  FORMATO_INVALIDO: "As observações contêm caracteres não permitidos.",
};

export type DependenciasAvaliacaoProfissional = {
  servico: ServicoSessoes;
  renovador: RenovadorTokens;
  obterConfiguracao: () => ConfiguracaoProfissional;
  obterOrigem: () => string | undefined;
  timeoutMs: number;
};

export type ContextoRotaAvaliacao = {
  params: Promise<{ id: string }>;
};

type LeituraObservacoes = { observacoes: string } | { rejeicao: Response };

function erro(codigo: CodigoErroAvaliacao): Response {
  const { status, mensagem } = ERROS[codigo];
  if (codigo === "PARAMETRO_INVALIDO") {
    return respostaJson(status, { codigo, campo: "id", mensagem });
  }
  if (codigo === "AUTENTICACAO_REJEITADA") {
    return respostaJson(status, { autenticado: false, codigo, mensagem });
  }
  return respostaJson(status, { codigo, mensagem });
}

function erroIncerto(codigo: CodigoErroIncerto): Response {
  const { status, mensagem } = ERROS_INCERTOS[codigo];
  return respostaJson(status, { codigo, mensagem, avaliacaoIncerta: true });
}

function rejeicaoObservacoes(codigo: CodigoRejeicaoObservacoes): Response {
  return respostaJson(422, { codigo, campo: CAMPO_OBSERVACOES, mensagem: REJEICOES_OBSERVACOES[codigo] });
}

function ehCodigoRejeicaoObservacoes(valor: unknown): valor is CodigoRejeicaoObservacoes {
  return typeof valor === "string" && Object.hasOwn(REJEICOES_OBSERVACOES, valor);
}

function ehObjeto(valor: unknown): valor is Record<string, unknown> {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

function propriedade(valor: unknown, nome: string): unknown {
  return ehObjeto(valor) && Object.hasOwn(valor, nome) ? valor[nome] : undefined;
}

function parseJson(texto: string): unknown {
  try {
    return JSON.parse(texto) as unknown;
  } catch {
    return undefined;
  }
}

function ehJson(request: Request): boolean {
  const tipo = request.headers.get("content-type")?.split(";")[0]?.trim().toLowerCase();
  return tipo === "application/json";
}

async function lerObservacoes(request: Request): Promise<LeituraObservacoes> {
  if (!ehJson(request)) {
    return { rejeicao: erro("TIPO_DE_CONTEUDO_NAO_SUPORTADO") };
  }
  let texto: string;
  try {
    texto = await lerTextoLimitado(request.body, LIMITE_CORPO_BYTES);
  } catch (falha) {
    return { rejeicao: erro(falha instanceof LimiteExcedidoError ? "CORPO_MUITO_GRANDE" : "CORPO_INVALIDO") };
  }
  const corpo = parseJson(texto);
  if (!ehObjeto(corpo) || Object.keys(corpo).some((chave) => chave !== CAMPO_OBSERVACOES)) {
    return { rejeicao: erro("CORPO_INVALIDO") };
  }
  const observacoes = propriedade(corpo, CAMPO_OBSERVACOES);
  if (observacoes === undefined || observacoes === null) {
    return { rejeicao: rejeicaoObservacoes("OBRIGATORIO") };
  }
  if (typeof observacoes !== "string") {
    return { rejeicao: erro("CORPO_INVALIDO") };
  }
  return { observacoes };
}

function confirmacaoValida(valor: unknown, idSolicitado: string): AvaliacaoOcorrenciaConfirmada | undefined {
  if (!ehObjeto(valor)) {
    return undefined;
  }
  const { id, status, avaliadaEm } = valor;
  if (
    typeof id !== "string" ||
    !UUID.test(id) ||
    id.toLowerCase() !== idSolicitado.toLowerCase() ||
    status !== "AVALIADA" ||
    !ehInstanteAvaliacaoValido(avaliadaEm)
  ) {
    return undefined;
  }
  return { id, status, avaliadaEm };
}

export function criarAvaliacaoOcorrenciaProfissionalHandler(
  dependencias: DependenciasAvaliacaoProfissional,
): (request: Request, contexto: ContextoRotaAvaliacao) => Promise<Response> {
  const { servico, renovador } = dependencias;

  function lerConfiguracao(): ConfiguracaoProfissional | undefined {
    try {
      return dependencias.obterConfiguracao();
    } catch {
      return undefined;
    }
  }

  async function traduzirResposta(
    resposta: Response,
    identificador: string,
    idSolicitado: string,
    vigente: () => boolean,
  ): Promise<Response> {
    if (resposta.status === 200) {
      const confirmacao = confirmacaoValida(
        parseJson(await lerTextoLimitado(resposta.body, LIMITE_CORPO_BYTES)),
        idSolicitado,
      );
      if (!vigente()) {
        return erroIncerto("SESSAO_ALTERADA");
      }
      return confirmacao === undefined ? erroIncerto("RESPOSTA_INVALIDA") : respostaJson(200, confirmacao);
    }
    if (resposta.status === 404 || resposta.status === 409 || resposta.status === 422) {
      const corpo = parseJson(await lerTextoLimitado(resposta.body, LIMITE_CORPO_BYTES));
      if (!vigente()) {
        return erroIncerto("SESSAO_ALTERADA");
      }
      const codigo = propriedade(corpo, "codigo");
      if (resposta.status === 404 && codigo === "OCORRENCIA_NAO_ENCONTRADA") {
        return erro("OCORRENCIA_NAO_ENCONTRADA");
      }
      if (resposta.status === 409 && codigo === "OCORRENCIA_JA_AVALIADA") {
        return erro("OCORRENCIA_JA_AVALIADA");
      }
      if (
        resposta.status === 422 &&
        propriedade(corpo, "campo") === CAMPO_OBSERVACOES &&
        ehCodigoRejeicaoObservacoes(codigo)
      ) {
        return rejeicaoObservacoes(codigo);
      }
      return erroIncerto("RESPOSTA_INVALIDA");
    }

    await resposta.body?.cancel().catch(() => undefined);
    if (!vigente()) {
      return erroIncerto("SESSAO_ALTERADA");
    }
    if (resposta.status === 401) {
      servico.invalidarSessao(identificador);
      return erro("AUTENTICACAO_REJEITADA");
    }
    if (resposta.status === 403) {
      return erro("ACESSO_NEGADO");
    }
    if (resposta.status === 400) {
      return erroIncerto("RESPOSTA_INVALIDA");
    }
    return erroIncerto(resposta.status === 503 ? "SERVICO_INDISPONIVEL" : "FALHA_DE_COMUNICACAO");
  }

  async function avaliar(
    request: Request,
    contexto: ContextoRotaAvaliacao,
    registrarEnvio: (vigente: () => boolean) => void,
  ): Promise<Response> {
    const configuracao = lerConfiguracao();
    if (configuracao === undefined) {
      return respostaErro("SERVICO_NAO_CONFIGURADO");
    }
    const destino = resolverDestino(dependencias.obterOrigem());
    if (destino === undefined) {
      return erro("SERVICO_NAO_CONFIGURADO");
    }
    if (!validarOrigem(request, configuracao.origemPublica).valido) {
      return respostaErro("CSRF_INVALIDO");
    }

    const autorizacao = servico.autorizarComVinculo(
      lerCookie(request, COOKIE_SESSAO),
      lerMarcadorPerfil(request),
      request.headers.get(CABECALHO_CSRF),
      true,
    );
    switch (autorizacao.tipo) {
      case "ausente":
        return respostaErro("SESSAO_AUSENTE");
      case "vinculo-invalido":
        return respostaErro("CSRF_INVALIDO");
    }
    const { identificador, sessao } = autorizacao;
    const vigente = () => servico.autoridadeVigente(identificador, sessao);

    const { id } = await contexto.params;
    if (typeof id !== "string" || !UUID.test(id)) {
      return erro("PARAMETRO_INVALIDO");
    }
    destino.pathname = `${destino.pathname}/${id}/avaliacao`;

    const leitura = await lerObservacoes(request);
    if (!vigente()) {
      return respostaErro("SESSAO_AUSENTE");
    }
    if ("rejeicao" in leitura) {
      return leitura.rejeicao;
    }

    const acesso = await renovador.obterAccessToken(identificador);
    switch (acesso.situacao) {
      case "SESSAO_ENCERRADA":
        return respostaErro("SESSAO_AUSENTE");
      case "SERVICO_NAO_CONFIGURADO":
        return respostaErro("SERVICO_NAO_CONFIGURADO");
      case "PROVEDOR_INDISPONIVEL":
        return respostaErro("PROVEDOR_INDISPONIVEL");
    }
    if (!vigente()) {
      return respostaErro("SESSAO_AUSENTE");
    }

    const controlador = new AbortController();
    let expirou = false;
    const temporizador = setTimeout(() => {
      expirou = true;
      controlador.abort();
    }, dependencias.timeoutMs);

    try {
      registrarEnvio(vigente);
      const resposta = await fetch(destino, {
        method: "POST",
        headers: {
          Accept: "application/json",
          "Content-Type": "application/json",
          Authorization: `Bearer ${acesso.accessToken}`,
        },
        body: JSON.stringify({ observacoes: leitura.observacoes }),
        cache: "no-store",
        credentials: "omit",
        redirect: "error",
        signal: controlador.signal,
      });
      return await traduzirResposta(resposta, identificador, id, vigente);
    } catch (falha) {
      if (!vigente()) {
        return erroIncerto("SESSAO_ALTERADA");
      }
      if (expirou) {
        return erroIncerto("TEMPO_ESGOTADO");
      }
      if (falha instanceof CorpoIlegivelError) {
        return erroIncerto("RESPOSTA_INVALIDA");
      }
      if (falha instanceof TypeError) {
        return erroIncerto("FALHA_DE_COMUNICACAO");
      }
      throw falha;
    } finally {
      clearTimeout(temporizador);
    }
  }

  return async (request, contexto) => {
    let vigenteNoEnvio: (() => boolean) | undefined;
    try {
      return await avaliar(request, contexto, (vigente) => {
        vigenteNoEnvio = vigente;
      });
    } catch {
      if (vigenteNoEnvio === undefined) {
        return respostaErro("ERRO_INTERNO");
      }
      return erroIncerto(vigenteNoEnvio() ? "ERRO_INTERNO" : "SESSAO_ALTERADA");
    }
  };
}
