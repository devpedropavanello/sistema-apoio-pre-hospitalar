import {
  ehStatusOcorrenciaProfissional,
  type PaginaOcorrenciasProfissional,
  type ResumoOcorrenciaProfissional,
} from "../../lib/ocorrencias/tipos";

export const TAMANHO_PAGINA = 20;
export const PAGINA_MAXIMA = Math.floor(2_147_483_647 / TAMANHO_PAGINA);
export const TEMPO_LIMITE_MS = 20_000;

const ROTA_CSRF = "/api/profissional/auth/csrf";
const ROTA_SESSAO = "/api/profissional/auth/sessao";
const ROTA_LOGOUT = "/api/profissional/auth/logout";
const ROTA_OCORRENCIAS = "/api/profissional/ocorrencias";

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export type ResultadoSessao = { tipo: "autenticada" } | { tipo: "ausente" } | { tipo: "indeterminada" };

export type ResultadoCsrf = { tipo: "obtido"; token: string } | { tipo: "login-em-andamento" } | { tipo: "falha" };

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
  | { tipo: "acesso-negado" }
  | { tipo: "pagina-invalida" }
  | { tipo: "provedor-indisponivel" }
  | { tipo: "falha"; motivo: MotivoFalhaConsulta };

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
  const temporizador = setTimeout(() => {
    esgotado = true;
    controlador.abort();
  }, TEMPO_LIMITE_MS);
  const repassarAborto = () => controlador.abort();
  sinal.addEventListener("abort", repassarAborto, { once: true });
  if (sinal.aborted) {
    controlador.abort();
  }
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

function requisitarJson(caminho: string, sinal: AbortSignal): Promise<Execucao<RespostaLida>> {
  return executar(sinal, async (sinalInterno) => {
    const resposta = await fetch(caminho, {
      method: "GET",
      headers: { Accept: "application/json" },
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

export async function consultarSessao(sinal: AbortSignal): Promise<ResultadoSessao> {
  const execucao = await requisitarJson(ROTA_SESSAO, sinal);
  if (!execucao.concluida) {
    return { tipo: "indeterminada" };
  }
  const { status, corpo } = execucao.valor;
  if (status === 200 && ehObjeto(corpo) && corpo.autenticado === true) {
    return { tipo: "autenticada" };
  }
  return status === 401 ? { tipo: "ausente" } : { tipo: "indeterminada" };
}

export async function obterCsrf(sinal: AbortSignal): Promise<ResultadoCsrf> {
  const execucao = await requisitarJson(ROTA_CSRF, sinal);
  if (!execucao.concluida) {
    return { tipo: "falha" };
  }
  const { status, corpo } = execucao.valor;
  if (status === 200 && ehObjeto(corpo) && typeof corpo.csrfToken === "string" && corpo.csrfToken !== "") {
    return { tipo: "obtido", token: corpo.csrfToken };
  }
  if (status === 409 && codigoDe(corpo) === "LOGIN_EM_ANDAMENTO") {
    return { tipo: "login-em-andamento" };
  }
  return { tipo: "falha" };
}

export async function consultarOcorrencias(pagina: number, sinal: AbortSignal): Promise<ResultadoConsulta> {
  const parametros = new URLSearchParams({ page: String(pagina), size: String(TAMANHO_PAGINA) });
  const execucao = await requisitarJson(`${ROTA_OCORRENCIAS}?${parametros.toString()}`, sinal);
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
      return { tipo: "acesso-negado" };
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
