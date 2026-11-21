import { afterEach, describe, expect, it, vi } from "vitest";

import { criarAdmissaoTranscricao } from "../src/lib/transcricao/admissao";
import { criarTranscricaoHandler } from "../src/lib/transcricao/transcricao-handler";
import { origemSemServidor } from "./helpers/upstream";
import {
  iniciarUpstreamBinario,
  portao,
  type ComportamentoBinario,
  type OpcoesUpstreamBinario,
  type UpstreamBinario,
} from "./helpers/upstream-binario";

const LIMITE = 2_097_152;
const ORIGEM = "http://localhost:3000";
const URL_BFF = `${ORIGEM}/api/v1/transcricoes`;
const TEXTO = "Paciente consciente, sem sangramento visível. Áudio sintético.";

const upstreams: UpstreamBinario[] = [];

async function subir(comportamento: ComportamentoBinario, opcoes?: OpcoesUpstreamBinario): Promise<UpstreamBinario> {
  const upstream = await iniciarUpstreamBinario(comportamento, opcoes);
  upstreams.push(upstream);
  return upstream;
}

function responder(resposta: import("node:http").ServerResponse, status: number, corpo: unknown, headers: Record<string, string> = {}) {
  const texto = typeof corpo === "string" ? corpo : JSON.stringify(corpo);
  resposta.writeHead(status, { "Content-Type": "application/json", ...headers });
  resposta.end(texto);
}

const ok: ComportamentoBinario = (_req, resposta) => responder(resposta, 200, { texto: TEXTO });

function audio(tamanho: number, assinatura: number[] = [0x1a, 0x45, 0xdf, 0xa3]): Uint8Array<ArrayBuffer> {
  const bytes = new Uint8Array(tamanho);
  for (let i = 0; i < tamanho; i++) {
    bytes[i] = (i * 31 + 7) % 256;
  }
  assinatura.slice(0, tamanho).forEach((byte, i) => {
    bytes[i] = byte;
  });
  return bytes;
}

type OpcoesRequisicao = {
  corpo?: BodyInit | null;
  tipo?: string | null;
  origem?: string | null;
  headers?: Record<string, string>;
  signal?: AbortSignal;
  url?: string;
};

function requisicao(opcoes: OpcoesRequisicao = {}): Request {
  const { corpo = audio(64), tipo = "audio/webm", origem = ORIGEM, headers = {}, signal, url = URL_BFF } = opcoes;
  const cabecalhos: Record<string, string> = { ...headers };
  if (tipo !== null) cabecalhos["Content-Type"] = tipo;
  if (origem !== null) cabecalhos.Origin = origem;
  const init: RequestInit & { duplex?: "half" } = { method: "POST", headers: cabecalhos, body: corpo };
  if (corpo instanceof ReadableStream) init.duplex = "half";
  if (signal) init.signal = signal;
  return new Request(url, init);
}

function fluxo(pedacos: Uint8Array[], aoPuxar?: () => void, aoCancelar?: () => void): ReadableStream<Uint8Array> {
  let indice = 0;
  return new ReadableStream<Uint8Array>({
    pull(controlador) {
      aoPuxar?.();
      const pedaco = pedacos[indice++];
      if (pedaco === undefined) controlador.close();
      else controlador.enqueue(pedaco);
    },
    cancel() {
      aoCancelar?.();
    },
  });
}

function dividir(bytes: Uint8Array, tamanhoPedaco: number): Uint8Array[] {
  const pedacos: Uint8Array[] = [];
  for (let i = 0; i < bytes.length; i += tamanhoPedaco) pedacos.push(bytes.subarray(i, i + tamanhoPedaco));
  return pedacos;
}

type OpcoesHandler = {
  backend?: string | undefined;
  habilitada?: boolean;
  origens?: string | undefined;
  timeoutMs?: number;
  admissao?: ReturnType<typeof criarAdmissaoTranscricao>;
};

function handlerPara(opcoes: OpcoesHandler = {}) {
  return criarTranscricaoHandler({
    habilitada: () => opcoes.habilitada ?? true,
    obterOrigem: () => opcoes.backend,
    obterOrigensPermitidas: () => ("origens" in opcoes ? opcoes.origens : ORIGEM),
    timeoutMs: opcoes.timeoutMs ?? 3000,
    ...(opcoes.admissao ? { admissao: opcoes.admissao } : {}),
  });
}

