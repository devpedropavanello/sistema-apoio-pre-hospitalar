import { afterEach, describe, expect, it, vi } from "vitest";

import type { AmbienteIngressoCidadao } from "../src/lib/ingresso-cidadao";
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

const ORIGEM_REMOTA = "https://demo.exemplo.test";
const SEGREDO = "segredo-sintetico-de-teste-0123456789abcdef";
const CHAVE = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";
const LIMITE_BYTES = 64 * 1024;

const AMBIENTE_REMOTO = { habilitado: "true", origem: ORIGEM_REMOTA, prova: SEGREDO };

type OpcoesHandlerRemoto = {
  timeoutMs?: number;
  prazoLeituraMs?: number;
  prazoTotalMs?: number;
  agora?: () => number;
  ambiente?: AmbienteIngressoCidadao;
};

function handlerRemoto(origem: string | undefined, opcoes: OpcoesHandlerRemoto = {}) {
  return criarRegistroOcorrenciaHandler({
    obterOrigem: () => origem,
    timeoutMs: opcoes.timeoutMs ?? 2000,
    obterAmbienteIngresso: () => opcoes.ambiente ?? AMBIENTE_REMOTO,
    ...(opcoes.prazoLeituraMs === undefined ? {} : { prazoLeituraMs: opcoes.prazoLeituraMs }),
    ...(opcoes.prazoTotalMs === undefined ? {} : { prazoTotalMs: opcoes.prazoTotalMs }),
    ...(opcoes.agora === undefined ? {} : { agora: opcoes.agora }),
  });
}

function headersRemotos(extras: Record<string, string | null> = {}): Headers {
  const base: Record<string, string> = {
    "Content-Type": "application/json; charset=utf-8",
    Origin: ORIGEM_REMOTA,
    "X-BFF-Ingresso-Remoto": "1",
    "X-BFF-Proxy-Proof": `remoto:${SEGREDO}`,
    "Idempotency-Key": CHAVE,
  };
  const headers = new Headers(base);
  for (const [nome, valor] of Object.entries(extras)) {
    if (valor === null) {
      headers.delete(nome);
    } else {
      headers.set(nome, valor);
    }
  }
  return headers;
}

function requisicaoRemota(
  corpo: BodyInit | null = JSON.stringify(PAYLOAD),
  extras: Record<string, string | null> = {},
  sinal?: AbortSignal,
): Request {
  return new Request("http://localhost:3000/api/v1/ocorrencias", {
    method: "POST",
    headers: headersRemotos(extras),
    body: corpo,
    ...(sinal === undefined ? {} : { signal: sinal }),
  });
}

type CorpoControlado = { corpo: ReadableStream<Uint8Array>; lidoPeloMenosUmaVez: () => boolean; encerrar: () => void };

function corpoControlado(pedacos: Uint8Array[] = [], concluir = false): CorpoControlado {
  let lido = false;
  let controlador: ReadableStreamDefaultController<Uint8Array> | undefined;
  const corpo = new ReadableStream<Uint8Array>(
    {
      start(c) {
        controlador = c;
      },
      pull() {
        lido = true;
        for (const pedaco of pedacos.splice(0)) {
          controlador?.enqueue(pedaco);
        }
        if (concluir) {
          controlador?.close();
        }
      },
    },
    { highWaterMark: 0 },
  );
  return {
    corpo,
    lidoPeloMenosUmaVez: () => lido,
    encerrar: () => {
      try {
        controlador?.close();
      } catch {
        return;
      }
    },
  };
}

function requisicaoComStream(
  stream: ReadableStream<Uint8Array>,
  extras: Record<string, string | null> = {},
  sinal?: AbortSignal,
): Request {
  return new Request("http://localhost:3000/api/v1/ocorrencias", {
    method: "POST",
    headers: headersRemotos(extras),
    body: stream,
    duplex: "half",
    ...(sinal === undefined ? {} : { signal: sinal }),
  } as RequestInit);
}

function corpoComBytes(total: number): Uint8Array {
  const base = new TextEncoder().encode(JSON.stringify(PAYLOAD));
  const resultado = new Uint8Array(total).fill(0x20);
  resultado.set(base);
  return resultado;
}

