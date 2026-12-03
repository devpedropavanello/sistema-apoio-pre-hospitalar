import { afterEach, beforeEach, describe, expect, it, vi, type MockInstance } from "vitest";

import * as rota from "../src/app/api/v1/localizacoes/sugestao-endereco/route";
import { sugerirEndereco } from "../src/lib/localizacao/geocodificador-sintetico";
import {
  criarSugestaoEnderecoHandler,
  type OpcoesSugestaoEnderecoHandler,
} from "../src/lib/localizacao/sugestao-endereco-handler";

const ORIGEM = "http://localhost:3000";
const URL_ROTA = `${ORIGEM}/api/v1/localizacoes/sugestao-endereco`;
const LIMITE_CORPO = 1024;
const ALFA = "Rua Sintética Alfa, 10";
const BETA = "Avenida Sintética Beta, 20";
const MARCADOR_SENSIVEL = "segredo-interno-12.5,-45.25";

const MENSAGENS = {
  CORPO_INVALIDO: "O corpo da requisição é inválido ou incompatível com o contrato.",
  ORIGEM_NAO_PERMITIDA: "A origem da requisição não é permitida.",
  INGRESSO_NAO_AUTORIZADO: "O ingresso da requisição não é permitido.",
  CORPO_MUITO_GRANDE: "O corpo da requisição excede o tamanho permitido.",
  TIPO_DE_CONTEUDO_NAO_SUPORTADO: "O Content-Type deve ser application/json com codificação UTF-8.",
  CONCORRENCIA_EXCEDIDA: "Há consultas demais em andamento. Tente novamente em instantes.",
  QUOTA_EXCEDIDA: "O limite de consultas foi atingido. Tente novamente mais tarde.",
  SERVICO_NAO_CONFIGURADO: "O serviço de sugestão de endereço não está configurado.",
  SUGESTAO_INDISPONIVEL: "O serviço de sugestão de endereço está indisponível no momento.",
  TEMPO_ESGOTADO: "A consulta de endereço excedeu o tempo limite.",
  REQUISICAO_CANCELADA: "A requisição foi cancelada.",
} as const;

type Codigo = keyof typeof MENSAGENS;
type Handler = (request: Request) => Promise<Response>;

type OpcoesRequisicao = {
  corpo?: BodyInit | null;
  tipo?: string | null;
  origem?: string | null;
  headers?: Record<string, string>;
  sinal?: AbortSignal;
};

const espioesConsole: MockInstance[] = [];
let espiaoFetch: MockInstance;

beforeEach(() => {
  for (const metodo of ["log", "info", "warn", "error", "debug"] as const) {
    espioesConsole.push(vi.spyOn(console, metodo));
  }
  espiaoFetch = vi.spyOn(globalThis, "fetch");
});

afterEach(() => {
  for (const espiao of espioesConsole) {
    expect(espiao).not.toHaveBeenCalled();
  }
  expect(espiaoFetch).not.toHaveBeenCalled();
  espioesConsole.length = 0;
  vi.restoreAllMocks();
  vi.unstubAllEnvs();
  vi.useRealTimers();
});

function criar(opcoes: Partial<OpcoesSugestaoEnderecoHandler> = {}): Handler {
  return criarSugestaoEnderecoHandler({
    obterOrigensPermitidas: () => ORIGEM,
    sugerirEndereco,
    ...opcoes,
  });
}

function json(valor: unknown): string {
  return JSON.stringify(valor);
}

function requisicao(opcoes: OpcoesRequisicao = {}): Request {
  const headers = new Headers(opcoes.headers);
  if (opcoes.tipo !== null) {
    headers.set("content-type", opcoes.tipo ?? "application/json");
  }
  if (opcoes.origem !== null) {
    headers.set("origin", opcoes.origem ?? ORIGEM);
  }
  const corpo = opcoes.corpo === undefined ? json({ latitude: 0, longitude: 0 }) : opcoes.corpo;
  const init: RequestInit & { duplex: "half" } = { method: "POST", headers, body: corpo, signal: opcoes.sinal, duplex: "half" };
  return new Request(URL_ROTA, init);
}

function bytes(texto: string): Uint8Array {
  return new TextEncoder().encode(texto);
}

function streamDe(pedacos: Uint8Array[]): ReadableStream<Uint8Array> {
  return new ReadableStream<Uint8Array>({
    start(controlador) {
      for (const pedaco of pedacos) {
        controlador.enqueue(pedaco);
      }
      controlador.close();
    },
  });
}

type StreamPendente = { stream: ReadableStream<Uint8Array>; cancelado: () => boolean; leituras: () => number };

function streamPendente(aoCancelar: () => Promise<void> = async () => undefined): StreamPendente {
  let cancelado = false;
  let leituras = 0;
  const stream = new ReadableStream<Uint8Array>(
    {
      pull() {
        leituras++;
        return new Promise<void>(() => undefined);
      },
      cancel() {
        cancelado = true;
        return aoCancelar();
      },
    },
    { highWaterMark: 0 },
  );
  return { stream, cancelado: () => cancelado, leituras: () => leituras };
}

async function esperarErro(resposta: Response, status: number, codigo: Codigo): Promise<void> {
  expect(resposta.status).toBe(status);
  expect(await resposta.text()).toBe(json({ codigo, mensagem: MENSAGENS[codigo] }));
}

function esperarCabecalhosSeguros(resposta: Response): void {
  expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
  expect(resposta.headers.get("cache-control")).toBe("no-store");
  expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
  expect(resposta.headers.get("set-cookie")).toBeNull();
  expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
  expect(resposta.headers.get("access-control-allow-credentials")).toBeNull();
}

async function microtarefas(): Promise<void> {
  for (let i = 0; i < 10; i++) {
    await Promise.resolve();
  }
}

async function esperarQuatroVagasLivres(handler: Handler): Promise<void> {
  const controladores = Array.from({ length: 4 }, () => new AbortController());
  const pendentes = controladores.map((controlador) =>
    handler(requisicao({ corpo: streamPendente().stream, sinal: controlador.signal })),
  );
  const excedente = requisicao({ corpo: streamPendente().stream });
  await esperarErro(await handler(excedente), 429, "CONCORRENCIA_EXCEDIDA");
  for (const controlador of controladores) {
    controlador.abort();
  }
  for (const pendente of pendentes) {
    await esperarErro(await pendente, 499, "REQUISICAO_CANCELADA");
  }
}

