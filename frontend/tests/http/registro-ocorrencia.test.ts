import { request as requisicaoHttp, type IncomingHttpHeaders } from "node:http";
import { afterAll, beforeAll, describe, expect, it } from "vitest";

import { iniciarUpstream, responderJson, type UpstreamDescartavel } from "../helpers/upstream";
import { iniciarServidorNext, type ServidorNext } from "./helpers/servidor-next";

const CAMINHO = "/api/v1/ocorrencias";
const ORIGEM_REMOTA = "https://demo.exemplo.test";
const SEGREDO = "segredo-sintetico-de-teste-0123456789abcdef";
const CHAVE = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";
const ID = "11111111-2222-4333-8444-555555555555";
const REGISTRADA_EM = "2026-10-20T15:00:00.123456Z";
const LIMITE_BYTES = 64 * 1024;

const PAYLOAD = {
  descricao: "Ocorrência sintética para demonstração.",
  telefoneContato: "+5500000000000",
  localizacao: { enderecoInformado: "Local fictício" },
};

type Cabecalhos = Record<string, string | string[]>;
type RespostaHttp = { status: number; corpo: string; headers: IncomingHttpHeaders; decorridoMs: number };

type OpcoesEnvio = {
  headers: Cabecalhos;
  pedacos?: Buffer[];
  encerrar?: boolean;
};

const REMOTO: Cabecalhos = {
  "content-type": "application/json",
  origin: ORIGEM_REMOTA,
  "x-bff-ingresso-remoto": "1",
  "x-bff-proxy-proof": `remoto:${SEGREDO}`,
  "idempotency-key": CHAVE,
};

const LOCAL_HABILITADO: Cabecalhos = {
  "content-type": "application/json",
  "x-bff-proxy-proof": `local:${SEGREDO}`,
};

let upstream: UpstreamDescartavel | undefined;
let remoto: ServidorNext | undefined;
let padrao: ServidorNext | undefined;
let configuracaoInvalida: ServidorNext | undefined;
const servidoresAdicionais: ServidorNext[] = [];

function exigir<T>(valor: T | undefined): T {
  if (valor === undefined) {
    throw new Error("Recurso de teste não inicializado.");
  }
  return valor;
}

function ambienteRemoto(extras: Record<string, string> = {}): Record<string, string> {
  return {
    BACKEND_API_ORIGIN: exigir(upstream).origem,
    BFF_CIDADAO_REMOTE_ENABLED: "true",
    BFF_CIDADAO_REMOTE_ORIGIN: ORIGEM_REMOTA,
    BFF_CIDADAO_PROXY_PROOF: SEGREDO,
    ...extras,
  };
}

function enviar(base: string, opcoes: OpcoesEnvio): Promise<RespostaHttp> {
  const inicio = performance.now();
  return new Promise((resolver, rejeitar) => {
    const req = requisicaoHttp(new URL(CAMINHO, base), { method: "POST", headers: opcoes.headers }, (resposta) => {
      const partes: Buffer[] = [];
      resposta.on("data", (parte: Buffer) => partes.push(parte));
      resposta.on("end", () => {
        resolver({
          status: resposta.statusCode ?? 0,
          corpo: Buffer.concat(partes).toString("utf8"),
          headers: resposta.headers,
          decorridoMs: performance.now() - inicio,
        });
        req.destroy();
      });
      resposta.on("error", rejeitar);
    });
    req.on("error", rejeitar);
    for (const pedaco of opcoes.pedacos ?? []) {
      req.write(pedaco);
    }
    if (opcoes.encerrar !== false) {
      req.end();
    }
  });
}

function postarJson(base: string, headers: Cabecalhos, corpo: Buffer = Buffer.from(JSON.stringify(PAYLOAD))): Promise<RespostaHttp> {
  return enviar(base, { headers: { ...headers, "content-length": String(corpo.byteLength) }, pedacos: [corpo] });
}

function corpoComBytes(total: number): Buffer {
  const base = Buffer.from(JSON.stringify(PAYLOAD), "utf8");
  const resultado = Buffer.alloc(total, 0x20);
  base.copy(resultado);
  return resultado;
}

