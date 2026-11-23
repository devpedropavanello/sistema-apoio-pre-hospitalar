import "server-only";

import { validarOrigem } from "../autenticacao/csrf";

const LIMITE_CORPO_BYTES = 1024;
const LIMITE_RESPOSTA_BYTES = 4096;
const LIMITE_ENDERECO_PONTOS_DE_CODIGO = 500;
const PRAZO_MS = 3_000;
const MAXIMO_CONCORRENTES = 4;
const MAXIMO_POR_JANELA = 30;
const JANELA_MS = 60_000;

const CONTENT_LENGTH_DECIMAL = /^\d+$/;
const TIPO_JSON_UTF8 = /^application\/json(?:[ \t]*;[ \t]*charset=(?:utf-8|"utf-8"))?$/i;
const ORIGEM_CONFIGURADA = /^https?:\/\/([^/]+)\/?$/i;
const HOST_E_PORTA = /^(?:\[[0-9a-f:.]+\]|[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?)(?::\d{1,5})?$/i;

type CodigoErro =
  | "CORPO_INVALIDO"
  | "ORIGEM_NAO_PERMITIDA"
  | "CORPO_MUITO_GRANDE"
  | "TIPO_DE_CONTEUDO_NAO_SUPORTADO"
  | "CONCORRENCIA_EXCEDIDA"
  | "QUOTA_EXCEDIDA"
  | "SERVICO_NAO_CONFIGURADO"
  | "SUGESTAO_INDISPONIVEL"
  | "TEMPO_ESGOTADO"
  | "REQUISICAO_CANCELADA";

const ERROS: Readonly<Record<CodigoErro, { status: number; mensagem: string }>> = {
  CORPO_INVALIDO: { status: 400, mensagem: "O corpo da requisição é inválido ou incompatível com o contrato." },
  ORIGEM_NAO_PERMITIDA: { status: 403, mensagem: "A origem da requisição não é permitida." },
  CORPO_MUITO_GRANDE: { status: 413, mensagem: "O corpo da requisição excede o tamanho permitido." },
  TIPO_DE_CONTEUDO_NAO_SUPORTADO: {
    status: 415,
    mensagem: "O Content-Type deve ser application/json com codificação UTF-8.",
  },
  CONCORRENCIA_EXCEDIDA: { status: 429, mensagem: "Há consultas demais em andamento. Tente novamente em instantes." },
  QUOTA_EXCEDIDA: { status: 429, mensagem: "O limite de consultas foi atingido. Tente novamente mais tarde." },
  SERVICO_NAO_CONFIGURADO: { status: 503, mensagem: "O serviço de sugestão de endereço não está configurado." },
  SUGESTAO_INDISPONIVEL: { status: 503, mensagem: "O serviço de sugestão de endereço está indisponível no momento." },
  TEMPO_ESGOTADO: { status: 504, mensagem: "A consulta de endereço excedeu o tempo limite." },
  REQUISICAO_CANCELADA: { status: 499, mensagem: "A requisição foi cancelada." },
};

const CABECALHOS_RESPOSTA = {
  "Content-Type": "application/json; charset=utf-8",
  "Cache-Control": "no-store",
  "X-Content-Type-Options": "nosniff",
} as const;

export type OpcoesSugestaoEnderecoHandler = {
  obterOrigensPermitidas: () => string | undefined;
  sugerirEndereco: (latitude: number, longitude: number) => string | undefined;
  agora?: () => number;
};

type Coordenadas = { latitude: number; longitude: number };

type ResultadoAdmissao =
  | { admitida: true; liberar: () => void }
  | { admitida: false; codigo: "CONCORRENCIA_EXCEDIDA" }
  | { admitida: false; codigo: "QUOTA_EXCEDIDA"; retryAfterSegundos: number };

type ResultadoLeitura =
  | { situacao: "LIDO"; bytes: Uint8Array }
  | { situacao: "EXCEDIDO" }
  | { situacao: "ILEGIVEL" }
  | { situacao: "INTERROMPIDO" };

type Interrupcao = "TEMPO_ESGOTADO" | "REQUISICAO_CANCELADA";

function responder(status: number, corpo: string, extras: Record<string, string> = {}): Response {
  return new Response(corpo, { status, headers: { ...CABECALHOS_RESPOSTA, ...extras } });
}

function erro(codigo: CodigoErro, extras: Record<string, string> = {}): Response {
  const { status, mensagem } = ERROS[codigo];
  return responder(status, JSON.stringify({ codigo, mensagem }), extras);
}

function ehCaractereDeControle(pontoDeCodigo: number): boolean {
  return pontoDeCodigo <= 0x1f || (pontoDeCodigo >= 0x7f && pontoDeCodigo <= 0x9f);
}

function contemCaractereDeControle(texto: string): boolean {
  for (const caractere of texto) {
    if (ehCaractereDeControle(caractere.codePointAt(0) ?? 0)) {
      return true;
    }
  }
  return false;
}

function canonicalizarOrigem(texto: string): string | undefined {
  if (contemCaractereDeControle(texto)) {
    return undefined;
  }
  const hostEPorta = ORIGEM_CONFIGURADA.exec(texto)?.[1];
  if (hostEPorta === undefined || !HOST_E_PORTA.test(hostEPorta)) {
    return undefined;
  }
  try {
    const url = new URL(texto);
    const somenteOrigem =
      url.username === "" && url.password === "" && url.pathname === "/" && url.search === "" && url.hash === "";
    return somenteOrigem ? url.origin : undefined;
  } catch {
    return undefined;
  }
}

function lerOrigensPermitidas(valor: string | undefined): readonly string[] | undefined {
  if (valor === undefined) {
    return undefined;
  }
  const origens = new Set<string>();
  for (const segmento of valor.split(",")) {
    if (contemCaractereDeControle(segmento)) {
      return undefined;
    }
    const origem = canonicalizarOrigem(segmento.trim());
    if (origem === undefined) {
      return undefined;
    }
    origens.add(origem);
  }
  return [...origens];
}

function tipoDeConteudoAceito(valor: string | null): boolean {
  return valor !== null && TIPO_JSON_UTF8.test(valor);
}

function lerTamanhoDeclarado(valor: string | null): number | "INVALIDO" | undefined {
  if (valor === null) {
    return undefined;
  }
  return CONTENT_LENGTH_DECIMAL.test(valor) ? Number(valor) : "INVALIDO";
}

function criarAdmissao(agora: () => number): () => ResultadoAdmissao {
  const admissoesNaJanela: number[] = [];
  let emAndamento = 0;

  return () => {
    if (emAndamento >= MAXIMO_CONCORRENTES) {
      return { admitida: false, codigo: "CONCORRENCIA_EXCEDIDA" };
    }
    const instante = agora();
    while (admissoesNaJanela.length > 0 && instante - (admissoesNaJanela[0] ?? instante) >= JANELA_MS) {
      admissoesNaJanela.shift();
    }
    const maisAntiga = admissoesNaJanela[0];
    if (admissoesNaJanela.length >= MAXIMO_POR_JANELA && maisAntiga !== undefined) {
      const esperaMs = maisAntiga + JANELA_MS - instante;
      return { admitida: false, codigo: "QUOTA_EXCEDIDA", retryAfterSegundos: Math.max(1, Math.ceil(esperaMs / 1000)) };
    }
    admissoesNaJanela.push(instante);
    emAndamento++;
    let liberada = false;
    return {
      admitida: true,
      liberar: () => {
        if (!liberada) {
          liberada = true;
          emAndamento--;
        }
      },
    };
  };
}

function cancelarEmMelhorEsforco(leitor: ReadableStreamDefaultReader<Uint8Array>): void {
  void leitor.cancel().catch(() => undefined);
}

async function lerCorpoLimitado(
  corpo: ReadableStream<Uint8Array> | null,
  sinal: AbortSignal,
): Promise<ResultadoLeitura> {
  if (corpo === null) {
    return { situacao: "LIDO", bytes: new Uint8Array(0) };
  }
  if (sinal.aborted) {
    return { situacao: "INTERROMPIDO" };
  }
  let leitor: ReadableStreamDefaultReader<Uint8Array>;
  try {
    leitor = corpo.getReader();
  } catch {
    return { situacao: "ILEGIVEL" };
  }

  let sinalizarInterrupcao: () => void = () => undefined;
  const interrupcao = new Promise<"INTERROMPIDO">((resolver) => {
    sinalizarInterrupcao = () => resolver("INTERROMPIDO");
  });
  sinal.addEventListener("abort", sinalizarInterrupcao, { once: true });
  const buffer = new Uint8Array(LIMITE_CORPO_BYTES);
  let total = 0;
  let concluida = false;

  try {
    for (;;) {
      if (sinal.aborted) {
        return { situacao: "INTERROMPIDO" };
      }
      const lido = await Promise.race([leitor.read(), interrupcao]);
      if (lido === "INTERROMPIDO" || sinal.aborted) {
        return { situacao: "INTERROMPIDO" };
      }
      if (lido.done) {
        concluida = true;
        return { situacao: "LIDO", bytes: buffer.subarray(0, total) };
      }
      const pedaco: unknown = lido.value;
      if (!(pedaco instanceof Uint8Array)) {
        return { situacao: "ILEGIVEL" };
      }
      if (pedaco.byteLength > LIMITE_CORPO_BYTES - total) {
        return { situacao: "EXCEDIDO" };
      }
      buffer.set(pedaco, total);
      total += pedaco.byteLength;
    }
  } catch {
    return sinal.aborted ? { situacao: "INTERROMPIDO" } : { situacao: "ILEGIVEL" };
  } finally {
    sinal.removeEventListener("abort", sinalizarInterrupcao);
    if (concluida) {
      leitor.releaseLock();
    } else {
      cancelarEmMelhorEsforco(leitor);
    }
  }
}

function decodificarUtf8(bytes: Uint8Array): string | undefined {
  try {
    return new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  } catch {
    return undefined;
  }
}

function coordenadaValida(valor: unknown, limite: number): valor is number {
  return typeof valor === "number" && Number.isFinite(valor) && valor >= -limite && valor <= limite;
}

function lerCoordenadas(texto: string): Coordenadas | undefined {
  let dados: unknown;
  try {
    dados = JSON.parse(texto);
  } catch {
    return undefined;
  }
  if (typeof dados !== "object" || dados === null || Array.isArray(dados)) {
    return undefined;
  }
  const chaves = Object.keys(dados);
  if (chaves.length !== 2 || !chaves.includes("latitude") || !chaves.includes("longitude")) {
    return undefined;
  }
  const { latitude, longitude } = dados as Record<string, unknown>;
  if (!coordenadaValida(latitude, 90) || !coordenadaValida(longitude, 180)) {
    return undefined;
  }
  return { latitude, longitude };
}

function enderecoSugeridoValido(valor: unknown): valor is string {
  if (typeof valor !== "string" || valor.trim() === "") {
    return false;
  }
  let pontosDeCodigo = 0;
  for (const caractere of valor) {
    pontosDeCodigo++;
    const pontoDeCodigo = caractere.codePointAt(0) ?? 0;
    const quebraDeLinha = pontoDeCodigo === 0x2028 || pontoDeCodigo === 0x2029;
    if (pontosDeCodigo > LIMITE_ENDERECO_PONTOS_DE_CODIGO || ehCaractereDeControle(pontoDeCodigo) || quebraDeLinha) {
      return false;
    }
  }
  return true;
}

function serializarSugestao(endereco: string | undefined): string | undefined {
  const corpo = JSON.stringify(
    endereco === undefined ? { situacao: "SEM_COBERTURA" } : { situacao: "DISPONIVEL", enderecoSugerido: endereco },
  );
  return new TextEncoder().encode(corpo).byteLength <= LIMITE_RESPOSTA_BYTES ? corpo : undefined;
}

export function criarSugestaoEnderecoHandler(
  opcoes: OpcoesSugestaoEnderecoHandler,
): (request: Request) => Promise<Response> {
  const agora = opcoes.agora ?? (() => performance.now());
  const admitir = criarAdmissao(agora);

  function consultarCatalogo(coordenadas: Coordenadas): { endereco: string | undefined } | undefined {
    try {
      const valor: unknown = opcoes.sugerirEndereco(coordenadas.latitude, coordenadas.longitude);
      if (valor === undefined) {
        return { endereco: undefined };
      }
      return enderecoSugeridoValido(valor) ? { endereco: valor } : undefined;
    } catch {
      return undefined;
    }
  }

  async function processarAdmitida(request: Request, prazo: number, tamanhoDeclarado: number | undefined): Promise<Response> {
    let interrupcao: Interrupcao | undefined;
    const controlador = new AbortController();
    const interromper = (motivo: Interrupcao) => {
      if (interrupcao === undefined) {
        interrupcao = motivo;
        controlador.abort();
      }
    };
    const temporizador = setTimeout(() => interromper("TEMPO_ESGOTADO"), Math.max(0, prazo - agora()));
    const cancelarPeloCliente = () => interromper("REQUISICAO_CANCELADA");
    request.signal.addEventListener("abort", cancelarPeloCliente, { once: true });
    const interrompidaOuExpirada = (): Interrupcao | undefined =>
      interrupcao ?? (agora() >= prazo ? "TEMPO_ESGOTADO" : undefined);

    try {
      const leitura = await lerCorpoLimitado(request.body, controlador.signal);
      const interrompida = interrompidaOuExpirada();
      if (interrompida !== undefined) {
        return erro(interrompida);
      }
      if (leitura.situacao === "EXCEDIDO") {
        return erro("CORPO_MUITO_GRANDE");
      }
      if (leitura.situacao !== "LIDO") {
        return erro("CORPO_INVALIDO");
      }
      const { bytes } = leitura;
      if (bytes.byteLength === 0 || (tamanhoDeclarado !== undefined && bytes.byteLength !== tamanhoDeclarado)) {
        return erro("CORPO_INVALIDO");
      }
      const texto = decodificarUtf8(bytes);
      const coordenadas = texto === undefined ? undefined : lerCoordenadas(texto);
      if (coordenadas === undefined) {
        return erro("CORPO_INVALIDO");
      }

      const consulta = consultarCatalogo(coordenadas);
      const interrompidaNaConsulta = interrompidaOuExpirada();
      if (interrompidaNaConsulta !== undefined) {
        return erro(interrompidaNaConsulta);
      }
      const corpo = consulta === undefined ? undefined : serializarSugestao(consulta.endereco);
      if (corpo === undefined) {
        return erro("SUGESTAO_INDISPONIVEL");
      }
      const interrompidaAoFinal = interrompidaOuExpirada();
      return interrompidaAoFinal === undefined ? responder(200, corpo) : erro(interrompidaAoFinal);
    } finally {
      clearTimeout(temporizador);
      request.signal.removeEventListener("abort", cancelarPeloCliente);
    }
  }

  return async function sugerirEnderecoHttp(request: Request): Promise<Response> {
    const prazo = agora() + PRAZO_MS;
    const origensPermitidas = lerOrigensPermitidas(opcoes.obterOrigensPermitidas());
    if (origensPermitidas === undefined) {
      return erro("SERVICO_NAO_CONFIGURADO");
    }
    if (!origensPermitidas.some((origem) => validarOrigem(request, origem).valido)) {
      return erro("ORIGEM_NAO_PERMITIDA");
    }
    if (request.signal.aborted) {
      return erro("REQUISICAO_CANCELADA");
    }
    if (!tipoDeConteudoAceito(request.headers.get("content-type"))) {
      return erro("TIPO_DE_CONTEUDO_NAO_SUPORTADO");
    }
    const tamanhoDeclarado = lerTamanhoDeclarado(request.headers.get("content-length"));
    if (tamanhoDeclarado === "INVALIDO") {
      return erro("CORPO_INVALIDO");
    }
    if (tamanhoDeclarado !== undefined && tamanhoDeclarado > LIMITE_CORPO_BYTES) {
      return erro("CORPO_MUITO_GRANDE");
    }
    if (agora() >= prazo) {
      return erro("TEMPO_ESGOTADO");
    }

    const admissao = admitir();
    if (!admissao.admitida) {
      return admissao.codigo === "QUOTA_EXCEDIDA"
        ? erro("QUOTA_EXCEDIDA", { "Retry-After": String(admissao.retryAfterSegundos) })
        : erro("CONCORRENCIA_EXCEDIDA");
    }
    try {
      return await processarAdmitida(request, prazo, tamanhoDeclarado);
    } catch {
      return erro("SUGESTAO_INDISPONIVEL");
    } finally {
      admissao.liberar();
    }
  };
}
