import "server-only";

import { validarOrigem } from "../autenticacao/csrf";
import { CorpoIlegivelError, LimiteExcedidoError, lerTextoLimitado } from "../ocorrencias/leitura-limitada";
import { resolverDestino } from "../ocorrencias/registro-handler";
import { criarAdmissaoTranscricao, type AdmissaoTranscricao } from "./admissao";
import { validarFormatoDeAudio } from "./formato-audio";
import { LeituraInterrompidaError, lerBytesLimitados } from "./leitura-binaria";

const CAMINHO_BACKEND = "/api/v1/transcricoes";
const LIMITE_AUDIO_BYTES = 2_097_152;
const LIMITE_RESPOSTA_BYTES = 64 * 1024;
const MAXIMO_RETRY_AFTER_SEGUNDOS = 86_400;
const CONTENT_LENGTH_NUMERICO = /^\d+$/;
const RETRY_AFTER_SEGUNDOS = /^[1-9]\d{0,4}$/;

type CodigoErroBff =
  | "SERVICO_NAO_CONFIGURADO"
  | "ORIGEM_NAO_PERMITIDA"
  | "FORMATO_NAO_ACEITO"
  | "CONTEUDO_INCOMPATIVEL"
  | "TAMANHO_EXCEDIDO"
  | "VAZIO"
  | "CORPO_ILEGIVEL"
  | "REQUISICAO_INVALIDA"
  | "ENVIO_EXPIRADO"
  | "REQUISICAO_CANCELADA"
  | "TRANSCRICAO_INUTILIZAVEL"
  | "CONCORRENCIA_EXCEDIDA"
  | "QUOTA_EXCEDIDA"
  | "LIMITE_EXCEDIDO"
  | "TRANSCRICAO_INDISPONIVEL"
  | "TEMPO_ESGOTADO"
  | "FALHA_DE_COMUNICACAO"
  | "RESPOSTA_INVALIDA";

const ERROS: Record<CodigoErroBff, { status: number; mensagem: string }> = {
  SERVICO_NAO_CONFIGURADO: { status: 503, mensagem: "O serviço de transcrição não está configurado." },
  ORIGEM_NAO_PERMITIDA: { status: 403, mensagem: "A origem da requisição não é permitida." },
  FORMATO_NAO_ACEITO: { status: 415, mensagem: "O formato de áudio não é aceito. Use audio/webm, audio/mp4 ou audio/ogg." },
  CONTEUDO_INCOMPATIVEL: { status: 415, mensagem: "O conteúdo enviado não corresponde ao formato de áudio declarado." },
  TAMANHO_EXCEDIDO: { status: 413, mensagem: "O áudio excede o tamanho máximo permitido de 2 MiB." },
  VAZIO: { status: 400, mensagem: "O áudio enviado está vazio." },
  CORPO_ILEGIVEL: { status: 400, mensagem: "Não foi possível ler o áudio enviado." },
  REQUISICAO_INVALIDA: { status: 400, mensagem: "A requisição de transcrição é inválida." },
  ENVIO_EXPIRADO: { status: 408, mensagem: "O envio do áudio não foi concluído dentro do tempo limite." },
  REQUISICAO_CANCELADA: { status: 499, mensagem: "A requisição foi cancelada." },
  TRANSCRICAO_INUTILIZAVEL: { status: 422, mensagem: "Não foi possível obter um texto utilizável a partir do áudio." },
  CONCORRENCIA_EXCEDIDA: { status: 429, mensagem: "Há transcrições demais em andamento. Tente novamente em instantes." },
  QUOTA_EXCEDIDA: { status: 429, mensagem: "O limite de transcrições foi atingido. Tente novamente mais tarde." },
  LIMITE_EXCEDIDO: { status: 429, mensagem: "O limite de uso do serviço de transcrição foi atingido." },
  TRANSCRICAO_INDISPONIVEL: { status: 503, mensagem: "O serviço de transcrição está indisponível no momento." },
  TEMPO_ESGOTADO: { status: 504, mensagem: "O serviço de transcrição não respondeu dentro do tempo limite." },
  FALHA_DE_COMUNICACAO: { status: 502, mensagem: "Não foi possível se comunicar com o serviço de transcrição." },
  RESPOSTA_INVALIDA: { status: 502, mensagem: "O serviço de transcrição respondeu de forma inesperada." },
};

