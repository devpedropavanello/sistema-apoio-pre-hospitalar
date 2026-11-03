import { CorpoIlegivelError, LimiteExcedidoError, lerTextoLimitado } from "./leitura-limitada";
import type { RegistroOcorrenciaConfirmado } from "./tipos";
import { montarPayloadRegistro } from "./validacao";

const CAMINHO_BACKEND = "/api/v1/ocorrencias";
const LIMITE_CORPO_BYTES = 64 * 1024;

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const INSTANTE_ISO = /^(\d{4})-(\d{2})-(\d{2})T\d{2}:\d{2}:\d{2}(\.\d{1,9})?(Z|[+-]\d{2}:\d{2})$/;
const IDENTIFICADOR_DE_ERRO = /^[A-Za-z][A-Za-z0-9_]{0,63}$/;

type CodigoErroBff =
  | "CORPO_INVALIDO"
  | "TIPO_DE_CONTEUDO_NAO_SUPORTADO"
  | "CORPO_MUITO_GRANDE"
  | "SERVICO_NAO_CONFIGURADO"
  | "TEMPO_ESGOTADO"
  | "FALHA_DE_COMUNICACAO"
  | "RESPOSTA_INVALIDA";

const INCERTEZA = "A ocorrência pode ter sido registrada; verifique antes de tentar novamente.";

const MENSAGENS: Record<CodigoErroBff, string> = {
  CORPO_INVALIDO: "O corpo da requisição é inválido ou incompatível com o contrato.",
  TIPO_DE_CONTEUDO_NAO_SUPORTADO: "O Content-Type deve ser application/json.",
  CORPO_MUITO_GRANDE: "O corpo da requisição excede o tamanho permitido.",
  SERVICO_NAO_CONFIGURADO: "O serviço de registro não está configurado.",
  TEMPO_ESGOTADO: `Não foi possível confirmar o registro dentro do tempo limite. ${INCERTEZA}`,
  FALHA_DE_COMUNICACAO: `Não foi possível confirmar o registro por falha de comunicação com o serviço. ${INCERTEZA}`,
  RESPOSTA_INVALIDA: `O serviço respondeu de forma inesperada e o registro não pôde ser confirmado. ${INCERTEZA}`,
};

/** Falhas ocorridas depois do envio ao backend: o registro pode ter sido persistido. */
const CODIGOS_COM_REGISTRO_INCERTO: ReadonlySet<CodigoErroBff> = new Set([
  "TEMPO_ESGOTADO",
  "FALHA_DE_COMUNICACAO",
  "RESPOSTA_INVALIDA",
]);

export type OpcoesRegistroOcorrenciaHandler = {
  /** Origem do backend (esquema, host e porta), lida a cada chamada, somente no servidor. */
  obterOrigem: () => string | undefined;
  /** Tempo máximo total (conexão, envio e leitura da resposta) em milissegundos. */
  timeoutMs: number;
};

const CABECALHOS_RESPOSTA = {
  "Content-Type": "application/json; charset=utf-8",
  "Cache-Control": "no-store",
  "X-Content-Type-Options": "nosniff",
} as const;

function json(status: number, corpo: unknown): Response {
  return new Response(JSON.stringify(corpo), { status, headers: CABECALHOS_RESPOSTA });
}

function erro(status: number, codigo: CodigoErroBff): Response {
  const corpo: { codigo: CodigoErroBff; mensagem: string; registroIncerto?: true } = {
    codigo,
    mensagem: MENSAGENS[codigo],
  };
  if (CODIGOS_COM_REGISTRO_INCERTO.has(codigo)) {
    corpo.registroIncerto = true;
  }
  return json(status, corpo);
}

