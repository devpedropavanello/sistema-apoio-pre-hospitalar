import { ehInstanteAvaliacaoValido } from "../../lib/ocorrencias/instante-avaliacao";
import {
  CABECALHO_INCLUIR_AVALIACAO,
  VALOR_INCLUIR_AVALIACAO,
  avaliacaoRegistradaDe,
  ehStatusOcorrenciaProfissional,
  type AvaliacaoOcorrenciaConfirmada,
  type ConsultaDetalheOcorrenciaProfissional,
  type DetalheOcorrenciaProfissional,
  type LocalizacaoOcorrenciaProfissional,
  type PaginaOcorrenciasProfissional,
  type ResumoOcorrenciaProfissional,
} from "../../lib/ocorrencias/tipos";

export const TAMANHO_PAGINA = 20;
export const PAGINA_MAXIMA = Math.floor(2_147_483_647 / TAMANHO_PAGINA);
export const TEMPO_LIMITE_MS = 20_000;

const ROTA_PREPARACAO_LOGIN = "/api/profissional/auth/csrf?finalidade=login";
const ROTA_SESSAO = "/api/profissional/auth/sessao";
const ROTA_LOGOUT = "/api/profissional/auth/logout";
const ROTA_OCORRENCIAS = "/api/profissional/ocorrencias";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export type ResultadoSessao =
  | { tipo: "autenticada"; csrfToken: string }
  | { tipo: "ausente" }
  | { tipo: "vinculo-invalido" }
  | { tipo: "indeterminada" };

export type ResultadoPreparacaoLogin =
  | { tipo: "obtido"; token: string }
  | { tipo: "login-em-andamento" }
  | { tipo: "sessao-ja-autenticada" }
  | { tipo: "perfil-nao-preparado" }
  | { tipo: "falha" };

export type MotivoFalhaConsulta =
  | "interna"
  | "comunicacao"
  | "indisponivel"
  | "tempo-esgotado"
  | "rede"
  | "resposta-invalida"
  | "interrompida";

export type ResultadoConsulta =
  | { tipo: "pagina"; pagina: PaginaOcorrenciasProfissional }
  | { tipo: "sessao-ausente" }
  | { tipo: "vinculo-invalido" }
  | { tipo: "acesso-negado" }
  | { tipo: "pagina-invalida" }
  | { tipo: "provedor-indisponivel" }
  | { tipo: "falha"; motivo: MotivoFalhaConsulta };

export type ResultadoDetalhe =
  | { tipo: "detalhe"; consulta: ConsultaDetalheOcorrenciaProfissional }
  | { tipo: "sessao-ausente" }
  | { tipo: "vinculo-invalido" }
  | { tipo: "acesso-negado" }
  | { tipo: "nao-encontrada" }
  | { tipo: "provedor-indisponivel" }
  | { tipo: "falha"; motivo: MotivoFalhaConsulta };

export type CodigoRejeicaoObservacoes = "OBRIGATORIO" | "TAMANHO_EXCEDIDO" | "FORMATO_INVALIDO";

export type MotivoNaoEnvio = "interna" | "nao-configurada" | "provedor-indisponivel";

export type ResultadoAvaliacao =
  | { tipo: "confirmada"; confirmacao: AvaliacaoOcorrenciaConfirmada }
  | { tipo: "observacoes-invalidas"; codigo: CodigoRejeicaoObservacoes }
  | { tipo: "requisicao-invalida" }
  | { tipo: "sessao-ausente" }
  | { tipo: "credencial-rejeitada" }
  | { tipo: "csrf-recusado" }
  | { tipo: "acesso-negado" }
  | { tipo: "nao-encontrada" }
  | { tipo: "ja-avaliada" }
  | { tipo: "nao-enviada"; motivo: MotivoNaoEnvio }
  | { tipo: "sessao-alterada" }
  | { tipo: "incerto" };

export type ResultadoLogout = { tipo: "encerrada" } | { tipo: "sessao-ausente" } | { tipo: "csrf-recusado" } | { tipo: "indeterminado" };

type FalhaDeExecucao = "tempo-esgotado" | "rede" | "interrompida";