function admissaoComRelogio(maxConcorrentes = 2, maxPorMinuto = 6, maxPorDia = 100) {
  let agora = 0;
  return {
    admissao: criarAdmissaoTranscricao({ maxConcorrentes, maxPorMinuto, maxPorDia, agora: () => agora }),
    avancar: (ms: number) => {
      agora += ms;
    },
  };
}

afterEach(async () => {
  vi.restoreAllMocks();
  await Promise.all(upstreams.splice(0).map((upstream) => upstream.fechar()));
});

describe("sucesso e preservação dos bytes", () => {
  it.each([
    ["audio/webm", [0x1a, 0x45, 0xdf, 0xa3]],
    ["audio/mp4", [0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70]],
    ["audio/ogg", [0x4f, 0x67, 0x67, 0x53]],
  ])("encaminha %s sem alterar bytes nem tipo e devolve somente o texto", async (tipo, assinatura) => {
    const upstream = await subir((_req, resposta) =>
      responder(resposta, 200, { texto: TEXTO, modelo: "whisper", chave: "segredo-do-fornecedor" }, { "Set-Cookie": "s=1", "X-Interno": "sim" }),
    );
    const bytes = audio(5000, assinatura);

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao({ corpo: bytes, tipo }));

    expect(resposta.status).toBe(200);
    expect(resposta.headers.get("content-type")).toBe("application/json");
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.get("set-cookie")).toBeNull();
    expect(resposta.headers.get("x-interno")).toBeNull();
    expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
    expect(await resposta.json()).toEqual({ texto: TEXTO });
    expect(upstream.requisicoes).toHaveLength(1);
    expect(upstream.requisicoes[0]?.metodo).toBe("POST");
    expect(upstream.requisicoes[0]?.caminho).toBe("/api/v1/transcricoes");
    expect(upstream.requisicoes[0]?.headers["content-type"]).toBe(tipo);
    expect(upstream.requisicoes[0]?.headers["content-length"]).toBe("5000");
    expect(upstream.requisicoes[0]?.corpo.equals(Buffer.from(bytes))).toBe(true);
  });

  it("preserva o parâmetro codecs aceito", async () => {
    const upstream = await subir(ok);

    await handlerPara({ backend: upstream.origem })(requisicao({ tipo: "audio/webm;codecs=opus" }));

    expect(upstream.requisicoes[0]?.headers["content-type"]).toBe("audio/webm;codecs=opus");
  });

  it("não modifica o texto recebido, inclusive espaços e quebras de linha", async () => {
    const texto = "  linha 1\nlinha 2 — ação ç  ";
    const upstream = await subir((_req, resposta) => responder(resposta, 200, { texto }));

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao());

    expect(((await resposta.json()) as { texto: string }).texto).toBe(texto);
  });
});

describe("origem da requisição", () => {
  it.each([
    ["ausente", null],
    ["diferente", "http://evil.example"],
    ["null", "null"],
    ["malformada", "http//localhost:3000"],
    ["com barra final", "http://localhost:3000/"],
    ["com porta diferente", "http://localhost:3001"],
    ["com esquema diferente", "https://localhost:3000"],
    ["com caminho", "http://localhost:3000/x"],
    ["vazia", ""],
  ])("rejeita Origin %s com 403 sem acionar o backend nem consumir quota", async (_nome, origem) => {
    const upstream = await subir(ok);
    const { admissao } = admissaoComRelogio();

    const resposta = await handlerPara({ backend: upstream.origem, admissao })(requisicao({ origem }));

    expect(resposta.status).toBe(403);
    expect(await resposta.json()).toMatchObject({ codigo: "ORIGEM_NAO_PERMITIDA" });
    expect(resposta.headers.get("access-control-allow-origin")).toBeNull();
    expect(upstream.recebidasIniciadas()).toBe(0);
    expect(admissao.instantesRetidos()).toEqual({ minuto: 0, dia: 0 });
  });

  it("não deriva origem autorizada de headers de proxy nem do Host", async () => {
    const upstream = await subir(ok);

    const resposta = await handlerPara({ backend: upstream.origem })(
      requisicao({
        origem: "https://evil.example",
        headers: {
          "X-Forwarded-Host": "evil.example",
          "X-Forwarded-Proto": "https",
          Forwarded: "host=evil.example;proto=https",
          "X-Forwarded-Origin": "https://evil.example",
        },
        url: "https://evil.example/api/v1/transcricoes",
      }),
    );

    expect(resposta.status).toBe(403);
    expect(upstream.recebidasIniciadas()).toBe(0);
  });

  it("aceita qualquer origem de uma lista explícita e ignora espaços e barra final configurada", async () => {
    const upstream = await subir(ok);
    const handler = handlerPara({ backend: upstream.origem, origens: " https://painel.exemplo.test/ , http://localhost:3000 " });

    const a = await handler(requisicao({ origem: "https://painel.exemplo.test" }));
    const b = await handler(requisicao({ origem: "http://localhost:3000" }));
    const c = await handler(requisicao({ origem: "http://outra.exemplo.test" }));

    expect([a.status, b.status, c.status]).toEqual([200, 200, 403]);
  });
});

