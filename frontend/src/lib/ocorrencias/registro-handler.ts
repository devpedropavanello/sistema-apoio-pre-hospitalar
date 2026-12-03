import { criarAdmissao } from "../admissao";
import {
  avaliarIngressoCidadao,
  codificacaoDeConteudoAceita,
  ehJsonUtf8,
  lerChaveDeIdempotencia,
  type AmbienteIngressoCidadao,
  type ChaveDeIdempotencia,
  type RecusaDeIngresso,
} from "../ingresso-cidadao";
import { ehErroDeCampoDoRegistro, ehInstanteValido } from "./contrato-registro";
import {
  CorpoIlegivelError,
  LeituraInterrompidaError,
  LimiteExcedidoError,
  lerTextoLimitado,
} from "./leitura-limitada";
import type { RegistroOcorrenciaConfirmado } from "./tipos";
import { montarPayloadRegistro } from "./validacao";

const CAMINHO_BACKEND = "/api/v1/ocorrencias";
const LIMITE_CORPO_BYTES = 64 * 1024;

export { ehInstanteValido };

export const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const IDENTIFICADOR_DE_ERRO = /^[A-Za-z][A-Za-z0-9_]{0,63}$/;

type CodigoErroBff =
  | "CORPO_INVALIDO"
  | "TIPO_DE_CONTEUDO_NAO_SUPORTADO"
  | "CORPO_MUITO_GRANDE"
  | "SERVICO_NAO_CONFIGURADO"
  | "TEMPO_ESGOTADO"
  | "FALHA_DE_COMUNICACAO"
  | "RESPOSTA_INVALIDA"
  | RecusaDeIngresso
  | "CHAVE_IDEMPOTENCIA_AUSENTE"
  | "CHAVE_IDEMPOTENCIA_INVALIDA"
  | "CHAVE_IDEMPOTENCIA_CONFLITANTE"
  | "ENVIO_EXPIRADO"
  | "CONCORRENCIA_EXCEDIDA"
  | "QUOTA_EXCEDIDA"
  | "REQUISICAO_CANCELADA";

const INCERTEZA = "A ocorrência pode ter sido registrada; verifique antes de tentar novamente.";

const ESTADOS: Record<CodigoErroBff, { status: number; mensagem: string }> = {
  CORPO_INVALIDO: { status: 400, mensagem: "O corpo da requisição é inválido ou incompatível com o contrato." },
  TIPO_DE_CONTEUDO_NAO_SUPORTADO: { status: 415, mensagem: "O Content-Type deve ser application/json." },
  CORPO_MUITO_GRANDE: { status: 413, mensagem: "O corpo da requisição excede o tamanho permitido." },
  SERVICO_NAO_CONFIGURADO: { status: 503, mensagem: "O serviço de registro não está configurado." },
  TEMPO_ESGOTADO: {
    status: 504,
    mensagem: `Não foi possível confirmar o registro dentro do tempo limite. ${INCERTEZA}`,
  },
  FALHA_DE_COMUNICACAO: {
    status: 502,
    mensagem: `Não foi possível confirmar o registro por falha de comunicação com o serviço. ${INCERTEZA}`,
  },
  RESPOSTA_INVALIDA: {
    status: 502,
    mensagem: `O serviço respondeu de forma inesperada e o registro não pôde ser confirmado. ${INCERTEZA}`,
  },
  INGRESSO_NAO_AUTORIZADO: { status: 403, mensagem: "O ingresso da requisição não é permitido." },
  ORIGEM_NAO_PERMITIDA: { status: 403, mensagem: "A origem da requisição não é permitida." },
  CHAVE_IDEMPOTENCIA_AUSENTE: { status: 400, mensagem: "O cabeçalho Idempotency-Key é obrigatório." },
  CHAVE_IDEMPOTENCIA_INVALIDA: {
    status: 400,
    mensagem: "O cabeçalho Idempotency-Key deve conter um único UUID v4 válido.",
  },
  CHAVE_IDEMPOTENCIA_CONFLITANTE: {
    status: 409,
    mensagem: "A chave de idempotência já está associada a outro conteúdo.",
  },
  ENVIO_EXPIRADO: { status: 408, mensagem: "O corpo da requisição não foi recebido dentro do prazo." },
  CONCORRENCIA_EXCEDIDA: { status: 429, mensagem: "Há registros demais em andamento. Tente novamente em instantes." },
  QUOTA_EXCEDIDA: { status: 429, mensagem: "O limite de registros foi atingido. Tente novamente mais tarde." },
  REQUISICAO_CANCELADA: { status: 499, mensagem: "A requisição foi cancelada." },
};

