import * as client from "openid-client";
import { afterEach, describe, expect, it, vi } from "vitest";

import type { ConfiguracaoProfissional } from "../src/lib/autenticacao/configuracao";
import { criarRenovadorTokens } from "../src/lib/autenticacao/renovacao";
import { criarServicoSessoes, type DadosSessaoProfissional } from "../src/lib/autenticacao/sessao";
import { criarConsultaOcorrenciasProfissionalHandler } from "../src/lib/ocorrencias/consulta-profissional-handler";
import { comPerfil, criarAmbiente, iniciarLogin, requisicaoCallback, valorDoCookie } from "./helpers/ambiente-autenticacao";
import { CONFIGURACAO, ORIGEM_PUBLICA, criarProvedorFalso, type OpcoesProvedorFalso } from "./helpers/provedor-oidc-falso";
import { comVinculo, criarSessaoDeTeste } from "./helpers/sessao-de-teste";
import {
  iniciarUpstream,
  origemSemServidor,
  responderJson,
  type ComportamentoUpstream,
  type UpstreamDescartavel,
} from "./helpers/upstream";

const COOKIE_SESSAO = "__Host-aph-sessao";
const CAMINHO = "/api/profissional/ocorrencias";
const CINCO_MINUTOS = 300_000;
const ID = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const ID_2 = "1b2c3d4e-5f60-4a1b-8c2d-3e4f5a6b7c8d";
const REGISTRADA_EM = "2026-10-20T15:00:00.123456Z";
const ACCESS_ATUAL = "access-token-atual-confidencial";
const ACCESS_RENOVADO = "access-token-renovado-confidencial";
const REFRESH_ATUAL = "refresh-token-atual-confidencial";

const PAGINA = {
  itens: [
    { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM },
    { id: ID_2, status: "RECEBIDA", registradaEm: "2026-10-20T14:59:59Z" },
  ],
  page: 0,
  size: 20,
  totalElementos: 2,
  totalPaginas: 1,
};

const upstreamsAbertos: UpstreamDescartavel[] = [];

async function subir(comportamento: ComportamentoUpstream): Promise<UpstreamDescartavel> {
  const upstream = await iniciarUpstream(comportamento);
  upstreamsAbertos.push(upstream);
  return upstream;
}

const responderPagina: ComportamentoUpstream = (_requisicao, resposta) => responderJson(resposta, 200, PAGINA);

const CONVERSAO_SPRING: Readonly<Record<string, number | undefined>> = {
  "0": 0,
  "1": 1,
  "2": 2,
  "+1": 1,
  " 1": 1,
  "0x10": 16,
  "007": 7,
  "050": 50,
  "10": 10,
  "50": 50,
  "51": 51,
  "-1": -1,
  "2147483647": 2_147_483_647,
};

const emularConversorSpring: ComportamentoUpstream = (requisicao, resposta) => {
  const parametros = new URL(requisicao.caminho, "http://api.invalid").searchParams;
  const valores: Record<"page" | "size", number> = { page: 0, size: 20 };
  for (const campo of ["page", "size"] as const) {
    const recebidos = parametros.getAll(campo);
    if (recebidos.length > 1) {
      responderJson(resposta, 500, { codigo: "PARAMETRO_REPETIDO_NAO_ESPERADO" });
      return;
    }
    const texto = recebidos[0];
    if (texto === undefined || texto === "") {
      continue;
    }
    const convertido = CONVERSAO_SPRING[texto];
    if (convertido === undefined) {
      responderJson(resposta, 400, { status: 400, campo, codigo: "PARAMETRO_INVALIDO" }, "application/problem+json");
      return;
    }
    valores[campo] = convertido;
  }
  const rejeicao =
    valores.page < 0
      ? { campo: "page", codigo: "PAGE_NEGATIVA" }
      : valores.size < 1 || valores.size > 50
        ? { campo: "size", codigo: "SIZE_FORA_DO_INTERVALO" }
        : valores.page * valores.size > 2_147_483_647
          ? { campo: "page", codigo: "OFFSET_NAO_SUPORTADO" }
          : undefined;
  if (rejeicao !== undefined) {
    responderJson(resposta, 400, { status: 400, ...rejeicao }, "application/problem+json");
    return;
  }
  responderJson(resposta, 200, { itens: [], page: valores.page, size: valores.size, totalElementos: 0, totalPaginas: 0 });
};

function tokensRenovados(): Response {
  return new Response(
    JSON.stringify({
      access_token: ACCESS_RENOVADO,
      token_type: "Bearer",
      expires_in: 300,
      refresh_token: "refresh-token-rotacionado-confidencial",
    }),
    { status: 200, headers: { "content-type": "application/json" } },
  );
}

function respostaInvalidGrant(status: number): Response {
  return new Response(JSON.stringify({ error: "invalid_grant", error_description: "Token is not active" }), {
    status,
    headers: { "content-type": "application/json" },
  });
}

function erroInvalidGrantComStatus(status: number): client.ResponseBodyError {
  return new client.ResponseBodyError("server responded with an error in the response body", {
    cause: { error: "invalid_grant", error_description: "Token is not active" },
    response: new Response(null, { status }),
  });
}