describe("ingresso remoto: chave, procedência e origem", () => {
  it("encaminha a chave e somente os cabeçalhos previstos ao backend", async () => {
    const upstream = await subir(responder201);

    const resposta = await handlerRemoto(upstream.origem)(
      requisicaoRemota(JSON.stringify(PAYLOAD), {
        Authorization: "Basic c2VncmVkbw==",
        "Proxy-Authorization": "Basic c2VncmVkbw==",
        Cookie: "__Host-aph-sessao=segredo",
        Forwarded: "for=203.0.113.10",
        "X-Forwarded-For": "203.0.113.10",
        "X-Forwarded-Host": "externo.invalid",
      }),
    );

    expect(resposta.status).toBe(201);
    expect(await resposta.json()).toEqual({ id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM });
    const headers = upstream.requisicoes[0]?.headers ?? {};
    expect(headers["idempotency-key"]).toBe(CHAVE);
    expect(headers["content-type"]).toBe("application/json");
    expect(headers.accept).toBe("application/json");
    for (const proibido of [
      "authorization",
      "proxy-authorization",
      "cookie",
      "origin",
      "referer",
      "forwarded",
      "x-forwarded-for",
      "x-forwarded-host",
      "x-bff-ingresso-remoto",
      "x-bff-proxy-proof",
    ]) {
      expect(headers[proibido]).toBeUndefined();
    }
    expect(JSON.stringify(headers)).not.toContain(SEGREDO);
  });

  it("encaminha a chave em maiúsculas exatamente como recebida", async () => {
    const upstream = await subir(responder201);

    await handlerRemoto(upstream.origem)(requisicaoRemota(undefined, { "Idempotency-Key": CHAVE.toUpperCase() }));

    expect(upstream.requisicoes[0]?.headers["idempotency-key"]).toBe(CHAVE.toUpperCase());
  });

  it("exige a chave no ingresso remoto antes de ler o corpo e sem consultar o backend", async () => {
    const upstream = await subir(responder201);
    const controlado = corpoControlado([], true);

    const resposta = await handlerRemoto(upstream.origem)(
      requisicaoComStream(controlado.corpo, { "Idempotency-Key": null }),
    );

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CHAVE_IDEMPOTENCIA_AUSENTE" });
    expect(controlado.lidoPeloMenosUmaVez()).toBe(false);
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it.each([
    ["vazia", ""],
    ["malformada", "abc"],
    ["UUID v1", "6f1c1e0a-3b7d-1c1e-9a52-0d4f3c2b1a90"],
    ["combinada", `${CHAVE}, ${CHAVE}`],
  ])("rejeita chave %s com 400 antes de ler o corpo", async (_nome, chave) => {
    const upstream = await subir(responder201);
    const controlado = corpoControlado([], true);

    const resposta = await handlerRemoto(upstream.origem)(requisicaoComStream(controlado.corpo, { "Idempotency-Key": chave }));

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CHAVE_IDEMPOTENCIA_INVALIDA" });
    expect(controlado.lidoPeloMenosUmaVez()).toBe(false);
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it.each([
    ["ausente", null],
    ["vazia", ""],
    ["null", "null"],
    ["divergente", "https://outro.exemplo.test"],
    ["duplicada", `${ORIGEM_REMOTA}, ${ORIGEM_REMOTA}`],
  ])("rejeita Origin %s com 403 antes de ler o corpo e sem ocupar vaga", async (_nome, origem) => {
    const upstream = await subir(responder201);
    const handler = handlerRemoto(upstream.origem);
    const corpos = Array.from({ length: 13 }, () => corpoControlado([], true));

    for (const controlado of corpos) {
      const resposta = await handler(requisicaoComStream(controlado.corpo, { Origin: origem }));
      expect(resposta.status).toBe(403);
      expect(await resposta.json()).toMatchObject({ codigo: "ORIGEM_NAO_PERMITIDA" });
    }

    expect(corpos.some((controlado) => controlado.lidoPeloMenosUmaVez())).toBe(false);
    expect(upstream.requisicoes).toHaveLength(0);
    expect((await handler(requisicaoRemota())).status).toBe(201);
  });

  it.each([
    ["prova ausente", { "X-BFF-Proxy-Proof": null }],
    ["prova incorreta", { "X-BFF-Proxy-Proof": `remoto:${SEGREDO}x` }],
    ["prova com prefixo local", { "X-BFF-Proxy-Proof": `local:${SEGREDO}` }],
    ["marcador ausente", { "X-BFF-Ingresso-Remoto": null }],
    ["marcador diferente de 1", { "X-BFF-Ingresso-Remoto": "true" }],
  ])("rejeita procedência inválida (%s) com 403 sem consultar o backend nem vazar o segredo", async (_nome, extras) => {
    const upstream = await subir(responder201);

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota(undefined, extras));

    expect(resposta.status).toBe(403);
    const texto = await resposta.text();
    expect(JSON.parse(texto)).toMatchObject({ codigo: "INGRESSO_NAO_AUTORIZADO" });
    expect(texto).not.toContain(SEGREDO);
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it.each([
    ["sem origem", { habilitado: "true", prova: SEGREDO }],
    ["com origem HTTP", { habilitado: "true", origem: "http://demo.exemplo.test", prova: SEGREDO }],
    ["sem prova", { habilitado: "true", origem: ORIGEM_REMOTA }],
  ])("responde 503 quando o modo remoto está habilitado %s", async (_nome, ambiente) => {
    const upstream = await subir(responder201);

    const resposta = await handlerRemoto(upstream.origem, { ambiente })(requisicaoRemota());

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("com o modo remoto desabilitado, rejeita os cabeçalhos reservados e preserva a chamada local comum", async () => {
    const upstream = await subir(responder201);
    const handler = handlerRemoto(upstream.origem, { ambiente: {} });

    const reservado = await handler(requisicaoRemota());
    const comum = await handler(requisicao());

    expect(reservado.status).toBe(403);
    expect(await reservado.json()).toMatchObject({ codigo: "INGRESSO_NAO_AUTORIZADO" });
    expect(comum.status).toBe(201);
    expect(upstream.requisicoes).toHaveLength(1);
  });

  it("com o modo remoto habilitado, aceita o ramo local sem Origin e sem chave e rejeita a origem remota", async () => {
    const upstream = await subir(responder201);
    const handler = handlerRemoto(upstream.origem);
    const local = { "X-BFF-Proxy-Proof": `local:${SEGREDO}`, "X-BFF-Ingresso-Remoto": null, Origin: null, "Idempotency-Key": null };

    const legado = await handler(requisicaoRemota(undefined, local));
    const comOrigemRemota = await handler(requisicaoRemota(undefined, { ...local, Origin: ORIGEM_REMOTA }));

    expect(legado.status).toBe(201);
    expect(upstream.requisicoes[0]?.headers["idempotency-key"]).toBeUndefined();
    expect(comOrigemRemota.status).toBe(403);
    expect(await comOrigemRemota.json()).toMatchObject({ codigo: "ORIGEM_NAO_PERMITIDA" });
  });

  it("no ramo local, a chave continua opcional, é encaminhada quando válida e rejeitada quando inválida", async () => {
    const upstream = await subir(responder201);
    const handler = handlerPara(upstream.origem);

    const valida = await handler(requisicao(JSON.stringify(PAYLOAD), { "Content-Type": "application/json", "Idempotency-Key": CHAVE }));
    const invalida = await handler(requisicao(JSON.stringify(PAYLOAD), { "Content-Type": "application/json", "Idempotency-Key": "abc" }));

    expect(valida.status).toBe(201);
    expect(upstream.requisicoes[0]?.headers["idempotency-key"]).toBe(CHAVE);
    expect(invalida.status).toBe(400);
    expect(await invalida.json()).toMatchObject({ codigo: "CHAVE_IDEMPOTENCIA_INVALIDA" });
    expect(upstream.requisicoes).toHaveLength(1);
  });

  it("devolve cabeçalhos no-store e nenhum cabeçalho CORS", async () => {
    const upstream = await subir(responder201);

    const sucesso = await handlerRemoto(upstream.origem)(requisicaoRemota());
    const recusa = await handlerRemoto(upstream.origem)(requisicaoRemota(undefined, { Origin: null }));

    for (const resposta of [sucesso, recusa]) {
      expect(resposta.headers.get("Cache-Control")).toBe("no-store");
      expect(resposta.headers.get("X-Content-Type-Options")).toBe("nosniff");
      expect(resposta.headers.get("Access-Control-Allow-Origin")).toBeNull();
      expect(resposta.headers.get("Access-Control-Allow-Credentials")).toBeNull();
      expect(resposta.headers.get("Set-Cookie")).toBeNull();
    }
  });
});

describe("ingresso remoto: respostas do backend com chave", () => {
  it("devolve somente id, status e registradaEm no 201 e preserva o comprovante original", async () => {
    const upstream = await subir((_req, resposta) =>
      responderJson(resposta, 201, { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM, descricao: DESCRICAO }),
    );

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota());

    expect(await resposta.json()).toEqual({ id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM });
  });

  it("preserva 409 CHAVE_IDEMPOTENCIA_CONFLITANTE sem repassar detail, instance nem título", async () => {
    const upstream = await subir((_req, resposta) =>
      responderJson(
        resposta,
        409,
        {
          type: "about:blank",
          title: "Chave de idempotência em conflito",
          status: 409,
          detail: `interno ${DESCRICAO}`,
          instance: "/api/v1/ocorrencias",
          campo: "Idempotency-Key",
          codigo: "CHAVE_IDEMPOTENCIA_CONFLITANTE",
        },
        "application/problem+json",
      ),
    );

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota());

    expect(resposta.status).toBe(409);
    const texto = await resposta.text();
    expect(JSON.parse(texto)).toEqual({
      codigo: "CHAVE_IDEMPOTENCIA_CONFLITANTE",
      mensagem: "A chave de idempotência já está associada a outro conteúdo.",
    });
    expect(texto).not.toContain("interno");
    expect(texto).not.toContain("instance");
  });

  it("preserva 400 CHAVE_IDEMPOTENCIA_INVALIDA vindo do backend", async () => {
    const upstream = await subir((_req, resposta) =>
      responderJson(resposta, 400, { campo: "Idempotency-Key", codigo: "CHAVE_IDEMPOTENCIA_INVALIDA", detail: "x" }),
    );

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota());

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CHAVE_IDEMPOTENCIA_INVALIDA" });
  });

  it("preserva somente campo e codigo reconhecidos no 422", async () => {
    const upstream = await subir((_req, resposta) =>
      responderJson(resposta, 422, { campo: "telefoneContato", codigo: "FORMATO_INVALIDO", detail: DESCRICAO }),
    );

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota());

    expect(resposta.status).toBe(422);
    expect(await resposta.json()).toEqual({ campo: "telefoneContato", codigo: "FORMATO_INVALIDO" });
  });

  it.each([
    ["400 sem código reconhecido", 400, { codigo: "OUTRO" }],
    ["400 sem corpo JSON", 400, "texto"],
    ["409 sem código reconhecido", 409, { codigo: "OUTRO" }],
    ["404", 404, { codigo: "OCORRENCIA_NAO_ENCONTRADA" }],
    ["500", 500, { detail: DESCRICAO }],
  ])("trata %s como resultado indeterminado e não como rejeição conclusiva", async (_nome, status, corpo) => {
    const upstream = await subir((_req, resposta) => responderJson(resposta, status, corpo));

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota());

    expect(resposta.status).toBe(502);
    const texto = await resposta.text();
    expect(JSON.parse(texto)).toMatchObject({ registroIncerto: true });
    expect(texto).not.toContain(DESCRICAO);
  });

  it("trata 201 inválido como indeterminado", async () => {
    const upstream = await subir((_req, resposta) => responderJson(resposta, 201, { id: ID, status: "AVALIADA", registradaEm: REGISTRADA_EM }));

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota());

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA", registroIncerto: true });
  });

  it("não segue redirecionamento do backend nem encaminha credenciais para o destino", async () => {
    const alvo = await subir(responder201);
    const upstream = await subir((_req, resposta) => {
      resposta.writeHead(307, { Location: `${alvo.origem}/api/v1/ocorrencias` });
      resposta.end();
    });

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota());

    expect(resposta.status).toBe(502);
    expect(alvo.requisicoes).toHaveLength(0);
  });
});

