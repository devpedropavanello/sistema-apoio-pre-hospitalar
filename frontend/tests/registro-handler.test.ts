import { afterEach, describe, expect, it, vi } from "vitest";

import { criarRegistroOcorrenciaHandler } from "../src/lib/ocorrencias/registro-handler";
import {
  iniciarUpstream,
  origemSemServidor,
  responderJson,
  type ComportamentoUpstream,
  type UpstreamDescartavel,
} from "./helpers/upstream";

const DESCRICAO = "Ocorrência sintética para demonstração.";
const TELEFONE = "+5500000000000";
const ENDERECO = "Local fictício";
const ID = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";
const REGISTRADA_EM = "2026-10-20T15:00:00.123456Z";

const PAYLOAD = {
  descricao: DESCRICAO,
  telefoneContato: TELEFONE,
  localizacao: { enderecoInformado: ENDERECO },
};

const upstreamsAbertos: UpstreamDescartavel[] = [];

async function subir(comportamento: ComportamentoUpstream): Promise<UpstreamDescartavel> {
  const upstream = await iniciarUpstream(comportamento);
  upstreamsAbertos.push(upstream);
  return upstream;
}

const responder201: ComportamentoUpstream = (_req, resposta) =>
  responderJson(resposta, 201, { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM });

function handlerPara(origem: string | undefined, timeoutMs = 2000) {
  return criarRegistroOcorrenciaHandler({ obterOrigem: () => origem, timeoutMs });
}

function requisicao(
  corpo: BodyInit | null = JSON.stringify(PAYLOAD),
  headers: Record<string, string> = { "Content-Type": "application/json" },
  url = "http://localhost:3000/api/v1/ocorrencias",
): Request {
  return new Request(url, { method: "POST", headers, body: corpo });
}

afterEach(async () => {
  vi.restoreAllMocks();
  await Promise.all(upstreamsAbertos.splice(0).map((upstream) => upstream.fechar()));
});