async function cenario(
  comportamento: ComportamentoUpstream = responderPagina,
  opcoes: {
    provedor?: OpcoesProvedorFalso;
    origem?: string | null;
    timeoutMs?: number;
    obterConfiguracao?: () => ConfiguracaoProfissional;
    descobertaIndisponivel?: boolean;
  } = {},
) {
  let agora = 10_000_000;
  const relogio = () => agora;
  const servico = criarServicoSessoes({ relogio });
  const provedor = criarProvedorFalso({ respostaToken: () => tokensRenovados(), ...opcoes.provedor });
  const renovador = criarRenovadorTokens({
    servico,
    obterConfiguracao: opcoes.obterConfiguracao ?? (() => CONFIGURACAO),
    obterProvedor: () => ({
      obterConfiguracao: () =>
        opcoes.descobertaIndisponivel
          ? Promise.reject(new Error("descoberta indisponível"))
          : provedor.provedor.obterConfiguracao(),
    }),
    relogio,
  });
  const upstream = await subir(comportamento);
  const origem = opcoes.origem === undefined ? upstream.origem : (opcoes.origem ?? undefined);
  const handler = criarConsultaOcorrenciasProfissionalHandler({
    servico,
    renovador,
    obterOrigem: () => origem,
    timeoutMs: opcoes.timeoutMs ?? 2000,
  });

  function criarSessao(dados: Partial<DadosSessaoProfissional> = {}) {
    const criada = criarSessaoDeTeste(servico, {
      assunto: "profissional-ficticio",
      nivelAutenticacao: 2,
      accessToken: ACCESS_ATUAL,
      accessTokenExpiraEm: agora + CINCO_MINUTOS,
      refreshToken: REFRESH_ATUAL,
      ...dados,
    });
    return criada;
  }

  return {
    servico,
    provedor,
    upstream,
    handler,
    criarSessao,
    avancar: (ms: number) => {
      agora += ms;
    },
  };
}

function requisicao(consulta = "", headers: Record<string, string> = {}): Request {
  return new Request(`${ORIGEM_PUBLICA}${CAMINHO}${consulta}`, { method: "GET", headers: comVinculo(headers) });
}

function cookieExpirado(resposta: Response): boolean {
  return resposta.headers
    .getSetCookie()
    .some((linha) => linha.startsWith(`${COOKIE_SESSAO}=;`) && linha.includes("Max-Age=0"));
}

afterEach(async () => {
  vi.restoreAllMocks();
  await Promise.all(upstreamsAbertos.splice(0).map((upstream) => upstream.fechar()));
});