describe("configuração", () => {
  it("responde 503 sem acionar o backend quando a integração está desabilitada", async () => {
    const upstream = await subir(ok);

    const resposta = await handlerPara({ backend: upstream.origem, habilitada: false })(requisicao());

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(upstream.recebidasIniciadas()).toBe(0);
  });

  it.each([
    ["sem origens permitidas", { origens: undefined }],
    ["com origens vazias", { origens: "  ,  " }],
    ["com origem permitida inválida", { origens: "http://localhost:3000,not a url" }],
    ["com origem permitida com caminho", { origens: "http://localhost:3000/app" }],
    ["com origem permitida com credenciais", { origens: "http://u:p@localhost:3000" }],
    ["com esquema não HTTP", { origens: "ftp://localhost:3000" }],
    ["sem origem do backend", { backend: undefined }],
    ["com origem do backend inválida", { backend: "isto-nao-e-url" }],
  ] as [string, OpcoesHandler][])("responde 503 %s", async (_nome, opcoes) => {
    const upstream = await subir(ok);

    const resposta = await handlerPara({ backend: upstream.origem, ...opcoes })(requisicao());

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(upstream.recebidasIniciadas()).toBe(0);
  });
});

describe("limite e leitura do corpo", () => {
  it("rejeita Content-Length declarado acima do limite sem consumir o corpo nem acionar o backend", async () => {
    const upstream = await subir(ok);
    let pulls = 0;
    const corpo = fluxo([audio(LIMITE + 1)], () => pulls++);

    const resposta = await handlerPara({ backend: upstream.origem })(
      requisicao({ corpo, headers: { "Content-Length": String(LIMITE + 1) } }),
    );

    expect(resposta.status).toBe(413);
    expect(await resposta.json()).toMatchObject({ codigo: "TAMANHO_EXCEDIDO" });
    expect(pulls).toBeLessThanOrEqual(1);
    expect(upstream.recebidasIniciadas()).toBe(0);
  });

  it("aceita exatamente 2.097.152 bytes com Content-Length e preserva os bytes", async () => {
    const upstream = await subir(ok);
    const bytes = audio(LIMITE);

    const resposta = await handlerPara({ backend: upstream.origem })(
      requisicao({ corpo: bytes, headers: { "Content-Length": String(LIMITE) } }),
    );

    expect(resposta.status).toBe(200);
    expect(upstream.requisicoes[0]?.corpo.equals(Buffer.from(bytes))).toBe(true);
  });

  it("aceita exatamente o limite em upload sem Content-Length e fragmentado", async () => {
    const upstream = await subir(ok);
    const bytes = audio(LIMITE);

    const resposta = await handlerPara({ backend: upstream.origem })(
      requisicao({ corpo: fluxo(dividir(bytes, 16_384)) }),
    );

    expect(resposta.status).toBe(200);
    expect(upstream.requisicoes[0]?.corpo.equals(Buffer.from(bytes))).toBe(true);
  });

  it("rejeita limite + 1 byte em upload fragmentado sem Content-Length e cancela a leitura", async () => {
    const upstream = await subir(ok);
    let cancelado = false;
    const corpo = fluxo(dividir(audio(LIMITE + 1), 65_536), undefined, () => (cancelado = true));

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao({ corpo }));

    expect(resposta.status).toBe(413);
    expect(cancelado).toBe(true);
    expect(upstream.recebidasIniciadas()).toBe(0);
  });

  it("limita fluxo infinito sem Content-Length a poucos pedaços além do limite", async () => {
    const upstream = await subir(ok);
    let enviados = 0;
    const corpo = new ReadableStream<Uint8Array>({
      pull(controlador) {
        enviados += 65_536;
        controlador.enqueue(audio(65_536));
      },
    });

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao({ corpo }));

    expect(resposta.status).toBe(413);
    expect(enviados).toBeLessThanOrEqual(LIMITE + 4 * 65_536);
    expect(upstream.recebidasIniciadas()).toBe(0);
  });

  it("não confia em Content-Length menor que o corpo real", async () => {
    const upstream = await subir(ok);

    const resposta = await handlerPara({ backend: upstream.origem })(
      requisicao({ corpo: fluxo(dividir(audio(LIMITE + 10), 65_536)), headers: { "Content-Length": "10" } }),
    );

    expect(resposta.status).toBe(413);
    expect(upstream.recebidasIniciadas()).toBe(0);
  });

  it.each([
    ["sem corpo", null],
    ["com corpo de zero bytes", new Uint8Array(0)],
    ["com fluxo vazio", fluxo([])],
  ] as [string, BodyInit | null][])("rejeita requisição %s com 400 sem acionar o backend", async (_nome, corpo) => {
    const upstream = await subir(ok);

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao({ corpo }));

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "VAZIO" });
    expect(upstream.recebidasIniciadas()).toBe(0);
  });

  it("falha na leitura do corpo resulta em 400 CORPO_ILEGIVEL sem acionar o backend", async () => {
    const upstream = await subir(ok);
    const corpo = new ReadableStream<Uint8Array>({
      start(controlador) {
        controlador.enqueue(audio(10));
        controlador.error(new Error("conexão interrompida"));
      },
    });

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao({ corpo }));

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_ILEGIVEL" });
    expect(upstream.recebidasIniciadas()).toBe(0);
  });

  it("expira o envio lento do cliente com 408 sem acionar o backend e libera a vaga", async () => {
    const upstream = await subir(ok);
    const { admissao } = admissaoComRelogio(1);
    const corpo = new ReadableStream<Uint8Array>({
      start(controlador) {
        controlador.enqueue(audio(10));
      },
    });
    const handler = handlerPara({ backend: upstream.origem, admissao, timeoutMs: 120 });

    const resposta = await handler(requisicao({ corpo }));
    const seguinte = await handler(requisicao());

    expect(resposta.status).toBe(408);
    expect(await resposta.json()).toMatchObject({ codigo: "ENVIO_EXPIRADO" });
    expect(seguinte.status).toBe(200);
    expect(upstream.requisicoes).toHaveLength(1);
  });
});

