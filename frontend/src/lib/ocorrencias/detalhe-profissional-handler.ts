import "server-only";

import { Buffer } from "node:buffer";

import { COOKIE_SESSAO, lerCookie, lerMarcadorPerfil } from "../autenticacao/cookies";
import type { RenovadorTokens } from "../autenticacao/renovacao";
import { respostaErro, respostaJson } from "../autenticacao/respostas";
import type { ServicoSessoes, SessaoProfissional } from "../autenticacao/sessao";
import { CorpoIlegivelError, lerTextoLimitado } from "./leitura-limitada";
import { UUID, ehInstanteValido, resolverDestino } from "./registro-handler";
import {
  CABECALHO_INCLUIR_AVALIACAO,
  VALOR_INCLUIR_AVALIACAO,
  avaliacaoRegistradaDe,
  ehStatusOcorrenciaProfissional,
  type ConsultaDetalheOcorrenciaProfissional,
  type DetalheOcorrenciaProfissional,
  type LocalizacaoOcorrenciaProfissional,
} from "./tipos";

const LIMITE_CORPO_BYTES = 64 * 1024;
const CABECALHO_CSRF = "x-csrf-token";
const TAMANHO_MAXIMO_DESCRICAO = 4000;
const TAMANHO_MAXIMO_ENDERECO = 500;
const LATITUDE_MAXIMA = 90;
const LONGITUDE_MAXIMA = 180;
const TELEFONE_E164 = /^\+[1-9][0-9]{1,14}$/;
const CONTEUDO_ALEM_DE_ESPACOS = /[^ ]/;
const SEGMENTO_BASE64URL = /^[A-Za-z0-9_-]+$/;
const CLIENT_DA_API = "pre-hospitalar-api";
const PAPEL_AVALIADOR = "REGULADOR";

type CodigoErroDetalhe =
  | "ACESSO_NEGADO"
  | "OCORRENCIA_NAO_ENCONTRADA"
  | "CONSULTA_NAO_CONFIGURADA"
  | "SERVICO_INDISPONIVEL"
  | "TEMPO_ESGOTADO"
  | "FALHA_DE_COMUNICACAO"
  | "RESPOSTA_INVALIDA";

const ERROS: Record<CodigoErroDetalhe, { status: number; mensagem: string }> = {
  ACESSO_NEGADO: { status: 403, mensagem: "O perfil autenticado não tem permissão para consultar ocorrências." },
  OCORRENCIA_NAO_ENCONTRADA: { status: 404, mensagem: "A ocorrência não foi encontrada." },
  CONSULTA_NAO_CONFIGURADA: { status: 503, mensagem: "A consulta de ocorrências não está configurada." },
  SERVICO_INDISPONIVEL: { status: 503, mensagem: "O serviço de consulta de ocorrências está indisponível." },
  TEMPO_ESGOTADO: { status: 504, mensagem: "O serviço de consulta de ocorrências não respondeu a tempo." },
  FALHA_DE_COMUNICACAO: { status: 502, mensagem: "Não foi possível comunicar com o serviço de consulta de ocorrências." },
  RESPOSTA_INVALIDA: { status: 502, mensagem: "O serviço de consulta de ocorrências respondeu de forma inesperada." },
};

const MENSAGEM_IDENTIFICADOR_INVALIDO = "O identificador da ocorrência é inválido.";

export type DependenciasDetalheProfissional = {
  servico: ServicoSessoes;
  renovador: RenovadorTokens;
  obterOrigem: () => string | undefined;
  timeoutMs: number;
};

export type ContextoRotaDetalhe = {
  params: Promise<{ id: string }>;
};

function erro(codigo: CodigoErroDetalhe): Response {
  const { status, mensagem } = ERROS[codigo];
  return respostaJson(status, { codigo, mensagem });
}

