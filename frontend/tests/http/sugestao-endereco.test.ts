import { request as requisicaoHttp, type IncomingHttpHeaders } from "node:http";
import { afterAll, beforeAll, describe, expect, it } from "vitest";

import { iniciarServidorNext, type ServidorNext } from "./helpers/servidor-next";

const CAMINHO = "/api/v1/localizacoes/sugestao-endereco";
const ORIGEM = "http://localhost:3000";
const ORIGEM_PWA = "https://pwa.exemplo.test";
const ALFA = "Rua Sintética Alfa, 10";
const BETA = "Avenida Sintética Beta, 20";

let configurado: ServidorNext | undefined;
let semConfiguracao: ServidorNext | undefined;
let configuracaoInvalida: ServidorNext | undefined;
let configuracaoComControles: ServidorNext | undefined;

type RespostaHttp = { status: number; corpo: string; headers: IncomingHttpHeaders };

type OpcoesEnvio = {
  headers: Record<string, string | string[]>;
  pedacos: Buffer[];
  encerrar?: boolean;
};

function exigir(servidor: ServidorNext | undefined): ServidorNext {
  if (servidor === undefined) {
    throw new Error("Servidor Next não inicializado.");
  }
  return servidor;
}

function enviar(base: string, opcoes: OpcoesEnvio): Promise<RespostaHttp> {
  return new Promise((resolver, rejeitar) => {
    const req = requisicaoHttp(new URL(CAMINHO, base), { method: "POST", headers: opcoes.headers }, (resposta) => {
      const partes: Buffer[] = [];
      resposta.on("data", (parte: Buffer) => partes.push(parte));
      resposta.on("end", () => {
        resolver({ status: resposta.statusCode ?? 0, corpo: Buffer.concat(partes).toString("utf8"), headers: resposta.headers });
        req.destroy();
      });
      resposta.on("error", rejeitar);
    });
    req.on("error", rejeitar);
    for (const pedaco of opcoes.pedacos) {
      req.write(pedaco);
    }
    if (opcoes.encerrar !== false) {
      req.end();
    }
  });
}

function postarJson(base: string, corpo: string, headers: Record<string, string> = {}): Promise<Response> {
  return fetch(new URL(CAMINHO, base), {
    method: "POST",
    headers: { "content-type": "application/json", origin: ORIGEM, ...headers },
    body: corpo,
  });
}

function esperarCabecalhosSeguros(headers: Headers): void {
  expect(headers.get("content-type")).toBe("application/json; charset=utf-8");
  expect(headers.get("cache-control")).toBe("no-store");
  expect(headers.get("x-content-type-options")).toBe("nosniff");
  expect(headers.get("set-cookie")).toBeNull();
  expect(headers.get("access-control-allow-origin")).toBeNull();
  expect(headers.get("access-control-allow-credentials")).toBeNull();
}

function corpoComTamanho(tamanho: number): Buffer {
  const base = JSON.stringify({ latitude: 0, longitude: 0 });
  return Buffer.from(base + " ".repeat(tamanho - base.length), "utf8");
}

beforeAll(async () => {
  configurado = await iniciarServidorNext({ BFF_LOCALIZACAO_ALLOWED_ORIGINS: ` ${ORIGEM} , ${ORIGEM_PWA}/ ` });
  semConfiguracao = await iniciarServidorNext({});
  configuracaoInvalida = await iniciarServidorNext({ BFF_LOCALIZACAO_ALLOWED_ORIGINS: `${ORIGEM},` });
  configuracaoComControles = await iniciarServidorNext({ BFF_LOCALIZACAO_ALLOWED_ORIGINS: `${ORIGEM},\t${ORIGEM_PWA}\r\n` });
});

afterAll(async () => {
  await configurado?.encerrar();
  await semConfiguracao?.encerrar();
  await configuracaoInvalida?.encerrar();
  await configuracaoComControles?.encerrar();
});