describe("formato do áudio", () => {
  it.each([
    ["audio/wav"],
    ["application/json"],
    ["text/plain"],
    ["audio/webm;charset=utf-8"],
    ["audio/webm;codecs=opus;rate=48000"],
    ["audio/webm;codecs=op/us"],
    [null],
  ])("rejeita Content-Type %j com 415 sem acionar o backend nem consumir quota", async (tipo) => {
    const upstream = await subir(ok);
    const { admissao } = admissaoComRelogio();
    let pulls = 0;

    const resposta = await handlerPara({ backend: upstream.origem, admissao })(
      requisicao({ tipo, corpo: fluxo([audio(10)], () => pulls++) }),
    );

    expect(resposta.status).toBe(415);
    expect(await resposta.json()).toMatchObject({ codigo: "FORMATO_NAO_ACEITO" });
    expect(pulls).toBeLessThanOrEqual(1);
    expect(upstream.recebidasIniciadas()).toBe(0);
    expect(admissao.instantesRetidos()).toEqual({ minuto: 0, dia: 0 });
  });
});

describe("headers e credenciais", () => {
  it("não encaminha cookies, Authorization, CSRF, Origin, Referer, proxy nem headers arbitrários", async () => {
    const upstream = await subir(ok);

    await handlerPara({ backend: upstream.origem })(
      requisicao({
        headers: {
          Cookie: "__Host-aph-sessao=segredo",
          Authorization: "Bearer token.sintetico",
          "X-CSRF-Token": "csrf-sintetico",
          Referer: "http://localhost:3000/pagina",
          "X-Forwarded-For": "203.0.113.10",
          "X-Forwarded-Host": "evil.example",
          Forwarded: "for=203.0.113.10",
          "X-Groq-Api-Key": "gsk_sintetica",
          "X-Arbitrario": "valor",
          Destino: "http://evil.example",
        },
      }),
    );

    const nomes = Object.keys(upstream.requisicoes[0]?.headers ?? {});
    for (const proibido of [
      "cookie",
      "authorization",
      "x-csrf-token",
      "origin",
      "referer",
      "x-forwarded-for",
      "x-forwarded-host",
      "forwarded",
      "x-groq-api-key",
      "x-arbitrario",
      "destino",
    ]) {
      expect(nomes).not.toContain(proibido);
    }
  });

  it("usa somente a origem configurada, ignorando caminho, query e headers da requisição", async () => {
    const upstream = await subir(ok);

    await handlerPara({ backend: `${upstream.origem}/outro?x=1` })(
      requisicao({ url: `${URL_BFF}?destino=http://evil.example`, headers: { "X-Backend-Origin": "http://evil.example" } }),
    );

    expect(upstream.requisicoes[0]?.caminho).toBe("/api/v1/transcricoes");
  });
});