const CODIGOS_DO_BACKEND: Readonly<Record<number, { aceitos: readonly CodigoErroBff[]; padrao: CodigoErroBff }>> = {
  400: { aceitos: ["VAZIO", "CORPO_ILEGIVEL"], padrao: "REQUISICAO_INVALIDA" },
  413: { aceitos: ["TAMANHO_EXCEDIDO"], padrao: "TAMANHO_EXCEDIDO" },
  415: { aceitos: ["FORMATO_NAO_ACEITO", "CONTEUDO_INCOMPATIVEL"], padrao: "FORMATO_NAO_ACEITO" },
  422: { aceitos: ["TRANSCRICAO_INUTILIZAVEL"], padrao: "TRANSCRICAO_INUTILIZAVEL" },
  429: { aceitos: ["CONCORRENCIA_EXCEDIDA", "QUOTA_EXCEDIDA"], padrao: "LIMITE_EXCEDIDO" },
  503: { aceitos: ["TRANSCRICAO_INDISPONIVEL"], padrao: "TRANSCRICAO_INDISPONIVEL" },
};

export type OpcoesTranscricaoHandler = {
  habilitada: () => boolean;
  obterOrigem: () => string | undefined;
  obterOrigensPermitidas: () => string | undefined;
  timeoutMs: number;
  admissao?: AdmissaoTranscricao;
};

function erro(codigo: CodigoErroBff, headersExtras: Record<string, string> = {}): Response {
  const { status, mensagem } = ERROS[codigo];
  return new Response(JSON.stringify({ codigo, mensagem }), {
    status,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
      ...headersExtras,
    },
  });
}

function sucesso(texto: string): Response {
  return new Response(JSON.stringify({ texto }), {
    status: 200,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
    },
  });
}

export function lerOrigensPermitidas(valor: string | undefined): string[] {
  const entradas = (valor ?? "")
    .split(",")
    .map((entrada) => entrada.trim())
    .filter((entrada) => entrada !== "");
  const origens = new Set<string>();
  for (const entrada of entradas) {
    try {
      const url = new URL(entrada);
      const valida =
        (url.protocol === "http:" || url.protocol === "https:") &&
        url.hostname !== "" &&
        url.username === "" &&
        url.password === "" &&
        url.pathname === "/" &&
        !entrada.includes("?") &&
        !entrada.includes("#");
      if (!valida) {
        return [];
      }
      origens.add(url.origin);
    } catch {
      return [];
    }
  }
  return [...origens];
}

function resolverDestinoTranscricao(origem: string | undefined): URL | undefined {
  const base = resolverDestino(origem);
  return base === undefined ? undefined : new URL(CAMINHO_BACKEND, base.origin);
}

function codigoDoBackend(corpo: string, status: number): CodigoErroBff {
  const { aceitos, padrao } = CODIGOS_DO_BACKEND[status] ?? { aceitos: [], padrao: "RESPOSTA_INVALIDA" as const };
  try {
    const dados = JSON.parse(corpo) as unknown;
    const codigo = typeof dados === "object" && dados !== null && !Array.isArray(dados) ? (dados as Record<string, unknown>).codigo : undefined;
    return aceitos.find((aceito) => aceito === codigo) ?? padrao;
  } catch {
    return padrao;
  }
}

function retryAfterSeguro(valor: string | null): string | undefined {
  if (valor === null || !RETRY_AFTER_SEGUNDOS.test(valor) || Number(valor) > MAXIMO_RETRY_AFTER_SEGUNDOS) {
    return undefined;
  }
  return valor;
}

function textoDaTranscricao(corpo: string): string | undefined {
  try {
    const dados = JSON.parse(corpo) as unknown;
    if (typeof dados !== "object" || dados === null || Array.isArray(dados)) {
      return undefined;
    }
    const texto = (dados as Record<string, unknown>).texto;
    return typeof texto === "string" && texto.trim() !== "" ? texto : undefined;
  } catch {
    return undefined;
  }
}