const CODIGOS_COM_REGISTRO_INCERTO: ReadonlySet<CodigoErroBff> = new Set([
  "TEMPO_ESGOTADO",
  "FALHA_DE_COMUNICACAO",
  "RESPOSTA_INVALIDA",
]);

export type OpcoesRegistroOcorrenciaHandler = {
  obterOrigem: () => string | undefined;
  timeoutMs: number;
  obterAmbienteIngresso?: () => AmbienteIngressoCidadao;
  agora?: () => number;
  prazoLeituraMs?: number;
  prazoTotalMs?: number;
};

const PRAZO_LEITURA_MS = 3_000;
const MAXIMO_CONCORRENTES_REMOTO = 4;
const MAXIMO_POR_JANELA_REMOTO = 12;
const JANELA_REMOTO_MS = 60_000;
const CONTENT_LENGTH_DECIMAL = /^\d+$/;

const CABECALHOS_RESPOSTA = {
  "Content-Type": "application/json; charset=utf-8",
  "Cache-Control": "no-store",
  "X-Content-Type-Options": "nosniff",
} as const;

function json(status: number, corpo: unknown, extras: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(corpo), { status, headers: { ...CABECALHOS_RESPOSTA, ...extras } });
}

function erro(codigo: CodigoErroBff, extras: Record<string, string> = {}): Response {
  const { status, mensagem } = ESTADOS[codigo];
  const corpo: { codigo: CodigoErroBff; mensagem: string; registroIncerto?: true } = { codigo, mensagem };
  if (CODIGOS_COM_REGISTRO_INCERTO.has(codigo)) {
    corpo.registroIncerto = true;
  }
  return json(status, corpo, extras);
}

export function resolverDestino(origem: string | undefined): URL | undefined {
  if (!origem) {
    return undefined;
  }
  try {
    const url = new URL(origem.trim());
    if (url.protocol !== "http:" && url.protocol !== "https:") {
      return undefined;
    }
    return new URL(CAMINHO_BACKEND, url.origin);
  } catch {
    return undefined;
  }
}

function ehJson(request: Request): boolean {
  const tipo = request.headers.get("content-type")?.split(";")[0]?.trim().toLowerCase();
  return tipo === "application/json";
}

function parseJson(texto: string): unknown {
  try {
    return JSON.parse(texto) as unknown;
  } catch {
    return undefined;
  }
}