describe("respostas do backend", () => {
  it.each([
    [400, { codigo: "VAZIO" }, 400, "VAZIO"],
    [400, { codigo: "CORPO_ILEGIVEL" }, 400, "CORPO_ILEGIVEL"],
    [400, { codigo: "OUTRO" }, 400, "REQUISICAO_INVALIDA"],
    [413, { codigo: "TAMANHO_EXCEDIDO" }, 413, "TAMANHO_EXCEDIDO"],
    [413, { codigo: "QUALQUER" }, 413, "TAMANHO_EXCEDIDO"],
    [415, { codigo: "FORMATO_NAO_ACEITO" }, 415, "FORMATO_NAO_ACEITO"],
    [415, { codigo: "CONTEUDO_INCOMPATIVEL" }, 415, "CONTEUDO_INCOMPATIVEL"],
    [422, { codigo: "TRANSCRICAO_INUTILIZAVEL" }, 422, "TRANSCRICAO_INUTILIZAVEL"],
    [429, { codigo: "CONCORRENCIA_EXCEDIDA" }, 429, "CONCORRENCIA_EXCEDIDA"],
    [429, { codigo: "QUOTA_EXCEDIDA" }, 429, "QUOTA_EXCEDIDA"],
    [429, { codigo: "DESCONHECIDO" }, 429, "LIMITE_EXCEDIDO"],
    [503, { codigo: "TRANSCRICAO_INDISPONIVEL" }, 503, "TRANSCRICAO_INDISPONIVEL"],
    [503, {}, 503, "TRANSCRICAO_INDISPONIVEL"],
  ])("mapeia %i %j para %i %s com mensagem pública controlada", async (statusUpstream, problema, status, codigo) => {
    const upstream = await subir((_req, resposta) =>
      responder(
        resposta,
        statusUpstream,
        { ...problema, title: "interno", detail: "stack at Foo.java:10 http://10.0.0.5:8080 gsk_segredo", status: statusUpstream },
        { "Content-Type": "application/problem+json" },
      ),
    );

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao());
    const texto = await resposta.text();

    expect(resposta.status).toBe(status);
    expect(JSON.parse(texto)).toMatchObject({ codigo });
    expect(Object.keys(JSON.parse(texto) as object).sort()).toEqual(["codigo", "mensagem"]);
    expect(texto).not.toMatch(/stack|Foo\.java|10\.0\.0\.5|gsk_|interno/);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.get("content-type")).toBe("application/json");
  });

  it("preserva Retry-After válido somente na quota", async () => {
    const upstream = await subir((_req, resposta) =>
      responder(resposta, 429, { codigo: "QUOTA_EXCEDIDA" }, { "Retry-After": "42" }),
    );

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao());

    expect(resposta.status).toBe(429);
    expect(resposta.headers.get("retry-after")).toBe("42");
  });

  it.each(["abc", "-5", "0", "1.5", "86401", "Wed, 21 Oct 2026 07:28:00 GMT", "99999999999999999999", " "])(
    "descarta Retry-After inválido %j",
    async (valor) => {
      const upstream = await subir((_req, resposta) =>
        responder(resposta, 429, { codigo: "QUOTA_EXCEDIDA" }, { "Retry-After": valor }),
      );

      const resposta = await handlerPara({ backend: upstream.origem })(requisicao());

      expect(resposta.status).toBe(429);
      expect(resposta.headers.get("retry-after")).toBeNull();
    },
  );

  it("não repassa Retry-After em limite de concorrência nem em 503", async () => {
    const concorrencia = await subir((_req, r) => responder(r, 429, { codigo: "CONCORRENCIA_EXCEDIDA" }, { "Retry-After": "5" }));
    const indisponivel = await subir((_req, r) => responder(r, 503, { codigo: "TRANSCRICAO_INDISPONIVEL" }, { "Retry-After": "5" }));

    const a = await handlerPara({ backend: concorrencia.origem })(requisicao());
    const b = await handlerPara({ backend: indisponivel.origem })(requisicao());

    expect(a.headers.get("retry-after")).toBeNull();
    expect(b.headers.get("retry-after")).toBeNull();
  });

  it.each([
    [401, "Unauthorized"],
    [403, "Forbidden"],
    [404, "Not Found"],
    [500, "<html><body>Erro interno em /home/app</body></html>"],
    [502, "bad gateway"],
    [204, ""],
  ])("trata o status inesperado %i como resposta inválida (502), sem HTML nem sessão", async (status, corpo) => {
    const upstream = await subir((_req, resposta) => {
      resposta.writeHead(status, { "Content-Type": "text/html", "WWW-Authenticate": "Bearer realm=interno" });
      resposta.end(corpo);
    });

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao());
    const texto = await resposta.text();

    expect(resposta.status).toBe(502);
    expect(JSON.parse(texto)).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
    expect(texto).not.toMatch(/autenticado|html|home\/app|Bearer/i);
    expect(resposta.headers.get("www-authenticate")).toBeNull();
    expect(upstream.requisicoes).toHaveLength(1);
  });

  it("não atribui ao cidadão o 408 ENVIO_EXPIRADO do backend: responde 502 sem repetir o envio", async () => {
    const upstream = await subir((_req, r) =>
      responder(r, 408, { codigo: "ENVIO_EXPIRADO", detail: "detalhe interno" }, { Connection: "close" }),
    );

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao());
    const texto = await resposta.text();

    expect(resposta.status).toBe(502);
    expect(JSON.parse(texto)).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
    expect(texto).not.toMatch(/ENVIO_EXPIRADO|detalhe interno/);
    expect(upstream.requisicoes).toHaveLength(1);
  });

  it.each([
    ["JSON inválido", "{texto:"],
    ["corpo vazio", ""],
    ["campo texto ausente", { outro: "x" }],
    ["texto nulo", { texto: null }],
    ["texto numérico", { texto: 42 }],
    ["texto como lista", { texto: ["a"] }],
    ["texto vazio", { texto: "" }],
    ["texto em branco", { texto: "   " }],
    ["raiz como lista", [{ texto: "a" }]],
    ["raiz textual", "\"texto\""],
  ])("rejeita 200 com %s como resposta inválida (502)", async (_nome, corpo) => {
    const upstream = await subir((_req, resposta) => responder(resposta, 200, corpo));

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao());

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });

  it("rejeita resposta acima de 64 KiB sem truncar e aceita a que cabe no limite", async () => {
    const grande = await subir((_req, r) => responder(r, 200, { texto: "a".repeat(70 * 1024) }));
    const cabe = await subir((_req, r) => responder(r, 200, { texto: "a".repeat(60 * 1024) }));

    const rejeitada = await handlerPara({ backend: grande.origem })(requisicao());
    const aceita = await handlerPara({ backend: cabe.origem })(requisicao());

    expect(rejeitada.status).toBe(502);
    expect(aceita.status).toBe(200);
    expect(((await aceita.json()) as { texto: string }).texto).toHaveLength(60 * 1024);
  });

  it("não segue redirecionamentos do backend", async () => {
    const destino = await subir(ok);
    const upstream = await subir((_req, resposta) => {
      resposta.writeHead(307, { Location: `${destino.origem}/api/v1/transcricoes` });
      resposta.end();
    });

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao());

    expect(resposta.status).toBe(502);
    expect(destino.recebidasIniciadas()).toBe(0);
    expect(upstream.requisicoes).toHaveLength(1);
  });
});