describe("GET /api/profissional/ocorrencias — sessão", () => {
  it("responde 401 sem cookie de sessão e não consulta a API", async () => {
    const ambiente = await cenario();

    const resposta = await ambiente.handler(requisicao());

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it.each([
    ["forjado", `${COOKIE_SESSAO}=${"d".repeat(43)}`],
    ["malformado", `${COOKIE_SESSAO}=invalido`],
  ])("responde 401 sem emitir cookies para o cookie %s e sem consultar a API", async (_caso, cookie) => {
    const ambiente = await cenario();
    ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(401);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("responde 401 para cookie de sessão duplicado", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie: `${cookie}; ${cookie}` }));

    expect(resposta.status).toBe(401);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("responde 401 para sessão expirada sem renovar tokens nem consultar a API", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();
    ambiente.avancar(15 * 60_000);

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(401);
    expect(ambiente.provedor.urlsConsultadas).toEqual([]);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("não aceita Bearer enviado pelo navegador como substituto da sessão", async () => {
    const ambiente = await cenario();

    const resposta = await ambiente.handler(requisicao("", { authorization: `Bearer ${ACCESS_ATUAL}` }));

    expect(resposta.status).toBe(401);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });
});

describe("GET /api/profissional/ocorrencias — consulta autenticada", () => {
  it("devolve somente o contrato de listagem, preservando o texto de registradaEm", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));
    const texto = await resposta.text();

    expect(resposta.status).toBe(200);
    expect(JSON.parse(texto)).toEqual(PAGINA);
    expect(texto).toContain(`"registradaEm":"${REGISTRADA_EM}"`);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });

  it("encaminha GET fixo para /api/v1/ocorrencias com o Bearer da sessão e sem cabeçalhos do navegador", async () => {
    const ambiente = await cenario();
    const { cookie, csrfToken } = ambiente.criarSessao();

    await ambiente.handler(
      requisicao("", {
        cookie: `${cookie}; outro=valor`,
        authorization: "Bearer token-forjado-pelo-navegador",
        origin: ORIGEM_PUBLICA,
        referer: `${ORIGEM_PUBLICA}/painel`,
        "x-role": "CENTRAL",
        "x-user": "admin",
        "x-authorities": "REGULADOR",
        "x-forwarded-for": "10.0.0.1",
        "x-csrf-token": csrfToken,
      }),
    );

    expect(ambiente.upstream.requisicoes).toHaveLength(1);
    const recebida = ambiente.upstream.requisicoes[0];
    expect(recebida?.metodo).toBe("GET");
    expect(recebida?.caminho).toBe("/api/v1/ocorrencias");
    expect(recebida?.corpo).toBe("");
    expect(recebida?.headers.authorization).toBe(`Bearer ${ACCESS_ATUAL}`);
    expect(recebida?.headers.accept).toBe("application/json");
    for (const cabecalho of ["cookie", "origin", "referer", "x-role", "x-user", "x-authorities", "x-forwarded-for", "x-csrf-token"]) {
      expect(recebida?.headers[cabecalho], cabecalho).toBeUndefined();
    }
  });

  it("consulta com o access token renovado quando o atual está prestes a expirar", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS - 30_000);

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(200);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.upstream.requisicoes[0]?.headers.authorization).toBe(`Bearer ${ACCESS_RENOVADO}`);
    expect(await resposta.text()).not.toContain(ACCESS_RENOVADO);
  });

  it("consultas simultâneas da mesma sessão compartilham uma única renovação", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const respostas = await Promise.all([
      ambiente.handler(requisicao("", { cookie })),
      ambiente.handler(requisicao("", { cookie })),
      ambiente.handler(requisicao("", { cookie })),
    ]);

    expect(respostas.map((resposta) => resposta.status)).toEqual([200, 200, 200]);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.headers.authorization)).toEqual([
      `Bearer ${ACCESS_RENOVADO}`,
      `Bearer ${ACCESS_RENOVADO}`,
      `Bearer ${ACCESS_RENOVADO}`,
    ]);
  });

  it("aceita os estados RECEBIDA e AVALIADA preservando o formato do resumo", async () => {
    const corpo = {
      ...PAGINA,
      itens: [
        { id: ID, status: "AVALIADA", registradaEm: REGISTRADA_EM },
        { id: ID_2, status: "RECEBIDA", registradaEm: "2026-10-20T14:59:59Z" },
      ],
    };
    const ambiente = await cenario((_requisicao, resposta) => responderJson(resposta, 200, corpo));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(200);
    expect(await resposta.json()).toEqual(corpo);
  });

  it("descarta campos não autorizados devolvidos pela API", async () => {
    const ambiente = await cenario((_requisicao, resposta) =>
      responderJson(resposta, 200, {
        ...PAGINA,
        interno: "metadado",
        itens: [
          {
            id: ID,
            status: "RECEBIDA",
            registradaEm: REGISTRADA_EM,
            descricao: "Descrição sintética sensível",
            telefoneContato: "+5500000000000",
            localizacao: { latitude: -23.5, longitude: -46.6, enderecoInformado: "Rua Fictícia" },
          },
        ],
        totalElementos: 1,
      }),
    );
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(await resposta.json()).toEqual({
      itens: [{ id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM }],
      page: 0,
      size: 20,
      totalElementos: 1,
      totalPaginas: 1,
    });
  });

  it("não expõe tokens, identificadores de sessão nem metadados de autenticação", async () => {
    const ambiente = await cenario();
    const { cookie, identificador, csrfToken } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));
    const texto = `${await resposta.text()} ${[...resposta.headers.entries()].join(" ")}`;

    for (const sensivel of [ACCESS_ATUAL, REFRESH_ATUAL, identificador, csrfToken, "profissional-ficticio", "nivelAutenticacao"]) {
      expect(texto).not.toContain(sensivel);
    }
  });

  it("devolve lista vazia válida", async () => {
    const vazia = { itens: [], page: 3, size: 20, totalElementos: 0, totalPaginas: 0 };
    const ambiente = await cenario((_requisicao, resposta) => responderJson(resposta, 200, vazia));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("?page=3", { cookie }));

    expect(resposta.status).toBe(200);
    expect(await resposta.json()).toEqual(vazia);
  });

  it("não escreve no console durante a consulta", async () => {
    const espioes = (["log", "info", "warn", "error", "debug"] as const).map((metodo) =>
      vi.spyOn(console, metodo).mockImplementation(() => undefined),
    );
    const ambiente = await cenario((_requisicao, resposta) => responderJson(resposta, 401, ""));
    const { cookie } = ambiente.criarSessao();

    await ambiente.handler(requisicao("", { cookie }));

    for (const espiao of espioes) {
      expect(espiao).not.toHaveBeenCalled();
    }
  });
});