describe("sugerirEndereco (catálogo sintético)", () => {
  it.each([
    [0, 0, ALFA],
    [12.5, -45.25, BETA],
  ])("sugere endereço para (%s, %s)", (latitude, longitude, esperado) => {
    expect(sugerirEndereco(latitude, longitude)).toBe(esperado);
  });

  it("é determinístico em repetições", () => {
    const resultados = Array.from({ length: 5 }, () => [sugerirEndereco(0, 0), sugerirEndereco(12.5, -45.25)]);
    expect(new Set(resultados.map((par) => par.join("|"))).size).toBe(1);
  });

  it.each([
    [12.5, -45.2501],
    [-45.25, 12.5],
    [12.5, 45.25],
    [-12.5, -45.25],
    [12.50001, -45.25],
    [0, 0.000001],
    [90, 180],
    [-90, -180],
    [Number.NaN, Number.NaN],
  ])("não tem cobertura para (%s, %s)", (latitude, longitude) => {
    expect(sugerirEndereco(latitude, longitude)).toBeUndefined();
  });

  it("trata zero negativo como zero", () => {
    expect(sugerirEndereco(-0, -0)).toBe(ALFA);
    expect(sugerirEndereco(-0, 0)).toBe(ALFA);
  });
});

describe("contrato de sucesso", () => {
  it("devolve DISPONIVEL com envelope exato e cabeçalhos seguros", async () => {
    const resposta = await criar()(requisicao());

    expect(resposta.status).toBe(200);
    esperarCabecalhosSeguros(resposta);
    expect(resposta.headers.get("retry-after")).toBeNull();
    expect(await resposta.text()).toBe(json({ situacao: "DISPONIVEL", enderecoSugerido: ALFA }));
  });

  it("devolve a segunda fixture", async () => {
    const resposta = await criar()(requisicao({ corpo: json({ latitude: 12.5, longitude: -45.25 }) }));

    expect(await resposta.text()).toBe(json({ situacao: "DISPONIVEL", enderecoSugerido: BETA }));
  });

  it("devolve SEM_COBERTURA sem eco das coordenadas", async () => {
    const resposta = await criar()(requisicao({ corpo: json({ latitude: 12.5, longitude: -45.2501 }) }));

    expect(resposta.status).toBe(200);
    esperarCabecalhosSeguros(resposta);
    const texto = await resposta.text();
    expect(texto).toBe(json({ situacao: "SEM_COBERTURA" }));
    expect(texto).not.toContain("45");
  });

  it.each([
    [90, 180],
    [-90, -180],
    [-0, -0],
  ])("aceita limites inclusivos e zero negativo (%s, %s)", async (latitude, longitude) => {
    const resposta = await criar()(requisicao({ corpo: `{"latitude":${Object.is(latitude, -0) ? "-0" : latitude},"longitude":${Object.is(longitude, -0) ? "-0" : longitude}}` }));

    expect(resposta.status).toBe(200);
  });

  it("chama o provedor exatamente uma vez com os eixos na ordem recebida", async () => {
    const provedor = vi.fn<(latitude: number, longitude: number) => string | undefined>(() => undefined);

    await criar({ sugerirEndereco: provedor })(requisicao({ corpo: json({ longitude: -45.25, latitude: 12.5 }) }));

    expect(provedor).toHaveBeenCalledTimes(1);
    expect(provedor).toHaveBeenCalledWith(12.5, -45.25);
  });
});

describe("validação do JSON", () => {
  it.each([
    ["vazio", ""],
    ["array", "[0,0]"],
    ["null", "null"],
    ["número primitivo", "0"],
    ["string primitiva", '"0,0"'],
    ["latitude ausente", json({ longitude: 0 })],
    ["longitude ausente", json({ latitude: 0 })],
    ["latitude null", json({ latitude: null, longitude: 0 })],
    ["longitude null", json({ latitude: 0, longitude: null })],
    ["string numérica", json({ latitude: "0", longitude: 0 })],
    ["booleano", json({ latitude: false, longitude: 0 })],
    ["objeto aninhado", json({ latitude: { valor: 0 }, longitude: 0 })],
    ["array no eixo", json({ latitude: [0], longitude: 0 })],
    ["campo url", json({ latitude: 0, longitude: 0, url: "http://exemplo.test" })],
    ["campo endereco", json({ latitude: 0, longitude: 0, endereco: "Rua" })],
    ["campo precisaoMetros", json({ latitude: 0, longitude: 0, precisaoMetros: 5 })],
    ["identificador arbitrário", json({ latitude: 0, longitude: 0, id: "9c634733-8067-4ad6-9ddc-a792a1b95b0f" })],
    ["__proto__", '{"latitude":0,"longitude":0,"__proto__":{}}'],
    ["latitude acima", json({ latitude: 90.000001, longitude: 0 })],
    ["latitude abaixo", json({ latitude: -90.5, longitude: 0 })],
    ["longitude acima", json({ latitude: 0, longitude: 180.1 })],
    ["longitude abaixo", json({ latitude: 0, longitude: -181 })],
    ["expoente extremo positivo", '{"latitude":1e400,"longitude":0}'],
    ["expoente extremo negativo", '{"latitude":0,"longitude":-1e400}'],
    ["NaN literal", '{"latitude":NaN,"longitude":0}'],
    ["JSON malformado", '{"latitude":0,"longitude":0'],
    ["somente espaços", "   "],
  ])("rejeita %s com 400", async (_nome, corpo) => {
    const provedor = vi.fn(sugerirEndereco);

    await esperarErro(await criar({ sugerirEndereco: provedor })(requisicao({ corpo })), 400, "CORPO_INVALIDO");
    expect(provedor).not.toHaveBeenCalled();
  });

  it("rejeita corpo ausente com 400", async () => {
    await esperarErro(await criar()(requisicao({ corpo: null })), 400, "CORPO_INVALIDO");
  });

  it("rejeita UTF-8 inválido com 400", async () => {
    const corpo = new Uint8Array([...bytes('{"latitude":0,"longitude":0,"x":"'), 0xc3, 0x28, ...bytes('"}')]);

    await esperarErro(await criar()(requisicao({ corpo })), 400, "CORPO_INVALIDO");
  });

  it("não ecoa o corpo recebido no erro", async () => {
    const resposta = await criar()(requisicao({ corpo: json({ latitude: 0, longitude: 0, url: MARCADOR_SENSIVEL }) }));

    expect(await resposta.text()).not.toContain(MARCADOR_SENSIVEL);
  });

  it("ignora coordenadas na query string", async () => {
    const request = new Request(`${URL_ROTA}?latitude=0&longitude=0`, {
      method: "POST",
      headers: { "content-type": "application/json", origin: ORIGEM },
      body: "",
    });

    await esperarErro(await criar()(request), 400, "CORPO_INVALIDO");
  });
});