describe("transporte, timeout e cancelamento", () => {
  it("expira com 504 quando o backend demora além do prazo, sem retry, e observa o cancelamento no backend", async () => {
    const parado = portao();
    const upstream = await subir(async () => parado.aberto);

    const resposta = await handlerPara({ backend: upstream.origem, timeoutMs: 150 })(requisicao());

    expect(resposta.status).toBe(504);
    expect(await resposta.json()).toMatchObject({ codigo: "TEMPO_ESGOTADO" });
    await upstream.aguardarCancelamento();
    expect(upstream.cancelamentosObservados()).toBe(1);
    expect(upstream.requisicoes).toHaveLength(1);
    parado.abrir();
  });

  it("responde 502 e não repete o POST quando o backend encerra a conexão sem responder", async () => {
    const upstream = await subir((_req, resposta) => {
      resposta.socket?.destroy();
    });

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao());

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "FALHA_DE_COMUNICACAO" });
    expect(upstream.recebidasIniciadas()).toBe(1);
  });

  it("responde 502 e não repete o POST quando o backend reseta a conexão durante o upload", async () => {
    const upstream = await subir(ok, { aoIniciar: (original) => original.socket.destroy() });

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao({ corpo: audio(LIMITE) }));

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "FALHA_DE_COMUNICACAO" });
    expect(upstream.recebidasIniciadas()).toBe(1);
  });

  it("responde 502 e não repete o POST quando a resposta é interrompida no meio do corpo", async () => {
    const upstream = await subir((_req, resposta) => {
      resposta.writeHead(200, { "Content-Type": "application/json", "Content-Length": "500" });
      resposta.write('{"texto":"parcial');
      setTimeout(() => resposta.socket?.destroy(), 10);
    });

    const resposta = await handlerPara({ backend: upstream.origem })(requisicao());

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "FALHA_DE_COMUNICACAO" });
    expect(upstream.recebidasIniciadas()).toBe(1);
  });

  it("responde 502 quando não há servidor no destino", async () => {
    const origem = await origemSemServidor();

    const resposta = await handlerPara({ backend: origem })(requisicao());

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "FALHA_DE_COMUNICACAO" });
  });

  it("não aciona o backend nem consome quota quando o cliente já abortou antes do envio", async () => {
    const upstream = await subir(ok);
    const { admissao } = admissaoComRelogio();
    const controlador = new AbortController();
    controlador.abort();

    const resposta = await handlerPara({ backend: upstream.origem, admissao })(requisicao({ signal: controlador.signal }));

    expect(resposta.status).toBe(499);
    expect(await resposta.json()).toMatchObject({ codigo: "REQUISICAO_CANCELADA" });
    expect(upstream.recebidasIniciadas()).toBe(0);
    expect(admissao.instantesRetidos()).toEqual({ minuto: 0, dia: 0 });
  });

  it("interrompe a leitura quando o cliente aborta durante o upload e libera a vaga", async () => {
    const upstream = await subir(ok);
    const { admissao } = admissaoComRelogio(1);
    const controlador = new AbortController();
    const corpo = new ReadableStream<Uint8Array>({
      start(controlador) {
        controlador.enqueue(audio(10));
      },
    });
    const handler = handlerPara({ backend: upstream.origem, admissao });

    const pendente = handler(requisicao({ corpo, signal: controlador.signal }));
    setTimeout(() => controlador.abort(), 30);
    const resposta = await pendente;
    const seguinte = await handler(requisicao());

    expect(resposta.status).toBe(499);
    expect(seguinte.status).toBe(200);
    expect(upstream.requisicoes).toHaveLength(1);
  });

  it("propaga o cancelamento do cliente ao backend enquanto aguarda a resposta e libera a vaga", async () => {
    const parado = portao();
    const upstream = await subir(async () => parado.aberto);
    const { admissao } = admissaoComRelogio(1);
    const controlador = new AbortController();
    const handler = handlerPara({ backend: upstream.origem, admissao, timeoutMs: 10_000 });

    const pendente = handler(requisicao({ signal: controlador.signal }));
    await vi.waitFor(() => expect(upstream.requisicoes).toHaveLength(1));
    controlador.abort();
    const resposta = await pendente;
    await upstream.aguardarCancelamento();
    parado.abrir();
    const seguinte = await handlerPara({ backend: (await subir(ok)).origem, admissao })(requisicao());

    expect(resposta.status).toBe(499);
    expect(upstream.cancelamentosObservados()).toBe(1);
    expect(upstream.requisicoes).toHaveLength(1);
    expect(seguinte.status).toBe(200);
  });

  it("não registra áudio, texto transcrito nem erros no console", async () => {
    const espioes = [vi.spyOn(console, "log"), vi.spyOn(console, "error"), vi.spyOn(console, "warn"), vi.spyOn(console, "info")];
    const sucesso = await subir(ok);
    const falha = await subir((_req, r) => {
      r.socket?.destroy();
    });

    await handlerPara({ backend: sucesso.origem })(requisicao());
    await handlerPara({ backend: falha.origem })(requisicao());

    for (const espiao of espioes) expect(espiao).not.toHaveBeenCalled();
  });
});