describe("GET /api/profissional/ocorrencias — paginação", () => {
  it.each([
    ["sem parâmetros", "", "/api/v1/ocorrencias"],
    ["explícita", "?page=2&size=10", "/api/v1/ocorrencias?page=2&size=10"],
    ["somente size", "?size=50", "/api/v1/ocorrencias?size=50"],
    ["parâmetros vazios usam o padrão da API", "?page=&size=", "/api/v1/ocorrencias"],
    ["parâmetros desconhecidos são descartados", "?sort=id&destino=http://externo.invalid/&page=1", "/api/v1/ocorrencias?page=1"],
    ["ordenação e filtros não são encaminhados", "?order=asc&direction=desc&status=RECEBIDA&size=5", "/api/v1/ocorrencias?size=5"],
    ["valores negativos seguem para a validação da API", "?page=-1", "/api/v1/ocorrencias?page=-1"],
    ["page repetida encaminha somente o primeiro valor", "?page=1&page=2", "/api/v1/ocorrencias?page=1"],
    ["primeiro valor válido e segundo inválido", "?page=1&page=x", "/api/v1/ocorrencias?page=1"],
    ["primeiro valor inválido e segundo válido", "?page=x&page=1", "/api/v1/ocorrencias?page=x"],
    ["primeiro valor vazio não escolhe o segundo", "?page=&page=2", "/api/v1/ocorrencias"],
    ["page e size repetidos", "?size=10&page=1&page=2&size=50", "/api/v1/ocorrencias?page=1&size=10"],
    ["sinal positivo codificado", "?page=%2B1", "/api/v1/ocorrencias?page=%2B1"],
    ["espaço inicial codificado", "?page=%201", "/api/v1/ocorrencias?page=+1"],
    ["hexadecimal", "?page=0x10", "/api/v1/ocorrencias?page=0x10"],
    ["zeros à esquerda", "?page=007&size=050", "/api/v1/ocorrencias?page=007&size=050"],
    ["fora do intervalo de int Java", "?page=2147483648", "/api/v1/ocorrencias?page=2147483648"],
  ])("encaminha somente o primeiro valor textual de page e size: %s", async (_caso, consulta, esperado) => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();

    await ambiente.handler(requisicao(consulta, { cookie }));

    expect(ambiente.upstream.requisicoes).toHaveLength(1);
    expect(ambiente.upstream.requisicoes[0]?.caminho).toBe(esperado);
  });

  it.each([
    ["page=1&page=2", 200, { page: 1, size: 20 }],
    ["page=1&page=x", 200, { page: 1, size: 20 }],
    ["page=x&page=1", 400, { codigo: "PARAMETRO_INVALIDO", campo: "page" }],
    ["page=&page=2", 200, { page: 0, size: 20 }],
    ["page=1&page=2&size=10&size=50", 200, { page: 1, size: 10 }],
    ["page=%2B1", 200, { page: 1, size: 20 }],
    ["page=%201", 200, { page: 1, size: 20 }],
    ["page=0x10", 200, { page: 16, size: 20 }],
    ["page=007&size=050", 200, { page: 7, size: 50 }],
    ["page=-1", 400, { codigo: "PAGE_NEGATIVA", campo: "page" }],
    ["page=2147483648", 400, { codigo: "PARAMETRO_INVALIDO", campo: "page" }],
    ["page=2147483647&size=50", 400, { codigo: "OFFSET_NAO_SUPORTADO", campo: "page" }],
    ["size=51", 400, { codigo: "SIZE_FORA_DO_INTERVALO", campo: "size" }],
    ["page=%20", 400, { codigo: "PARAMETRO_INVALIDO", campo: "page" }],
  ])("preserva a resposta efetiva da API Spring para ?%s", async (consulta, status, esperado) => {
    const ambiente = await cenario(emularConversorSpring);
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao(`?${consulta}`, { cookie }));

    expect(resposta.status).toBe(status);
    expect(await resposta.json()).toMatchObject(esperado);
    expect(ambiente.upstream.requisicoes).toHaveLength(1);
  });

  it.each([
    ["PAGE_NEGATIVA", "page"],
    ["SIZE_FORA_DO_INTERVALO", "size"],
    ["OFFSET_NAO_SUPORTADO", "page"],
    ["PARAMETRO_INVALIDO", "size"],
  ])("repassa a rejeição %s da API sem expor detalhes do problema", async (codigo, campo) => {
    const ambiente = await cenario((_requisicao, resposta) =>
      responderJson(
        resposta,
        400,
        { type: "about:blank", title: "Parâmetros", status: 400, detail: "interno", instance: "/api/v1/ocorrencias", campo, codigo },
        "application/problem+json",
      ),
    );
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("?size=51", { cookie }));
    const corpo = (await resposta.json()) as Record<string, unknown>;

    expect(resposta.status).toBe(400);
    expect(corpo).toMatchObject({ codigo, campo });
    expect(Object.keys(corpo).sort()).toEqual(["campo", "codigo", "mensagem"]);
  });

  it.each([
    ["sem corpo", ""],
    ["campo desconhecido", { campo: "sort", codigo: "PAGE_NEGATIVA" }],
    ["código desconhecido", { campo: "page", codigo: "OUTRO" }],
  ])("trata 400 da API com corpo inesperado (%s) como 502", async (_caso, corpo) => {
    const ambiente = await cenario((_requisicao, resposta) => responderJson(resposta, 400, corpo, "application/problem+json"));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("?page=1", { cookie }));

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });
});