async function traduzirRespostaDoBackend(resposta: Response): Promise<Response> {
  if (resposta.status === 200) {
    let texto: string | undefined;
    try {
      texto = textoDaTranscricao(await lerTextoLimitado(resposta.body, LIMITE_RESPOSTA_BYTES));
    } catch (falha) {
      if (!(falha instanceof CorpoIlegivelError)) {
        throw falha;
      }
    }
    return texto === undefined ? erro("RESPOSTA_INVALIDA") : sucesso(texto);
  }

  if (CODIGOS_DO_BACKEND[resposta.status] === undefined) {
    await resposta.body?.cancel().catch(() => undefined);
    return erro("RESPOSTA_INVALIDA");
  }

  let corpo = "";
  try {
    corpo = await lerTextoLimitado(resposta.body, LIMITE_RESPOSTA_BYTES);
  } catch (falha) {
    if (!(falha instanceof CorpoIlegivelError)) {
      throw falha;
    }
  }
  const codigo = codigoDoBackend(corpo, resposta.status);
  const retryAfter = codigo === "QUOTA_EXCEDIDA" ? retryAfterSeguro(resposta.headers.get("retry-after")) : undefined;
  return erro(codigo, retryAfter === undefined ? {} : { "Retry-After": retryAfter });
}

export function criarTranscricaoHandler(opcoes: OpcoesTranscricaoHandler): (request: Request) => Promise<Response> {
  const admissao =
    opcoes.admissao ??
    criarAdmissaoTranscricao({ maxConcorrentes: 2, maxPorMinuto: 6, maxPorDia: 100, agora: () => performance.now() });

  return async function transcreverAudio(request: Request): Promise<Response> {
    const origensPermitidas = lerOrigensPermitidas(opcoes.obterOrigensPermitidas());
    const destino = resolverDestinoTranscricao(opcoes.obterOrigem());
    if (!opcoes.habilitada() || origensPermitidas.length === 0 || destino === undefined) {
      return erro("SERVICO_NAO_CONFIGURADO");
    }
    if (!origensPermitidas.some((origem) => validarOrigem(request, origem).valido)) {
      return erro("ORIGEM_NAO_PERMITIDA");
    }
    if (request.signal.aborted) {
      return erro("REQUISICAO_CANCELADA");
    }

    const tipo = validarFormatoDeAudio(request.headers.get("content-type"));
    if (tipo === undefined) {
      return erro("FORMATO_NAO_ACEITO");
    }
    const declarado = request.headers.get("content-length")?.trim();
    if (declarado !== undefined && CONTENT_LENGTH_NUMERICO.test(declarado) && Number(declarado) > LIMITE_AUDIO_BYTES) {
      return erro("TAMANHO_EXCEDIDO");
    }

    const admitida = admissao.admitir();
    if (!admitida.admitida) {
      return admitida.motivo === "QUOTA_EXCEDIDA"
        ? erro("QUOTA_EXCEDIDA", { "Retry-After": String(admitida.retryAfterSegundos) })
        : erro("CONCORRENCIA_EXCEDIDA");
    }

    const controlador = new AbortController();
    let expirou = false;
    const temporizador = setTimeout(() => {
      expirou = true;
      controlador.abort();
    }, opcoes.timeoutMs);
    const cancelarPeloCliente = () => controlador.abort();
    request.signal.addEventListener("abort", cancelarPeloCliente, { once: true });

    try {
      let audio: Uint8Array<ArrayBuffer>;
      try {
        audio = await lerBytesLimitados(request.body, LIMITE_AUDIO_BYTES, controlador.signal);
      } catch (falha) {
        if (falha instanceof LimiteExcedidoError) {
          return erro("TAMANHO_EXCEDIDO");
        }
        if (falha instanceof LeituraInterrompidaError) {
          return erro(expirou ? "ENVIO_EXPIRADO" : "REQUISICAO_CANCELADA");
        }
        return erro("CORPO_ILEGIVEL");
      }
      if (audio.byteLength === 0) {
        return erro("VAZIO");
      }

      const resposta = await fetch(destino, {
        method: "POST",
        headers: { "Content-Type": tipo, Accept: "application/json" },
        body: audio,
        cache: "no-store",
        credentials: "omit",
        redirect: "error",
        signal: controlador.signal,
      });
      return await traduzirRespostaDoBackend(resposta);
    } catch (falha) {
      if (expirou) {
        return erro("TEMPO_ESGOTADO");
      }
      if (request.signal.aborted) {
        return erro("REQUISICAO_CANCELADA");
      }
      return falha instanceof CorpoIlegivelError ? erro("RESPOSTA_INVALIDA") : erro("FALHA_DE_COMUNICACAO");
    } finally {
      clearTimeout(temporizador);
      request.signal.removeEventListener("abort", cancelarPeloCliente);
      admitida.liberar();
    }
  };
}
