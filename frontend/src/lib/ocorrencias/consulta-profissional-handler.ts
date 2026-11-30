import "server-only";

import { COOKIE_SESSAO, lerCookie, lerMarcadorPerfil } from "../autenticacao/cookies";
import type { RenovadorTokens } from "../autenticacao/renovacao";
import { respostaErro, respostaJson } from "../autenticacao/respostas";
import type { ServicoSessoes, SessaoProfissional } from "../autenticacao/sessao";
import { CorpoIlegivelError, lerTextoLimitado } from "./leitura-limitada";
import { UUID, ehInstanteValido, resolverDestino } from "./registro-handler";
import { ehStatusOcorrenciaProfissional, type PaginaOcorrenciasProfissional, type ResumoOcorrenciaProfissional } from "./tipos";

const LIMITE_CORPO_BYTES = 64 * 1024;
const CABECALHO_CSRF = "x-csrf-token";
const PARAMETROS_PAGINACAO = ["page", "size"] as const;
const TAMANHO_MINIMO_PAGINA = 1;
const TAMANHO_MAXIMO_PAGINA = 50;
const DESLOCAMENTO_MAXIMO = 2_147_483_647;
const CODIGOS_PAGINACAO_DA_API: ReadonlySet<unknown> = new Set([
  "PAGE_NEGATIVA",
  "SIZE_FORA_DO_INTERVALO",
  "OFFSET_NAO_SUPORTADO",
  "PARAMETRO_INVALIDO",
]);

type ParametroPaginacao = (typeof PARAMETROS_PAGINACAO)[number];

type CodigoErroConsulta =
  | "ACESSO_NEGADO"
  | "CONSULTA_NAO_CONFIGURADA"
  | "SERVICO_INDISPONIVEL"
  | "TEMPO_ESGOTADO"
  | "FALHA_DE_COMUNICACAO"
  | "RESPOSTA_INVALIDA";

const ERROS: Record<CodigoErroConsulta, { status: number; mensagem: string }> = {
  ACESSO_NEGADO: { status: 403, mensagem: "O perfil autenticado não tem permissão para consultar ocorrências." },
  CONSULTA_NAO_CONFIGURADA: { status: 503, mensagem: "A consulta de ocorrências não está configurada." },
  SERVICO_INDISPONIVEL: { status: 503, mensagem: "O serviço de consulta de ocorrências está indisponível." },
  TEMPO_ESGOTADO: { status: 504, mensagem: "O serviço de consulta de ocorrências não respondeu a tempo." },
  FALHA_DE_COMUNICACAO: { status: 502, mensagem: "Não foi possível comunicar com o serviço de consulta de ocorrências." },
  RESPOSTA_INVALIDA: { status: 502, mensagem: "O serviço de consulta de ocorrências respondeu de forma inesperada." },
};

const MENSAGEM_PAGINACAO_INVALIDA = "Os parâmetros de paginação são inválidos.";

type ResumoOcorrencia = ResumoOcorrenciaProfissional;

type PaginaOcorrencias = PaginaOcorrenciasProfissional;

export type DependenciasConsultaProfissional = {
  servico: ServicoSessoes;
  renovador: RenovadorTokens;
  obterOrigem: () => string | undefined;
  timeoutMs: number;
};

function erro(codigo: CodigoErroConsulta): Response {
  const { status, mensagem } = ERROS[codigo];
  return respostaJson(status, { codigo, mensagem });
}

function erroPaginacao(codigo: string, campo: ParametroPaginacao): Response {
  return respostaJson(400, { codigo, campo, mensagem: MENSAGEM_PAGINACAO_INVALIDA });
}

function sessaoEncerradaDuranteConsulta(): Response {
  return respostaErro("SESSAO_AUSENTE");
}

function paginacaoEncaminhada(url: URL): URLSearchParams {
  const encaminhados = new URLSearchParams();
  for (const nome of PARAMETROS_PAGINACAO) {
    const primeiro = url.searchParams.get(nome);
    if (primeiro !== null && primeiro !== "") {
      encaminhados.set(nome, primeiro);
    }
  }
  return encaminhados;
}