describe("GET /api/profissional/ocorrencias — respostas da API", () => {
  it("401 da API invalida a sessão sem expirar o cookie na resposta assíncrona e não repete a consulta", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(401, { "WWW-Authenticate": 'Bearer error="invalid_token"' });
      resposta.end();
    });
    const { cookie, identificador } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expect(cookieExpirado(resposta)).toBe(false);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(1);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);

    const posterior = await ambiente.handler(requisicao("", { cookie }));
    expect(posterior.status).toBe(401);
    expect(posterior.headers.getSetCookie()).toEqual([]);
    expect(ambiente.upstream.requisicoes).toHaveLength(1);
  });

  it("403 da API responde 403 sem invalidar a sessão", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(403);
      resposta.end();
    });
    const { cookie, identificador } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(403);
    expect(await resposta.json()).toMatchObject({ codigo: "ACESSO_NEGADO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(identificador)).toBeDefined();
  });

  it("503 da API responde 503 sem invalidar a sessão", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(503);
      resposta.end();
    });
    const { cookie, identificador } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_INDISPONIVEL" });
    expect(ambiente.servico.obterSessao(identificador)).toBeDefined();
  });

  it.each([500, 404, 201, 204])("status %s inesperado da API responde 502", async (status) => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(status);
      resposta.end();
    });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(502);
  });

  it("não segue redirecionamentos da API", async () => {
    const ambiente = await cenario((requisicaoRecebida, resposta) => {
      if (requisicaoRecebida.caminho === "/destino") {
        responderJson(resposta, 200, PAGINA);
        return;
      }
      resposta.writeHead(302, { Location: "/destino" });
      resposta.end();
    });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(502);
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.caminho)).toEqual(["/api/v1/ocorrencias"]);
  });

  it("falha de conexão com a API responde 502", async () => {
    const ambiente = await cenario(responderPagina, { origem: await origemSemServidor() });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "FALHA_DE_COMUNICACAO" });
  });

  it("timeout da API responde 504", async () => {
    const ambiente = await cenario(() => undefined, { timeoutMs: 100 });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(504);
    expect(await resposta.json()).toMatchObject({ codigo: "TEMPO_ESGOTADO" });
  });

  it("timeout durante a leitura do corpo responde 504", async () => {
    const ambiente = await cenario(
      (_requisicao, resposta) => {
        resposta.writeHead(200, { "Content-Type": "application/json" });
        resposta.write('{"itens":[');
      },
      { timeoutMs: 100 },
    );
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(504);
  });

  it("JSON inválido responde 502", async () => {
    const ambiente = await cenario((_requisicao, resposta) => responderJson(resposta, 200, "{nao-json"));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });

  it("corpo acima do limite responde 502", async () => {
    const ambiente = await cenario((_requisicao, resposta) =>
      responderJson(resposta, 200, { ...PAGINA, preenchimento: "x".repeat(70 * 1024) }),
    );
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });

  const ITEM = PAGINA.itens[0];
  it.each([
    ["corpo nulo", null],
    ["corpo em lista", [PAGINA]],
    ["itens ausente", { ...PAGINA, itens: undefined }],
    ["itens não lista", { ...PAGINA, itens: {} }],
    ["item nulo", { ...PAGINA, itens: [null] }],
    ["id inválido", { ...PAGINA, itens: [{ ...ITEM, id: "123" }] }],
    ["status desconhecido", { ...PAGINA, itens: [{ ...ITEM, status: "ENCERRADA" }] }],
    ["registradaEm inválido", { ...PAGINA, itens: [{ ...ITEM, registradaEm: "2026-02-30T10:00:00Z" }] }],
    ["registradaEm numérico", { ...PAGINA, itens: [{ ...ITEM, registradaEm: 1_700_000_000 }] }],
    ["page negativa", { ...PAGINA, page: -1 }],
    ["page decimal", { ...PAGINA, page: 0.5 }],
    ["size zero", { ...PAGINA, size: 0 }],
    ["size textual", { ...PAGINA, size: "20" }],
    ["totalElementos negativo", { ...PAGINA, totalElementos: -1 }],
    ["totalPaginas ausente", { ...PAGINA, totalPaginas: undefined }],
    ["mais itens que o size", { ...PAGINA, size: 1, totalPaginas: 2 }],
    ["size acima do máximo da API", { ...PAGINA, size: 51 }],
    ["size decimal", { ...PAGINA, size: 20.5 }],
    ["mais de 50 itens", { itens: Array.from({ length: 51 }, () => ITEM), page: 0, size: 50, totalElementos: 51, totalPaginas: 2 }],
    ["page com deslocamento acima do int Java", { itens: [], page: 42_949_673, size: 50, totalElementos: 0, totalPaginas: 0 }],
    ["page acima do int Java", { itens: [], page: 2_147_483_648, size: 1, totalElementos: 0, totalPaginas: 0 }],
    ["page textual", { ...PAGINA, page: "0" }],
    ["totalPaginas acima do esperado", { ...PAGINA, totalPaginas: 2 }],
    ["totalPaginas abaixo do esperado", { itens: [], page: 5, size: 20, totalElementos: 41, totalPaginas: 2 }],
    ["totalPaginas sem elementos", { itens: [], page: 0, size: 20, totalElementos: 0, totalPaginas: 1 }],
    ["totalPaginas decimal", { ...PAGINA, totalPaginas: 0.1 }],
    ["totalElementos acima do inteiro seguro", { itens: [], page: 0, size: 1, totalElementos: 2 ** 53, totalPaginas: 2 ** 53 }],
    ["totalElementos textual", { ...PAGINA, totalElementos: "2" }],
    ["page ausente", { ...PAGINA, page: undefined }],
    ["size ausente", { ...PAGINA, size: undefined }],
    ["totalElementos ausente", { ...PAGINA, totalElementos: undefined }],
    ["id ausente", { ...PAGINA, itens: [{ status: "RECEBIDA", registradaEm: REGISTRADA_EM }] }],
    ["status ausente", { ...PAGINA, itens: [{ id: ID, registradaEm: REGISTRADA_EM }] }],
    ["status desconhecido", { ...PAGINA, itens: [{ id: ID, status: "OUTRO", registradaEm: REGISTRADA_EM }] }],
    ["status em minúsculas", { ...PAGINA, itens: [{ id: ID, status: "avaliada", registradaEm: REGISTRADA_EM }] }],
    ["status com espaço", { ...PAGINA, itens: [{ id: ID, status: "AVALIADA ", registradaEm: REGISTRADA_EM }] }],
    ["status vazio", { ...PAGINA, itens: [{ id: ID, status: "", registradaEm: REGISTRADA_EM }] }],
    ["status nulo", { ...PAGINA, itens: [{ id: ID, status: null, registradaEm: REGISTRADA_EM }] }],
    ["status numérico", { ...PAGINA, itens: [{ id: ID, status: 1, registradaEm: REGISTRADA_EM }] }],
    ["status como lista", { ...PAGINA, itens: [{ id: ID, status: ["AVALIADA"], registradaEm: REGISTRADA_EM }] }],
    ["registradaEm ausente", { ...PAGINA, itens: [{ id: ID, status: "RECEBIDA" }] }],
  ])("contrato inesperado da API (%s) responde 502", async (_caso, corpo) => {
    const ambiente = await cenario((_requisicao, resposta) => responderJson(resposta, 200, corpo));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });
});