describe("limites de corpo e conteúdo", () => {
  it.each([
    ["text/plain", "text/plain"],
    ["charset diferente de UTF-8", "application/json; charset=iso-8859-1"],
    ["parâmetro adicional", "application/json; boundary=x"],
  ])("rejeita Content-Type %s no ingresso remoto com 415", async (_nome, tipo) => {
    const upstream = await subir(responder201);

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota(undefined, { "Content-Type": tipo }));

    expect(resposta.status).toBe(415);
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("rejeita codificação de conteúdo diferente de identity com 415 e aceita identity", async () => {
    const upstream = await subir(responder201);
    const handler = handlerRemoto(upstream.origem);

    const gzip = await handler(requisicaoRemota(undefined, { "Content-Encoding": "gzip" }));
    const identity = await handler(requisicaoRemota(undefined, { "Content-Encoding": "identity" }));

    expect(gzip.status).toBe(415);
    expect(identity.status).toBe(201);
  });

  it("aceita o Content-Type com charset UTF-8", async () => {
    const upstream = await subir(responder201);

    const resposta = await handlerRemoto(upstream.origem)(
      requisicaoRemota(undefined, { "Content-Type": 'application/json; charset="UTF-8"' }),
    );

    expect(resposta.status).toBe(201);
  });

  it("rejeita Content-Length declarado acima do limite com 413 sem ler o corpo", async () => {
    const upstream = await subir(responder201);
    const controlado = corpoControlado([], true);

    const resposta = await handlerRemoto(upstream.origem)(
      requisicaoComStream(controlado.corpo, { "Content-Length": String(LIMITE_BYTES + 1) }),
    );

    expect(resposta.status).toBe(413);
    expect(controlado.lidoPeloMenosUmaVez()).toBe(false);
  });

  it("rejeita Content-Length não decimal com 400", async () => {
    const upstream = await subir(responder201);

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota(undefined, { "Content-Length": "abc" }));

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_INVALIDO" });
  });

  it.each([
    ["remoto", true],
    ["local", false],
  ])("aceita exatamente 64 KiB e rejeita 64 KiB + 1 byte contados no stream, sem Content-Length (%s)", async (_nome, remoto) => {
    const upstream = await subir(responder201);
    const handler = remoto ? handlerRemoto(upstream.origem) : handlerPara(upstream.origem);
    const criar = (bytes: Uint8Array): Request => {
      const controlado = corpoControlado([bytes.subarray(0, 100), bytes.subarray(100)], true);
      const extras: Record<string, string | null> = remoto ? {} : { Origin: null, "X-BFF-Ingresso-Remoto": null, "X-BFF-Proxy-Proof": null, "Idempotency-Key": null };
      return requisicaoComStream(controlado.corpo, extras);
    };

    const noLimite = await handler(criar(corpoComBytes(LIMITE_BYTES)));
    const acima = await handler(criar(corpoComBytes(LIMITE_BYTES + 1)));

    expect(noLimite.status).toBe(201);
    expect(acima.status).toBe(413);
    expect(await acima.json()).toMatchObject({ codigo: "CORPO_MUITO_GRANDE" });
    expect(upstream.requisicoes).toHaveLength(1);
  });

  it("rejeita UTF-8 malformado no fluxo idempotente com 400, sem substituição silenciosa", async () => {
    const upstream = await subir(responder201);
    const invalido = new Uint8Array([...new TextEncoder().encode('{"descricao":"'), 0xc3, 0x28, ...new TextEncoder().encode('"}')]);

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota(invalido));

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_INVALIDO" });
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("aceita UTF-8 válido com acentos e emoji, encaminhando-os sem alteração", async () => {
    const upstream = await subir(responder201);
    const descricao = "Ocorrência sintética ação 🚑";

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota(JSON.stringify({ ...PAYLOAD, descricao })));

    expect(resposta.status).toBe(201);
    expect(JSON.parse(upstream.requisicoes[0]?.corpo ?? "").descricao).toBe(descricao);
  });
});