/** Resolve o destino fixo: somente a origem é configurável; o caminho nunca vem da requisição. */
function resolverDestino(origem: string | undefined): URL | undefined {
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

function diasNoMes(ano: number, mes: number): number {
  const bissexto = (ano % 4 === 0 && ano % 100 !== 0) || ano % 400 === 0;
  return mes === 2 ? (bissexto ? 29 : 28) : [4, 6, 9, 11].includes(mes) ? 30 : 31;
}

/**
 * `Date.parse` aceita dias de calendário inexistentes (ex.: 31/02) e os normaliza para o mês
 * seguinte; por isso o dia é conferido separadamente, sem alterar o texto recebido.
 */
function ehInstanteValido(texto: string): boolean {
  const partes = INSTANTE_ISO.exec(texto);
  if (partes === null || Number.isNaN(Date.parse(texto))) {
    return false;
  }
  const [ano, mes, dia] = [Number(partes[1]), Number(partes[2]), Number(partes[3])];
  return dia >= 1 && dia <= diasNoMes(ano, mes);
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

async function traduzirRespostaDoBackend(resposta: Response): Promise<Response> {
  if (resposta.status === 201) {
    const confirmada = confirmacaoValida(parseJson(await lerTextoLimitado(resposta.body, LIMITE_CORPO_BYTES)));
    return confirmada ? json(201, confirmada) : erro(502, "RESPOSTA_INVALIDA");
  }

  if (resposta.status === 422) {
    const corpo = parseJson(await lerTextoLimitado(resposta.body, LIMITE_CORPO_BYTES));
    if (
      ehObjeto(corpo) &&
      typeof corpo.campo === "string" &&
      IDENTIFICADOR_DE_ERRO.test(corpo.campo) &&
      typeof corpo.codigo === "string" &&
      IDENTIFICADOR_DE_ERRO.test(corpo.codigo)
    ) {
      return json(422, { campo: corpo.campo, codigo: corpo.codigo });
    }
    return erro(502, "RESPOSTA_INVALIDA");
  }

  await resposta.body?.cancel().catch(() => undefined);
  return resposta.status === 400 ? erro(400, "CORPO_INVALIDO") : erro(502, "FALHA_DE_COMUNICACAO");
}

/**
 * Cria o manipulador POST do BFF de registro público de ocorrências:
 * navegador → Route Handler → backend Spring Boot.
 *
 * Não registra logs, não encaminha cookies/Authorization/Origin, não segue redirecionamentos,
 * não repete requisições e não afirma que a ocorrência deixou de ser registrada quando a
 * confirmação não foi recebida.
 */
export function criarRegistroOcorrenciaHandler(
  opcoes: OpcoesRegistroOcorrenciaHandler,
): (request: Request) => Promise<Response> {
  return async function registrarOcorrencia(request: Request): Promise<Response> {
    const destino = resolverDestino(opcoes.obterOrigem());
    if (destino === undefined) {
      return erro(503, "SERVICO_NAO_CONFIGURADO");
    }
    if (!ehJson(request)) {
      return erro(415, "TIPO_DE_CONTEUDO_NAO_SUPORTADO");
    }

    let texto: string;
    try {
      texto = await lerTextoLimitado(request.body, LIMITE_CORPO_BYTES);
    } catch (falha) {
      return falha instanceof LimiteExcedidoError ? erro(413, "CORPO_MUITO_GRANDE") : erro(400, "CORPO_INVALIDO");
    }

    const montagem = montarPayloadRegistro(parseJson(texto));
    if (!montagem.ok) {
      return erro(400, "CORPO_INVALIDO");
    }

    const controlador = new AbortController();
    let expirou = false;
    const temporizador = setTimeout(() => {
      expirou = true;
      controlador.abort();
    }, opcoes.timeoutMs);

    try {
      const resposta = await fetch(destino, {
        method: "POST",
        headers: { "Content-Type": "application/json", Accept: "application/json" },
        body: JSON.stringify(montagem.payload),
        cache: "no-store",
        credentials: "omit",
        redirect: "error",
        signal: controlador.signal,
      });
      return await traduzirRespostaDoBackend(resposta);
    } catch (falha) {
      if (expirou) {
        return erro(504, "TEMPO_ESGOTADO");
      }
      return falha instanceof CorpoIlegivelError
        ? erro(502, "RESPOSTA_INVALIDA")
        : erro(502, "FALHA_DE_COMUNICACAO");
    } finally {
      clearTimeout(temporizador);
    }
  };
}