describe("GET /api/profissional/ocorrencias — metadados de página aceitos", () => {
  const ITEM = PAGINA.itens[0];
  it.each([
    ["size máximo com 50 itens", { itens: Array.from({ length: 50 }, () => ITEM), page: 0, size: 50, totalElementos: 50, totalPaginas: 1 }],
    ["nenhum elemento", { itens: [], page: 0, size: 20, totalElementos: 0, totalPaginas: 0 }],
    ["página vazia além do total", { itens: [], page: 5, size: 20, totalElementos: 41, totalPaginas: 3 }],
    ["total não divisível pelo tamanho", { itens: [ITEM], page: 2, size: 20, totalElementos: 41, totalPaginas: 3 }],
    ["total divisível pelo tamanho", { itens: [ITEM], page: 1, size: 20, totalElementos: 40, totalPaginas: 2 }],
    ["maior deslocamento aceito pela API", { itens: [], page: 42_949_672, size: 50, totalElementos: 0, totalPaginas: 0 }],
    ["maior page aceita com size 1", { itens: [], page: 2_147_483_647, size: 1, totalElementos: 0, totalPaginas: 0 }],
    [
      "maior total seguro",
      { itens: [], page: 0, size: 50, totalElementos: Number.MAX_SAFE_INTEGER, totalPaginas: 180_143_985_094_820 },
    ],
  ])("aceita %s sem alterar os metadados", async (_caso, corpo) => {
    const ambiente = await cenario((_requisicao, resposta) => responderJson(resposta, 200, corpo));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));
    const texto = await resposta.text();

    expect(resposta.status).toBe(200);
    expect(JSON.parse(texto)).toEqual(corpo);
    if (corpo.itens.length > 0) {
      expect(texto).toContain(`"registradaEm":"${REGISTRADA_EM}"`);
    }
  });

  it("não expõe campos extras da página nem dos itens", async () => {
    const ambiente = await cenario((_requisicao, resposta) =>
      responderJson(resposta, 200, {
        ...PAGINA,
        sort: "registradaEm,desc",
        pageable: { offset: 0 },
        itens: PAGINA.itens.map((item) => ({ ...item, descricao: "Descrição sintética" })),
      }),
    );
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.handler(requisicao("", { cookie }));
    const corpo = (await resposta.json()) as { itens: Record<string, unknown>[] } & Record<string, unknown>;

    expect(Object.keys(corpo).sort()).toEqual(["itens", "page", "size", "totalElementos", "totalPaginas"]);
    for (const item of corpo.itens) {
      expect(Object.keys(item).sort()).toEqual(["id", "registradaEm", "status"]);
    }
  });
});