describe("prazos, cancelamento e liberação de vagas", () => {
  it.each([
    ["remoto", true],
    ["local", false],
  ])("responde 408 quando o corpo não é recebido dentro do prazo de leitura (%s)", async (_nome, remoto) => {
    const upstream = await subir(responder201);
    const opcoes = { prazoLeituraMs: 60 };
    const handler = remoto ? handlerRemoto(upstream.origem, opcoes) : criarRegistroOcorrenciaHandler({ obterOrigem: () => upstream.origem, timeoutMs: 2000, ...opcoes });
    const parcial = corpoControlado([new TextEncoder().encode('{"descricao":')]);
    const extras: Record<string, string | null> = remoto ? {} : { Origin: null, "X-BFF-Ingresso-Remoto": null, "X-BFF-Proxy-Proof": null, "Idempotency-Key": null };

    const resposta = await handler(requisicaoComStream(parcial.corpo, extras));

    expect(resposta.status).toBe(408);
    expect(await resposta.json()).toMatchObject({ codigo: "ENVIO_EXPIRADO" });
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("responde 504 incerto quando a resposta do backend não termina de chegar", async () => {
    const upstream = await subir((_req, resposta) => {
      resposta.writeHead(201, { "Content-Type": "application/json" });
      resposta.write('{"id":');
    });

    const resposta = await handlerRemoto(upstream.origem, { timeoutMs: 80 })(requisicaoRemota());

    expect(resposta.status).toBe(504);
    expect(await resposta.json()).toMatchObject({ codigo: "TEMPO_ESGOTADO", registroIncerto: true });
  });

  it("limita o prazo total do handler ao prazo configurado", async () => {
    const upstream = await subir(() => undefined);
    const inicio = performance.now();

    const resposta = await handlerRemoto(upstream.origem, { timeoutMs: 5000, prazoTotalMs: 100 })(requisicaoRemota());

    expect(resposta.status).toBe(504);
    expect(performance.now() - inicio).toBeLessThan(2000);
  });

  it("responde 499 e aborta a chamada ao backend quando o cliente se desconecta", async () => {
    const upstream = await subir(() => undefined);
    const cliente = new AbortController();
    const pendente = handlerRemoto(upstream.origem, { timeoutMs: 5000 })(requisicaoRemota(undefined, {}, cliente.signal));
    await vi.waitFor(() => expect(upstream.requisicoes).toHaveLength(1));

    cliente.abort();
    const resposta = await pendente;

    expect(resposta.status).toBe(499);
    expect(await resposta.json()).toMatchObject({ codigo: "REQUISICAO_CANCELADA" });
  });

  it("não inicia o processamento quando o cliente já desconectou", async () => {
    const upstream = await subir(responder201);
    const cliente = new AbortController();
    cliente.abort();

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota(undefined, {}, cliente.signal));

    expect(resposta.status).toBe(499);
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("recusa a quinta requisição simultânea com 429 imediato e Retry-After de 1 s, sem fila", async () => {
    const upstream = await subir(responder201);
    const handler = handlerRemoto(upstream.origem, { prazoLeituraMs: 5000 });
    const pendentes = Array.from({ length: 4 }, () => corpoControlado([new TextEncoder().encode("{")]));
    const emAndamento = pendentes.map((p) => handler(requisicaoComStream(p.corpo)));
    await vi.waitFor(() => expect(pendentes.every((p) => p.lidoPeloMenosUmaVez())).toBe(true));

    const inicio = performance.now();
    const quinta = await handler(requisicaoRemota());

    expect(performance.now() - inicio).toBeLessThan(500);
    expect(quinta.status).toBe(429);
    expect(quinta.headers.get("Retry-After")).toBe("1");
    expect(await quinta.json()).toMatchObject({ codigo: "CONCORRENCIA_EXCEDIDA" });
    expect(upstream.requisicoes).toHaveLength(0);

    for (const pendente of pendentes) {
      pendente.encerrar();
    }
    await Promise.all(emAndamento);
  });

  it("libera a vaga em sucesso, falha, timeout e cancelamento", async () => {
    const respostasPorChamada: ComportamentoUpstream[] = [
      responder201,
      (_req, resposta) => responderJson(resposta, 500, {}),
      () => undefined,
      responder201,
    ];
    let chamada = 0;
    const upstream = await subir((req, resposta, original) => {
      const comportamento = respostasPorChamada[Math.min(chamada++, respostasPorChamada.length - 1)];
      comportamento?.(req, resposta, original);
    });
    const handler = handlerRemoto(upstream.origem, { timeoutMs: 80 });

    for (let i = 0; i < 6; i++) {
      await handler(requisicaoRemota());
    }
    const cliente = new AbortController();
    cliente.abort();
    await handler(requisicaoRemota(undefined, {}, cliente.signal));
    const falha = await handler(requisicaoRemota(JSON.stringify({ ...PAYLOAD, extra: 1 })));

    expect(falha.status).toBe(400);
  });

  it("recusa a 13ª admissão em 60 s com 429 QUOTA_EXCEDIDA e Retry-After calculado, mesmo após falhas", async () => {
    const upstream = await subir(responder201);
    const relogio = { agora: 0 };
    const handler = handlerRemoto(upstream.origem, { agora: () => relogio.agora });

    for (let i = 0; i < 12; i++) {
      relogio.agora = i * 1000;
      const resposta = await handler(requisicaoRemota(i % 2 === 0 ? JSON.stringify({ ...PAYLOAD, extra: 1 }) : undefined));
      expect([201, 400]).toContain(resposta.status);
    }
    relogio.agora = 12_000;
    const recusada = await handler(requisicaoRemota());
    relogio.agora = 60_000;
    const readmitida = await handler(requisicaoRemota());

    expect(recusada.status).toBe(429);
    expect(recusada.headers.get("Retry-After")).toBe("48");
    expect(await recusada.json()).toMatchObject({ codigo: "QUOTA_EXCEDIDA" });
    expect(readmitida.status).toBe(201);
  });

  it("prioriza a cota quando concorrência e cota estão esgotadas ao mesmo tempo", async () => {
    const upstream = await subir(responder201);
    const handler = handlerRemoto(upstream.origem, { prazoLeituraMs: 5000 });
    for (let i = 0; i < 8; i++) {
      await handler(requisicaoRemota());
    }
    const pendentes = Array.from({ length: 4 }, () => corpoControlado([new TextEncoder().encode("{")]));
    const emAndamento = pendentes.map((p) => handler(requisicaoComStream(p.corpo)));
    await vi.waitFor(() => expect(pendentes.every((p) => p.lidoPeloMenosUmaVez())).toBe(true));

    const recusada = await handler(requisicaoRemota());

    expect(recusada.status).toBe(429);
    expect(await recusada.json()).toMatchObject({ codigo: "QUOTA_EXCEDIDA" });
    for (const pendente of pendentes) {
      pendente.encerrar();
    }
    await Promise.all(emAndamento);
  });

  it("não aplica o controle de admissão ao ramo local", async () => {
    const upstream = await subir(responder201);
    const handler = handlerRemoto(upstream.origem);
    const local = { "X-BFF-Proxy-Proof": `local:${SEGREDO}`, "X-BFF-Ingresso-Remoto": null, Origin: null, "Idempotency-Key": null };

    for (let i = 0; i < 15; i++) {
      expect((await handler(requisicaoRemota(undefined, local))).status).toBe(201);
    }
    expect((await handler(requisicaoRemota())).status).toBe(201);
  });
});

describe("ingresso remoto: 422 e 400 do backend fora do contrato", () => {
  it.each([
    ["campo desconhecido", { campo: "campoInexistente", codigo: "FORMATO_INVALIDO" }],
    ["código desconhecido", { campo: "descricao", codigo: "CODIGO_INEXISTENTE" }],
    ["combinação inválida de campo e código conhecidos", { campo: "descricao", codigo: "METADADOS_INCOMPATIVEIS" }],
    ["campo de outro contrato", { campo: "Idempotency-Key", codigo: "CHAVE_IDEMPOTENCIA_INVALIDA" }],
    ["propriedade herdada de Object", { campo: "constructor", codigo: "FORMATO_INVALIDO" }],
  ])("trata 422 com %s como indeterminado, sem repassar o par", async (_nome, corpo) => {
    const upstream = await subir((_req, resposta) => responderJson(resposta, 422, { ...corpo, detail: DESCRICAO }));

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota());

    expect(resposta.status).toBe(502);
    const texto = await resposta.text();
    expect(JSON.parse(texto)).toMatchObject({ codigo: "RESPOSTA_INVALIDA", registroIncerto: true });
    expect(texto).not.toContain(corpo.campo);
    expect(texto).not.toContain(DESCRICAO);
  });

  it.each([
    ["telefoneContato", "FORMATO_INVALIDO"],
    ["localizacao", "LOCALIZACAO_INSUFICIENTE"],
    ["dispositivoNoLocal", "METADADOS_INCOMPATIVEIS"],
  ])("preserva o par %s/%s reconhecido no 422", async (campo, codigo) => {
    const upstream = await subir((_req, resposta) => responderJson(resposta, 422, { campo, codigo }));

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota());

    expect(resposta.status).toBe(422);
    expect(await resposta.json()).toEqual({ campo, codigo });
  });

  it("preserva 400 CORPO_INVALIDO emitido pelo backend como rejeição anterior ao caso de uso", async () => {
    const upstream = await subir((_req, resposta) =>
      responderJson(resposta, 400, { title: "Requisição inválida", detail: DESCRICAO, codigo: "CORPO_INVALIDO" }),
    );

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota());

    expect(resposta.status).toBe(400);
    const texto = await resposta.text();
    const corpo = JSON.parse(texto) as Record<string, unknown>;
    expect(corpo.codigo).toBe("CORPO_INVALIDO");
    expect(corpo.registroIncerto).toBeUndefined();
    expect(texto).not.toContain(DESCRICAO);
  });

  it.each([
    ["400 com código desconhecido", 400, { codigo: "ERRO_QUALQUER" }],
    ["400 sem código", 400, { detail: "x" }],
    ["400 com código de outro contrato", 400, { codigo: "PARAMETRO_INVALIDO", campo: "id" }],
  ])("mantém %s como indeterminado", async (_nome, status, corpo) => {
    const upstream = await subir((_req, resposta) => responderJson(resposta, status, corpo));

    const resposta = await handlerRemoto(upstream.origem)(requisicaoRemota());

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA", registroIncerto: true });
  });

  it("preserva o contrato legado sem chave: repassa o par sintaticamente válido do 422", async () => {
    const upstream = await subir((_req, resposta) => responderJson(resposta, 422, { campo: "campoNovo", codigo: "CODIGO_NOVO" }));

    const resposta = await handlerPara(upstream.origem)(requisicao());

    expect(resposta.status).toBe(422);
    expect(await resposta.json()).toEqual({ campo: "campoNovo", codigo: "CODIGO_NOVO" });
  });
});