function ehObjeto(valor: unknown): valor is Record<string, unknown> {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

function inteiroNaoNegativo(valor: unknown): valor is number {
  return typeof valor === "number" && Number.isSafeInteger(valor) && valor >= 0;
}

function quantidadeDePaginas(totalElementos: number, size: number): number {
  const resto = totalElementos % size;
  return (totalElementos - resto) / size + (resto > 0 ? 1 : 0);
}

function parseJson(texto: string): unknown {
  try {
    return JSON.parse(texto) as unknown;
  } catch {
    return undefined;
  }
}

function resumoValido(valor: unknown): ResumoOcorrencia | undefined {
  if (!ehObjeto(valor)) {
    return undefined;
  }
  const { id, status, registradaEm } = valor;
  if (typeof id === "string" && UUID.test(id) && ehStatusOcorrenciaProfissional(status) && typeof registradaEm === "string" && ehInstanteValido(registradaEm)) {
    return { id, status, registradaEm };
  }
  return undefined;
}

function paginaValida(valor: unknown): PaginaOcorrencias | undefined {
  if (!ehObjeto(valor) || !Array.isArray(valor.itens)) {
    return undefined;
  }
  const { page, size, totalElementos, totalPaginas } = valor;
  if (
    !inteiroNaoNegativo(page) ||
    !inteiroNaoNegativo(size) ||
    size < TAMANHO_MINIMO_PAGINA ||
    size > TAMANHO_MAXIMO_PAGINA ||
    page * size > DESLOCAMENTO_MAXIMO ||
    !inteiroNaoNegativo(totalElementos) ||
    !inteiroNaoNegativo(totalPaginas) ||
    totalPaginas !== quantidadeDePaginas(totalElementos, size) ||
    valor.itens.length > size
  ) {
    return undefined;
  }
  const itens: ResumoOcorrencia[] = [];
  for (const item of valor.itens) {
    const resumo = resumoValido(item);
    if (resumo === undefined) {
      return undefined;
    }
    itens.push(resumo);
  }
  return { itens, page, size, totalElementos, totalPaginas };
}

function rejeicaoDePaginacao(valor: unknown): Response | undefined {
  if (
    ehObjeto(valor) &&
    (valor.campo === "page" || valor.campo === "size") &&
    typeof valor.codigo === "string" &&
    CODIGOS_PAGINACAO_DA_API.has(valor.codigo)
  ) {
    return erroPaginacao(valor.codigo, valor.campo);
  }
  return undefined;
}

export function criarConsultaOcorrenciasProfissionalHandler(
  dependencias: DependenciasConsultaProfissional,
): (request: Request) => Promise<Response> {
  const { servico, renovador } = dependencias;

  async function traduzirResposta(resposta: Response, identificador: string): Promise<Response> {
    if (resposta.status === 200) {
      const pagina = paginaValida(parseJson(await lerTextoLimitado(resposta.body, LIMITE_CORPO_BYTES)));
      return pagina === undefined ? erro("RESPOSTA_INVALIDA") : respostaJson(200, pagina);
    }
    if (resposta.status === 400) {
      const rejeicao = rejeicaoDePaginacao(parseJson(await lerTextoLimitado(resposta.body, LIMITE_CORPO_BYTES)));
      return rejeicao ?? erro("RESPOSTA_INVALIDA");
    }

    await resposta.body?.cancel().catch(() => undefined);
    if (resposta.status === 401) {
      servico.invalidarSessao(identificador);
      return sessaoEncerradaDuranteConsulta();
    }
    if (resposta.status === 403) {
      return erro("ACESSO_NEGADO");
    }
    return erro(resposta.status === 503 ? "SERVICO_INDISPONIVEL" : "FALHA_DE_COMUNICACAO");
  }

  async function consultar(request: Request): Promise<Response> {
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
    return consultarAutorizada(request, autorizacao.identificador, autorizacao.sessao);
  }

  async function consultarAutorizada(
    request: Request,
    identificador: string,
    sessao: SessaoProfissional,
  ): Promise<Response> {
    const vigente = () => servico.autoridadeVigente(identificador, sessao);
    const destino = resolverDestino(dependencias.obterOrigem());
    if (destino === undefined) {
      return erro("CONSULTA_NAO_CONFIGURADA");
    }
    destino.search = paginacaoEncaminhada(new URL(request.url)).toString();

    const acesso = await renovador.obterAccessToken(identificador);
    switch (acesso.situacao) {
      case "SESSAO_ENCERRADA":
        return sessaoEncerradaDuranteConsulta();
      case "SERVICO_NAO_CONFIGURADO":
        return respostaErro("SERVICO_NAO_CONFIGURADO");
      case "PROVEDOR_INDISPONIVEL":
        return respostaErro("PROVEDOR_INDISPONIVEL");
    }
    if (!vigente()) {
      return sessaoEncerradaDuranteConsulta();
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
        headers: { Accept: "application/json", Authorization: `Bearer ${acesso.accessToken}` },
        cache: "no-store",
        credentials: "omit",
        redirect: "error",
        signal: controlador.signal,
      });
      const traduzida = await traduzirResposta(resposta, identificador);
      return vigente() ? traduzida : sessaoEncerradaDuranteConsulta();
    } catch (falha) {
      if (expirou) {
        return erro("TEMPO_ESGOTADO");
      }
      return erro(falha instanceof CorpoIlegivelError ? "RESPOSTA_INVALIDA" : "FALHA_DE_COMUNICACAO");
    } finally {
      clearTimeout(temporizador);
    }
  }

  return async (request) => {
    try {
      return await consultar(request);
    } catch {
      return respostaErro("ERRO_INTERNO");
    }
  };
}