type Execucao<T> = { concluida: true; valor: T } | { concluida: false; falha: FalhaDeExecucao };

type RespostaLida = { status: number; corpo: unknown };

function aguardarComSinal<T>(promessa: Promise<T>, sinal: AbortSignal): Promise<T> {
  return new Promise<T>((resolver, rejeitar) => {
    if (sinal.aborted) {
      rejeitar(sinal.reason);
      return;
    }
    const aoAbortar = () => rejeitar(sinal.reason);
    sinal.addEventListener("abort", aoAbortar, { once: true });
    promessa.then(
      (valor) => {
        sinal.removeEventListener("abort", aoAbortar);
        resolver(valor);
      },
      (erro: unknown) => {
        sinal.removeEventListener("abort", aoAbortar);
        rejeitar(erro);
      },
    );
  });
}

async function executar<T>(sinal: AbortSignal, operacao: (sinalInterno: AbortSignal) => Promise<T>): Promise<Execucao<T>> {
  const controlador = new AbortController();
  let esgotado = false;
  if (sinal.aborted) {
    return { concluida: false, falha: "interrompida" };
  }
  const temporizador = setTimeout(() => {
    esgotado = true;
    controlador.abort();
  }, TEMPO_LIMITE_MS);
  const repassarAborto = () => controlador.abort();
  sinal.addEventListener("abort", repassarAborto, { once: true });
  try {
    return { concluida: true, valor: await aguardarComSinal(operacao(controlador.signal), controlador.signal) };
  } catch {
    return { concluida: false, falha: esgotado ? "tempo-esgotado" : sinal.aborted ? "interrompida" : "rede" };
  } finally {
    clearTimeout(temporizador);
    sinal.removeEventListener("abort", repassarAborto);
  }
}

function lerJson(texto: string): unknown {
  try {
    return JSON.parse(texto) as unknown;
  } catch {
    return undefined;
  }
}

function requisitarJson(
  caminho: string,
  sinal: AbortSignal,
  vinculo?: string,
  adicionais: Record<string, string> = {},
): Promise<Execucao<RespostaLida>> {
  return executar(sinal, async (sinalInterno) => {
    const resposta = await fetch(caminho, {
      method: "GET",
      headers:
        vinculo === undefined
          ? { Accept: "application/json", ...adicionais }
          : { Accept: "application/json", "X-CSRF-Token": vinculo, ...adicionais },
      cache: "no-store",
      credentials: "same-origin",
      signal: sinalInterno,
    });
    return { status: resposta.status, corpo: lerJson(await resposta.text()) };
  });
}