function codigoDe(resposta: RespostaHttp): unknown {
  return (JSON.parse(resposta.corpo) as { codigo?: unknown }).codigo;
}

function esperarCabecalhosSeguros(headers: IncomingHttpHeaders): void {
  expect(headers["content-type"]).toBe("application/json; charset=utf-8");
  expect(headers["cache-control"]).toBe("no-store");
  expect(headers["x-content-type-options"]).toBe("nosniff");
  expect(headers["set-cookie"]).toBeUndefined();
  expect(headers["access-control-allow-origin"]).toBeUndefined();
  expect(headers["access-control-allow-credentials"]).toBeUndefined();
}

beforeAll(async () => {
  upstream = await iniciarUpstream((requisicao, resposta) => {
    if (requisicao.corpo.includes("CONFLITO")) {
      responderJson(
        resposta,
        409,
        { title: "interno", detail: "detalhe interno", instance: "/x", campo: "Idempotency-Key", codigo: "CHAVE_IDEMPOTENCIA_CONFLITANTE" },
        "application/problem+json",
      );
      return;
    }
    if (requisicao.corpo.includes("PAR422DESCONHECIDO")) {
      responderJson(resposta, 422, { campo: "campoInexistente", codigo: "FORMATO_INVALIDO", detail: "detalhe interno" });
      return;
    }
    if (requisicao.corpo.includes("PAR422RECONHECIDO")) {
      responderJson(resposta, 422, { campo: "telefoneContato", codigo: "FORMATO_INVALIDO", detail: "detalhe interno" });
      return;
    }
    if (requisicao.corpo.includes("CORPO400")) {
      responderJson(resposta, 400, { title: "interno", detail: "detalhe interno", codigo: "CORPO_INVALIDO" });
      return;
    }
    if (requisicao.corpo.includes("LENTO")) {
      resposta.writeHead(201, { "Content-Type": "application/json" });
      resposta.write('{"id":');
      return;
    }
    responderJson(resposta, 201, { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM, descricao: "nao-repassar" });
  });
  remoto = await iniciarServidorNext(ambienteRemoto());
  padrao = await iniciarServidorNext({ BACKEND_API_ORIGIN: upstream.origem });
  configuracaoInvalida = await iniciarServidorNext(ambienteRemoto({ BFF_CIDADAO_REMOTE_ORIGIN: "http://demo.exemplo.test" }));
});

afterAll(async () => {
  await remoto?.encerrar();
  await padrao?.encerrar();
  await configuracaoInvalida?.encerrar();
  await Promise.all(servidoresAdicionais.map((servidor) => servidor.encerrar()));
  await upstream?.fechar();
});