describe("controle de concorrência e quotas", () => {
  it("admite duas simultâneas, rejeita a terceira sem fila nem leitura do corpo e libera vaga ao terminar", async () => {
    const parado = portao();
    const upstream = await subir(async (_req, resposta) => {
      await parado.aberto;
      responder(resposta, 200, { texto: TEXTO });
    });
    const { admissao } = admissaoComRelogio();
    const handler = handlerPara({ backend: upstream.origem, admissao });

    const a = handler(requisicao());
    const b = handler(requisicao());
    await vi.waitFor(() => expect(upstream.requisicoes).toHaveLength(2));
    let pulls = 0;
    const c = await handler(requisicao({ corpo: fluxo([audio(10)], () => pulls++) }));

    expect(c.status).toBe(429);
    expect(await c.json()).toMatchObject({ codigo: "CONCORRENCIA_EXCEDIDA" });
    expect(c.headers.get("retry-after")).toBeNull();
    expect(pulls).toBeLessThanOrEqual(1);
    expect(upstream.recebidasIniciadas()).toBe(2);

    parado.abrir();
    expect([(await a).status, (await b).status]).toEqual([200, 200]);
    expect((await handler(requisicao())).status).toBe(200);
  });

  it("aplica a quota por minuto com Retry-After local e a reabre após a janela", async () => {
    const upstream = await subir(ok);
    const { admissao, avancar } = admissaoComRelogio(2, 6, 100);
    const handler = handlerPara({ backend: upstream.origem, admissao });

    for (let i = 0; i < 6; i++) expect((await handler(requisicao())).status).toBe(200);
    const excedida = await handler(requisicao());

    expect(excedida.status).toBe(429);
    expect(await excedida.json()).toMatchObject({ codigo: "QUOTA_EXCEDIDA" });
    expect(excedida.headers.get("retry-after")).toBe("60");
    expect(upstream.recebidasIniciadas()).toBe(6);

    avancar(60_000);
    expect((await handler(requisicao())).status).toBe(200);
  });

  it("aplica a quota diária", async () => {
    const upstream = await subir(ok);
    const { admissao, avancar } = admissaoComRelogio(2, 600, 100);
    const handler = handlerPara({ backend: upstream.origem, admissao });

    for (let i = 0; i < 100; i++) expect((await handler(requisicao())).status).toBe(200);
    const excedida = await handler(requisicao());

    expect(excedida.status).toBe(429);
    expect(excedida.headers.get("retry-after")).toBe("86400");
    avancar(86_400_000);
    expect((await handler(requisicao())).status).toBe(200);
  });

  it.each([
    ["erro de transporte", (_req: unknown, r: import("node:http").ServerResponse) => {
        r.socket?.destroy();
      }],
    ["503 do backend", (_req: unknown, r: import("node:http").ServerResponse) => responder(r, 503, { codigo: "TRANSCRICAO_INDISPONIVEL" })],
    ["resposta inválida", (_req: unknown, r: import("node:http").ServerResponse) => responder(r, 200, "{")],
  ])("libera a vaga após %s", async (_nome, comportamento) => {
    const upstream = await subir(comportamento);
    const { admissao } = admissaoComRelogio(1, 100, 100);
    const handler = handlerPara({ backend: upstream.origem, admissao });

    for (let i = 0; i < 3; i++) {
      expect((await handler(requisicao())).status).not.toBe(429);
    }
  });

  it("libera a vaga quando a entrada é rejeitada após a admissão (corpo vazio)", async () => {
    const upstream = await subir(ok);
    const { admissao } = admissaoComRelogio(1, 100, 100);
    const handler = handlerPara({ backend: upstream.origem, admissao });

    expect((await handler(requisicao({ corpo: null }))).status).toBe(400);
    expect((await handler(requisicao({ corpo: null }))).status).toBe(400);
    expect((await handler(requisicao())).status).toBe(200);
  });

  it("libera a vaga após timeout", async () => {
    const parado = portao();
    const upstream = await subir(async () => parado.aberto);
    const { admissao } = admissaoComRelogio(1, 100, 100);
    const handler = handlerPara({ backend: upstream.origem, admissao, timeoutMs: 100 });

    expect((await handler(requisicao())).status).toBe(504);
    expect((await handler(requisicao())).status).toBe(504);
    parado.abrir();
  });

  it("usa por padrão controle próprio por instância do handler", async () => {
    const upstream = await subir(ok);
    const handler = handlerPara({ backend: upstream.origem });

    for (let i = 0; i < 6; i++) expect((await handler(requisicao())).status).toBe(200);

    expect((await handler(requisicao())).status).toBe(429);
  });
});