describe("POST /api/v1/localizacoes/sugestao-endereco sob next start, sem Spring, PostgreSQL ou Keycloak", () => {
  it("sugere o endereço sintético Alfa com envelope exato e cabeçalhos seguros", async () => {
    const resposta = await postarJson(exigir(configurado).base, JSON.stringify({ latitude: 0, longitude: 0 }), {
      cookie: "__Host-aph-sessao=segredo",
    });

    expect(resposta.status).toBe(200);
    esperarCabecalhosSeguros(resposta.headers);
    expect(resposta.headers.get("retry-after")).toBeNull();
    expect(await resposta.text()).toBe(JSON.stringify({ situacao: "DISPONIVEL", enderecoSugerido: ALFA }));
  });

  it("sugere o endereço sintético Beta para a segunda origem configurada", async () => {
    const resposta = await postarJson(exigir(configurado).base, JSON.stringify({ latitude: 12.5, longitude: -45.25 }), {
      origin: ORIGEM_PWA,
    });

    expect(resposta.status).toBe(200);
    expect(await resposta.text()).toBe(JSON.stringify({ situacao: "DISPONIVEL", enderecoSugerido: BETA }));
  });

  it("devolve SEM_COBERTURA sem eco das coordenadas", async () => {
    const resposta = await postarJson(exigir(configurado).base, JSON.stringify({ latitude: 12.5, longitude: -45.2501 }));

    expect(resposta.status).toBe(200);
    esperarCabecalhosSeguros(resposta.headers);
    expect(await resposta.text()).toBe(JSON.stringify({ situacao: "SEM_COBERTURA" }));
  });

  it.each([
    ["ausente", undefined],
    ["null", "null"],
    ["não cadastrada", "http://exemplo.test"],
    ["porta diferente", "http://localhost:3001"],
    ["esquema diferente", "https://localhost:3000"],
    ["com caminho", "http://localhost:3000/app"],
  ])("rejeita Origin %s com 403", async (_nome, origem) => {
    const headers: Record<string, string> = { "content-type": "application/json" };
    if (origem !== undefined) {
      headers.origin = origem;
    }

    const resposta = await fetch(new URL(CAMINHO, exigir(configurado).base), {
      method: "POST",
      headers,
      body: JSON.stringify({ latitude: 0, longitude: 0 }),
    });

    expect(resposta.status).toBe(403);
    esperarCabecalhosSeguros(resposta.headers);
    expect(await resposta.json()).toEqual({ codigo: "ORIGEM_NAO_PERMITIDA", mensagem: "A origem da requisição não é permitida." });
  });

  it("não aceita Host, X-Forwarded-Host ou Referer no lugar de Origin", async () => {
    const corpo = Buffer.from(JSON.stringify({ latitude: 0, longitude: 0 }));

    const resposta = await enviar(exigir(configurado).base, {
      headers: {
        host: "localhost:3000",
        "x-forwarded-host": "localhost:3000",
        "x-forwarded-proto": "http",
        referer: `${ORIGEM}/`,
        "content-type": "application/json",
        "content-length": String(corpo.byteLength),
      },
      pedacos: [corpo],
    });

    expect(resposta.status).toBe(403);
    expect(JSON.parse(resposta.corpo)).toMatchObject({ codigo: "ORIGEM_NAO_PERMITIDA" });
  });

  it.each([
    ["ausente", () => semConfiguracao],
    ["inválida", () => configuracaoInvalida],
    ["com controles periféricos em CSV parcialmente válida", () => configuracaoComControles],
  ])("fica indisponível com configuração %s sem impedir o restante do frontend", async (_nome, servidor) => {
    const base = exigir(servidor()).base;

    const resposta = await postarJson(base, JSON.stringify({ latitude: 0, longitude: 0 }));
    const pagina = await fetch(new URL("/", base));

    expect(resposta.status).toBe(503);
    esperarCabecalhosSeguros(resposta.headers);
    expect(await resposta.json()).toEqual({
      codigo: "SERVICO_NAO_CONFIGURADO",
      mensagem: "O serviço de sugestão de endereço não está configurado.",
    });
    expect(pagina.status).toBe(200);
  });

  it("responde 503 com controles periféricos sem aguardar o corpo pendente", async () => {
    const inicio = performance.now();

    const resposta = await enviar(exigir(configuracaoComControles).base, {
      headers: { "content-length": "100", "content-type": "application/json", origin: ORIGEM },
      pedacos: [Buffer.from('{"latitude":0,')],
      encerrar: false,
    });

    expect(resposta.status).toBe(503);
    expect(JSON.parse(resposta.corpo)).toEqual({
      codigo: "SERVICO_NAO_CONFIGURADO",
      mensagem: "O serviço de sugestão de endereço não está configurado.",
    });
    expect(performance.now() - inicio).toBeLessThan(2_900);
  });

  it.each(["text/plain", "application/json; charset=iso-8859-1", "application/x-www-form-urlencoded"])(
    "rejeita Content-Type %j com 415",
    async (tipo) => {
      const resposta = await postarJson(exigir(configurado).base, JSON.stringify({ latitude: 0, longitude: 0 }), {
        "content-type": tipo,
      });

      expect(resposta.status).toBe(415);
      expect(await resposta.json()).toMatchObject({ codigo: "TIPO_DE_CONTEUDO_NAO_SUPORTADO" });
    },
  );

  it.each([
    ["string numérica", JSON.stringify({ latitude: "0", longitude: 0 })],
    ["campo extra", JSON.stringify({ latitude: 0, longitude: 0, precisaoMetros: 5 })],
    ["expoente extremo", '{"latitude":1e400,"longitude":0}'],
    ["fora do intervalo", JSON.stringify({ latitude: 91, longitude: 0 })],
    ["JSON malformado", '{"latitude":0,'],
  ])("rejeita %s com 400", async (_nome, corpo) => {
    const resposta = await postarJson(exigir(configurado).base, corpo);

    expect(resposta.status).toBe(400);
    expect(await resposta.text()).toBe(
      JSON.stringify({ codigo: "CORPO_INVALIDO", mensagem: "O corpo da requisição é inválido ou incompatível com o contrato." }),
    );
  });

  it("rejeita UTF-8 inválido com 400", async () => {
    const corpo = Buffer.concat([Buffer.from('{"latitude":0,"longitude":0,"x":"'), Buffer.from([0xc3, 0x28]), Buffer.from('"}')]);

    const resposta = await fetch(new URL(CAMINHO, exigir(configurado).base), {
      method: "POST",
      headers: { "content-type": "application/json", origin: ORIGEM },
      body: corpo,
    });

    expect(resposta.status).toBe(400);
  });

  it("ignora coordenadas na query string", async () => {
    const resposta = await fetch(new URL(`${CAMINHO}?latitude=0&longitude=0`, exigir(configurado).base), {
      method: "POST",
      headers: { "content-type": "application/json", origin: ORIGEM },
      body: "",
    });

    expect(resposta.status).toBe(400);
  });

  it("rejeita Content-Length declarado acima de 1.024 bytes com 413", async () => {
    const resposta = await postarJson(exigir(configurado).base, corpoComTamanho(1025).toString("utf8"));

    expect(resposta.status).toBe(413);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_MUITO_GRANDE" });
  });

  it("aceita corpo chunked com exatamente 1.024 bytes", async () => {
    const corpo = corpoComTamanho(1024);

    const resposta = await enviar(exigir(configurado).base, {
      headers: { "transfer-encoding": "chunked", "content-type": "application/json", origin: ORIGEM },
      pedacos: [corpo.subarray(0, 10), corpo.subarray(10)],
    });

    expect(resposta.status).toBe(200);
    expect(JSON.parse(resposta.corpo)).toEqual({ situacao: "DISPONIVEL", enderecoSugerido: ALFA });
  });

  it("rejeita corpo chunked com 1.025 bytes reais com 413", async () => {
    const corpo = corpoComTamanho(1025);

    const resposta = await enviar(exigir(configurado).base, {
      headers: { "transfer-encoding": "chunked", "content-type": "application/json", origin: ORIGEM },
      pedacos: [corpo.subarray(0, 1000), corpo.subarray(1000)],
    });

    expect(resposta.status).toBe(413);
    expect(JSON.parse(resposta.corpo)).toMatchObject({ codigo: "CORPO_MUITO_GRANDE" });
  });

  it("tem Content-Length malformado rejeitado pelo parser HTTP do Node antes do handler", async () => {
    const resposta = await enviar(exigir(configurado).base, {
      headers: { "content-length": "abc", "content-type": "application/json", origin: ORIGEM },
      pedacos: [],
    });

    expect(resposta.status).toBe(400);
    expect(resposta.corpo).not.toContain("CORPO_INVALIDO");
  });

  it("encerra com 504 quando o corpo declarado não chega dentro de 3 s", async () => {
    const corpo = Buffer.from(JSON.stringify({ latitude: 0, longitude: 0 }));
    const inicio = performance.now();

    const resposta = await enviar(exigir(configurado).base, {
      headers: { "content-length": String(corpo.byteLength + 10), "content-type": "application/json", origin: ORIGEM },
      pedacos: [corpo],
      encerrar: false,
    });

    const decorrido = performance.now() - inicio;
    expect(resposta.status).toBe(504);
    expect(JSON.parse(resposta.corpo)).toEqual({ codigo: "TEMPO_ESGOTADO", mensagem: "A consulta de endereço excedeu o tempo limite." });
    expect(decorrido).toBeGreaterThanOrEqual(2_900);
    expect(decorrido).toBeLessThan(10_000);
  });

  it("recusa uma de cinco consultas simultâneas com 429 enquanto as outras quatro ocupam as vagas", async () => {
    const base = exigir(configurado).base;
    const parcial = Buffer.from('{"latitude":0,');
    const inicio = performance.now();
    const simultaneas = Array.from({ length: 5 }, () =>
      enviar(base, {
        headers: { "content-length": "100", "content-type": "application/json", origin: ORIGEM },
        pedacos: [parcial],
        encerrar: false,
      }).then((resposta) => ({ ...resposta, concluidaEm: performance.now() - inicio })),
    );

    const respostas = await Promise.all(simultaneas);

    const recusadas = respostas.filter((resposta) => resposta.status === 429);
    const expiradas = respostas.filter((resposta) => resposta.status === 504);
    expect(recusadas).toHaveLength(1);
    expect(expiradas).toHaveLength(4);
    const [recusada] = recusadas;
    expect(recusada?.headers["retry-after"]).toBeUndefined();
    expect(JSON.parse(recusada?.corpo ?? "")).toEqual({
      codigo: "CONCORRENCIA_EXCEDIDA",
      mensagem: "Há consultas demais em andamento. Tente novamente em instantes.",
    });
    for (const expirada of expiradas) {
      expect(JSON.parse(expirada.corpo)).toMatchObject({ codigo: "TEMPO_ESGOTADO" });
      expect(expirada.concluidaEm).toBeGreaterThan(recusada?.concluidaEm ?? Number.POSITIVE_INFINITY);
    }
    expect(Math.min(...expiradas.map((expirada) => expirada.concluidaEm))).toBeGreaterThanOrEqual(2_900);

    const posterior = await postarJson(base, JSON.stringify({ latitude: 0, longitude: 0 }));
    expect(posterior.status).toBe(200);
    expect(await posterior.json()).toEqual({ situacao: "DISPONIVEL", enderecoSugerido: ALFA });
  });

  it("não expõe GET e não autoriza preflight CORS", async () => {
    const base = exigir(configurado).base;

    const leitura = await fetch(new URL(`${CAMINHO}?latitude=0&longitude=0`, base), { headers: { origin: ORIGEM } });
    const preflight = await fetch(new URL(CAMINHO, base), {
      method: "OPTIONS",
      headers: { origin: "http://exemplo.test", "access-control-request-method": "POST" },
    });

    expect(leitura.status).toBe(405);
    expect(await leitura.text()).not.toContain("Sintética");
    expect(preflight.headers.get("access-control-allow-origin")).toBeNull();
    expect(preflight.headers.get("access-control-allow-credentials")).toBeNull();
    expect(preflight.headers.get("access-control-allow-methods")).toBeNull();
    expect(preflight.status).toBe(204);
    expect(preflight.headers.get("allow")).toBe("OPTIONS, POST");
  });
});