describe("encaminhamento para o backend", () => {
  it("encaminha POST somente para /api/v1/ocorrencias, ignorando caminho e query recebidos", async () => {
    const upstream = await subir(responder201);

    await handlerPara(upstream.origem)(
      requisicao(undefined, { "Content-Type": "application/json" }, "http://localhost:3000/api/v1/ocorrencias?destino=http://externo.invalid/x"),
    );

    expect(upstream.requisicoes).toHaveLength(1);
    expect(upstream.requisicoes[0]?.metodo).toBe("POST");
    expect(upstream.requisicoes[0]?.caminho).toBe("/api/v1/ocorrencias");
  });

  it("usa somente a origem configurada, ainda que ela contenha caminho ou query", async () => {
    const upstream = await subir(responder201);

    await handlerPara(`${upstream.origem}/outro/caminho?x=1`)(requisicao());

    expect(upstream.requisicoes[0]?.caminho).toBe("/api/v1/ocorrencias");
  });

  it("envia JSON compatível com o contrato, sem propriedades adicionais", async () => {
    const upstream = await subir(responder201);

    await handlerPara(upstream.origem)(requisicao());

    expect(upstream.requisicoes[0]?.headers["content-type"]).toContain("application/json");
    expect(JSON.parse(upstream.requisicoes[0]?.corpo ?? "")).toEqual(PAYLOAD);
  });

  it("envia coordenadas zero preservadas", async () => {
    const upstream = await subir(responder201);
    const corpo = { descricao: DESCRICAO, telefoneContato: TELEFONE, localizacao: { latitude: 0, longitude: 0 } };

    await handlerPara(upstream.origem)(requisicao(JSON.stringify(corpo)));

    expect(JSON.parse(upstream.requisicoes[0]?.corpo ?? "")).toEqual(corpo);
  });

  it("não encaminha cookies, Authorization, Origin nem Referer recebidos do navegador", async () => {
    const upstream = await subir(responder201);

    await handlerPara(upstream.origem)(
      requisicao(JSON.stringify(PAYLOAD), {
        "Content-Type": "application/json",
        Cookie: "sessao=segredo-sintetico",
        Authorization: "Bearer token.sintetico",
        Origin: "http://localhost:3000",
        Referer: "http://localhost:3000/pagina",
        "X-Forwarded-For": "203.0.113.10",
      }),
    );

    const headers = upstream.requisicoes[0]?.headers ?? {};
    expect(headers.cookie).toBeUndefined();
    expect(headers.authorization).toBeUndefined();
    expect(headers.origin).toBeUndefined();
    expect(headers.referer).toBeUndefined();
    expect(headers["x-forwarded-for"]).toBeUndefined();
  });

  it("rejeita propriedades extras sem consultar o backend", async () => {
    const upstream = await subir(responder201);

    const resposta = await handlerPara(upstream.origem)(
      requisicao(JSON.stringify({ ...PAYLOAD, status: "RECEBIDA" })),
    );

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_INVALIDO" });
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("rejeita JSON malformado com 400 sem consultar o backend", async () => {
    const upstream = await subir(responder201);

    const resposta = await handlerPara(upstream.origem)(requisicao("{\"descricao\":"));

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_INVALIDO" });
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("rejeita Content-Type diferente de JSON com 415 sem consultar o backend", async () => {
    const upstream = await subir(responder201);

    const resposta = await handlerPara(upstream.origem)(
      requisicao(JSON.stringify(PAYLOAD), { "Content-Type": "text/plain" }),
    );

    expect(resposta.status).toBe(415);
    expect(await resposta.json()).toMatchObject({ codigo: "TIPO_DE_CONTEUDO_NAO_SUPORTADO" });
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("rejeita corpo acima do limite com 413 sem consultar o backend", async () => {
    const upstream = await subir(responder201);
    const grande = JSON.stringify({ ...PAYLOAD, descricao: "a".repeat(70 * 1024) });

    const resposta = await handlerPara(upstream.origem)(requisicao(grande));

    expect(resposta.status).toBe(413);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_MUITO_GRANDE" });
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("não aplica regras de domínio: o backend é a autoridade final", async () => {
    const upstream = await subir((_req, resposta) =>
      responderJson(resposta, 422, { campo: "telefoneContato", codigo: "FORMATO_INVALIDO" }, "application/problem+json"),
    );

    const resposta = await handlerPara(upstream.origem)(
      requisicao(JSON.stringify({ ...PAYLOAD, telefoneContato: "abc" })),
    );

    expect(upstream.requisicoes).toHaveLength(1);
    expect(resposta.status).toBe(422);
  });
});

describe("campos opcionais de localização nulos (compatibilidade com o contrato do backend)", () => {
  function corpoCom(localizacao: unknown, raiz: Record<string, unknown> = {}): string {
    return JSON.stringify({ descricao: DESCRICAO, telefoneContato: TELEFONE, localizacao, ...raiz });
  }

  it.each([
    [
      "endereço nulo com coordenadas válidas",
      { enderecoInformado: null, latitude: -23.55, longitude: -46.63 },
      { latitude: -23.55, longitude: -46.63 },
    ],
    [
      "coordenadas nulas com endereço válido",
      { enderecoInformado: ENDERECO, latitude: null, longitude: null },
      { enderecoInformado: ENDERECO },
    ],
    [
      "endereço nulo com coordenadas zero",
      { enderecoInformado: null, latitude: 0, longitude: 0 },
      { latitude: 0, longitude: 0 },
    ],
  ])("encaminha e confirma payload válido: %s", async (_nome, localizacao, esperada) => {
    const upstream = await subir(responder201);

    const resposta = await handlerPara(upstream.origem)(requisicao(corpoCom(localizacao)));

    expect(resposta.status).toBe(201);
    expect(await resposta.json()).toEqual({ id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM });
    expect(upstream.requisicoes).toHaveLength(1);
    expect(JSON.parse(upstream.requisicoes[0]?.corpo ?? "")).toEqual({
      descricao: DESCRICAO,
      telefoneContato: TELEFONE,
      localizacao: esperada,
    });
  });

  it.each([
    ["os três ausentes", {}, "localizacao", "LOCALIZACAO_INSUFICIENTE"],
    [
      "os três nulos",
      { enderecoInformado: null, latitude: null, longitude: null },
      "localizacao",
      "LOCALIZACAO_INSUFICIENTE",
    ],
    [
      "uma coordenada nula e outra preenchida",
      { enderecoInformado: ENDERECO, latitude: null, longitude: 1 },
      "localizacao",
      "COORDENADAS_INCOMPLETAS",
    ],
    [
      "coordenadas incompletas com endereço válido",
      { enderecoInformado: ENDERECO, latitude: 1 },
      "localizacao",
      "COORDENADAS_INCOMPLETAS",
    ],
  ])("delega ao backend a regra de domínio e preserva seu 422: %s", async (_nome, localizacao, campo, codigo) => {
    const upstream = await subir((_req, resposta) =>
      responderJson(resposta, 422, { campo, codigo, detail: "Revise o campo informado." }, "application/problem+json"),
    );

    const resposta = await handlerPara(upstream.origem)(requisicao(corpoCom(localizacao)));

    expect(upstream.requisicoes).toHaveLength(1);
    expect(resposta.status).toBe(422);
    expect(await resposta.json()).toEqual({ campo, codigo });
  });

  it.each([
    ["localizacao nula", corpoCom(null)],
    ["descricao nula", JSON.stringify({ descricao: null, telefoneContato: TELEFONE, localizacao: { enderecoInformado: ENDERECO } })],
    ["telefoneContato nulo", JSON.stringify({ descricao: DESCRICAO, telefoneContato: null, localizacao: { enderecoInformado: ENDERECO } })],
    ["propriedade desconhecida nula na raiz", corpoCom({ enderecoInformado: ENDERECO }, { extra: null })],
    ["propriedade desconhecida nula na localização", corpoCom({ enderecoInformado: ENDERECO, pais: null })],
    ["latitude como string", corpoCom({ latitude: "1.5", longitude: null, enderecoInformado: null })],
  ])("rejeita com 400 sem consultar o backend: %s", async (_nome, corpo) => {
    const upstream = await subir(responder201);

    const resposta = await handlerPara(upstream.origem)(requisicao(corpo));

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_INVALIDO" });
    expect(upstream.requisicoes).toHaveLength(0);
  });
});

describe("metadados opcionais de localização", () => {
  const COMPLETA = {
    latitude: -23.5,
    longitude: -46.6,
    enderecoInformado: ENDERECO,
    precisaoMetros: 12.5,
    origemCoordenadas: "DISPOSITIVO",
    origemEndereco: "SUGESTAO_CORRIGIDA",
    enderecoConfirmado: false,
    dispositivoNoLocal: true,
  };

  function corpoCom(localizacao: unknown): string {
    return JSON.stringify({ descricao: DESCRICAO, telefoneContato: TELEFONE, localizacao });
  }

  it.each([
    ["payload legado sem metadados", { enderecoInformado: ENDERECO, latitude: 1, longitude: 2 }],
    ["payload novo completo", COMPLETA],
    ["payload novo parcial", { enderecoInformado: ENDERECO, origemEndereco: "MANUAL" }],
    ["booleanos falsos", { enderecoInformado: ENDERECO, enderecoConfirmado: false, dispositivoNoLocal: false }],
    [
      "precisão e coordenadas zero",
      { latitude: 0, longitude: 0, precisaoMetros: 0, origemCoordenadas: "DISPOSITIVO", dispositivoNoLocal: true },
    ],
  ])("encaminha exatamente os campos aprovados e confirma com 201: %s", async (_nome, localizacao) => {
    const upstream = await subir(responder201);

    const resposta = await handlerPara(upstream.origem)(requisicao(corpoCom(localizacao)));

    expect(resposta.status).toBe(201);
    expect(await resposta.json()).toEqual({ id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM });
    expect(upstream.requisicoes).toHaveLength(1);
    expect(JSON.parse(upstream.requisicoes[0]?.corpo ?? "")).toEqual({
      descricao: DESCRICAO,
      telefoneContato: TELEFONE,
      localizacao,
    });
  });

  it("descarta metadados nulos antes de encaminhar", async () => {
    const upstream = await subir(responder201);

    await handlerPara(upstream.origem)(
      requisicao(
        corpoCom({
          enderecoInformado: ENDERECO,
          precisaoMetros: null,
          origemCoordenadas: null,
          origemEndereco: null,
          enderecoConfirmado: null,
          dispositivoNoLocal: null,
        }),
      ),
    );

    expect(JSON.parse(upstream.requisicoes[0]?.corpo ?? "").localizacao).toEqual({ enderecoInformado: ENDERECO });
  });

  it.each([
    ["campo desconhecido", { enderecoInformado: ENDERECO, precisaoKm: 1 }],
    ["origemCoordenadas inválida", { latitude: 1, longitude: 2, origemCoordenadas: "GPS" }],
    ["origemEndereco inválida", { enderecoInformado: ENDERECO, origemEndereco: "AUTOMATICO" }],
    ["precisão inválida", { latitude: 1, longitude: 2, precisaoMetros: "5" }],
    ["booleano textual", { enderecoInformado: ENDERECO, enderecoConfirmado: "true" }],
    ["booleano numérico", { enderecoInformado: ENDERECO, dispositivoNoLocal: 1 }],
  ])("rejeita com 400 sem consultar o backend: %s", async (_nome, localizacao) => {
    const upstream = await subir(responder201);

    const resposta = await handlerPara(upstream.origem)(requisicao(corpoCom(localizacao)));

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_INVALIDO" });
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("delega ao backend a dependência entre metadados e preserva somente campo e código do 422", async () => {
    const upstream = await subir((_req, resposta) =>
      responderJson(
        resposta,
        422,
        { campo: "dispositivoNoLocal", codigo: "METADADOS_INCOMPATIVEIS", detail: "Revise o campo informado." },
        "application/problem+json",
      ),
    );

    const resposta = await handlerPara(upstream.origem)(
      requisicao(corpoCom({ latitude: 1, longitude: 2, enderecoInformado: ENDERECO, dispositivoNoLocal: false })),
    );

    expect(resposta.status).toBe(422);
    expect(await resposta.json()).toEqual({ campo: "dispositivoNoLocal", codigo: "METADADOS_INCOMPATIVEIS" });
    expect(upstream.requisicoes).toHaveLength(1);
  });

  it("não repete a requisição após falha do backend nem vaza detalhes internos", async () => {
    const upstream = await subir((_req, resposta) =>
      responderJson(resposta, 500, { detail: "jdbc:postgresql://interno/precisao_metros" }, "application/problem+json"),
    );

    const resposta = await handlerPara(upstream.origem)(requisicao(corpoCom(COMPLETA)));

    expect(resposta.status).toBe(502);
    const texto = JSON.stringify(await resposta.json());
    expect(texto).not.toContain("jdbc");
    expect(texto).not.toContain("precisao_metros");
    expect(upstream.requisicoes).toHaveLength(1);
  });
});

describe("respostas do backend", () => {
  it("devolve 201 com somente id, status e registradaEm", async () => {
    const upstream = await subir((_req, resposta) =>
      responderJson(resposta, 201, {
        id: ID,
        status: "RECEBIDA",
        registradaEm: REGISTRADA_EM,
        telefoneContato: TELEFONE,
      }),
    );

    const resposta = await handlerPara(upstream.origem)(requisicao());

    expect(resposta.status).toBe(201);
    expect(resposta.headers.get("Cache-Control")).toBe("no-store");
    expect(resposta.headers.get("Content-Type")).toContain("application/json");
    expect(await resposta.json()).toEqual({ id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM });
  });

  it("preserva campo e código do 422 sem repassar título nem detalhe", async () => {
    const upstream = await subir((_req, resposta) =>
      responderJson(
        resposta,
        422,
        {
          type: "about:blank",
          title: "Dados da ocorrência inválidos",
          status: 422,
          detail: "Revise o campo informado.",
          campo: "descricao",
          codigo: "OBRIGATORIO",
        },
        "application/problem+json",
      ),
    );

    const resposta = await handlerPara(upstream.origem)(requisicao());

    expect(resposta.status).toBe(422);
    expect(resposta.headers.get("Cache-Control")).toBe("no-store");
    expect(await resposta.json()).toEqual({ campo: "descricao", codigo: "OBRIGATORIO" });
  });

  it.each([
    ["sem campo", { codigo: "OBRIGATORIO" }],
    ["sem código", { campo: "descricao" }],
    ["código com conteúdo livre", { campo: "descricao", codigo: "texto livre com dados" }],
    ["corpo não objeto", "texto"],
  ])("trata 422 malformado como resposta inválida: %s", async (_nome, corpo) => {
    const upstream = await subir((_req, resposta) => responderJson(resposta, 422, corpo));

    const resposta = await handlerPara(upstream.origem)(requisicao());

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA", registroIncerto: true });
  });

  it("traduz 400 do backend para CORPO_INVALIDO sem repassar o corpo", async () => {
    const upstream = await subir((_req, resposta) =>
      responderJson(
        resposta,
        400,
        { codigo: "CORPO_INVALIDO", detail: "O corpo da requisição está ausente, malformado ou incompatível com o contrato." },
        "application/problem+json",
      ),
    );

    const resposta = await handlerPara(upstream.origem)(requisicao());

    expect(resposta.status).toBe(400);
    const corpo = await resposta.json();
    expect(corpo).toMatchObject({ codigo: "CORPO_INVALIDO" });
    expect(JSON.stringify(corpo)).not.toContain("malformado");
  });

  it.each([
    ["JSON malformado", "{id:"],
    ["objeto vazio", {}],
    ["status desconhecido", { id: ID, status: "CONCLUIDA", registradaEm: REGISTRADA_EM }],
    ["id que não é UUID", { id: "123", status: "RECEBIDA", registradaEm: REGISTRADA_EM }],
    ["registradaEm ausente", { id: ID, status: "RECEBIDA" }],
    ["registradaEm inválido", { id: ID, status: "RECEBIDA", registradaEm: "ontem" }],
    ["registradaEm numérico", { id: ID, status: "RECEBIDA", registradaEm: 1760972400 }],
    ["array", []],
  ])("trata 201 com corpo inválido como resposta inválida: %s", async (_nome, corpo) => {
    const upstream = await subir((_req, resposta) => responderJson(resposta, 201, corpo));

    const resposta = await handlerPara(upstream.origem)(requisicao());

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA", registroIncerto: true });
  });

  it.each([
    ["31 de fevereiro", "2026-02-31T15:00:00Z"],
    ["29 de fevereiro em ano não bissexto", "2025-02-29T15:00:00Z"],
    ["31 de abril", "2026-04-31T15:00:00Z"],
    ["29 de fevereiro em ano múltiplo de 100 não de 400", "2100-02-29T15:00:00Z"],
  ])("rejeita 201 com data de calendário inexistente (%s) sem repetir a requisição", async (_nome, registradaEm) => {
    const upstream = await subir((_req, resposta) =>
      responderJson(resposta, 201, { id: ID, status: "RECEBIDA", registradaEm }),
    );

    const resposta = await handlerPara(upstream.origem)(requisicao());

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA", registroIncerto: true });
    expect(upstream.requisicoes).toHaveLength(1);
  });

  it.each([
    ["29 de fevereiro em ano bissexto", "2024-02-29T15:00:00Z"],
    ["29 de fevereiro em ano bissexto múltiplo de 400", "2000-02-29T15:00:00Z"],
    ["microssegundos", "2026-10-20T15:00:00.123456Z"],
    ["nanossegundos", "2026-10-20T15:00:00.123456789Z"],
    ["deslocamento de fuso negativo", "2026-10-20T12:00:00-03:00"],
    ["deslocamento de fuso positivo com fração", "2026-10-20T20:30:00.5+05:30"],
  ])("confirma 201 com instante válido preservado sem normalização (%s)", async (_nome, registradaEm) => {
    const upstream = await subir((_req, resposta) =>
      responderJson(resposta, 201, { id: ID, status: "RECEBIDA", registradaEm }),
    );

    const resposta = await handlerPara(upstream.origem)(requisicao());

    expect(resposta.status).toBe(201);
    expect(await resposta.json()).toEqual({ id: ID, status: "RECEBIDA", registradaEm });
    expect(upstream.requisicoes).toHaveLength(1);
  });

  it.each([
    [200, { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM }],
    [401, ""],
    [404, ""],
    [500, { codigo: "ERRO_INTERNO", detail: "stack interna sintética" }],
    [503, ""],
  ])("traduz HTTP %i inesperado do backend em falha de comunicação sem repassar o corpo", async (status, corpo) => {
    const upstream = await subir((_req, resposta) => responderJson(resposta, status, corpo));

    const resposta = await handlerPara(upstream.origem)(requisicao());

    expect(resposta.status).toBe(502);
    const texto = JSON.stringify(await resposta.json());
    expect(texto).toContain("FALHA_DE_COMUNICACAO");
    expect(texto).not.toContain("stack interna");
    expect(upstream.requisicoes).toHaveLength(1);
  });

  it("não segue redirecionamentos do backend", async () => {
    const alvo = await subir(responder201);
    const upstream = await subir((_req, resposta) => {
      resposta.writeHead(307, { Location: `${alvo.origem}/api/v1/ocorrencias` });
      resposta.end();
    });

    const resposta = await handlerPara(upstream.origem)(requisicao());

    expect(resposta.status).toBe(502);
    expect(alvo.requisicoes).toHaveLength(0);
  });
});

describe("falhas de comunicação", () => {
  it("responde 502 seguro em falha de rede, sem expor host, porta nem causa", async () => {
    const origem = await origemSemServidor();

    const resposta = await handlerPara(origem)(requisicao());

    expect(resposta.status).toBe(502);
    expect(resposta.headers.get("Cache-Control")).toBe("no-store");
    const texto = JSON.stringify(await resposta.json());
    expect(texto).toContain("FALHA_DE_COMUNICACAO");
    expect(texto).toContain("\"registroIncerto\":true");
    expect(texto).not.toContain("127.0.0.1");
    expect(texto).not.toContain(new URL(origem).port);
    expect(texto).not.toContain("ECONNREFUSED");
  });

  it("responde 504 em timeout, sem retry e sem afirmar que a ocorrência não foi registrada", async () => {
    const upstream = await subir(() => {
    });

    const inicio = Date.now();
    const resposta = await handlerPara(upstream.origem, 150)(requisicao());

    expect(Date.now() - inicio).toBeLessThan(1500);
    expect(resposta.status).toBe(504);
    const corpo = (await resposta.json()) as { codigo: string; mensagem: string; registroIncerto: boolean };
    expect(corpo.codigo).toBe("TEMPO_ESGOTADO");
    expect(corpo.registroIncerto).toBe(true);
    expect(corpo.mensagem).toMatch(/pode ter sido registrada/i);
    expect(corpo.mensagem).not.toMatch(/não foi registrada/i);
    await new Promise((resolver) => setTimeout(resolver, 300));
    expect(upstream.requisicoes).toHaveLength(1);
  });

  it("aplica o timeout também ao corpo da resposta", async () => {
    const upstream = await subir((_req, resposta) => {
      resposta.writeHead(201, { "Content-Type": "application/json" });
      resposta.write("{\"id\":");
    });

    const resposta = await handlerPara(upstream.origem, 150)(requisicao());

    expect(resposta.status).toBe(504);
  });

  it("não repete a requisição após falha do backend (sem retry automático)", async () => {
    const upstream = await subir((_req, resposta) => responderJson(resposta, 500, ""));

    await handlerPara(upstream.origem)(requisicao());
    await new Promise((resolver) => setTimeout(resolver, 200));

    expect(upstream.requisicoes).toHaveLength(1);
  });

  it("não repete a requisição quando a conexão é interrompida após o envio", async () => {
    const upstream = await subir((_req, resposta, original) => {
      resposta.destroy();
      original.destroy();
    });

    const resposta = await handlerPara(upstream.origem)(requisicao());
    await new Promise((resolver) => setTimeout(resolver, 200));

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ registroIncerto: true });
    expect(upstream.requisicoes).toHaveLength(1);
  });
});

describe("configuração e confidencialidade", () => {
  it.each([
    ["ausente", undefined],
    ["vazia", ""],
    ["não é URL", "nao-e-url"],
    ["protocolo não HTTP", "ftp://servidor.invalid"],
  ])("responde 503 sem tentar comunicação quando a origem está %s", async (_nome, origem) => {
    const resposta = await handlerPara(origem)(requisicao());

    expect(resposta.status).toBe(503);
    expect(resposta.headers.get("Cache-Control")).toBe("no-store");
    expect(await resposta.json()).toEqual({
      codigo: "SERVICO_NAO_CONFIGURADO",
      mensagem: expect.any(String),
    });
  });

  it("não escreve em logs nem devolve dados da ocorrência em nenhum cenário de falha", async () => {
    const espioes = [
      vi.spyOn(console, "log"),
      vi.spyOn(console, "info"),
      vi.spyOn(console, "warn"),
      vi.spyOn(console, "error"),
      vi.spyOn(console, "debug"),
    ];
    const origemFechada = await origemSemServidor();
    const upstream500 = await subir((_req, resposta) => responderJson(resposta, 500, { detail: DESCRICAO }));
    const upstreamMudo = await subir(() => undefined);

    const respostas = [
      await handlerPara(origemFechada)(requisicao()),
      await handlerPara(upstream500.origem)(requisicao()),
      await handlerPara(upstreamMudo.origem, 100)(requisicao()),
      await handlerPara(undefined)(requisicao()),
      await handlerPara(upstream500.origem)(requisicao(JSON.stringify({ ...PAYLOAD, extra: DESCRICAO }))),
    ];

    for (const resposta of respostas) {
      const texto = await resposta.text();
      expect(texto).not.toContain(DESCRICAO);
      expect(texto).not.toContain(TELEFONE);
      expect(texto).not.toContain(ENDERECO);
    }
    for (const espiao of espioes) {
      expect(espiao).not.toHaveBeenCalled();
    }
  });
});