describe("POST /api/v1/ocorrencias remoto sob next start", () => {
  it("encaminha a chave e somente os cabeçalhos previstos, devolvendo o comprovante filtrado", async () => {
    const antes = exigir(upstream).requisicoes.length;

    const resposta = await postarJson(exigir(remoto).base, {
      ...REMOTO,
      authorization: "Basic c2VncmVkbw==",
      "proxy-authorization": "Basic c2VncmVkbw==",
      cookie: "__Host-aph-sessao=segredo",
      forwarded: "for=203.0.113.10",
      "x-forwarded-for": "203.0.113.10",
      "x-forwarded-host": "externo.invalid",
    });

    expect(resposta.status).toBe(201);
    esperarCabecalhosSeguros(resposta.headers);
    expect(JSON.parse(resposta.corpo)).toEqual({ id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM });
    const recebida = exigir(upstream).requisicoes[antes];
    expect(recebida?.headers["idempotency-key"]).toBe(CHAVE);
    for (const proibido of [
      "authorization",
      "proxy-authorization",
      "cookie",
      "origin",
      "forwarded",
      "x-forwarded-for",
      "x-forwarded-host",
      "x-bff-ingresso-remoto",
      "x-bff-proxy-proof",
    ]) {
      expect(recebida?.headers[proibido]).toBeUndefined();
    }
    expect(JSON.stringify(recebida?.headers)).not.toContain(SEGREDO);
  });

  it("filtra o 409 do backend sem detail, instance nem título", async () => {
    const corpo = Buffer.from(JSON.stringify({ ...PAYLOAD, descricao: "CONFLITO sintético" }));

    const resposta = await postarJson(exigir(remoto).base, REMOTO, corpo);

    expect(resposta.status).toBe(409);
    expect(JSON.parse(resposta.corpo)).toEqual({
      codigo: "CHAVE_IDEMPOTENCIA_CONFLITANTE",
      mensagem: "A chave de idempotência já está associada a outro conteúdo.",
    });
    expect(resposta.corpo).not.toContain("interno");
  });

  it("exige a chave no ingresso remoto e responde sem aguardar o corpo pendente", async () => {
    const semChave = Object.fromEntries(Object.entries(REMOTO).filter(([nome]) => nome !== "idempotency-key")) as Cabecalhos;

    const resposta = await enviar(exigir(remoto).base, {
      headers: { ...semChave, "content-length": "100" },
      pedacos: [Buffer.from('{"descricao":')],
      encerrar: false,
    });

    expect(resposta.status).toBe(400);
    expect(codigoDe(resposta)).toBe("CHAVE_IDEMPOTENCIA_AUSENTE");
    expect(resposta.decorridoMs).toBeLessThan(2_500);
  });

  it.each([
    ["Origin duplicada", { ...REMOTO, origin: [ORIGEM_REMOTA, ORIGEM_REMOTA] }, 403, "ORIGEM_NAO_PERMITIDA"],
    ["Origin ausente", { ...REMOTO, origin: undefined }, 403, "ORIGEM_NAO_PERMITIDA"],
    ["Origin divergente", { ...REMOTO, origin: "https://outro.exemplo.test" }, 403, "ORIGEM_NAO_PERMITIDA"],
    ["prova duplicada", { ...REMOTO, "x-bff-proxy-proof": [`remoto:${SEGREDO}`, `remoto:${SEGREDO}`] }, 403, "INGRESSO_NAO_AUTORIZADO"],
    ["prova incorreta", { ...REMOTO, "x-bff-proxy-proof": `remoto:${SEGREDO}x` }, 403, "INGRESSO_NAO_AUTORIZADO"],
    ["prova com prefixo local", { ...REMOTO, "x-bff-proxy-proof": `local:${SEGREDO}` }, 403, "INGRESSO_NAO_AUTORIZADO"],
    ["prova ausente", { ...REMOTO, "x-bff-proxy-proof": undefined }, 403, "INGRESSO_NAO_AUTORIZADO"],
    ["marcador duplicado", { ...REMOTO, "x-bff-ingresso-remoto": ["1", "1"] }, 403, "INGRESSO_NAO_AUTORIZADO"],
    ["marcador ausente", { ...REMOTO, "x-bff-ingresso-remoto": undefined }, 403, "INGRESSO_NAO_AUTORIZADO"],
    ["chave duplicada", { ...REMOTO, "idempotency-key": [CHAVE, CHAVE] }, 400, "CHAVE_IDEMPOTENCIA_INVALIDA"],
    ["chave vazia", { ...REMOTO, "idempotency-key": "" }, 400, "CHAVE_IDEMPOTENCIA_INVALIDA"],
    ["chave malformada", { ...REMOTO, "idempotency-key": "abc" }, 400, "CHAVE_IDEMPOTENCIA_INVALIDA"],
  ])("falha fechado com %s pelo HTTP real, sem consultar o backend", async (_nome, headers, status, codigo) => {
    const limpos = Object.fromEntries(Object.entries(headers).filter(([, valor]) => valor !== undefined)) as Cabecalhos;
    const antes = exigir(upstream).requisicoes.length;

    const resposta = await postarJson(exigir(remoto).base, limpos);

    expect(resposta.status).toBe(status);
    expect(codigoDe(resposta)).toBe(codigo);
    expect(resposta.corpo).not.toContain(SEGREDO);
    expect(exigir(upstream).requisicoes).toHaveLength(antes);
  });

  it("não aceita Host, Forwarded ou X-Forwarded-* no lugar de Origin", async () => {
    const resposta = await postarJson(exigir(remoto).base, {
      ...REMOTO,
      origin: "https://outro.exemplo.test",
      host: "demo.exemplo.test",
      forwarded: `host=${ORIGEM_REMOTA}`,
      "x-forwarded-host": "demo.exemplo.test",
      "x-forwarded-proto": "https",
    });

    expect(resposta.status).toBe(403);
    expect(codigoDe(resposta)).toBe("ORIGEM_NAO_PERMITIDA");
  });

  it("não habilita CORS e não responde preflight com autorização", async () => {
    const preflight = await fetch(new URL(CAMINHO, exigir(remoto).base), {
      method: "OPTIONS",
      headers: { origin: ORIGEM_REMOTA, "access-control-request-method": "POST" },
    });

    expect(preflight.headers.get("access-control-allow-origin")).toBeNull();
    expect(preflight.headers.get("access-control-allow-credentials")).toBeNull();
    expect(preflight.headers.get("access-control-allow-methods")).toBeNull();
  });

  it("aceita Content-Type com charset UTF-8 e rejeita charset diferente e codificação gzip", async () => {
    const base = exigir(remoto).base;

    const utf8 = await postarJson(base, { ...REMOTO, "content-type": "application/json; charset=utf-8" });
    const latin = await postarJson(base, { ...REMOTO, "content-type": "application/json; charset=iso-8859-1" });
    const gzip = await postarJson(base, { ...REMOTO, "content-encoding": "gzip" });

    expect(utf8.status).toBe(201);
    expect(latin.status).toBe(415);
    expect(gzip.status).toBe(415);
  });

  it("limitação documentada: o parser do Node descarta a duplicata de Content-Type antes do handler (controle de borda na DEPLOY-03.3)", async () => {
    const resposta = await postarJson(exigir(remoto).base, { ...REMOTO, "content-type": ["application/json", "text/plain"] });

    expect(resposta.status).toBe(201);
  });

  it("aceita exatamente 64 KiB em corpo chunked sem Content-Length e rejeita 64 KiB + 1 byte contado no stream", async () => {
    const base = exigir(remoto).base;
    const headers = { ...REMOTO, "transfer-encoding": "chunked" };
    const noLimite = corpoComBytes(LIMITE_BYTES);
    const acima = corpoComBytes(LIMITE_BYTES + 1);

    const aceita = await enviar(base, { headers, pedacos: [noLimite.subarray(0, 1000), noLimite.subarray(1000)] });
    const recusada = await enviar(base, { headers, pedacos: [acima.subarray(0, 1000), acima.subarray(1000)] });

    expect(aceita.status).toBe(201);
    expect(recusada.status).toBe(413);
    expect(codigoDe(recusada)).toBe("CORPO_MUITO_GRANDE");
  });

  it("rejeita Content-Length declarado acima do limite com 413", async () => {
    const resposta = await postarJson(exigir(remoto).base, REMOTO, corpoComBytes(LIMITE_BYTES + 1));

    expect(resposta.status).toBe(413);
  });

  it("rejeita UTF-8 malformado com 400 sem substituição silenciosa", async () => {
    const invalido = Buffer.concat([Buffer.from('{"descricao":"'), Buffer.from([0xc3, 0x28]), Buffer.from('"}')]);
    const antes = exigir(upstream).requisicoes.length;

    const resposta = await postarJson(exigir(remoto).base, REMOTO, invalido);

    expect(resposta.status).toBe(400);
    expect(codigoDe(resposta)).toBe("CORPO_INVALIDO");
    expect(exigir(upstream).requisicoes).toHaveLength(antes);
  });

  it("encerra com 408 quando o corpo declarado não chega dentro de 3 s e libera a vaga", async () => {
    const base = exigir(remoto).base;

    const resposta = await enviar(base, {
      headers: { ...REMOTO, "content-length": "500" },
      pedacos: [Buffer.from('{"descricao":')],
      encerrar: false,
    });

    expect(resposta.status).toBe(408);
    expect(codigoDe(resposta)).toBe("ENVIO_EXPIRADO");
    expect(resposta.decorridoMs).toBeGreaterThanOrEqual(2_900);
    expect(resposta.decorridoMs).toBeLessThan(10_000);
    expect((await postarJson(base, REMOTO)).status).toBe(201);
  });

  it("preserva o 422 reconhecido e trata o 422 fora do contrato como indeterminado, sem repassar detalhes", async () => {
    const isolado = await iniciarServidorNext(ambienteRemoto());
    servidoresAdicionais.push(isolado);
    const base = isolado.base;
    const corpo = (marcador: string): Buffer => Buffer.from(JSON.stringify({ ...PAYLOAD, descricao: marcador }));

    const reconhecido = await postarJson(base, REMOTO, corpo("PAR422RECONHECIDO sintético"));
    const desconhecido = await postarJson(base, REMOTO, corpo("PAR422DESCONHECIDO sintético"));

    expect(reconhecido.status).toBe(422);
    expect(JSON.parse(reconhecido.corpo)).toEqual({ campo: "telefoneContato", codigo: "FORMATO_INVALIDO" });
    expect(desconhecido.status).toBe(502);
    expect(JSON.parse(desconhecido.corpo)).toMatchObject({ codigo: "RESPOSTA_INVALIDA", registroIncerto: true });
    expect(desconhecido.corpo).not.toContain("campoInexistente");
    expect(desconhecido.corpo).not.toContain("detalhe interno");
  });

  it("preserva o 400 CORPO_INVALIDO emitido pelo backend como rejeição conclusiva", async () => {
    const isolado = await iniciarServidorNext(ambienteRemoto());
    servidoresAdicionais.push(isolado);
    const corpo = Buffer.from(JSON.stringify({ ...PAYLOAD, descricao: "CORPO400 sintético" }));

    const resposta = await postarJson(isolado.base, REMOTO, corpo);

    expect(resposta.status).toBe(400);
    expect(codigoDe(resposta)).toBe("CORPO_INVALIDO");
    expect(JSON.parse(resposta.corpo).registroIncerto).toBeUndefined();
    expect(resposta.corpo).not.toContain("detalhe interno");
  });

  it("encerra com 504 incerto quando a resposta do backend não termina de chegar dentro de 10 s", async () => {
    const corpo = Buffer.from(JSON.stringify({ ...PAYLOAD, descricao: "LENTO sintético" }));

    const resposta = await postarJson(exigir(remoto).base, REMOTO, corpo);

    expect(resposta.status).toBe(504);
    expect(JSON.parse(resposta.corpo)).toMatchObject({ codigo: "TEMPO_ESGOTADO", registroIncerto: true });
    expect(resposta.decorridoMs).toBeGreaterThanOrEqual(9_900);
    expect(resposta.decorridoMs).toBeLessThan(14_000);
  }, 30_000);
});

