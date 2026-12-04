import { validarFormatoDeAudio } from "../../../lib/transcricao/formato-audio";
import { LIMITE_TAMANHO_BYTES } from "./suporte-audio";

const ROTA_BFF = "/api/v1/transcricoes";
const CODIGO_DE_ERRO = /^[A-Z_]{1,40}$/;
const RETRY_AFTER_SEGUNDOS = /^[1-9]\d{0,4}$/;
const MAXIMO_RETRY_AFTER_SEGUNDOS = 86_400;

export type ResultadoTranscricao =
  | { readonly tipo: "texto"; readonly texto: string }
  | {
      readonly tipo: "erro-http";
      readonly status: number;
      readonly codigo: string | undefined;
      readonly esperarSegundos: number | undefined;
    }
  | { readonly tipo: "resposta-invalida" }
  | { readonly tipo: "falha-de-conexao" }
  | { readonly tipo: "audio-invalido" }
  | { readonly tipo: "abortada" };

export type PedidoDeTranscricao = {
  blob: Blob;
  mime: string;
  signal: AbortSignal;
};

function ehObjeto(valor: unknown): valor is Record<string, unknown> {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

function interpretarJson(texto: string): unknown {
  try {
    return JSON.parse(texto) as unknown;
  } catch {
    return undefined;
  }
}

function esperaSugerida(resposta: Response): number | undefined {
  if (resposta.status !== 429) {
    return undefined;
  }
  const valor = resposta.headers.get("Retry-After")?.trim() ?? "";
  if (!RETRY_AFTER_SEGUNDOS.test(valor)) {
    return undefined;
  }
  const segundos = Number(valor);
  return segundos <= MAXIMO_RETRY_AFTER_SEGUNDOS ? segundos : undefined;
}

export async function transcreverAudio({ blob, mime, signal }: PedidoDeTranscricao): Promise<ResultadoTranscricao> {
  if (blob.size === 0 || blob.size > LIMITE_TAMANHO_BYTES || validarFormatoDeAudio(mime) === undefined) {
    return { tipo: "audio-invalido" };
  }
  if (signal.aborted) {
    return { tipo: "abortada" };
  }

  let resposta: Response;
  let texto: string;
  try {
    resposta = await fetch(ROTA_BFF, {
      method: "POST",
      headers: { "Content-Type": mime },
      body: blob,
      cache: "no-store",
      credentials: "same-origin",
      redirect: "error",
      signal,
    });
    texto = await resposta.text();
  } catch {
    return signal.aborted ? { tipo: "abortada" } : { tipo: "falha-de-conexao" };
  }

  const corpo = interpretarJson(texto);

  if (resposta.status === 200) {
    return ehObjeto(corpo) && typeof corpo.texto === "string" && corpo.texto.trim() !== ""
      ? { tipo: "texto", texto: corpo.texto }
      : { tipo: "resposta-invalida" };
  }

  if (resposta.status < 200 || resposta.status >= 300) {
    const codigo = ehObjeto(corpo) && typeof corpo.codigo === "string" ? corpo.codigo : undefined;
    return {
      tipo: "erro-http",
      status: resposta.status,
      codigo: codigo !== undefined && CODIGO_DE_ERRO.test(codigo) ? codigo : undefined,
      esperarSegundos: esperaSugerida(resposta),
    };
  }

  return { tipo: "resposta-invalida" };
}