describe("Content-Type", () => {
  it.each([
    "application/json",
    "application/json; charset=utf-8",
    "Application/JSON; Charset=UTF-8",
    'application/json;charset="utf-8"',
    "application/json ;  charset=utf-8",
  ])("aceita %j", async (tipo) => {
    expect((await criar()(requisicao({ tipo }))).status).toBe(200);
  });

  it.each([
    ["ausente", null],
    ["vazio", ""],
    ["texto", "text/plain"],
    ["formulário", "application/x-www-form-urlencoded"],
    ["sufixo json", "application/problem+json"],
    ["prefixo enganoso", "application/jsonp"],
    ["charset latin1", "application/json; charset=iso-8859-1"],
    ["charset utf-16", "application/json; charset=utf-16"],
    ["parâmetro extra", "application/json; charset=utf-8; boundary=x"],
    ["parâmetro não aprovado", "application/json; version=1"],
    ["ponto e vírgula vazio", "application/json;"],
    ["charset vazio", "application/json; charset="],
    ["aspas abertas", 'application/json; charset="utf-8'],
    ["lista", "application/json, text/plain"],
    ["substring", "text/plain; x=application/json"],
  ])("rejeita %s com 415", async (_nome, tipo) => {
    await esperarErro(await criar()(requisicao({ tipo })), 415, "TIPO_DE_CONTEUDO_NAO_SUPORTADO");
  });
});

describe("tamanho do corpo", () => {
  function corpoComTamanho(tamanho: number): string {
    const base = json({ latitude: 0, longitude: 0 });
    return base + " ".repeat(tamanho - base.length);
  }

  it("aceita exatamente 1.024 bytes", async () => {
    const corpo = corpoComTamanho(LIMITE_CORPO);
    expect(bytes(corpo).byteLength).toBe(LIMITE_CORPO);

    expect((await criar()(requisicao({ corpo }))).status).toBe(200);
  });

  it("rejeita 1.025 bytes reais sem Content-Length", async () => {
    await esperarErro(await criar()(requisicao({ corpo: corpoComTamanho(LIMITE_CORPO + 1) })), 413, "CORPO_MUITO_GRANDE");
  });

  it("aceita corpo fragmentado em blocos", async () => {
    const texto = corpoComTamanho(LIMITE_CORPO);
    const pedacos = [0, 5, 300, 700].map((inicio, i, lista) => bytes(texto).subarray(inicio, lista[i + 1] ?? LIMITE_CORPO));

    expect((await criar()(requisicao({ corpo: streamDe(pedacos) }))).status).toBe(200);
  });

  it("rejeita a partir do primeiro byte excedente em blocos e cancela a leitura", async () => {
    let cancelado = false;
    const pedacos = [bytes(" ".repeat(1000)), bytes(" ".repeat(25)), bytes(" ".repeat(10))];
    const stream = new ReadableStream<Uint8Array>(
      {
        pull(controlador) {
          const proximo = pedacos.shift();
          if (proximo === undefined) {
            controlador.close();
          } else {
            controlador.enqueue(proximo);
          }
        },
        cancel() {
          cancelado = true;
        },
      },
      { highWaterMark: 0 },
    );

    await esperarErro(await criar()(requisicao({ corpo: stream })), 413, "CORPO_MUITO_GRANDE");
    expect(cancelado).toBe(true);
    expect(pedacos).toHaveLength(1);
  });

  it("rejeita Content-Length declarado acima do limite antes da admissão e sem ler", async () => {
    const pendente = streamPendente();
    const request = requisicao({ corpo: pendente.stream, headers: { "content-length": "1025" } });

    await esperarErro(await criar()(request), 413, "CORPO_MUITO_GRANDE");
    expect(pendente.leituras()).toBe(0);
    expect(request.bodyUsed).toBe(false);
  });

  it.each(["abc", "-1", "1.5", "1e3", "", " ", "10, 10", "+10"])("rejeita Content-Length malformado %j com 400", async (valor) => {
    await esperarErro(await criar()(requisicao({ headers: { "content-length": valor } })), 400, "CORPO_INVALIDO");
  });

  it("aceita Content-Length consistente", async () => {
    const corpo = json({ latitude: 0, longitude: 0 });

    expect((await criar()(requisicao({ corpo, headers: { "content-length": String(corpo.length) } }))).status).toBe(200);
  });

  it.each([
    ["maior que o recebido", 1],
    ["menor que o recebido", -1],
  ])("rejeita Content-Length %s com 400", async (_nome, delta) => {
    const corpo = json({ latitude: 0, longitude: 0 });

    await esperarErro(
      await criar()(requisicao({ corpo, headers: { "content-length": String(corpo.length + delta) } })),
      400,
      "CORPO_INVALIDO",
    );
  });

  it("rejeita leitor que entrega bloco não binário", async () => {
    const stream = new ReadableStream({
      start(controlador) {
        controlador.enqueue("texto" as unknown as Uint8Array);
        controlador.close();
      },
    });

    await esperarErro(await criar()(requisicao({ corpo: stream as ReadableStream<Uint8Array> })), 400, "CORPO_INVALIDO");
  });
});