describe("quota de POST /api/v1/localizacoes/sugestao-endereco em servidor next start isolado", () => {
  it("aceita 30 admissões na janela e recusa a 31ª com 429 QUOTA_EXCEDIDA e Retry-After inteiro", async () => {
    const servidor = await iniciarServidorNext({ BFF_LOCALIZACAO_ALLOWED_ORIGINS: ORIGEM });
    try {
      const inicio = performance.now();
      const statusAceitas: number[] = [];
      for (let i = 0; i < 30; i++) {
        const resposta = await postarJson(servidor.base, JSON.stringify({ latitude: 0, longitude: 0 }));
        statusAceitas.push(resposta.status);
        expect(await resposta.json()).toEqual({ situacao: "DISPONIVEL", enderecoSugerido: ALFA });
      }

      const recusa = await postarJson(servidor.base, JSON.stringify({ latitude: 0, longitude: 0 }));
      const decorrido = performance.now() - inicio;

      expect(statusAceitas).toEqual(Array.from({ length: 30 }, () => 200));
      expect(decorrido).toBeLessThan(60_000);
      expect(recusa.status).toBe(429);
      esperarCabecalhosSeguros(recusa.headers);
      const retryAfter = recusa.headers.get("retry-after") ?? "";
      expect(retryAfter).toMatch(/^[1-9]\d*$/);
      expect(Number(retryAfter)).toBeLessThanOrEqual(60);
      expect(await recusa.json()).toEqual({
        codigo: "QUOTA_EXCEDIDA",
        mensagem: "O limite de consultas foi atingido. Tente novamente mais tarde.",
      });
    } finally {
      await servidor.encerrar();
    }
  }, 120_000);
});