describe("ingresso remoto: consistência do Content-Length com os bytes recebidos", () => {
  const CORPO = JSON.stringify(PAYLOAD);
  const TAMANHO = new TextEncoder().encode(CORPO).byteLength;

  it("aceita o Content-Length correto e a ausência do cabeçalho", async () => {
    const upstream = await subir(responder201);
    const handler = handlerRemoto(upstream.origem);

    const correto = await handler(requisicaoRemota(CORPO, { "Content-Length": String(TAMANHO) }));
    const ausente = await handler(requisicaoRemota(CORPO));

    expect(correto.status).toBe(201);
    expect(ausente.status).toBe(201);
    expect(upstream.requisicoes).toHaveLength(2);
  });

  it.each([
    ["menor que o corpo recebido", -1],
    ["maior que o corpo recebido", 1],
  ])("rejeita Content-Length %s com 400, sem consultar o backend", async (_nome, delta) => {
    const upstream = await subir(responder201);

    const resposta = await handlerRemoto(upstream.origem)(
      requisicaoRemota(CORPO, { "Content-Length": String(TAMANHO + delta) }),
    );

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "CORPO_INVALIDO" });
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("conta bytes e não caracteres ao comparar com o declarado", async () => {
    const upstream = await subir(responder201);
    const corpo = JSON.stringify({ ...PAYLOAD, descricao: "Ocorrência sintética ação 🚑" });
    const bytes = new TextEncoder().encode(corpo).byteLength;

    const certo = await handlerRemoto(upstream.origem)(requisicaoRemota(corpo, { "Content-Length": String(bytes) }));
    const errado = await handlerRemoto(upstream.origem)(requisicaoRemota(corpo, { "Content-Length": String(corpo.length) }));

    expect(certo.status).toBe(201);
    expect(errado.status).toBe(400);
  });

  it("aceita exatamente 64 KiB declarados e rejeita 64 KiB + 1 byte declarado com 413 sem ler o corpo", async () => {
    const upstream = await subir(responder201);
    const handler = handlerRemoto(upstream.origem);

    const noLimite = await handler(
      requisicaoComStream(corpoControlado([corpoComBytes(LIMITE_BYTES)], true).corpo, { "Content-Length": String(LIMITE_BYTES) }),
    );
    const controlado = corpoControlado([], true);
    const acima = await handler(requisicaoComStream(controlado.corpo, { "Content-Length": String(LIMITE_BYTES + 1) }));

    expect(noLimite.status).toBe(201);
    expect(acima.status).toBe(413);
    expect(controlado.lidoPeloMenosUmaVez()).toBe(false);
  });

  it("rejeita o corpo de 64 KiB + 1 byte recebido sob Content-Length de 64 KiB", async () => {
    const upstream = await subir(responder201);

    const resposta = await handlerRemoto(upstream.origem)(
      requisicaoComStream(corpoControlado([corpoComBytes(LIMITE_BYTES + 1)], true).corpo, {
        "Content-Length": String(LIMITE_BYTES),
      }),
    );

    expect([400, 413]).toContain(resposta.status);
    expect(upstream.requisicoes).toHaveLength(0);
  });

  it("preserva o contrato local: não compara o Content-Length com o corpo recebido", async () => {
    const upstream = await subir(responder201);

    const resposta = await handlerPara(upstream.origem)(
      new Request("http://localhost:3000/api/v1/ocorrencias", {
        method: "POST",
        headers: { "Content-Type": "application/json", "Content-Length": String(TAMANHO + 5) },
        body: CORPO,
      }),
    );

    expect(resposta.status).toBe(201);
  });
});