describe("POST /api/v1/ocorrencias com o modo remoto desabilitado e configuração inválida", () => {
  it("preserva a chamada local comum sem Origin e sem chave e encaminha a chave quando presente", async () => {
    const base = exigir(padrao).base;
    const antes = exigir(upstream).requisicoes.length;

    const semChave = await postarJson(base, { "content-type": "application/json" });
    const comChave = await postarJson(base, { "content-type": "application/json", "idempotency-key": CHAVE });

    expect(semChave.status).toBe(201);
    expect(comChave.status).toBe(201);
    expect(exigir(upstream).requisicoes[antes]?.headers["idempotency-key"]).toBeUndefined();
    expect(exigir(upstream).requisicoes[antes + 1]?.headers["idempotency-key"]).toBe(CHAVE);
  });

  it("rejeita os cabeçalhos internos reservados com o modo remoto desabilitado", async () => {
    const resposta = await postarJson(exigir(padrao).base, { ...REMOTO });

    expect(resposta.status).toBe(403);
    expect(codigoDe(resposta)).toBe("INGRESSO_NAO_AUTORIZADO");
  });

  it("aplica o prazo de leitura de 3 s também ao registro local", async () => {
    const resposta = await enviar(exigir(padrao).base, {
      headers: { "content-type": "application/json", "content-length": "500" },
      pedacos: [Buffer.from('{"descricao":')],
      encerrar: false,
    });

    expect(resposta.status).toBe(408);
  });

  it("responde 503 quando o modo remoto está habilitado com configuração inválida, sem impedir o restante do frontend", async () => {
    const base = exigir(configuracaoInvalida).base;

    const resposta = await postarJson(base, REMOTO);
    const pagina = await fetch(new URL("/", base));

    expect(resposta.status).toBe(503);
    expect(codigoDe(resposta)).toBe("SERVICO_NAO_CONFIGURADO");
    expect(pagina.status).toBe(200);
  });

  it("com o modo remoto habilitado, o ramo local exige prova local e rejeita a origem remota", async () => {
    const base = exigir(remoto).base;

    const local = await postarJson(base, LOCAL_HABILITADO);
    const semProva = await postarJson(base, { "content-type": "application/json" });
    const comOrigemRemota = await postarJson(base, { ...LOCAL_HABILITADO, origin: ORIGEM_REMOTA });

    expect(local.status).toBe(201);
    expect(codigoDe(semProva)).toBe("INGRESSO_NAO_AUTORIZADO");
    expect(codigoDe(comOrigemRemota)).toBe("ORIGEM_NAO_PERMITIDA");
  });
});