describe("origem e configuração", () => {
  it.each([
    ["ausente", null],
    ["null", "null"],
    ["host semelhante", "http://localhost:3000.exemplo.test"],
    ["porta diferente", "http://localhost:3001"],
    ["esquema diferente", "https://localhost:3000"],
    ["com caminho", "http://localhost:3000/"],
    ["com caixa diferente", "http://LOCALHOST:3000"],
    ["não cadastrada", "http://exemplo.test"],
  ])("rejeita Origin %s com 403 sem ler o corpo", async (_nome, origem) => {
    const request = requisicao({ origem });

    await esperarErro(await criar()(request), 403, "ORIGEM_NAO_PERMITIDA");
    expect(request.bodyUsed).toBe(false);
  });

  it("rejeita Origin múltiplo", async () => {
    const headers = new Headers({ "content-type": "application/json" });
    headers.append("origin", ORIGEM);
    headers.append("origin", ORIGEM);
    const request = new Request(URL_ROTA, { method: "POST", headers, body: json({ latitude: 0, longitude: 0 }) });

    await esperarErro(await criar()(request), 403, "ORIGEM_NAO_PERMITIDA");
  });

  it("não aceita Host, X-Forwarded-Host, Referer ou URL como substitutos de Origin", async () => {
    const request = requisicao({
      origem: null,
      headers: { host: "localhost:3000", "x-forwarded-host": "localhost:3000", "x-forwarded-proto": "http", referer: `${ORIGEM}/` },
    });

    await esperarErro(await criar()(request), 403, "ORIGEM_NAO_PERMITIDA");
  });

  it("ignora cabeçalhos de proxy divergentes quando Origin é permitido", async () => {
    const request = requisicao({ headers: { "x-forwarded-host": "atacante.test", referer: "http://atacante.test/" } });

    expect((await criar()(request)).status).toBe(200);
  });

  it.each([
    ["CSV válida", "https://pwa.exemplo.test, http://localhost:3000", ORIGEM],
    ["barra final única", "http://localhost:3000/", ORIGEM],
    ["caixa e porta padrão canonicalizadas", "HTTP://PWA.EXEMPLO.TEST:80", "http://pwa.exemplo.test"],
    ["duplicadas equivalentes", "http://localhost:3000,http://localhost:3000/", ORIGEM],
    ["IPv6 com porta", "http://[::1]:3000", "http://[::1]:3000"],
  ])("aceita configuração %s", async (_nome, configuracao, origem) => {
    const resposta = await criar({ obterOrigensPermitidas: () => configuracao })(requisicao({ origem }));

    expect(resposta.status).toBe(200);
  });

  it.each([
    ["ausente", undefined],
    ["vazia", ""],
    ["somente espaços", "   "],
    ["segmento vazio", "http://localhost:3000,,https://pwa.exemplo.test"],
    ["vírgula final", "http://localhost:3000,"],
    ["parcialmente inválida", "http://localhost:3000,ftp://exemplo.test"],
    ["sem esquema", "localhost:3000"],
    ["caminho", "http://localhost:3000/app"],
    ["caminho normalizável", "http://localhost:3000/."],
    ["barras duplicadas", "http://localhost:3000//"],
    ["credenciais", "http://usuario:senha@localhost:3000"],
    ["usuário", "http://usuario@localhost:3000"],
    ["query", "http://localhost:3000?x=1"],
    ["query vazia", "http://localhost:3000/?"],
    ["fragmento", "http://localhost:3000#x"],
    ["wildcard", "http://*.exemplo.test"],
    ["wildcard total", "*"],
    ["barra invertida", "http:\\\\localhost:3000"],
    ["tabulação interna", "http://local\thost:3000"],
    ["controle", "http://localhost:3000\u0000"],
    ["porta vazia", "http://localhost:"],
    ["porta inválida", "http://localhost:70000"],
    ["null", "null"],
    ["arquivo", "file:///tmp"],
  ])("responde 503 com configuração %s sem ler o corpo", async (_nome, configuracao) => {
    const request = requisicao();

    await esperarErro(await criar({ obterOrigensPermitidas: () => configuracao })(request), 503, "SERVICO_NAO_CONFIGURADO");
    expect(request.bodyUsed).toBe(false);
  });

  it.each([
    ["sem espaços", "http://localhost:3000", ORIGEM],
    ["com espaços comuns nas bordas", "   http://localhost:3000  ", ORIGEM],
    ["com duas origens e espaços comuns", "  https://pwa.exemplo.test ,  http://localhost:3000  ", "https://pwa.exemplo.test"],
    ["com porta não padrão", "http://pwa.exemplo.test:8080", "http://pwa.exemplo.test:8080"],
    ["HTTPS", "https://pwa.exemplo.test", "https://pwa.exemplo.test"],
    ["HTTPS com porta não padrão", "https://pwa.exemplo.test:8443", "https://pwa.exemplo.test:8443"],
    ["IPv6 sem porta", "http://[::1]", "http://[::1]"],
  ])("aceita configuração válida %s", async (_nome, configuracao, origem) => {
    const resposta = await criar({ obterOrigensPermitidas: () => configuracao })(requisicao({ origem }));

    expect(resposta.status).toBe(200);
  });

  const CONFIGURACOES_COM_CONTROLE: readonly (readonly [string, string])[] = [
    ["TAB na borda inicial", "\thttp://localhost:3000"],
    ["TAB na borda final", "http://localhost:3000\t"],
    ["CR na borda inicial", "\rhttp://localhost:3000"],
    ["CR na borda final", "http://localhost:3000\r"],
    ["LF na borda inicial", "\nhttp://localhost:3000"],
    ["LF na borda final", "http://localhost:3000\n"],
    ["CRLF nas bordas", "\r\nhttp://localhost:3000\r\n"],
    ["VT na borda final", "http://localhost:3000\u000b"],
    ["FF na borda inicial", "\u000chttp://localhost:3000"],
    ["espaço comum seguido de TAB na borda", " \thttp://localhost:3000 "],
    ["DEL na borda final", "http://localhost:3000\u007f"],
    ["C1 NEL na borda final", "http://localhost:3000\u0085"],
    ["C0 interno", "http://local\u0001host:3000"],
    ["C0 US interno", "http://localhost\u001f:3000"],
    ["C1 interno", "http://local\u0085host:3000"],
    ["C1 CSI interno", "http://local\u009bhost:3000"],
    ["segmento inválido antes de outro válido", "https://pwa.exemplo.test\n,http://localhost:3000"],
    ["segmento válido seguido de outro inválido", "http://localhost:3000,https://pwa.exemplo.test\r\n"],
    ["CSV parcialmente válida", "http://localhost:3000, https://pwa.exemplo.test ,\thttp://[::1]:3000"],
  ];

  it.each(CONFIGURACOES_COM_CONTROLE)(
    "responde 503 com %s sem ler o corpo nem consultar o catálogo",
    async (_nome, configuracao) => {
      expect(configuracao).toMatch(/[\u0000-\u001f\u007f-\u009f]/u);
      const provedor = vi.fn(sugerirEndereco);
      const request = requisicao();

      const resposta = await criar({ obterOrigensPermitidas: () => configuracao, sugerirEndereco: provedor })(request);

      esperarCabecalhosSeguros(resposta);
      await esperarErro(resposta, 503, "SERVICO_NAO_CONFIGURADO");
      expect(provedor).not.toHaveBeenCalled();
      expect(request.bodyUsed).toBe(false);
      expect(request.body?.locked).toBe(false);
    },
  );

  it("configurações com controles não consomem quota nem vagas", async () => {
    let configuracao: string | undefined;
    const handler = criar({ agora: () => 0, obterOrigensPermitidas: () => configuracao });
    for (const [, invalida] of CONFIGURACOES_COM_CONTROLE) {
      configuracao = invalida;
      for (let i = 0; i < 2; i++) {
        expect((await handler(requisicao())).status).toBe(503);
      }
    }

    configuracao = ORIGEM;
    for (let i = 0; i < 30; i++) {
      expect((await handler(requisicao())).status).toBe(200);
    }
    await esperarErro(await handler(requisicao()), 429, "QUOTA_EXCEDIDA");
  });

  it("não ecoa Origin nem configuração no erro", async () => {
    const resposta = await criar({ obterOrigensPermitidas: () => "http://localhost:3000" })(
      requisicao({ origem: `http://${MARCADOR_SENSIVEL}.test` }),
    );

    expect(await resposta.text()).not.toContain(MARCADOR_SENSIVEL);
  });
});