describe("liberação do leitor do corpo da requisição", () => {
  const MAIS_UM = new TextEncoder().encode("{");

  it("libera o leitor após o sucesso", async () => {
    const upstream = await subir(responder201);
    const controlado = corpoControlado([new TextEncoder().encode(JSON.stringify(PAYLOAD))], true);

    const resposta = await handlerRemoto(upstream.origem)(requisicaoComStream(controlado.corpo));

    expect(resposta.status).toBe(201);
    expect(controlado.corpo.locked).toBe(false);
  });

  it("libera o leitor após corpo acima do limite", async () => {
    const upstream = await subir(responder201);
    const controlado = corpoControlado([corpoComBytes(LIMITE_BYTES + 1)], true);

    const resposta = await handlerRemoto(upstream.origem)(requisicaoComStream(controlado.corpo));

    expect(resposta.status).toBe(413);
    expect(controlado.corpo.locked).toBe(false);
  });

  it("libera o leitor após UTF-8 inválido", async () => {
    const upstream = await subir(responder201);
    const controlado = corpoControlado([new Uint8Array([0xc3, 0x28])], true);

    const resposta = await handlerRemoto(upstream.origem)(requisicaoComStream(controlado.corpo));

    expect(resposta.status).toBe(400);
    expect(controlado.corpo.locked).toBe(false);
  });

  it("libera o leitor após o prazo de leitura, mesmo com o cancelamento do stream pendente", async () => {
    const upstream = await subir(responder201);
    const controlado = corpoControlado([MAIS_UM]);

    const resposta = await handlerRemoto(upstream.origem, { prazoLeituraMs: 40 })(requisicaoComStream(controlado.corpo));

    expect(resposta.status).toBe(408);
    expect(controlado.corpo.locked).toBe(false);
  });

  it("libera o leitor e a vaga quando o cliente cancela durante a leitura", async () => {
    const upstream = await subir(responder201);
    const handler = handlerRemoto(upstream.origem, { prazoLeituraMs: 5000 });
    const cliente = new AbortController();
    const controlado = corpoControlado([MAIS_UM]);

    const pendente = handler(requisicaoComStream(controlado.corpo, {}, cliente.signal));
    await vi.waitFor(() => expect(controlado.lidoPeloMenosUmaVez()).toBe(true));
    cliente.abort();
    const resposta = await pendente;

    expect(resposta.status).toBe(499);
    expect(controlado.corpo.locked).toBe(false);
    for (let i = 0; i < 4; i++) {
      expect((await handler(requisicaoRemota())).status).toBe(201);
    }
  });

  it("libera o leitor e a vaga quando o cancelamento do stream não termina", async () => {
    const upstream = await subir(responder201);
    const handler = handlerRemoto(upstream.origem, { prazoLeituraMs: 40 });
    const corpo = new ReadableStream<Uint8Array>(
      { pull: () => new Promise<void>(() => undefined), cancel: () => new Promise<void>(() => undefined) },
      { highWaterMark: 0 },
    );

    const resposta = await handler(requisicaoComStream(corpo));

    expect(resposta.status).toBe(408);
    expect(corpo.locked).toBe(false);
    for (let i = 0; i < 4; i++) {
      expect((await handler(requisicaoRemota())).status).toBe(201);
    }
  });
});