describe("ingresso remoto de POST /api/v1/localizacoes/sugestao-endereco sob next start", () => {
  const ORIGEM_REMOTA = "https://demo.exemplo.test";
  const SEGREDO = "segredo-sintetico-de-teste-0123456789abcdef";
  const REMOTO: Record<string, string | string[]> = {
    "content-type": "application/json",
    origin: ORIGEM_REMOTA,
    "x-bff-ingresso-remoto": "1",
    "x-bff-proxy-proof": `remoto:${SEGREDO}`,
  };
  const ambiente = {
    BFF_LOCALIZACAO_ALLOWED_ORIGINS: ORIGEM,
    BFF_CIDADAO_REMOTE_ENABLED: "true",
    BFF_CIDADAO_REMOTE_ORIGIN: ORIGEM_REMOTA,
    BFF_CIDADAO_PROXY_PROOF: SEGREDO,
  };
  let servidor: ServidorNext | undefined;
  let invalido: ServidorNext | undefined;

  beforeAll(async () => {
    servidor = await iniciarServidorNext(ambiente);
    invalido = await iniciarServidorNext({ ...ambiente, BFF_CIDADAO_REMOTE_ORIGIN: "http://demo.exemplo.test" });
  });

  afterAll(async () => {
    await servidor?.encerrar();
    await invalido?.encerrar();
  });

  function corpoPadrao(): Buffer {
    return Buffer.from(JSON.stringify({ latitude: 0, longitude: 0 }));
  }

  function postar(base: string, headers: Record<string, string | string[]>): Promise<RespostaHttp> {
    const corpo = corpoPadrao();
    return enviar(base, { headers: { ...headers, "content-length": String(corpo.byteLength) }, pedacos: [corpo] });
  }

  it("aceita o ingresso remoto com a origem remota, a prova e o marcador, sem repassar cabeçalhos CORS", async () => {
    const resposta = await postar(exigir(servidor).base, REMOTO);

    expect(resposta.status).toBe(200);
    expect(JSON.parse(resposta.corpo)).toEqual({ situacao: "DISPONIVEL", enderecoSugerido: ALFA });
    expect(resposta.headers["cache-control"]).toBe("no-store");
    expect(resposta.headers["access-control-allow-origin"]).toBeUndefined();
  });

  it.each([
    ["Origin duplicada", { ...REMOTO, origin: [ORIGEM_REMOTA, ORIGEM_REMOTA] }, "ORIGEM_NAO_PERMITIDA"],
    ["Origin local no ingresso remoto", { ...REMOTO, origin: ORIGEM }, "ORIGEM_NAO_PERMITIDA"],
    ["prova duplicada", { ...REMOTO, "x-bff-proxy-proof": [`remoto:${SEGREDO}`, `remoto:${SEGREDO}`] }, "INGRESSO_NAO_AUTORIZADO"],
    ["prova incorreta", { ...REMOTO, "x-bff-proxy-proof": `remoto:${SEGREDO}x` }, "INGRESSO_NAO_AUTORIZADO"],
    ["chamada sem prova", { "content-type": "application/json", origin: ORIGEM }, "INGRESSO_NAO_AUTORIZADO"],
  ])("recusa com 403 %s pelo HTTP real", async (_nome, headers, codigo) => {
    const resposta = await postar(exigir(servidor).base, headers);

    expect(resposta.status).toBe(403);
    expect(JSON.parse(resposta.corpo)).toMatchObject({ codigo });
    expect(resposta.corpo).not.toContain(SEGREDO);
  });

  it.each(["gzip", "br", "identity, gzip"])(
    "rejeita Content-Encoding %s no ingresso remoto com 415 e aceita identity",
    async (codificacao) => {
      const base = exigir(servidor).base;

      const recusada = await postar(base, { ...REMOTO, "content-encoding": codificacao });
      const aceita = await postar(base, { ...REMOTO, "content-encoding": "identity" });

      expect(recusada.status).toBe(415);
      expect(JSON.parse(recusada.corpo)).toMatchObject({ codigo: "TIPO_DE_CONTEUDO_NAO_SUPORTADO" });
      expect(aceita.status).toBe(200);
    },
  );

  it("aceita o ramo local com a prova local e rejeita a origem remota nele", async () => {
    const local = { "content-type": "application/json", "x-bff-proxy-proof": `local:${SEGREDO}`, origin: ORIGEM };

    const aceita = await postar(exigir(servidor).base, local);
    const recusada = await postar(exigir(servidor).base, { ...local, origin: ORIGEM_REMOTA });

    expect(aceita.status).toBe(200);
    expect(recusada.status).toBe(403);
  });

  it("rejeita os cabeçalhos reservados quando o modo remoto está desabilitado", async () => {
    const resposta = await postar(exigir(configurado).base, { ...REMOTO, origin: ORIGEM });

    expect(resposta.status).toBe(403);
    expect(JSON.parse(resposta.corpo)).toMatchObject({ codigo: "INGRESSO_NAO_AUTORIZADO" });
  });

  it("responde 503 com o modo remoto habilitado e configuração inválida", async () => {
    const resposta = await postar(exigir(invalido).base, REMOTO);

    expect(resposta.status).toBe(503);
    expect(JSON.parse(resposta.corpo)).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
  });
});