describe("admissão", () => {
  it("admite quatro consultas pendentes e recusa a quinta sem ler o corpo", async () => {
    const handler = criar();
    const controladores = Array.from({ length: 4 }, () => new AbortController());
    const streams = controladores.map(() => streamPendente());
    const pendentes = controladores.map((controlador, i) =>
      handler(requisicao({ corpo: streams[i]?.stream, sinal: controlador.signal })),
    );
    const quinta = streamPendente();
    const requestQuinta = requisicao({ corpo: quinta.stream });

    await esperarErro(await handler(requestQuinta), 429, "CONCORRENCIA_EXCEDIDA");
    expect(quinta.leituras()).toBe(0);
    expect(requestQuinta.bodyUsed).toBe(false);
    expect(requestQuinta.body?.locked).toBe(false);

    for (const controlador of controladores) {
      controlador.abort();
    }
    await Promise.all(pendentes);
    expect(streams.every((stream) => stream.cancelado())).toBe(true);
  });

  it("recusas por concorrência não consomem quota", async () => {
    let agora = 0;
    const handler = criar({ agora: () => agora });
    const controladores = Array.from({ length: 4 }, () => new AbortController());
    const pendentes = controladores.map((controlador) =>
      handler(requisicao({ corpo: streamPendente().stream, sinal: controlador.signal })),
    );
    for (let i = 0; i < 10; i++) {
      expect((await handler(requisicao())).status).toBe(429);
    }
    for (const controlador of controladores) {
      controlador.abort();
    }
    await Promise.all(pendentes);
    agora = 1;

    for (let i = 0; i < 26; i++) {
      expect((await handler(requisicao())).status).toBe(200);
    }
    await esperarErro(await handler(requisicao()), 429, "QUOTA_EXCEDIDA");
  });

  it("permite 30 admissões, rejeita a 31ª com Retry-After e reabre exatamente aos 60 s", async () => {
    let agora = 1_000;
    const handler = criar({ agora: () => agora });
    expect((await handler(requisicao())).status).toBe(200);
    agora = 11_000;
    for (let i = 0; i < 29; i++) {
      expect((await handler(requisicao())).status).toBe(200);
    }

    agora = 16_000;
    const recusada = await handler(requisicao());
    expect(recusada.headers.get("retry-after")).toBe("45");
    esperarCabecalhosSeguros(recusada);
    await esperarErro(recusada, 429, "QUOTA_EXCEDIDA");

    agora = 60_999;
    expect((await handler(requisicao())).headers.get("retry-after")).toBe("1");

    agora = 61_000;
    expect((await handler(requisicao())).status).toBe(200);
    const seguinte = await handler(requisicao());
    expect(seguinte.status).toBe(429);
    expect(seguinte.headers.get("retry-after")).toBe("10");
  });

  it("recusas por quota não ocupam a janela", async () => {
    let agora = 0;
    const handler = criar({ agora: () => agora });
    for (let i = 0; i < 30; i++) {
      await handler(requisicao());
    }
    agora = 30_000;
    for (let i = 0; i < 5; i++) {
      expect((await handler(requisicao())).status).toBe(429);
    }

    agora = 60_000;
    for (let i = 0; i < 30; i++) {
      expect((await handler(requisicao())).status).toBe(200);
    }
  });

  it("conta como admitidas as requisições que falham depois da reserva", async () => {
    const agora = 0;
    const handler = criar({ agora: () => agora });
    for (let i = 0; i < 30; i++) {
      expect((await handler(requisicao({ corpo: "invalido" }))).status).toBe(400);
    }

    await esperarErro(await handler(requisicao()), 429, "QUOTA_EXCEDIDA");
  });

  it("recusas anteriores à admissão não consomem quota", async () => {
    const handler = criar({ agora: () => 0 });
    for (let i = 0; i < 40; i++) {
      await handler(requisicao({ origem: "http://exemplo.test" }));
      await handler(requisicao({ tipo: "text/plain" }));
      await handler(requisicao({ headers: { "content-length": "2048" } }));
    }

    for (let i = 0; i < 30; i++) {
      expect((await handler(requisicao())).status).toBe(200);
    }
  });

  it("mantém estados de admissão independentes por handler", async () => {
    const primeiro = criar({ agora: () => 0 });
    const segundo = criar({ agora: () => 0 });
    for (let i = 0; i < 30; i++) {
      await primeiro(requisicao());
    }

    expect((await primeiro(requisicao())).status).toBe(429);
    expect((await segundo(requisicao())).status).toBe(200);
  });

  it.each<[string, () => Partial<OpcoesSugestaoEnderecoHandler>, OpcoesRequisicao, number]>([
    ["sucesso", () => ({}), {}, 200],
    ["corpo inválido", () => ({}), { corpo: json({ latitude: "0", longitude: 0 }) }, 400],
    ["JSON inválido", () => ({}), { corpo: "{" }, 400],
    ["corpo excedente", () => ({}), { corpo: " ".repeat(LIMITE_CORPO + 1) }, 413],
    [
      "erro de stream",
      () => ({}),
      {
        corpo: new ReadableStream<Uint8Array>({
          pull(controlador) {
            controlador.error(new Error(MARCADOR_SENSIVEL));
          },
        }),
      },
      400,
    ],
    [
      "erro do provedor",
      () => ({
        sugerirEndereco: () => {
          throw new Error(MARCADOR_SENSIVEL);
        },
      }),
      {},
      503,
    ],
  ])("libera a vaga após %s", async (_nome, opcoes, opcoesRequisicao, status) => {
    const handler = criar(opcoes());

    const resposta = await handler(requisicao(opcoesRequisicao));
    expect(resposta.status).toBe(status);
    expect(await resposta.text()).not.toContain(MARCADOR_SENSIVEL);

    await esperarQuatroVagasLivres(handler);
  });
});