function ehObjeto(valor: unknown): valor is Record<string, unknown> {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

function confirmacaoValida(valor: unknown): RegistroOcorrenciaConfirmado | undefined {
  if (!ehObjeto(valor)) {
    return undefined;
  }
  const { id, status, registradaEm } = valor;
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

async function traduzirRespostaDoBackend(
  resposta: Response,
  idempotente: boolean,
  sinal: AbortSignal,
): Promise<Response> {
  const lerCorpo = async (): Promise<unknown> =>
    parseJson(await lerTextoLimitado(resposta.body, LIMITE_CORPO_BYTES, sinal));

  if (resposta.status === 201) {
    const confirmada = confirmacaoValida(await lerCorpo());
    return confirmada ? json(201, confirmada) : erro("RESPOSTA_INVALIDA");
  }

  if (resposta.status === 422) {
    const corpo = await lerCorpo();
    if (ehObjeto(corpo) && typeof corpo.campo === "string" && typeof corpo.codigo === "string") {
      const { campo, codigo } = corpo;
      const reconhecido = idempotente
        ? ehErroDeCampoDoRegistro(campo, codigo)
        : IDENTIFICADOR_DE_ERRO.test(campo) && IDENTIFICADOR_DE_ERRO.test(codigo);
      if (reconhecido) {
        return json(422, { campo, codigo });
      }
    }
    return erro("RESPOSTA_INVALIDA");
  }

  if (idempotente && (resposta.status === 400 || resposta.status === 409)) {
    const corpo = await lerCorpo();
    const codigo = ehObjeto(corpo) ? corpo.codigo : undefined;
    if (resposta.status === 400 && codigo === "CORPO_INVALIDO") {
      return erro("CORPO_INVALIDO");
    }
    if (resposta.status === 400 && codigo === "CHAVE_IDEMPOTENCIA_INVALIDA") {
      return erro("CHAVE_IDEMPOTENCIA_INVALIDA");
    }
    if (resposta.status === 409 && codigo === "CHAVE_IDEMPOTENCIA_CONFLITANTE") {
      return erro("CHAVE_IDEMPOTENCIA_CONFLITANTE");
    }
    return erro("RESPOSTA_INVALIDA");
  }

  void resposta.body?.cancel().catch(() => undefined);
  return resposta.status === 400 ? erro("CORPO_INVALIDO") : erro("FALHA_DE_COMUNICACAO");
}

type Interrupcao = "PRAZO_LEITURA" | "PRAZO_TOTAL" | "PRAZO_BACKEND" | "CLIENTE";

function respostaDeInterrupcao(interrupcao: Interrupcao): Response {
  switch (interrupcao) {
    case "PRAZO_LEITURA":
      return erro("ENVIO_EXPIRADO");
    case "CLIENTE":
      return erro("REQUISICAO_CANCELADA");
    case "PRAZO_TOTAL":
    case "PRAZO_BACKEND":
      return erro("TEMPO_ESGOTADO");
  }
}

function tamanhoDeclarado(request: Request): number | "INVALIDO" | undefined {
  const valor = request.headers.get("content-length");
  if (valor === null) {
    return undefined;
  }
  return CONTENT_LENGTH_DECIMAL.test(valor) ? Number(valor) : "INVALIDO";
}

function conteudoAceitoNoIngressoRemoto(request: Request): CodigoErroBff | undefined {
  if (!ehJsonUtf8(request.headers.get("content-type"))) {
    return "TIPO_DE_CONTEUDO_NAO_SUPORTADO";
  }
  if (!codificacaoDeConteudoAceita(request.headers.get("content-encoding"))) {
    return "TIPO_DE_CONTEUDO_NAO_SUPORTADO";
  }
  const declarado = tamanhoDeclarado(request);
  if (declarado === "INVALIDO") {
    return "CORPO_INVALIDO";
  }
  return declarado !== undefined && declarado > LIMITE_CORPO_BYTES ? "CORPO_MUITO_GRANDE" : undefined;
}

const AMBIENTE_REMOTO_DESABILITADO = (): AmbienteIngressoCidadao => ({});

export function criarRegistroOcorrenciaHandler(
  opcoes: OpcoesRegistroOcorrenciaHandler,
): (request: Request) => Promise<Response> {
  const agora = opcoes.agora ?? (() => performance.now());
  const obterAmbienteIngresso = opcoes.obterAmbienteIngresso ?? AMBIENTE_REMOTO_DESABILITADO;
  const prazoLeituraMs = opcoes.prazoLeituraMs ?? PRAZO_LEITURA_MS;
  const prazoTotalMs = opcoes.prazoTotalMs ?? prazoLeituraMs + opcoes.timeoutMs;
  const admissaoRemota = criarAdmissao({
    maxConcorrentes: MAXIMO_CONCORRENTES_REMOTO,
    maxPorJanela: MAXIMO_POR_JANELA_REMOTO,
    janelaMs: JANELA_REMOTO_MS,
    agora,
    prioridade: "QUOTA",
  });

  async function processar(
    request: Request,
    destino: URL,
    chave: ChaveDeIdempotencia,
    tamanhoDeclaradoNoCorpo?: number,
  ): Promise<Response> {
    const controlador = new AbortController();
    let interrupcao: Interrupcao | undefined;
    const interromper = (motivo: Interrupcao): void => {
      if (interrupcao === undefined) {
        interrupcao = motivo;
        controlador.abort();
      }
    };
    const temporizadorTotal = setTimeout(() => interromper("PRAZO_TOTAL"), prazoTotalMs);
    const cancelarPeloCliente = (): void => interromper("CLIENTE");
    request.signal.addEventListener("abort", cancelarPeloCliente, { once: true });
    let temporizadorDaFase: ReturnType<typeof setTimeout> | undefined;
    const iniciarFase = (duracaoMs: number, motivo: Interrupcao): void => {
      clearTimeout(temporizadorDaFase);
      temporizadorDaFase = setTimeout(() => interromper(motivo), duracaoMs);
    };

    try {
      if (request.signal.aborted) {
        return erro("REQUISICAO_CANCELADA");
      }

      let texto: string;
      iniciarFase(prazoLeituraMs, "PRAZO_LEITURA");
      try {
        texto = await lerTextoLimitado(
          request.body,
          LIMITE_CORPO_BYTES,
          controlador.signal,
          tamanhoDeclaradoNoCorpo,
        );
      } catch (falha) {
        if (interrupcao !== undefined || falha instanceof LeituraInterrompidaError) {
          return respostaDeInterrupcao(interrupcao ?? "PRAZO_LEITURA");
        }
        return falha instanceof LimiteExcedidoError ? erro("CORPO_MUITO_GRANDE") : erro("CORPO_INVALIDO");
      }
      clearTimeout(temporizadorDaFase);

      const montagem = montarPayloadRegistro(parseJson(texto));
      if (!montagem.ok) {
        return erro("CORPO_INVALIDO");
      }

      const headers: Record<string, string> = { "Content-Type": "application/json", Accept: "application/json" };
      if (chave.situacao === "VALIDA") {
        headers["Idempotency-Key"] = chave.chave;
      }

      iniciarFase(opcoes.timeoutMs, "PRAZO_BACKEND");
      try {
        const resposta = await fetch(destino, {
          method: "POST",
          headers,
          body: JSON.stringify(montagem.payload),
          cache: "no-store",
          credentials: "omit",
          redirect: "error",
          signal: controlador.signal,
        });
        return await traduzirRespostaDoBackend(resposta, chave.situacao === "VALIDA", controlador.signal);
      } catch (falha) {
        if (interrupcao !== undefined) {
          return respostaDeInterrupcao(interrupcao);
        }
        return falha instanceof CorpoIlegivelError ? erro("RESPOSTA_INVALIDA") : erro("FALHA_DE_COMUNICACAO");
      }
    } finally {
      clearTimeout(temporizadorTotal);
      clearTimeout(temporizadorDaFase);
      request.signal.removeEventListener("abort", cancelarPeloCliente);
    }
  }

  return async function registrarOcorrencia(request: Request): Promise<Response> {
    const ingresso = avaliarIngressoCidadao(request, obterAmbienteIngresso());
    if (!ingresso.ok) {
      return erro(ingresso.recusa);
    }
    const remoto = ingresso.ingresso === "REMOTO";

    const destino = resolverDestino(opcoes.obterOrigem());
    if (destino === undefined) {
      return erro("SERVICO_NAO_CONFIGURADO");
    }

    const chave = lerChaveDeIdempotencia(request);
    if (chave.situacao === "INVALIDA") {
      return erro("CHAVE_IDEMPOTENCIA_INVALIDA");
    }
    if (chave.situacao === "AUSENTE" && remoto) {
      return erro("CHAVE_IDEMPOTENCIA_AUSENTE");
    }

    if (remoto) {
      const recusa = conteudoAceitoNoIngressoRemoto(request);
      if (recusa !== undefined) {
        return erro(recusa);
      }
    } else if (!ehJson(request)) {
      return erro("TIPO_DE_CONTEUDO_NAO_SUPORTADO");
    }
    if (request.signal.aborted) {
      return erro("REQUISICAO_CANCELADA");
    }

    if (!remoto) {
      return processar(request, destino, chave);
    }
    const admissao = admissaoRemota.admitir();
    if (!admissao.admitida) {
      return admissao.codigo === "QUOTA_EXCEDIDA"
        ? erro("QUOTA_EXCEDIDA", { "Retry-After": String(admissao.retryAfterSegundos) })
        : erro("CONCORRENCIA_EXCEDIDA", { "Retry-After": "1" });
    }
    const declarado = tamanhoDeclarado(request);
    try {
      return await processar(request, destino, chave, typeof declarado === "number" ? declarado : undefined);
    } finally {
      admissao.liberar();
    }
  };
}