describe("controle de admissão sob next start isolado", () => {
  it("recusa a quinta requisição simultânea com 429 e libera as vagas após cancelamento ou prazo", async () => {
    const servidor = await iniciarServidorNext(ambienteRemoto());
    servidoresAdicionais.push(servidor);
    const parcial = Buffer.from('{"descricao":');
    const conexoes = Array.from({ length: 4 }, () => {
      const req = requisicaoHttp(new URL(CAMINHO, servidor.base), {
        method: "POST",
        headers: { ...REMOTO, "content-length": "500" },
      });
      req.on("error", () => undefined);
      req.write(parcial);
      return req;
    });
    await new Promise((resolver) => setTimeout(resolver, 500));

    const quinta = await postarJson(servidor.base, REMOTO);

    expect(quinta.status).toBe(429);
    expect(quinta.headers["retry-after"]).toBe("1");
    expect(codigoDe(quinta)).toBe("CONCORRENCIA_EXCEDIDA");
    expect(quinta.decorridoMs).toBeLessThan(2_000);

    for (const conexao of conexoes) {
      conexao.destroy();
    }
    const inicio = performance.now();
    let admitida: RespostaHttp | undefined;
    while (performance.now() - inicio < 8_000) {
      const tentativa = await postarJson(servidor.base, REMOTO);
      if (tentativa.status === 201) {
        admitida = tentativa;
        break;
      }
      expect(tentativa.status).toBe(429);
      await new Promise((resolver) => setTimeout(resolver, 250));
    }
    expect(admitida?.status).toBe(201);
  }, 30_000);

  it("recusa a 13ª admissão em 60 s com 429 QUOTA_EXCEDIDA e Retry-After inteiro", async () => {
    const servidor = await iniciarServidorNext(ambienteRemoto());
    servidoresAdicionais.push(servidor);
    const inicio = performance.now();

    const statusAceitos: number[] = [];
    for (let i = 0; i < 12; i++) {
      statusAceitos.push((await postarJson(servidor.base, REMOTO)).status);
    }
    const recusa = await postarJson(servidor.base, REMOTO);

    expect(statusAceitos).toEqual(Array.from({ length: 12 }, () => 201));
    expect(performance.now() - inicio).toBeLessThan(60_000);
    expect(recusa.status).toBe(429);
    esperarCabecalhosSeguros(recusa.headers);
    expect(recusa.headers["retry-after"]).toMatch(/^[1-9]\d*$/);
    expect(Number(recusa.headers["retry-after"])).toBeLessThanOrEqual(60);
    expect(codigoDe(recusa)).toBe("QUOTA_EXCEDIDA");
  }, 120_000);
});