describe("prazo e cancelamento", () => {
  it("responde 499 com sinal previamente abortado sem admitir nem ler", async () => {
    const handler = criar({ agora: () => 0 });
    const controlador = new AbortController();
    controlador.abort();
    const pendente = streamPendente();
    const request = requisicao({ corpo: pendente.stream, sinal: controlador.signal });

    await esperarErro(await handler(request), 499, "REQUISICAO_CANCELADA");
    expect(pendente.leituras()).toBe(0);
    for (let i = 0; i < 30; i++) {
      expect((await handler(requisicao())).status).toBe(200);
    }
  });

  it("responde 499 ao cancelamento durante a leitura, cancela o leitor e libera a vaga", async () => {
    const handler = criar();
    const controlador = new AbortController();
    const pendente = streamPendente();

    const resposta = handler(requisicao({ corpo: pendente.stream, sinal: controlador.signal }));
    await microtarefas();
    expect(pendente.leituras()).toBe(1);
    controlador.abort();

    await esperarErro(await resposta, 499, "REQUISICAO_CANCELADA");
    expect(pendente.cancelado()).toBe(true);
    await esperarQuatroVagasLivres(handler);
  });

  it("não espera um cancelamento do leitor que nunca termina", async () => {
    const handler = criar();
    const controlador = new AbortController();
    const pendente = streamPendente(() => new Promise<void>(() => undefined));

    const resposta = handler(requisicao({ corpo: pendente.stream, sinal: controlador.signal }));
    await microtarefas();
    controlador.abort();

    await esperarErro(await resposta, 499, "REQUISICAO_CANCELADA");
    expect(pendente.cancelado()).toBe(true);
    await esperarQuatroVagasLivres(handler);
  });

  it("tolera rejeição do cancelamento do leitor", async () => {
    const handler = criar();
    const controlador = new AbortController();
    const pendente = streamPendente(() => Promise.reject(new Error(MARCADOR_SENSIVEL)));

    const resposta = handler(requisicao({ corpo: pendente.stream, sinal: controlador.signal }));
    await microtarefas();
    controlador.abort();

    await esperarErro(await resposta, 499, "REQUISICAO_CANCELADA");
    await esperarQuatroVagasLivres(handler);
  });

  it("responde 504 quando o stream não termina em 3 s, limpa timer e listeners e libera a vaga", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "performance"] });
    const handler = criar();
    const pendente = streamPendente(() => new Promise<void>(() => undefined));
    const request = requisicao({ corpo: pendente.stream });
    const adicionar = vi.spyOn(request.signal, "addEventListener");
    const remover = vi.spyOn(request.signal, "removeEventListener");

    const resposta = handler(request);
    await vi.advanceTimersByTimeAsync(2_999);
    let concluida = false;
    void resposta.then(() => {
      concluida = true;
    });
    await microtarefas();
    expect(concluida).toBe(false);
    await vi.advanceTimersByTimeAsync(1);

    await esperarErro(await resposta, 504, "TEMPO_ESGOTADO");
    expect(pendente.cancelado()).toBe(true);
    expect(vi.getTimerCount()).toBe(0);
    const ouvintesAdicionados = adicionar.mock.calls.filter(([evento]) => evento === "abort").map(([, ouvinte]) => ouvinte);
    const ouvintesRemovidos = remover.mock.calls.filter(([evento]) => evento === "abort").map(([, ouvinte]) => ouvinte);
    expect(ouvintesAdicionados.length).toBeGreaterThan(0);
    expect(ouvintesRemovidos).toEqual(expect.arrayContaining(ouvintesAdicionados));
    vi.useRealTimers();
    await esperarQuatroVagasLivres(handler);
  });

  it("limpa timer e listeners após sucesso", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "performance"] });
    const request = requisicao();
    const adicionar = vi.spyOn(request.signal, "addEventListener");
    const remover = vi.spyOn(request.signal, "removeEventListener");

    expect((await criar()(request)).status).toBe(200);

    expect(vi.getTimerCount()).toBe(0);
    const adicionados = adicionar.mock.calls.filter(([evento]) => evento === "abort").map(([, ouvinte]) => ouvinte);
    const removidos = remover.mock.calls.filter(([evento]) => evento === "abort").map(([, ouvinte]) => ouvinte);
    expect(removidos).toEqual(expect.arrayContaining(adicionados));
  });

  it("preserva 504 quando o cancelamento ocorre logo após o prazo, antes da retomada", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "performance"] });
    const controlador = new AbortController();
    const resposta = criar()(requisicao({ corpo: streamPendente().stream, sinal: controlador.signal }));
    await microtarefas();

    vi.advanceTimersByTime(3_000);
    controlador.abort();

    await esperarErro(await resposta, 504, "TEMPO_ESGOTADO");
  });

  it("preserva 499 quando o prazo vence logo após o cancelamento, antes da retomada", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "performance"] });
    const controlador = new AbortController();
    const resposta = criar()(requisicao({ corpo: streamPendente().stream, sinal: controlador.signal }));
    await microtarefas();

    controlador.abort();
    vi.advanceTimersByTime(3_000);

    await esperarErro(await resposta, 499, "REQUISICAO_CANCELADA");
  });

  it("responde 504 quando o prazo vence durante a leitura concluída", async () => {
    let agora = 0;
    const provedor = vi.fn(sugerirEndereco);
    const stream = new ReadableStream<Uint8Array>({
      pull(controlador) {
        agora = 3_000;
        controlador.enqueue(bytes(json({ latitude: 0, longitude: 0 })));
        controlador.close();
      },
    });

    const resposta = await criar({ agora: () => agora, sugerirEndereco: provedor })(requisicao({ corpo: stream }));

    await esperarErro(resposta, 504, "TEMPO_ESGOTADO");
    expect(provedor).not.toHaveBeenCalled();
  });

  it("responde 504 quando o prazo vence durante a consulta ao catálogo", async () => {
    let agora = 0;
    const handler = criar({
      agora: () => agora,
      sugerirEndereco: () => {
        agora = 3_000;
        return MARCADOR_SENSIVEL;
      },
    });

    const resposta = await handler(requisicao());

    await esperarErro(resposta, 504, "TEMPO_ESGOTADO");
  });

  it("conclui dentro do prazo quando falta 1 ms", async () => {
    let agora = 0;
    const handler = criar({
      agora: () => agora,
      sugerirEndereco: () => {
        agora = 2_999;
        return ALFA;
      },
    });

    expect((await handler(requisicao())).status).toBe(200);
  });

  it("permite a consulta seguinte após timeout", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "performance"] });
    const handler = criar();
    const resposta = handler(requisicao({ corpo: streamPendente().stream }));
    await vi.advanceTimersByTimeAsync(3_000);
    expect((await resposta).status).toBe(504);

    expect((await handler(requisicao())).status).toBe(200);
  });
});

describe("validação da saída do provedor", () => {
  it.each<[string, unknown]>([
    ["em branco", "   "],
    ["vazia", ""],
    ["com NUL", "Rua\u0000Alfa"],
    ["com tabulação", "Rua\tAlfa"],
    ["com quebra de linha", "Rua\nAlfa"],
    ["com retorno de carro", "Rua\rAlfa"],
    ["com controle C1", "Rua\u0085Alfa"],
    ["com DEL", "Rua\u007fAlfa"],
    ["com separador de linha", "Rua Alfa"],
    ["acima de 500 pontos de código", "a".repeat(501)],
    ["acima de 500 pontos de código astrais", "😀".repeat(501)],
    ["número", 10],
    ["objeto", { endereco: ALFA }],
    ["null", null],
    ["promise", Promise.resolve(ALFA)],
  ])("responde 503 para sugestão %s", async (_nome, retorno) => {
    const handler = criar({ sugerirEndereco: () => retorno as string });

    const resposta = await handler(requisicao());

    esperarCabecalhosSeguros(resposta);
    await esperarErro(resposta, 503, "SUGESTAO_INDISPONIVEL");
  });

  it("aceita 500 pontos de código astrais dentro de 4.096 bytes", async () => {
    const endereco = "😀".repeat(500);
    const resposta = await criar({ sugerirEndereco: () => endereco })(requisicao());

    const texto = await resposta.text();
    expect(resposta.status).toBe(200);
    expect(bytes(texto).byteLength).toBeLessThanOrEqual(4096);
    expect(JSON.parse(texto)).toEqual({ situacao: "DISPONIVEL", enderecoSugerido: endereco });
  });

  it("não encaminha mensagem de exceção do provedor", async () => {
    const handler = criar({
      sugerirEndereco: () => {
        throw new Error(MARCADOR_SENSIVEL);
      },
    });

    const texto = await (await handler(requisicao())).text();

    expect(texto).toBe(json({ codigo: "SUGESTAO_INDISPONIVEL", mensagem: MENSAGENS.SUGESTAO_INDISPONIVEL }));
  });
});