describe("GET /api/profissional/ocorrencias — configuração e renovação", () => {
  it.each([
    ["ausente", null],
    ["com protocolo não HTTP", "ftp://127.0.0.1:21"],
  ])("origem da API %s responde 503 sem renovar tokens", async (_caso, origem) => {
    const ambiente = await cenario(responderPagina, { origem });
    const { cookie } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "CONSULTA_NAO_CONFIGURADA" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
  });

  it.each([400, 401])(
    "refresh rejeitado definitivamente com invalid_grant e HTTP %s responde 401, invalida a sessão sem expirar o cookie e não consulta a API",
    async (status) => {
      const ambiente = await cenario(responderPagina, {
        provedor: {
          respostaToken: () =>
            new Response(JSON.stringify({ error: "invalid_grant", error_description: "Token is not active" }), {
              status,
              headers: { "content-type": "application/json" },
            }),
        },
      });
      const { cookie, identificador } = ambiente.criarSessao();
      ambiente.avancar(CINCO_MINUTOS);

      const resposta = await ambiente.handler(requisicao("", { cookie }));
      const texto = await resposta.text();

      expect(resposta.status).toBe(401);
      for (const interno of ["invalid_grant", "Token is not active", "error_description", ACCESS_ATUAL, REFRESH_ATUAL]) {
        expect(texto).not.toContain(interno);
      }
      expect(cookieExpirado(resposta)).toBe(false);
      expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
      expect(ambiente.upstream.requisicoes).toHaveLength(0);
      expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    },
  );

  it.each([
    ["invalid_client", 401, { error: "invalid_client", error_description: "Invalid client credentials" }],
    ["unauthorized_client", 400, { error: "unauthorized_client" }],
    ["temporarily_unavailable", 503, { error: "temporarily_unavailable" }],
    ["HTTP 429", 429, { error: "temporarily_unavailable" }],
  ])("%s na renovação responde 503 sanitizado, invalida a sessão sem expirar o cookie e não consulta a API", async (_caso, status, corpo) => {
    const ambiente = await cenario(responderPagina, {
      provedor: {
        respostaToken: () =>
          new Response(JSON.stringify(corpo), { status, headers: { "content-type": "application/json" } }),
      },
    });
    const { cookie, identificador } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.handler(requisicao("", { cookie }));
    const texto = await resposta.text();

    expect(resposta.status).toBe(503);
    expect(JSON.parse(texto)).toEqual({
      codigo: "PROVEDOR_INDISPONIVEL",
      mensagem: "O serviço de identidade está indisponível.",
    });
    for (const interno of ["invalid_client", "unauthorized_client", "temporarily_unavailable", "error_description"]) {
      expect(texto).not.toContain(interno);
    }
    expect(cookieExpirado(resposta)).toBe(false);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it.each([
    ["HTTP 429", () => respostaInvalidGrant(429)],
    ["HTTP 500", () => respostaInvalidGrant(500)],
    ["HTTP 503", () => respostaInvalidGrant(503)],
    ["erro OAuth2 classificado com HTTP 500", () => Promise.reject(erroInvalidGrantComStatus(500))],
    ["erro OAuth2 classificado com HTTP 503", () => Promise.reject(erroInvalidGrantComStatus(503))],
  ])("%s com invalid_grant na renovação responde 503 sanitizado, invalida a sessão sem expirar o cookie e não repete o refresh", async (_caso, respostaToken) => {
    const ambiente = await cenario(responderPagina, { provedor: { respostaToken } });
    const { cookie, identificador } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.handler(requisicao("", { cookie }));
    const texto = await resposta.text();

    expect(resposta.status).toBe(503);
    expect(JSON.parse(texto)).toEqual({
      codigo: "PROVEDOR_INDISPONIVEL",
      mensagem: "O serviço de identidade está indisponível.",
    });
    for (const interno of ["invalid_grant", "Token is not active", "error_description", ACCESS_ATUAL, REFRESH_ATUAL]) {
      expect(texto).not.toContain(interno);
    }
    for (const cabecalho of resposta.headers.values()) {
      expect(cabecalho).not.toMatch(/confidencial/);
    }
    expect(cookieExpirado(resposta)).toBe(false);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);

    const repetida = await ambiente.handler(requisicao("", { cookie }));

    expect(repetida.status).toBe(401);
    expect(repetida.headers.getSetCookie()).toEqual([]);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("resultado indeterminado da renovação responde 503, invalida a sessão e não consulta a API", async () => {
    const ambiente = await cenario(responderPagina, {
      provedor: { respostaToken: () => new Response("indisponível", { status: 502 }) },
    });
    const { cookie, identificador } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.handler(requisicao("", { cookie }));
    const texto = await resposta.text();

    expect(resposta.status).toBe(503);
    expect(JSON.parse(texto)).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expect(texto).not.toContain("identidade.exemplo.test");
    expect(cookieExpirado(resposta)).toBe(false);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("descoberta indisponível responde 503 sem expirar a sessão nem usar token expirado", async () => {
    const ambiente = await cenario(responderPagina, { descobertaIndisponivel: true });
    const { cookie, identificador } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(identificador)).toBeDefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("configuração OIDC ausente durante a renovação responde 503", async () => {
    const ambiente = await cenario(responderPagina, {
      obterConfiguracao: () => {
        throw new Error("configuração ausente");
      },
    });
    const { cookie } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.handler(requisicao("", { cookie }));

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });
});

describe("GET /api/profissional/ocorrencias — sessão criada pelo login OIDC", () => {
  it("consulta com o token do callback e renova com o refresh token emitido no login", async () => {
    const ambiente = criarAmbiente({ camposToken: { refresh_expires_in: 1800 } });
    const login = await iniciarLogin(ambiente);
    const callback = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
    const identificador = valorDoCookie(callback, COOKIE_SESSAO) ?? "";
    const upstream = await subir(responderPagina);
    const handler = criarConsultaOcorrenciasProfissionalHandler({
      servico: ambiente.servico,
      renovador: criarRenovadorTokens({
        servico: ambiente.servico,
        obterConfiguracao: () => CONFIGURACAO,
        obterProvedor: () => ambiente.provedor.provedor,
        relogio: ambiente.relogio,
      }),
      obterOrigem: () => upstream.origem,
      timeoutMs: 2000,
    });
    const cookie = comPerfil(`${COOKIE_SESSAO}=${identificador}`) ?? "";
    const vinculo = ambiente.servico.obterSessao(identificador)?.csrfToken ?? "";

    const inicial = await handler(requisicao("", { cookie, "x-csrf-token": vinculo }));
    ambiente.avancar(CINCO_MINUTOS - 30_000);
    const renovada = await handler(requisicao("", { cookie, "x-csrf-token": vinculo }));

    expect([inicial.status, renovada.status]).toEqual([200, 200]);
    expect(upstream.requisicoes[0]?.headers.authorization).toBe("Bearer access-token-ficticio-confidencial");
    expect(ambiente.servico.obterSessao(identificador)?.accessTokenExpiraEm).toBe(ambiente.relogio() + CINCO_MINUTOS);
    const requisicaoRefresh = ambiente.provedor.requisicoesToken[1];
    expect(requisicaoRefresh?.corpo.get("grant_type")).toBe("refresh_token");
    expect(requisicaoRefresh?.corpo.get("refresh_token")).toBe("refresh-token-ficticio-confidencial");
    expect(ambiente.provedor.requisicoesToken).toHaveLength(2);
  });
});

describe("GET /api/profissional/ocorrencias — corridas entre renovação e 401 da API", () => {
  type RespostaRetida = { liberar: (status: number) => void };

  function upstreamQueRetemAPrimeira(retidas: RespostaRetida[]): ComportamentoUpstream {
    return (_requisicao, resposta) => {
      if (retidas.length === 0) {
        retidas.push({
          liberar: (status) => {
            resposta.writeHead(status, status === 401 ? { "WWW-Authenticate": 'Bearer error="invalid_token"' } : {});
            resposta.end();
          },
        });
        return;
      }
      responderJson(resposta, 200, PAGINA);
    };
  }

  it("401 da API antes da conclusão do refresh encerra a sessão e o refresh tardio não a restaura", async () => {
    const retidas: RespostaRetida[] = [];
    let liberarRefresh!: (resposta: Response) => void;
    const ambiente = await cenario(upstreamQueRetemAPrimeira(retidas), {
      timeoutMs: 10_000,
      provedor: {
        respostaToken: () =>
          new Promise<Response>((resolver) => {
            liberarRefresh = resolver;
          }),
      },
    });
    const { cookie, identificador } = ambiente.criarSessao();

    const antiga = ambiente.handler(requisicao("", { cookie }));
    await vi.waitFor(() => expect(retidas).toHaveLength(1));
    ambiente.avancar(CINCO_MINUTOS - 30_000);
    const renovando = ambiente.handler(requisicao("", { cookie }));
    await vi.waitFor(() => expect(ambiente.provedor.requisicoesToken).toHaveLength(1));
    retidas[0]?.liberar(401);
    const respostaAntiga = await antiga;
    liberarRefresh(tokensRenovados());
    const respostaRenovando = await renovando;

    expect(respostaAntiga.status).toBe(401);
    expect(cookieExpirado(respostaAntiga)).toBe(false);
    expect(respostaRenovando.status).toBe(401);
    expect(cookieExpirado(respostaRenovando)).toBe(false);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.headers.authorization)).toEqual([`Bearer ${ACCESS_ATUAL}`]);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("401 tardio referente ao token anterior encerra de forma conservadora a sessão já renovada", async () => {
    const retidas: RespostaRetida[] = [];
    const ambiente = await cenario(upstreamQueRetemAPrimeira(retidas), { timeoutMs: 10_000 });
    const { cookie, identificador } = ambiente.criarSessao();

    const antiga = ambiente.handler(requisicao("", { cookie }));
    await vi.waitFor(() => expect(retidas).toHaveLength(1));
    ambiente.avancar(CINCO_MINUTOS - 30_000);
    const renovada = await ambiente.handler(requisicao("", { cookie }));
    expect(renovada.status).toBe(200);
    expect(ambiente.servico.obterSessao(identificador)?.accessToken).toBe(ACCESS_RENOVADO);
    retidas[0]?.liberar(401);
    const respostaAntiga = await antiga;

    expect(respostaAntiga.status).toBe(401);
    expect(cookieExpirado(respostaAntiga)).toBe(false);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.headers.authorization)).toEqual([
      `Bearer ${ACCESS_ATUAL}`,
      `Bearer ${ACCESS_RENOVADO}`,
    ]);
    const posterior = await ambiente.handler(requisicao("", { cookie }));
    expect(posterior.status).toBe(401);
    expect(posterior.headers.getSetCookie()).toEqual([]);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });
});