function ehObjeto(valor: unknown): valor is Record<string, unknown> {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

function inteiroNaoNegativo(valor: unknown): valor is number {
  return typeof valor === "number" && Number.isSafeInteger(valor) && valor >= 0;
}

function codigoDe(corpo: unknown): unknown {
  return ehObjeto(corpo) ? corpo.codigo : undefined;
}

function resumoValido(valor: unknown): ResumoOcorrenciaProfissional | undefined {
  if (!ehObjeto(valor)) {
    return undefined;
  }
  const { id, status, registradaEm } = valor;
  if (typeof id === "string" && UUID.test(id) && ehStatusOcorrenciaProfissional(status) && typeof registradaEm === "string" && registradaEm !== "") {
    return { id, status, registradaEm };
  }
  return undefined;
}

function textoNaoVazio(valor: unknown): valor is string {
  return typeof valor === "string" && valor !== "";
}

function localizacaoValida(valor: unknown): LocalizacaoOcorrenciaProfissional | undefined {
  if (!ehObjeto(valor)) {
    return undefined;
  }
  const { latitude, longitude, enderecoInformado } = valor;
  const coordenadaOk = (coordenada: unknown) => coordenada === null || (typeof coordenada === "number" && Number.isFinite(coordenada));
  if (!coordenadaOk(latitude) || !coordenadaOk(longitude) || (enderecoInformado !== null && !textoNaoVazio(enderecoInformado))) {
    return undefined;
  }
  return {
    latitude: latitude as number | null,
    longitude: longitude as number | null,
    enderecoInformado: enderecoInformado as string | null,
  };
}

function detalheValido(valor: unknown, idSolicitado: string): DetalheOcorrenciaProfissional | undefined {
  if (!ehObjeto(valor)) {
    return undefined;
  }
  const { id, status, registradaEm, descricao, telefoneContato } = valor;
  const localizacao = localizacaoValida(valor.localizacao);
  if (
    typeof id === "string" &&
    id.toLowerCase() === idSolicitado.toLowerCase() &&
    ehStatusOcorrenciaProfissional(status) &&
    textoNaoVazio(registradaEm) &&
    textoNaoVazio(descricao) &&
    textoNaoVazio(telefoneContato) &&
    localizacao !== undefined
  ) {
    const registrada = avaliacaoRegistradaDe(valor, status);
    if (!registrada.valida) {
      return undefined;
    }
    const detalhe: DetalheOcorrenciaProfissional = { id, status, registradaEm, descricao, telefoneContato, localizacao };
    return registrada.avaliacao === undefined ? detalhe : { ...detalhe, avaliacao: registrada.avaliacao };
  }
  return undefined;
}

function confirmacaoValida(valor: unknown, idSolicitado: string): AvaliacaoOcorrenciaConfirmada | undefined {
  if (!ehObjeto(valor)) {
    return undefined;
  }
  const { id, status, avaliadaEm } = valor;
  if (typeof id === "string" && id.toLowerCase() === idSolicitado.toLowerCase() && status === "AVALIADA" && ehInstanteAvaliacaoValido(avaliadaEm)) {
    return { id, status, avaliadaEm };
  }
  return undefined;
}

function paginaValida(corpo: unknown, solicitada: number): PaginaOcorrenciasProfissional | undefined {
  if (!ehObjeto(corpo) || !Array.isArray(corpo.itens)) {
    return undefined;
  }
  const { page, size, totalElementos, totalPaginas } = corpo;
  if (
    page !== solicitada ||
    size !== TAMANHO_PAGINA ||
    !inteiroNaoNegativo(totalElementos) ||
    !inteiroNaoNegativo(totalPaginas) ||
    corpo.itens.length > TAMANHO_PAGINA
  ) {
    return undefined;
  }
  const itens: ResumoOcorrenciaProfissional[] = [];
  for (const item of corpo.itens) {
    const resumo = resumoValido(item);
    if (resumo === undefined) {
      return undefined;
    }
    itens.push(resumo);
  }
  return { itens, page: solicitada, size: TAMANHO_PAGINA, totalElementos, totalPaginas };
}

function vinculoInvalido(status: number, corpo: unknown): boolean {
  return status === 403 && codigoDe(corpo) === "VINCULO_SESSAO_INVALIDO";
}

export async function consultarSessao(sinal: AbortSignal, vinculo?: string): Promise<ResultadoSessao> {
  const execucao = await requisitarJson(ROTA_SESSAO, sinal, vinculo);
  if (!execucao.concluida) {
    return { tipo: "indeterminada" };
  }
  const { status, corpo } = execucao.valor;
  if (
    status === 200 &&
    ehObjeto(corpo) &&
    corpo.autenticado === true &&
    typeof corpo.csrfToken === "string" &&
    corpo.csrfToken !== ""
  ) {
    return { tipo: "autenticada", csrfToken: corpo.csrfToken };
  }
  if (vinculoInvalido(status, corpo)) {
    return { tipo: "vinculo-invalido" };
  }
  return status === 401 ? { tipo: "ausente" } : { tipo: "indeterminada" };
}

export async function prepararLogin(sinal: AbortSignal): Promise<ResultadoPreparacaoLogin> {
  const execucao = await requisitarJson(ROTA_PREPARACAO_LOGIN, sinal);
  if (!execucao.concluida) {
    return { tipo: "falha" };
  }
  const { status, corpo } = execucao.valor;
  if (status === 200 && ehObjeto(corpo) && typeof corpo.csrfToken === "string" && corpo.csrfToken !== "") {
    return { tipo: "obtido", token: corpo.csrfToken };
  }
  if (status === 409) {
    switch (codigoDe(corpo)) {
      case "LOGIN_EM_ANDAMENTO":
        return { tipo: "login-em-andamento" };
      case "SESSAO_JA_AUTENTICADA":
        return { tipo: "sessao-ja-autenticada" };
      case "PERFIL_NAO_PREPARADO":
        return { tipo: "perfil-nao-preparado" };
    }
  }
  return { tipo: "falha" };
}

export async function consultarOcorrencias(pagina: number, vinculo: string, sinal: AbortSignal): Promise<ResultadoConsulta> {
  const parametros = new URLSearchParams({ page: String(pagina), size: String(TAMANHO_PAGINA) });
  const execucao = await requisitarJson(`${ROTA_OCORRENCIAS}?${parametros.toString()}`, sinal, vinculo);
  if (!execucao.concluida) {
    return { tipo: "falha", motivo: execucao.falha };
  }
  const { status, corpo } = execucao.valor;
  switch (status) {
    case 200: {
      const valida = paginaValida(corpo, pagina);
      return valida === undefined ? { tipo: "falha", motivo: "resposta-invalida" } : { tipo: "pagina", pagina: valida };
    }
    case 400:
      return { tipo: "pagina-invalida" };
    case 401:
      return { tipo: "sessao-ausente" };
    case 403:
      return vinculoInvalido(status, corpo) ? { tipo: "vinculo-invalido" } : { tipo: "acesso-negado" };
    case 500:
      return { tipo: "falha", motivo: "interna" };
    case 503:
      return codigoDe(corpo) === "PROVEDOR_INDISPONIVEL"
        ? { tipo: "provedor-indisponivel" }
        : { tipo: "falha", motivo: "indisponivel" };
    case 504:
      return { tipo: "falha", motivo: "tempo-esgotado" };
    default:
      return { tipo: "falha", motivo: "comunicacao" };
  }
}

export async function consultarDetalhe(id: string, vinculo: string, sinal: AbortSignal): Promise<ResultadoDetalhe> {
  const execucao = await requisitarJson(`${ROTA_OCORRENCIAS}/${encodeURIComponent(id)}`, sinal, vinculo, {
    [CABECALHO_INCLUIR_AVALIACAO]: VALOR_INCLUIR_AVALIACAO,
  });
  if (!execucao.concluida) {
    return { tipo: "falha", motivo: execucao.falha };
  }
  const { status, corpo } = execucao.valor;
  switch (status) {
    case 200: {
      const ocorrencia = ehObjeto(corpo) ? detalheValido(corpo.ocorrencia, id) : undefined;
      return ocorrencia === undefined || !ehObjeto(corpo)
        ? { tipo: "falha", motivo: "resposta-invalida" }
        : { tipo: "detalhe", consulta: { ocorrencia, podeAvaliar: corpo.podeAvaliar === true } };
    }
    case 401:
      return { tipo: "sessao-ausente" };
    case 403:
      return vinculoInvalido(status, corpo) ? { tipo: "vinculo-invalido" } : { tipo: "acesso-negado" };
    case 404:
      return { tipo: "nao-encontrada" };
    case 500:
      return { tipo: "falha", motivo: "interna" };
    case 503:
      return codigoDe(corpo) === "PROVEDOR_INDISPONIVEL"
        ? { tipo: "provedor-indisponivel" }
        : { tipo: "falha", motivo: "indisponivel" };
    case 504:
      return { tipo: "falha", motivo: "tempo-esgotado" };
    default:
      return { tipo: "falha", motivo: "comunicacao" };
  }
}

const CODIGOS_REJEICAO_OBSERVACOES: readonly CodigoRejeicaoObservacoes[] = ["OBRIGATORIO", "TAMANHO_EXCEDIDO", "FORMATO_INVALIDO"];

function interpretarAvaliacao(status: number, corpo: unknown, id: string): ResultadoAvaliacao {
  const codigo = codigoDe(corpo);
  if (status === 200) {
    const confirmacao = confirmacaoValida(corpo, id);
    return confirmacao === undefined ? { tipo: "incerto" } : { tipo: "confirmada", confirmacao };
  }
  if (status === 409 && codigo === "SESSAO_ALTERADA") {
    return { tipo: "sessao-alterada" };
  }
  if (ehObjeto(corpo) && corpo.avaliacaoIncerta === true) {
    return { tipo: "incerto" };
  }
  switch (status) {
    case 400:
      return codigo === "PARAMETRO_INVALIDO" || codigo === "CORPO_INVALIDO" ? { tipo: "requisicao-invalida" } : { tipo: "incerto" };
    case 401:
      return codigo === "SESSAO_AUSENTE"
        ? { tipo: "sessao-ausente" }
        : codigo === "AUTENTICACAO_REJEITADA"
          ? { tipo: "credencial-rejeitada" }
          : { tipo: "incerto" };
    case 403:
      return codigo === "CSRF_INVALIDO"
        ? { tipo: "csrf-recusado" }
        : codigo === "ACESSO_NEGADO"
          ? { tipo: "acesso-negado" }
          : { tipo: "incerto" };
    case 404:
      return codigo === "OCORRENCIA_NAO_ENCONTRADA" ? { tipo: "nao-encontrada" } : { tipo: "incerto" };
    case 409:
      return codigo === "OCORRENCIA_JA_AVALIADA" ? { tipo: "ja-avaliada" } : { tipo: "incerto" };
    case 413:
      return codigo === "CORPO_MUITO_GRANDE" ? { tipo: "observacoes-invalidas", codigo: "TAMANHO_EXCEDIDO" } : { tipo: "incerto" };
    case 415:
      return codigo === "TIPO_DE_CONTEUDO_NAO_SUPORTADO" ? { tipo: "requisicao-invalida" } : { tipo: "incerto" };
    case 422: {
      const rejeicao = CODIGOS_REJEICAO_OBSERVACOES.find((candidato) => candidato === codigo);
      return rejeicao !== undefined && ehObjeto(corpo) && corpo.campo === "observacoes"
        ? { tipo: "observacoes-invalidas", codigo: rejeicao }
        : { tipo: "incerto" };
    }
    case 500:
      return codigo === "ERRO_INTERNO" ? { tipo: "nao-enviada", motivo: "interna" } : { tipo: "incerto" };
    case 503:
      return codigo === "SERVICO_NAO_CONFIGURADO"
        ? { tipo: "nao-enviada", motivo: "nao-configurada" }
        : codigo === "PROVEDOR_INDISPONIVEL"
          ? { tipo: "nao-enviada", motivo: "provedor-indisponivel" }
          : { tipo: "incerto" };
    default:
      return { tipo: "incerto" };
  }
}

export async function avaliarOcorrencia(
  id: string,
  observacoes: string,
  csrfToken: string,
  sinal: AbortSignal,
  aoIniciarPost?: () => void,
): Promise<ResultadoAvaliacao> {
  const execucao = await executar(sinal, async (sinalInterno) => {
    aoIniciarPost?.();
    const resposta = await fetch(`${ROTA_OCORRENCIAS}/${encodeURIComponent(id)}/avaliacao`, {
      method: "POST",
      headers: { Accept: "application/json", "Content-Type": "application/json", "X-CSRF-Token": csrfToken },
      body: JSON.stringify({ observacoes }),
      cache: "no-store",
      credentials: "same-origin",
      signal: sinalInterno,
    });
    return { status: resposta.status, corpo: lerJson(await resposta.text()) };
  });
  if (!execucao.concluida) {
    return { tipo: "incerto" };
  }
  return interpretarAvaliacao(execucao.valor.status, execucao.valor.corpo, id);
}

export async function encerrarSessao(csrfToken: string, sinal: AbortSignal): Promise<ResultadoLogout> {
  const execucao = await executar(sinal, async (sinalInterno) => {
    const resposta = await fetch(ROTA_LOGOUT, {
      method: "POST",
      headers: { "X-CSRF-Token": csrfToken },
      cache: "no-store",
      credentials: "same-origin",
      signal: sinalInterno,
    });
    return resposta.status;
  });
  if (!execucao.concluida) {
    return { tipo: "indeterminado" };
  }
  switch (execucao.valor) {
    case 204:
      return { tipo: "encerrada" };
    case 401:
      return { tipo: "sessao-ausente" };
    case 403:
      return { tipo: "csrf-recusado" };
    default:
      return { tipo: "indeterminado" };
  }
}