function erroIdentificador(): Response {
  return respostaJson(400, { codigo: "PARAMETRO_INVALIDO", campo: "id", mensagem: MENSAGEM_IDENTIFICADOR_INVALIDO });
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

function textoPersistidoValido(valor: unknown, tamanhoMaximo: number): valor is string {
  if (typeof valor !== "string" || !CONTEUDO_ALEM_DE_ESPACOS.test(valor) || valor.includes("\u0000")) {
    return false;
  }
  return [...valor].length <= tamanhoMaximo;
}

function coordenadaValida(valor: unknown, limite: number): valor is number {
  return typeof valor === "number" && Number.isFinite(valor) && valor >= -limite && valor <= limite;
}

function localizacaoValida(valor: unknown): LocalizacaoOcorrenciaProfissional | undefined {
  if (!ehObjeto(valor)) {
    return undefined;
  }
  const { latitude, longitude, enderecoInformado } = valor;
  const semCoordenadas = latitude === null && longitude === null;
  const coordenadasValidas = coordenadaValida(latitude, LATITUDE_MAXIMA) && coordenadaValida(longitude, LONGITUDE_MAXIMA);
  if (!semCoordenadas && !coordenadasValidas) {
    return undefined;
  }
  if (enderecoInformado !== null && !textoPersistidoValido(enderecoInformado, TAMANHO_MAXIMO_ENDERECO)) {
    return undefined;
  }
  if (semCoordenadas && enderecoInformado === null) {
    return undefined;
  }
  return {
    latitude: semCoordenadas ? null : (latitude as number),
    longitude: semCoordenadas ? null : (longitude as number),
    enderecoInformado,
  };
}

function detalheValido(
  valor: unknown,
  idSolicitado: string,
  incluirAvaliacao: boolean,
): DetalheOcorrenciaProfissional | undefined {
  if (!ehObjeto(valor)) {
    return undefined;
  }
  const { id, status, registradaEm, descricao, telefoneContato } = valor;
  if (
    typeof id !== "string" ||
    !UUID.test(id) ||
    id.toLowerCase() !== idSolicitado.toLowerCase() ||
    !ehStatusOcorrenciaProfissional(status) ||
    typeof registradaEm !== "string" ||
    !ehInstanteValido(registradaEm) ||
    !textoPersistidoValido(descricao, TAMANHO_MAXIMO_DESCRICAO) ||
    typeof telefoneContato !== "string" ||
    !TELEFONE_E164.test(telefoneContato)
  ) {
    return undefined;
  }
  const localizacao = localizacaoValida(valor.localizacao);
  if (localizacao === undefined) {
    return undefined;
  }
  const detalhe: DetalheOcorrenciaProfissional = { id, status, registradaEm, descricao, telefoneContato, localizacao };
  if (!incluirAvaliacao) {
    return detalhe;
  }
  const registrada = avaliacaoRegistradaDe(valor, status);
  if (!registrada.valida) {
    return undefined;
  }
  return registrada.avaliacao === undefined ? detalhe : { ...detalhe, avaliacao: registrada.avaliacao };
}

function claimsDoAccessToken(accessToken: string): unknown {
  const partes = accessToken.split(".");
  const payload = partes[1];
  if (partes.length !== 3 || payload === undefined || !SEGMENTO_BASE64URL.test(payload)) {
    return undefined;
  }
  try {
    const texto = new TextDecoder("utf-8", { fatal: true }).decode(Buffer.from(payload, "base64url"));
    return JSON.parse(texto) as unknown;
  } catch {
    return undefined;
  }
}

export function possuiPapelReguladorNoClientDaApi(accessToken: string): boolean {
  const claims = claimsDoAccessToken(accessToken);
  const papeis = propriedade(propriedade(propriedade(claims, "resource_access"), CLIENT_DA_API), "roles");
  return (
    Array.isArray(papeis) &&
    papeis.every((papel) => typeof papel === "string") &&
    papeis.includes(PAPEL_AVALIADOR)
  );
}

export function criarDetalheOcorrenciaProfissionalHandler(
  dependencias: DependenciasDetalheProfissional,
): (request: Request, contexto: ContextoRotaDetalhe) => Promise<Response> {
  const { servico, renovador } = dependencias;

  async function traduzirResposta(
    resposta: Response,
    identificador: string,
    idSolicitado: string,
    accessToken: string,
    incluirAvaliacao: boolean,
  ): Promise<Response> {
    if (resposta.status === 200) {
      const ocorrencia = detalheValido(
        parseJson(await lerTextoLimitado(resposta.body, LIMITE_CORPO_BYTES)),
        idSolicitado,
        incluirAvaliacao,
      );
      if (ocorrencia === undefined) {
        return erro("RESPOSTA_INVALIDA");
      }
      const corpo: ConsultaDetalheOcorrenciaProfissional = {
        ocorrencia,
        podeAvaliar: ocorrencia.status === "RECEBIDA" && possuiPapelReguladorNoClientDaApi(accessToken),
      };
      return respostaJson(200, corpo);
    }
    if (resposta.status === 404) {
      const corpo = parseJson(await lerTextoLimitado(resposta.body, LIMITE_CORPO_BYTES));
      return erro(propriedade(corpo, "codigo") === "OCORRENCIA_NAO_ENCONTRADA" ? "OCORRENCIA_NAO_ENCONTRADA" : "RESPOSTA_INVALIDA");
    }

    await resposta.body?.cancel().catch(() => undefined);
    if (resposta.status === 401) {
      servico.invalidarSessao(identificador);
      return respostaErro("SESSAO_AUSENTE");
    }
    if (resposta.status === 403) {
      return erro("ACESSO_NEGADO");
    }
    if (resposta.status === 400) {
      return erro("RESPOSTA_INVALIDA");
    }
    return erro(resposta.status === 503 ? "SERVICO_INDISPONIVEL" : "FALHA_DE_COMUNICACAO");
  }

  async function consultar(request: Request, contexto: ContextoRotaDetalhe): Promise<Response> {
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
        return respostaErro("VINCULO_SESSAO_INVALIDO");
    }
    return consultarAutorizada(request, contexto, autorizacao.identificador, autorizacao.sessao);
  }

  async function consultarAutorizada(
    request: Request,
    contexto: ContextoRotaDetalhe,
    identificador: string,
    sessao: SessaoProfissional,
  ): Promise<Response> {
    const vigente = () => servico.autoridadeVigente(identificador, sessao);
    const { id } = await contexto.params;
    if (typeof id !== "string" || !UUID.test(id)) {
      return erroIdentificador();
    }

    const incluirAvaliacao = request.headers.get(CABECALHO_INCLUIR_AVALIACAO) === VALOR_INCLUIR_AVALIACAO;
    const destino = resolverDestino(dependencias.obterOrigem());
    if (destino === undefined) {
      return erro("CONSULTA_NAO_CONFIGURADA");
    }
    destino.pathname = `${destino.pathname}/${id}`;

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
      const resposta = await fetch(destino, {
        method: "GET",
        headers: {
          Accept: "application/json",
          Authorization: `Bearer ${acesso.accessToken}`,
          ...(incluirAvaliacao ? { [CABECALHO_INCLUIR_AVALIACAO]: VALOR_INCLUIR_AVALIACAO } : {}),
        },
        cache: "no-store",
        credentials: "omit",
        redirect: "error",
        signal: controlador.signal,
      });
      const traduzida = await traduzirResposta(resposta, identificador, id, acesso.accessToken, incluirAvaliacao);
      return vigente() ? traduzida : respostaErro("SESSAO_AUSENTE");
    } catch (falha) {
      if (expirou) {
        return erro("TEMPO_ESGOTADO");
      }
      return erro(falha instanceof CorpoIlegivelError ? "RESPOSTA_INVALIDA" : "FALHA_DE_COMUNICACAO");
    } finally {
      clearTimeout(temporizador);
    }
  }

  return async (request, contexto) => {
    try {
      return await consultar(request, contexto);
    } catch {
      return respostaErro("ERRO_INTERNO");
    }
  };
}