describe("route.ts de /api/v1/localizacoes/sugestao-endereco", () => {
  function postar(origem = ORIGEM): Promise<Response> {
    return rota.POST(
      new Request(URL_ROTA, {
        method: "POST",
        headers: { "content-type": "application/json", origin: origem },
        body: json({ latitude: 12.5, longitude: -45.25 }),
      }),
    );
  }

  it("exporta somente o manipulador POST", () => {
    expect(Object.keys(rota)).toEqual(["POST"]);
  });

  it("usa BFF_LOCALIZACAO_ALLOWED_ORIGINS e o catálogo sintético", async () => {
    vi.stubEnv("BFF_LOCALIZACAO_ALLOWED_ORIGINS", `https://pwa.exemplo.test,${ORIGEM}`);

    const resposta = await postar();

    expect(resposta.status).toBe(200);
    expect(await resposta.json()).toEqual({ situacao: "DISPONIVEL", enderecoSugerido: BETA });
  });

  it.each([
    "",
    "http://localhost:3000,",
    "*",
    "\thttp://localhost:3000",
    "http://localhost:3000\r\n",
    "https://pwa.exemplo.test,\nhttp://localhost:3000",
  ])("fica indisponível com configuração %j", async (valor) => {
    vi.stubEnv("BFF_LOCALIZACAO_ALLOWED_ORIGINS", valor);

    await esperarErro(await postar(), 503, "SERVICO_NAO_CONFIGURADO");
  });

  it("fica indisponível sem configuração", async () => {
    vi.stubEnv("BFF_LOCALIZACAO_ALLOWED_ORIGINS", undefined);

    await esperarErro(await postar(), 503, "SERVICO_NAO_CONFIGURADO");
  });

  it("não usa as origens da transcrição", async () => {
    vi.stubEnv("BFF_LOCALIZACAO_ALLOWED_ORIGINS", undefined);
    vi.stubEnv("BFF_TRANSCRICAO_ALLOWED_ORIGINS", ORIGEM);

    await esperarErro(await postar(), 503, "SERVICO_NAO_CONFIGURADO");
  });
});

describe("ingresso remoto da sugestão de endereço", () => {
  const ORIGEM_REMOTA = "https://demo.exemplo.test";
  const SEGREDO = "segredo-sintetico-de-teste-0123456789abcdef";
  const AMBIENTE = { habilitado: "true", origem: ORIGEM_REMOTA, prova: SEGREDO };
  const REMOTO = {
    "x-bff-ingresso-remoto": "1",
    "x-bff-proxy-proof": `remoto:${SEGREDO}`,
  };
  const LOCAL = { "x-bff-proxy-proof": `local:${SEGREDO}` };

  function criarRemoto(ambiente: Record<string, string> = AMBIENTE, extras: Partial<OpcoesSugestaoEnderecoHandler> = {}): Handler {
    return criar({ obterAmbienteIngresso: () => ambiente, ...extras });
  }

  it("aceita o ingresso remoto com a origem remota configurada, sem depender de BFF_LOCALIZACAO_ALLOWED_ORIGINS", async () => {
    const handler = criarRemoto(AMBIENTE, { obterOrigensPermitidas: () => undefined });

    const resposta = await handler(requisicao({ origem: ORIGEM_REMOTA, headers: REMOTO }));

    expect(resposta.status).toBe(200);
    expect(await resposta.json()).toEqual({ situacao: "DISPONIVEL", enderecoSugerido: ALFA });
  });

  it.each([
    ["ausente", null],
    ["divergente", "https://outro.exemplo.test"],
    ["origem local", ORIGEM],
    ["duplicada", `${ORIGEM_REMOTA}, ${ORIGEM_REMOTA}`],
  ])("rejeita Origin %s no ingresso remoto com 403", async (_nome, origem) => {
    const resposta = await criarRemoto()(requisicao({ origem, headers: REMOTO }));

    await esperarErro(resposta, 403, "ORIGEM_NAO_PERMITIDA");
  });

  it("rejeita prova incorreta com 403 INGRESSO_NAO_AUTORIZADO sem vazar o segredo", async () => {
    const resposta = await criarRemoto()(
      requisicao({ origem: ORIGEM_REMOTA, headers: { ...REMOTO, "x-bff-proxy-proof": `remoto:${SEGREDO}x` } }),
    );

    expect(resposta.status).toBe(403);
    const texto = await resposta.text();
    expect(JSON.parse(texto)).toMatchObject({ codigo: "INGRESSO_NAO_AUTORIZADO" });
    expect(texto).not.toContain(SEGREDO);
  });

  it("responde 503 nos dois ramos quando o modo remoto está habilitado com configuração inválida", async () => {
    const ambiente = { habilitado: "true", origem: "http://demo.exemplo.test", prova: SEGREDO };

    const remoto = await criarRemoto(ambiente)(requisicao({ origem: ORIGEM_REMOTA, headers: REMOTO }));
    const local = await criarRemoto(ambiente)(requisicao({ headers: LOCAL }));

    await esperarErro(remoto, 503, "SERVICO_NAO_CONFIGURADO");
    await esperarErro(local, 503, "SERVICO_NAO_CONFIGURADO");
  });

  it("preserva o ramo local com a lista BFF_LOCALIZACAO_ALLOWED_ORIGINS e rejeita a origem remota nele", async () => {
    const handler = criarRemoto(AMBIENTE, { obterOrigensPermitidas: () => `${ORIGEM},${ORIGEM_REMOTA}` });

    const local = await handler(requisicao({ headers: LOCAL }));
    const comOrigemRemota = await handler(requisicao({ origem: ORIGEM_REMOTA, headers: LOCAL }));
    const semProva = await handler(requisicao());

    expect(local.status).toBe(200);
    await esperarErro(comOrigemRemota, 403, "ORIGEM_NAO_PERMITIDA");
    await esperarErro(semProva, 403, "INGRESSO_NAO_AUTORIZADO");
  });

  it("com o modo remoto desabilitado, rejeita os cabeçalhos reservados e preserva o contrato local", async () => {
    const handler = criar();

    const reservado = await handler(requisicao({ headers: { "x-bff-ingresso-remoto": "1" } }));
    const comum = await handler(requisicao());

    await esperarErro(reservado, 403, "INGRESSO_NAO_AUTORIZADO");
    expect(comum.status).toBe(200);
  });

  it("preserva a cota de 30 admissões por janela e o Retry-After documentado", async () => {
    const relogio = { agora: 0 };
    const handler = criar({ agora: () => relogio.agora });
    for (let i = 0; i < 30; i++) {
      await handler(requisicao());
    }

    const recusada = await handler(requisicao());

    expect(recusada.status).toBe(429);
    expect(recusada.headers.get("Retry-After")).toBe("60");
    expect(await recusada.json()).toMatchObject({ codigo: "QUOTA_EXCEDIDA" });
  });
});

