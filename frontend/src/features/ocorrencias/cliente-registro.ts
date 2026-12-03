import { ehErroDeCampoDoRegistro, ehInstanteValido } from "../../lib/ocorrencias/contrato-registro";
import type { RegistroOcorrenciaConfirmado, RegistroOcorrenciaPayload } from "../../lib/ocorrencias/tipos";

const ROTA_BFF = "/api/v1/ocorrencias";
const TEMPO_LIMITE_CLIENTE_MS = 15_000;
const LIMITE_RETRY_AFTER_SEGUNDOS = 86_400;

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const RETRY_AFTER_DECIMAL = /^\d{1,9}$/;

export type TentativaRegistro = {
  readonly chave: string;
  readonly corpo: string;
};

export type MotivoDeRecusa = "CORPO_INVALIDO" | "CORPO_MUITO_GRANDE" | "FORMATO_NAO_SUPORTADO" | "CHAVE_INVALIDA";

export type MotivoDeReenvio = "LIMITE_DE_ENVIOS" | "SERVICO_INDISPONIVEL" | "ENVIO_EXPIRADO" | "ORIGEM_RECUSADA";

export type ResultadoEnvio =
  | { readonly tipo: "confirmado"; readonly comprovante: RegistroOcorrenciaConfirmado }
  | { readonly tipo: "campo"; readonly campo: string; readonly codigo: string }
  | { readonly tipo: "recusado"; readonly motivo: MotivoDeRecusa }
  | { readonly tipo: "conflito" }
  | { readonly tipo: "reenviavel"; readonly motivo: MotivoDeReenvio; readonly retryAfterSegundos?: number }
  | { readonly tipo: "incerto" };

const INCERTO: ResultadoEnvio = { tipo: "incerto" };

export function criarTentativaRegistro(payload: RegistroOcorrenciaPayload): TentativaRegistro | undefined {
  const gerador = globalThis.crypto as Crypto | undefined;
  if (typeof gerador?.randomUUID !== "function") {
    return undefined;
  }
  let chave: string;
  try {
    chave = gerador.randomUUID();
  } catch {
    return undefined;
  }
  return Object.freeze({ chave, corpo: JSON.stringify(payload) });
}

function ehObjeto(valor: unknown): valor is Record<string, unknown> {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

async function lerJson(resposta: Response): Promise<unknown> {
  try {
    return (await resposta.json()) as unknown;
  } catch {
    return undefined;
  }
}

function comprovanteValido(corpo: unknown): RegistroOcorrenciaConfirmado | undefined {
  if (!ehObjeto(corpo) || Object.keys(corpo).length !== 3) {
    return undefined;
  }
  const { id, status, registradaEm } = corpo;
  if (
    typeof id === "string" &&
    UUID.test(id) &&
    status === "RECEBIDA" &&
    typeof registradaEm === "string" &&
    ehInstanteValido(registradaEm)
  ) {
    return { id, status, registradaEm };
  }
  return undefined;
}

function retryAfterEmSegundos(resposta: Response): number | undefined {
  const valor = resposta.headers.get("Retry-After");
  if (valor === null || !RETRY_AFTER_DECIMAL.test(valor)) {
    return undefined;
  }
  const segundos = Number(valor);
  return segundos >= 1 ? Math.min(segundos, LIMITE_RETRY_AFTER_SEGUNDOS) : undefined;
}

function codigoDe(corpo: unknown): string | undefined {
  return ehObjeto(corpo) && typeof corpo.codigo === "string" ? corpo.codigo : undefined;
}

async function interpretarResposta(resposta: Response): Promise<ResultadoEnvio> {
  const corpo = await lerJson(resposta);
  const codigo = codigoDe(corpo);

  switch (resposta.status) {
    case 201: {
      const comprovante = comprovanteValido(corpo);
      return comprovante === undefined ? INCERTO : { tipo: "confirmado", comprovante };
    }
    case 400:
      if (codigo === "CORPO_INVALIDO") return { tipo: "recusado", motivo: "CORPO_INVALIDO" };
      if (codigo === "CHAVE_IDEMPOTENCIA_AUSENTE" || codigo === "CHAVE_IDEMPOTENCIA_INVALIDA") {
        return { tipo: "recusado", motivo: "CHAVE_INVALIDA" };
      }
      return INCERTO;
    case 403:
      return codigo === "ORIGEM_NAO_PERMITIDA" || codigo === "INGRESSO_NAO_AUTORIZADO"
        ? { tipo: "reenviavel", motivo: "ORIGEM_RECUSADA" }
        : INCERTO;
    case 408:
      return codigo === "ENVIO_EXPIRADO" ? { tipo: "reenviavel", motivo: "ENVIO_EXPIRADO" } : INCERTO;
    case 409:
      return codigo === "CHAVE_IDEMPOTENCIA_CONFLITANTE" ? { tipo: "conflito" } : INCERTO;
    case 413:
      return codigo === "CORPO_MUITO_GRANDE" ? { tipo: "recusado", motivo: "CORPO_MUITO_GRANDE" } : INCERTO;
    case 415:
      return codigo === "TIPO_DE_CONTEUDO_NAO_SUPORTADO"
        ? { tipo: "recusado", motivo: "FORMATO_NAO_SUPORTADO" }
        : INCERTO;
    case 422:
      return ehObjeto(corpo) &&
        typeof corpo.campo === "string" &&
        typeof corpo.codigo === "string" &&
        ehErroDeCampoDoRegistro(corpo.campo, corpo.codigo)
        ? { tipo: "campo", campo: corpo.campo, codigo: corpo.codigo }
        : INCERTO;
    case 429: {
      if (codigo !== "CONCORRENCIA_EXCEDIDA" && codigo !== "QUOTA_EXCEDIDA") return INCERTO;
      const retryAfterSegundos = retryAfterEmSegundos(resposta);
      return retryAfterSegundos === undefined
        ? { tipo: "reenviavel", motivo: "LIMITE_DE_ENVIOS" }
        : { tipo: "reenviavel", motivo: "LIMITE_DE_ENVIOS", retryAfterSegundos };
    }
    case 503:
      return codigo === "SERVICO_NAO_CONFIGURADO" ? { tipo: "reenviavel", motivo: "SERVICO_INDISPONIVEL" } : INCERTO;
    default:
      return INCERTO;
  }
}

export async function enviarTentativaRegistro(
  tentativa: TentativaRegistro,
  sinalExterno?: AbortSignal,
): Promise<ResultadoEnvio> {
  const controlador = new AbortController();
  const abortar = (): void => controlador.abort();
  if (sinalExterno?.aborted) {
    return INCERTO;
  }
  sinalExterno?.addEventListener("abort", abortar, { once: true });
  const temporizador = setTimeout(abortar, TEMPO_LIMITE_CLIENTE_MS);

  try {
    const resposta = await fetch(ROTA_BFF, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Accept: "application/json",
        "Idempotency-Key": tentativa.chave,
      },
      body: tentativa.corpo,
      cache: "no-store",
      credentials: "same-origin",
      redirect: "error",
      signal: controlador.signal,
    });
    return await interpretarResposta(resposta);
  } catch {
    return INCERTO;
  } finally {
    clearTimeout(temporizador);
    sinalExterno?.removeEventListener("abort", abortar);
  }
}