describe("Content-Encoding no ingresso remoto da sugestão de endereço", () => {
  const ORIGEM_REMOTA = "https://demo.exemplo.test";
  const SEGREDO = "segredo-sintetico-de-teste-0123456789abcdef";
  const AMBIENTE = { habilitado: "true", origem: ORIGEM_REMOTA, prova: SEGREDO };
  const REMOTO = { "x-bff-ingresso-remoto": "1", "x-bff-proxy-proof": `remoto:${SEGREDO}` };
  const LOCAL = { "x-bff-proxy-proof": `local:${SEGREDO}` };

  function criarRemoto(): Handler {
    return criar({ obterAmbienteIngresso: () => AMBIENTE });
  }

  it.each(["gzip", "br", "deflate", "identity, gzip", "gzip, identity", "identity;q=0", "compress", ""])(
    "rejeita Content-Encoding %j com 415 antes de ler o corpo",
    async (codificacao) => {
      const pendente = streamPendente();
      const request = requisicao({
        origem: ORIGEM_REMOTA,
        corpo: pendente.stream,
        headers: { ...REMOTO, "content-encoding": codificacao },
      });

      await esperarErro(await criarRemoto()(request), 415, "TIPO_DE_CONTEUDO_NAO_SUPORTADO");
      expect(pendente.leituras()).toBe(0);
      expect(request.bodyUsed).toBe(false);
    },
  );

  it.each([
    ["ausente", {}],
    ["identity", { "content-encoding": "identity" }],
    ["IDENTITY com espaços", { "content-encoding": " IDENTITY " }],
  ])("aceita Content-Encoding %s", async (_nome, extras) => {
    const resposta = await criarRemoto()(requisicao({ origem: ORIGEM_REMOTA, headers: { ...REMOTO, ...extras } }));

    expect(resposta.status).toBe(200);
  });

  it("não consome a vaga nem a quota ao rejeitar a codificação", async () => {
    const handler = criarRemoto();

    for (let i = 0; i < 40; i++) {
      await esperarErro(
        await handler(requisicao({ origem: ORIGEM_REMOTA, headers: { ...REMOTO, "content-encoding": "gzip" } })),
        415,
        "TIPO_DE_CONTEUDO_NAO_SUPORTADO",
      );
    }

    expect((await handler(requisicao({ origem: ORIGEM_REMOTA, headers: REMOTO }))).status).toBe(200);
  });

  it("preserva o ramo local: não avalia Content-Encoding", async () => {
    const resposta = await criarRemoto()(requisicao({ headers: { ...LOCAL, "content-encoding": "gzip" } }));

    expect(resposta.status).toBe(200);
  });

  it("preserva o ramo local com o modo remoto desabilitado", async () => {
    const resposta = await criar()(requisicao({ headers: { "content-encoding": "gzip" } }));

    expect(resposta.status).toBe(200);
  });
});

describe("liberação do leitor do corpo da sugestão de endereço", () => {
  it("libera o leitor após o sucesso", async () => {
    const stream = streamDe([bytes(json({ latitude: 0, longitude: 0 }))]);

    expect((await criar()(requisicao({ corpo: stream }))).status).toBe(200);
    expect(stream.locked).toBe(false);
  });

  it("libera o leitor após corpo acima do limite", async () => {
    const stream = streamDe([bytes(" ".repeat(LIMITE_CORPO + 1))]);

    await esperarErro(await criar()(requisicao({ corpo: stream })), 413, "CORPO_MUITO_GRANDE");
    expect(stream.locked).toBe(false);
  });

  it("libera o leitor após bloco não binário", async () => {
    const stream = new ReadableStream({
      start(controlador) {
        controlador.enqueue("texto" as unknown as Uint8Array);
        controlador.close();
      },
    });

    await esperarErro(await criar()(requisicao({ corpo: stream as ReadableStream<Uint8Array> })), 400, "CORPO_INVALIDO");
    expect(stream.locked).toBe(false);
  });

  it("libera o leitor após erro de leitura, sem expor a causa", async () => {
    const stream = new ReadableStream<Uint8Array>({
      pull() {
        throw new Error(MARCADOR_SENSIVEL);
      },
    });

    const resposta = await criar()(requisicao({ corpo: stream }));

    expect(resposta.status).toBe(400);
    expect(await resposta.text()).not.toContain(MARCADOR_SENSIVEL);
    expect(stream.locked).toBe(false);
  });

  it("libera o leitor e a vaga ao cancelamento do cliente, ainda que o cancelamento do stream não termine", async () => {
    const handler = criar();
    const controlador = new AbortController();
    const pendente = streamPendente(() => new Promise<void>(() => undefined));

    const resposta = handler(requisicao({ corpo: pendente.stream, sinal: controlador.signal }));
    await microtarefas();
    controlador.abort();

    await esperarErro(await resposta, 499, "REQUISICAO_CANCELADA");
    expect(pendente.stream.locked).toBe(false);
    await esperarQuatroVagasLivres(handler);
  });

  it("libera o leitor e a vaga após rejeição do cancelamento do stream", async () => {
    const handler = criar();
    const controlador = new AbortController();
    const pendente = streamPendente(() => Promise.reject(new Error(MARCADOR_SENSIVEL)));

    const resposta = handler(requisicao({ corpo: pendente.stream, sinal: controlador.signal }));
    await microtarefas();
    controlador.abort();

    await esperarErro(await resposta, 499, "REQUISICAO_CANCELADA");
    expect(pendente.stream.locked).toBe(false);
    await esperarQuatroVagasLivres(handler);
  });

  it("libera o leitor e a vaga ao prazo de 3 s, limpando o temporizador", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "performance"] });
    const handler = criar();
    const pendente = streamPendente(() => new Promise<void>(() => undefined));

    const resposta = handler(requisicao({ corpo: pendente.stream }));
    await vi.advanceTimersByTimeAsync(3_000);

    await esperarErro(await resposta, 504, "TEMPO_ESGOTADO");
    expect(pendente.stream.locked).toBe(false);
    expect(vi.getTimerCount()).toBe(0);
    vi.useRealTimers();
    await esperarQuatroVagasLivres(handler);
  });
});
