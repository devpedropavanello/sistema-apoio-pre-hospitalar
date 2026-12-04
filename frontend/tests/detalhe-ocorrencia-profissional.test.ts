import { afterEach, describe, expect, it, vi } from "vitest";

import type { ConfiguracaoProfissional } from "../src/lib/autenticacao/configuracao";
import { criarRenovadorTokens } from "../src/lib/autenticacao/renovacao";
import { criarServicoSessoes, type DadosSessaoProfissional } from "../src/lib/autenticacao/sessao";
import { criarConsultaOcorrenciasProfissionalHandler } from "../src/lib/ocorrencias/consulta-profissional-handler";
import {
  criarDetalheOcorrenciaProfissionalHandler,
  possuiPapelReguladorNoClientDaApi,
} from "../src/lib/ocorrencias/detalhe-profissional-handler";
import {
  CONFIGURACAO,
  ORIGEM_PUBLICA,
  assinarIdToken,
  criarProvedorFalso,
  gerarParRs256,
  type OpcoesProvedorFalso,
} from "./helpers/provedor-oidc-falso";
import { comVinculo, criarSessaoDeTeste } from "./helpers/sessao-de-teste";
import {
  iniciarUpstream,
  origemSemServidor,
  responderJson,
  type ComportamentoUpstream,
  type UpstreamDescartavel,
} from "./helpers/upstream";

const COOKIE_SESSAO = "__Host-aph-sessao";
const CINCO_MINUTOS = 300_000;
const ID = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const REGISTRADA_EM = "2026-10-20T15:00:00.123456Z";
const REFRESH_ATUAL = "refresh-token-atual-confidencial";
const CHAVES = gerarParRs256("chave-sintetica-access-token");

const DETALHE = {
  id: ID,
  status: "RECEBIDA",
  registradaEm: REGISTRADA_EM,
  descricao: "Descrição sintética de teste.",
  telefoneContato: "+5500000000000",
  localizacao: { latitude: -23.55052, longitude: -46.633308, enderecoInformado: "Rua Fictícia, 100" },
};

function accessToken(claims: Record<string, unknown>): string {
  return assinarIdToken(CHAVES, {
    iss: "https://identidade.exemplo.test/realms/pre-hospitalar",
    sub: "profissional-ficticio",
    azp: "pre-hospitalar-bff",
    typ: "Bearer",
    ...claims,
  });
}

function tokenComPapeisDaApi(papeis: unknown): string {
  return accessToken({ resource_access: { "pre-hospitalar-api": { roles: papeis } } });
}

const TOKEN_REGULADOR = tokenComPapeisDaApi(["REGULADOR"]);
const TOKEN_CENTRAL = tokenComPapeisDaApi(["CENTRAL"]);

function payloadCodificado(texto: string): string {
  const [cabecalho, , assinatura] = TOKEN_REGULADOR.split(".");
  return `${cabecalho}.${Buffer.from(texto, "utf8").toString("base64url")}.${assinatura}`;
}

const upstreamsAbertos: UpstreamDescartavel[] = [];

async function subir(comportamento: ComportamentoUpstream): Promise<UpstreamDescartavel> {
  const upstream = await iniciarUpstream(comportamento);
  upstreamsAbertos.push(upstream);
  return upstream;
}

function responderDetalhe(corpo: unknown = DETALHE): ComportamentoUpstream {
  return (_requisicao, resposta) => responderJson(resposta, 200, corpo);
}

function tokensRenovados(access: string): Response {
  return new Response(
    JSON.stringify({
      access_token: access,
      token_type: "Bearer",
      expires_in: 300,
      refresh_token: "refresh-token-rotacionado-confidencial",
    }),
    { status: 200, headers: { "content-type": "application/json" } },
  );
}

async function cenario(
  comportamento: ComportamentoUpstream = responderDetalhe(),
  opcoes: {
    provedor?: OpcoesProvedorFalso;
    origem?: string | null;
    timeoutMs?: number;
    obterConfiguracao?: () => ConfiguracaoProfissional;
    descobertaIndisponivel?: boolean;
    accessRenovado?: string;
  } = {},
) {
  let agora = 10_000_000;
  const relogio = () => agora;
  const servico = criarServicoSessoes({ relogio });
  const accessRenovado = opcoes.accessRenovado ?? TOKEN_REGULADOR;
  const provedor = criarProvedorFalso({ respostaToken: () => tokensRenovados(accessRenovado), ...opcoes.provedor });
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
  const dependencias = {
    servico,
    renovador,
    obterOrigem: () => origem,
    timeoutMs: opcoes.timeoutMs ?? 2000,
  };
  const detalhe = criarDetalheOcorrenciaProfissionalHandler(dependencias);
  const listagem = criarConsultaOcorrenciasProfissionalHandler(dependencias);

  function criarSessao(dados: Partial<DadosSessaoProfissional> = {}) {
    const criada = criarSessaoDeTeste(servico, {
      assunto: "profissional-ficticio",
      nivelAutenticacao: 2,
      accessToken: TOKEN_REGULADOR,
      accessTokenExpiraEm: agora + CINCO_MINUTOS,
      refreshToken: REFRESH_ATUAL,
      ...dados,
    });
    return criada;
  }

  function consultar(id: string, headers: Record<string, string> = {}, consulta = ""): Promise<Response> {
    const request = new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias/${encodeURIComponent(id)}${consulta}`, {
      method: "GET",
      headers: comVinculo(headers),
    });
    return detalhe(request, { params: Promise.resolve({ id }) });
  }

  return {
    servico,
    provedor,
    upstream,
    detalhe,
    listagem,
    consultar,
    criarSessao,
    avancar: (ms: number) => {
      agora += ms;
    },
  };
}

function cookieExpirado(resposta: Response): boolean {
  return resposta.headers
    .getSetCookie()
    .some((linha) => linha.startsWith(`${COOKIE_SESSAO}=;`) && linha.includes("Max-Age=0"));
}

async function corpoDe(resposta: Response): Promise<{ ocorrencia?: unknown; podeAvaliar?: unknown; [campo: string]: unknown }> {
  return (await resposta.json()) as { ocorrencia?: unknown; podeAvaliar?: unknown };
}

afterEach(async () => {
  vi.restoreAllMocks();
  await Promise.all(upstreamsAbertos.splice(0).map((upstream) => upstream.fechar()));
});

describe("GET /api/profissional/ocorrencias/{id} — sessão", () => {
  it("responde 401 sem cookie de sessão e não consulta a API", async () => {
    const ambiente = await cenario();

    const resposta = await ambiente.consultar(ID);

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it.each([
    ["forjado", `${COOKIE_SESSAO}=${"d".repeat(43)}`],
    ["malformado", `${COOKIE_SESSAO}=invalido`],
  ])("responde 401 sem emitir cookies para o cookie %s e sem consultar a API", async (_caso, cookie) => {
    const ambiente = await cenario();
    ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(401);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("responde 401 para cookie de sessão duplicado", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie: `${cookie}; ${cookie}` });

    expect(resposta.status).toBe(401);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("responde 401 para sessão expirada sem renovar tokens nem consultar a API", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();
    ambiente.avancar(15 * 60_000);

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(401);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.provedor.urlsConsultadas).toEqual([]);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("responde 401 sem emitir cookies para a sessão já invalidada pelo logout", async () => {
    const ambiente = await cenario();
    const { cookie, identificador } = ambiente.criarSessao();
    ambiente.servico.invalidarSessao(identificador);

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(401);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("não aceita Bearer enviado pelo navegador como substituto da sessão", async () => {
    const ambiente = await cenario();

    const resposta = await ambiente.consultar(ID, { authorization: `Bearer ${TOKEN_REGULADOR}` });

    expect(resposta.status).toBe(401);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });
});

describe("GET /api/profissional/ocorrencias/{id} — identificador", () => {
  it.each([
    ["vazio", ""],
    ["curto", "123"],
    ["sem hífens", ID.replaceAll("-", "")],
    ["com chaves", `{${ID}}`],
    ["com espaço final", `${ID} `],
    ["com espaço inicial", ` ${ID}`],
    ["com caractere não hexadecimal", `${ID.slice(0, -1)}g`],
    ["com dígito a mais", `${ID}0`],
    ["abreviado aceito por UUID.fromString", "1-1-1-1-1"],
    ["com urn", `urn:uuid:${ID}`],
    ["com barra", `${ID}/avaliacao`],
    ["com travessia", `../${ID}`],
    ["com dígitos Unicode", `${ID.slice(0, -1)}٣`],
    ["com quebra de linha", `${ID}\n`],
    ["com consulta embutida", `${ID}?x=1`],
  ])("rejeita identificador %s com 400 antes de renovar tokens ou consultar a API", async (_caso, id) => {
    const ambiente = await cenario();
    const { cookie, identificador } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.consultar(id, { cookie });

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toEqual({
      codigo: "PARAMETRO_INVALIDO",
      campo: "id",
      mensagem: "O identificador da ocorrência é inválido.",
    });
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
    expect(ambiente.servico.obterSessao(identificador)).toBeDefined();
  });

  it("aceita UUID canônico em maiúsculas e o encaminha sem alteração", async () => {
    const maiusculo = ID.toUpperCase();
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(maiusculo, { cookie });

    expect(resposta.status).toBe(200);
    expect(ambiente.upstream.requisicoes[0]?.caminho).toBe(`/api/v1/ocorrencias/${maiusculo}`);
  });

  it("sem sessão responde 401 mesmo com identificador inválido", async () => {
    const ambiente = await cenario();

    const resposta = await ambiente.consultar("123");

    expect(resposta.status).toBe(401);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });
});

describe("GET /api/profissional/ocorrencias/{id} — consulta autenticada", () => {
  it("devolve a projeção validada do detalhe e a capacidade de apresentação", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });
    const texto = await resposta.text();

    expect(resposta.status).toBe(200);
    expect(JSON.parse(texto)).toEqual({ ocorrencia: DETALHE, podeAvaliar: true });
    expect(Object.keys(JSON.parse(texto) as object)).toEqual(["ocorrencia", "podeAvaliar"]);
    expect(texto).toContain(`"registradaEm":"${REGISTRADA_EM}"`);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
    expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });

  it("encaminha GET fixo para /api/v1/ocorrencias/{id} com o Bearer da sessão e sem dados do navegador", async () => {
    const ambiente = await cenario();
    const { cookie, csrfToken } = ambiente.criarSessao();

    await ambiente.consultar(
      ID,
      {
        cookie: `${cookie}; outro=valor`,
        authorization: "Bearer token-forjado-pelo-navegador",
        origin: ORIGEM_PUBLICA,
        referer: `${ORIGEM_PUBLICA}/profissional`,
        "x-role": "REGULADOR",
        "x-authorities": "REGULADOR",
        "x-forwarded-host": "api.invalid",
        "x-forwarded-for": "10.0.0.1",
        "x-csrf-token": csrfToken,
      },
      "?origem=http://api.invalid&podeAvaliar=true",
    );

    expect(ambiente.upstream.requisicoes).toHaveLength(1);
    const recebida = ambiente.upstream.requisicoes[0];
    expect(recebida?.metodo).toBe("GET");
    expect(recebida?.caminho).toBe(`/api/v1/ocorrencias/${ID}`);
    expect(recebida?.corpo).toBe("");
    expect(recebida?.headers.authorization).toBe(`Bearer ${TOKEN_REGULADOR}`);
    expect(recebida?.headers.accept).toBe("application/json");
    for (const cabecalho of [
      "cookie",
      "origin",
      "referer",
      "x-role",
      "x-authorities",
      "x-forwarded-host",
      "x-forwarded-for",
      "x-csrf-token",
    ]) {
      expect(recebida?.headers[cabecalho], cabecalho).toBeUndefined();
    }
  });

  it.each([
    ["coordenadas zero sem endereço", { latitude: 0, longitude: 0, enderecoInformado: null }],
    ["somente endereço", { latitude: null, longitude: null, enderecoInformado: "Endereço fictício" }],
    ["limites das coordenadas", { latitude: -90, longitude: 180, enderecoInformado: null }],
    ["limites opostos das coordenadas", { latitude: 90, longitude: -180, enderecoInformado: "Rua Fictícia" }],
  ])("preserva localização com %s", async (_caso, localizacao) => {
    const ambiente = await cenario(responderDetalhe({ ...DETALHE, localizacao }));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(200);
    expect((await corpoDe(resposta)).ocorrencia).toEqual({ ...DETALHE, localizacao });
  });

  it("serializa coordenadas zero como números, nunca como ausência", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(200, { "Content-Type": "application/json" });
      resposta.end(
        JSON.stringify({ ...DETALHE, localizacao: { latitude: 0, longitude: 0, enderecoInformado: null } }).replace(
          '"latitude":0,"longitude":0',
          '"latitude":0.0,"longitude":-0.0',
        ),
      );
    });
    const { cookie } = ambiente.criarSessao();

    const texto = await (await ambiente.consultar(ID, { cookie })).text();

    expect(texto).toContain('"localizacao":{"latitude":0,"longitude":0,"enderecoInformado":null}');
  });

  it.each([
    ["bordas e quebras preservadas", "  Descrição com bordas.\n"],
    ["somente tabulação histórica", "\t"],
    ["4000 pontos de código com caracteres suplementares", "😀".repeat(4000)],
  ])("preserva descrição com %s", async (_caso, descricao) => {
    const ambiente = await cenario(responderDetalhe({ ...DETALHE, descricao }));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(200);
    expect((await corpoDe(resposta)).ocorrencia).toMatchObject({ descricao });
  });

  it("aceita endereço com 500 pontos de código e status AVALIADA", async () => {
    const localizacao = { latitude: null, longitude: null, enderecoInformado: "é".repeat(500) };
    const ambiente = await cenario(responderDetalhe({ ...DETALHE, status: "AVALIADA", localizacao }));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(200);
    expect(await corpoDe(resposta)).toEqual({ ocorrencia: { ...DETALHE, status: "AVALIADA", localizacao }, podeAvaliar: false });
  });

  it("aceita o identificador da API em minúsculas quando a consulta usou maiúsculas", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID.toUpperCase(), { cookie });

    expect(resposta.status).toBe(200);
    expect((await corpoDe(resposta)).ocorrencia).toMatchObject({ id: ID });
  });

  it("descarta campos não autorizados devolvidos pela API", async () => {
    const ambiente = await cenario(
      responderDetalhe({
        ...DETALHE,
        prioridade: "ALTA",
        avaliacao: { observacoes: "x", avaliadorSubject: "sub-confidencial" },
        localizacao: { ...DETALHE.localizacao, precisao: 10 },
      }),
    );
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });
    const texto = await resposta.text();

    expect(resposta.status).toBe(200);
    expect(JSON.parse(texto)).toEqual({ ocorrencia: DETALHE, podeAvaliar: true });
    expect(texto).not.toContain("sub-confidencial");
  });

  it("não expõe tokens, claims, identificador de sessão nem metadados de autenticação", async () => {
    const ambiente = await cenario();
    const { cookie, identificador, csrfToken } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });
    const exposto = `${await resposta.text()}\n${[...resposta.headers.entries()].join("\n")}`;

    for (const sensivel of [TOKEN_REGULADOR, REFRESH_ATUAL, identificador, csrfToken, "profissional-ficticio", "resource_access", "REGULADOR", "Bearer"]) {
      expect(exposto).not.toContain(sensivel);
    }
  });

  it("não escreve no console durante a consulta", async () => {
    const espioes = (["log", "info", "warn", "error", "debug"] as const).map((metodo) =>
      vi.spyOn(console, metodo).mockImplementation(() => undefined),
    );
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();

    await ambiente.consultar(ID, { cookie });
    await ambiente.consultar("invalido", { cookie });

    for (const espiao of espioes) {
      expect(espiao).not.toHaveBeenCalled();
    }
  });
});

describe("GET /api/profissional/ocorrencias/{id} — capacidade podeAvaliar", () => {
  async function podeAvaliarCom(token: string, status = "RECEBIDA"): Promise<unknown> {
    const ambiente = await cenario(responderDetalhe({ ...DETALHE, status }));
    const { cookie } = ambiente.criarSessao({ accessToken: token });
    const resposta = await ambiente.consultar(ID, { cookie });
    expect(resposta.status).toBe(200);
    return (await corpoDe(resposta)).podeAvaliar;
  }

  it("REGULADOR com ocorrência RECEBIDA pode avaliar", async () => {
    expect(await podeAvaliarCom(TOKEN_REGULADOR)).toBe(true);
  });

  it("REGULADOR acompanhado de CENTRAL com ocorrência RECEBIDA pode avaliar", async () => {
    expect(await podeAvaliarCom(tokenComPapeisDaApi(["CENTRAL", "REGULADOR"]))).toBe(true);
  });

  it("CENTRAL com ocorrência RECEBIDA não pode avaliar", async () => {
    expect(await podeAvaliarCom(TOKEN_CENTRAL)).toBe(false);
  });

  it("REGULADOR com ocorrência AVALIADA não pode avaliar", async () => {
    expect(await podeAvaliarCom(TOKEN_REGULADOR, "AVALIADA")).toBe(false);
  });

  it.each([
    ["papel somente em realm_access", accessToken({ realm_access: { roles: ["REGULADOR"] } })],
    ["papel em outro client", accessToken({ resource_access: { "pre-hospitalar-bff": { roles: ["REGULADOR"] } } })],
    ["papel no topo do token", accessToken({ roles: ["REGULADOR"] })],
    ["papel em scope", accessToken({ scope: "openid REGULADOR" })],
    ["papel em authorities", accessToken({ authorities: ["REGULADOR"] })],
    ["client da API com caixa diferente", accessToken({ resource_access: { "Pre-Hospitalar-Api": { roles: ["REGULADOR"] } } })],
    ["papel em minúsculas", tokenComPapeisDaApi(["regulador"])],
    ["papel com prefixo ROLE_", tokenComPapeisDaApi(["ROLE_REGULADOR"])],
    ["papel com espaço", tokenComPapeisDaApi([" REGULADOR"])],
    ["roles como texto", tokenComPapeisDaApi("REGULADOR")],
    ["roles como objeto", tokenComPapeisDaApi({ REGULADOR: true })],
    ["roles com elemento não textual", tokenComPapeisDaApi(["REGULADOR", 1])],
    ["roles com elemento nulo", tokenComPapeisDaApi([null, "REGULADOR"])],
    ["roles aninhadas", tokenComPapeisDaApi([["REGULADOR"]])],
    ["roles ausentes", accessToken({ resource_access: { "pre-hospitalar-api": {} } })],
    ["client da API como lista", accessToken({ resource_access: { "pre-hospitalar-api": [["REGULADOR"]] } })],
    ["resource_access como lista", accessToken({ resource_access: [{ "pre-hospitalar-api": { roles: ["REGULADOR"] } }] })],
    ["resource_access nulo", accessToken({ resource_access: null })],
    ["resource_access ausente", accessToken({})],
    ["papéis via __proto__", payloadCodificado('{"resource_access":{"__proto__":{"pre-hospitalar-api":{"roles":["REGULADOR"]}}}}')],
    ["token opaco", "access-token-opaco-confidencial"],
    ["token com duas partes", TOKEN_REGULADOR.split(".").slice(0, 2).join(".")],
    ["token com quatro partes", `${TOKEN_REGULADOR}.extra`],
    ["payload vazio", payloadCodificado("")],
    ["payload que não é JSON", payloadCodificado("nao-json")],
    ["payload JSON em lista", payloadCodificado('[{"resource_access":{"pre-hospitalar-api":{"roles":["REGULADOR"]}}}]')],
    ["payload JSON nulo", payloadCodificado("null")],
    ["payload com base64 padrão", TOKEN_REGULADOR.replace(/\.([^.]+)\./, (_trecho, parte: string) => `.${parte}+/=.`)],
    ["payload com UTF-8 inválido", (() => {
      const [cabecalho, , assinatura] = TOKEN_REGULADOR.split(".");
      return `${cabecalho}.${Buffer.from([0x7b, 0xff, 0x7d]).toString("base64url")}.${assinatura}`;
    })()],
  ])("não concede capacidade com %s", async (_caso, token) => {
    expect(await podeAvaliarCom(token)).toBe(false);
  });

  it("calcula a capacidade a partir do token renovado usado na consulta", async () => {
    const ambiente = await cenario(responderDetalhe(), { accessRenovado: TOKEN_CENTRAL });
    const { cookie } = ambiente.criarSessao({ accessToken: TOKEN_REGULADOR });
    ambiente.avancar(CINCO_MINUTOS - 30_000);

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(200);
    expect((await corpoDe(resposta)).podeAvaliar).toBe(false);
    expect(ambiente.upstream.requisicoes[0]?.headers.authorization).toBe(`Bearer ${TOKEN_CENTRAL}`);
  });

  it("concede capacidade quando o token renovado passa a conter REGULADOR", async () => {
    const ambiente = await cenario(responderDetalhe(), { accessRenovado: TOKEN_REGULADOR });
    const { cookie } = ambiente.criarSessao({ accessToken: TOKEN_CENTRAL });
    ambiente.avancar(CINCO_MINUTOS - 30_000);

    const resposta = await ambiente.consultar(ID, { cookie });

    expect((await corpoDe(resposta)).podeAvaliar).toBe(true);
    expect(ambiente.upstream.requisicoes[0]?.headers.authorization).toBe(`Bearer ${TOKEN_REGULADOR}`);
  });

  it("ignora cabeçalhos e parâmetros do navegador que tentem conceder a capacidade", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao({ accessToken: TOKEN_CENTRAL });

    const resposta = await ambiente.consultar(
      ID,
      { cookie, "x-role": "REGULADOR", "x-pode-avaliar": "true", authorization: `Bearer ${TOKEN_REGULADOR}` },
      "?podeAvaliar=true&role=REGULADOR",
    );

    expect((await corpoDe(resposta)).podeAvaliar).toBe(false);
  });
});

describe("possuiPapelReguladorNoClientDaApi", () => {
  it("reconhece somente REGULADOR nas roles do client pre-hospitalar-api", () => {
    expect(possuiPapelReguladorNoClientDaApi(TOKEN_REGULADOR)).toBe(true);
    expect(possuiPapelReguladorNoClientDaApi(TOKEN_CENTRAL)).toBe(false);
    expect(possuiPapelReguladorNoClientDaApi(tokenComPapeisDaApi([]))).toBe(false);
    expect(possuiPapelReguladorNoClientDaApi("")).toBe(false);
  });
});

describe("GET /api/profissional/ocorrencias/{id} — respostas da API", () => {
  it("401 da API invalida a sessão sem expirar o cookie na resposta assíncrona", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(401, { "WWW-Authenticate": 'Bearer error="invalid_token"' });
      resposta.end();
    });
    const { cookie, identificador } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expect(cookieExpirado(resposta)).toBe(false);
    expect(resposta.headers.get("www-authenticate")).toBeNull();
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();

    const posterior = await ambiente.consultar(ID, { cookie });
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

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(403);
    expect(await resposta.json()).toEqual({
      codigo: "ACESSO_NEGADO",
      mensagem: "O perfil autenticado não tem permissão para consultar ocorrências.",
    });
    expect(ambiente.servico.obterSessao(identificador)).toBeDefined();
  });

  it("404 com OCORRENCIA_NAO_ENCONTRADA responde 404 somente com código e mensagem", async () => {
    const ambiente = await cenario((_requisicao, resposta) =>
      responderJson(
        resposta,
        404,
        {
          type: "about:blank",
          title: "Ocorrência não encontrada",
          status: 404,
          detail: "Detalhe interno",
          instance: `/api/v1/ocorrencias/${ID}`,
          codigo: "OCORRENCIA_NAO_ENCONTRADA",
        },
        "application/problem+json",
      ),
    );
    const { cookie, identificador } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(404);
    expect(await resposta.json()).toEqual({
      codigo: "OCORRENCIA_NAO_ENCONTRADA",
      mensagem: "A ocorrência não foi encontrada.",
    });
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(ambiente.servico.obterSessao(identificador)).toBeDefined();
  });

  it.each([
    ["sem corpo", undefined],
    ["com outro código", { codigo: "ERRO_INTERNO" }],
    ["com corpo inválido", "{nao-json"],
  ])("404 %s responde 502", async (_caso, corpo) => {
    const ambiente = await cenario((_requisicao, resposta) => {
      if (corpo === undefined) {
        resposta.writeHead(404);
        resposta.end();
        return;
      }
      responderJson(resposta, 404, corpo, "application/problem+json");
    });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });

  it("400 da API para identificador já validado é tratado como incompatibilidade", async () => {
    const ambiente = await cenario((_requisicao, resposta) =>
      responderJson(resposta, 400, { status: 400, campo: "id", codigo: "PARAMETRO_INVALIDO" }, "application/problem+json"),
    );
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });

  it("503 da API responde 503 sem invalidar a sessão", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(503);
      resposta.end();
    });
    const { cookie, identificador } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_INDISPONIVEL" });
    expect(ambiente.servico.obterSessao(identificador)).toBeDefined();
  });

  it.each([500, 201, 204, 409])("status %s inesperado da API responde 502", async (status) => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(status);
      resposta.end();
    });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "FALHA_DE_COMUNICACAO" });
  });

  it("não segue redirecionamentos da API", async () => {
    const ambiente = await cenario((requisicaoRecebida, resposta) => {
      if (requisicaoRecebida.caminho === "/destino") {
        responderJson(resposta, 200, DETALHE);
        return;
      }
      resposta.writeHead(302, { Location: "/destino" });
      resposta.end();
    });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(502);
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.caminho)).toEqual([`/api/v1/ocorrencias/${ID}`]);
  });

  it("falha de conexão com a API responde 502", async () => {
    const ambiente = await cenario(responderDetalhe(), { origem: await origemSemServidor() });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "FALHA_DE_COMUNICACAO" });
  });

  it("timeout da API responde 504", async () => {
    const ambiente = await cenario(() => undefined, { timeoutMs: 100 });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(504);
    expect(await resposta.json()).toMatchObject({ codigo: "TEMPO_ESGOTADO" });
  });

  it("timeout durante a leitura do corpo responde 504", async () => {
    const ambiente = await cenario(
      (_requisicao, resposta) => {
        resposta.writeHead(200, { "Content-Type": "application/json" });
        resposta.write('{"id":');
      },
      { timeoutMs: 100 },
    );
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(504);
  });

  it("resposta truncada pela API responde 502 sem expor dados parciais", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      const texto = JSON.stringify(DETALHE);
      resposta.writeHead(200, { "Content-Type": "application/json", "Content-Length": String(texto.length) });
      resposta.write(texto.slice(0, 40));
      setTimeout(() => resposta.destroy(), 10);
    });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });
    const texto = await resposta.text();

    expect(resposta.status).toBe(502);
    expect(texto).not.toContain(ID);
  });

  it("JSON incompleto entregue por completo responde 502", async () => {
    const ambiente = await cenario((_requisicao, resposta) =>
      responderJson(resposta, 200, JSON.stringify(DETALHE).slice(0, -2)),
    );
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });

  it("corpo acima do limite responde 502", async () => {
    const ambiente = await cenario(responderDetalhe({ ...DETALHE, preenchimento: "x".repeat(70 * 1024) }));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });

  it("corpo com UTF-8 inválido responde 502", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(200, { "Content-Type": "application/json" });
      resposta.end(Buffer.from([0x7b, 0xff, 0x7d]));
    });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });

  const LOCAL = DETALHE.localizacao;
  it.each([
    ["corpo nulo", null],
    ["corpo em lista", [DETALHE]],
    ["corpo textual", "texto"],
    ["id ausente", { ...DETALHE, id: undefined }],
    ["id inválido", { ...DETALHE, id: "123" }],
    ["id de outra ocorrência", { ...DETALHE, id: "1b2c3d4e-5f60-4a1b-8c2d-3e4f5a6b7c8d" }],
    ["status ausente", { ...DETALHE, status: undefined }],
    ["status desconhecido", { ...DETALHE, status: "ENCERRADA" }],
    ["status em minúsculas", { ...DETALHE, status: "recebida" }],
    ["registradaEm ausente", { ...DETALHE, registradaEm: undefined }],
    ["registradaEm inválido", { ...DETALHE, registradaEm: "2026-02-30T10:00:00Z" }],
    ["registradaEm numérico", { ...DETALHE, registradaEm: 1_700_000_000 }],
    ["descricao ausente", { ...DETALHE, descricao: undefined }],
    ["descricao nula", { ...DETALHE, descricao: null }],
    ["descricao vazia", { ...DETALHE, descricao: "" }],
    ["descricao somente com espaços", { ...DETALHE, descricao: "   " }],
    ["descricao numérica", { ...DETALHE, descricao: 1 }],
    ["descricao acima de 4000 pontos de código", { ...DETALHE, descricao: "a".repeat(4001) }],
    ["descricao com NUL", { ...DETALHE, descricao: "texto\u0000" }],
    ["telefone ausente", { ...DETALHE, telefoneContato: undefined }],
    ["telefone sem +", { ...DETALHE, telefoneContato: "5500000000000" }],
    ["telefone iniciado em zero", { ...DETALHE, telefoneContato: "+0500000000000" }],
    ["telefone longo", { ...DETALHE, telefoneContato: "+1234567890123456" }],
    ["telefone curto", { ...DETALHE, telefoneContato: "+1" }],
    ["telefone com espaço", { ...DETALHE, telefoneContato: "+55 0000000000" }],
    ["telefone com quebra final", { ...DETALHE, telefoneContato: "+5500000000000\n" }],
    ["telefone numérico", { ...DETALHE, telefoneContato: 5500000000000 }],
    ["localizacao ausente", { ...DETALHE, localizacao: undefined }],
    ["localizacao nula", { ...DETALHE, localizacao: null }],
    ["localizacao em lista", { ...DETALHE, localizacao: [LOCAL] }],
    ["latitude omitida", { ...DETALHE, localizacao: { longitude: LOCAL.longitude, enderecoInformado: LOCAL.enderecoInformado } }],
    ["longitude omitida", { ...DETALHE, localizacao: { latitude: LOCAL.latitude, enderecoInformado: LOCAL.enderecoInformado } }],
    ["endereço omitido", { ...DETALHE, localizacao: { latitude: LOCAL.latitude, longitude: LOCAL.longitude } }],
    ["latitude textual", { ...DETALHE, localizacao: { ...LOCAL, latitude: "-23.5" } }],
    ["latitude acima de 90", { ...DETALHE, localizacao: { ...LOCAL, latitude: 90.0001 } }],
    ["latitude abaixo de -90", { ...DETALHE, localizacao: { ...LOCAL, latitude: -90.0001 } }],
    ["longitude acima de 180", { ...DETALHE, localizacao: { ...LOCAL, longitude: 180.0001 } }],
    ["longitude abaixo de -180", { ...DETALHE, localizacao: { ...LOCAL, longitude: -180.0001 } }],
    ["somente latitude", { ...DETALHE, localizacao: { ...LOCAL, longitude: null } }],
    ["somente longitude", { ...DETALHE, localizacao: { ...LOCAL, latitude: null } }],
    ["sem coordenadas nem endereço", { ...DETALHE, localizacao: { latitude: null, longitude: null, enderecoInformado: null } }],
    ["endereço vazio", { ...DETALHE, localizacao: { ...LOCAL, enderecoInformado: "" } }],
    ["endereço somente com espaços", { ...DETALHE, localizacao: { ...LOCAL, enderecoInformado: "  " } }],
    ["endereço acima de 500 pontos de código", { ...DETALHE, localizacao: { ...LOCAL, enderecoInformado: "a".repeat(501) } }],
    ["endereço numérico", { ...DETALHE, localizacao: { ...LOCAL, enderecoInformado: 100 } }],
    ["endereço com NUL", { ...DETALHE, localizacao: { ...LOCAL, enderecoInformado: "Rua\u0000" } }],
  ])("contrato inesperado da API (%s) responde 502", async (_caso, corpo) => {
    const ambiente = await cenario(responderDetalhe(corpo));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });

  it("latitude em notação exponencial fora do intervalo responde 502", async () => {
    const ambiente = await cenario((_requisicao, resposta) => {
      resposta.writeHead(200, { "Content-Type": "application/json" });
      resposta.end(JSON.stringify(DETALHE).replace('"latitude":-23.55052', '"latitude":1e400'));
    });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(502);
  });
});

describe("GET /api/profissional/ocorrencias/{id} — configuração e renovação", () => {
  it("BACKEND_API_ORIGIN ausente responde 503 sem renovar tokens", async () => {
    const ambiente = await cenario(responderDetalhe(), { origem: null });
    const { cookie } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "CONSULTA_NAO_CONFIGURADA" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
  });

  it.each(["javascript:alert(1)", "ftp://api.invalid", "nao-e-url"])(
    "BACKEND_API_ORIGIN inválida (%s) responde 503 sem consultar",
    async (origem) => {
      const ambiente = await cenario(responderDetalhe(), { origem });
      const { cookie } = ambiente.criarSessao();

      const resposta = await ambiente.consultar(ID, { cookie });

      expect(resposta.status).toBe(503);
      expect(ambiente.upstream.requisicoes).toHaveLength(0);
    },
  );

  it("usa somente a origem configurada, descartando caminho da variável", async () => {
    const upstream = await subir(responderDetalhe());
    const ambiente = await cenario(responderDetalhe(), { origem: `${upstream.origem}/outro/caminho?x=1` });
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(200);
    expect(upstream.requisicoes.map((recebida) => recebida.caminho)).toEqual([`/api/v1/ocorrencias/${ID}`]);
  });

  it("consulta com o access token renovado quando o atual está prestes a expirar", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao({ accessToken: TOKEN_CENTRAL });
    ambiente.avancar(CINCO_MINUTOS - 30_000);

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(200);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.provedor.requisicoesToken[0]?.corpo.get("refresh_token")).toBe(REFRESH_ATUAL);
    expect(ambiente.upstream.requisicoes[0]?.headers.authorization).toBe(`Bearer ${TOKEN_REGULADOR}`);
  });

  it("invalid_grant na renovação responde 401, encerra a sessão e não consulta a API", async () => {
    const ambiente = await cenario(responderDetalhe(), {
      provedor: {
        respostaToken: () =>
          new Response(JSON.stringify({ error: "invalid_grant" }), {
            status: 400,
            headers: { "content-type": "application/json" },
          }),
      },
    });
    const { cookie, identificador } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(401);
    expect(cookieExpirado(resposta)).toBe(false);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("resultado indeterminado da renovação responde 503, invalida a sessão e não consulta a API", async () => {
    const ambiente = await cenario(responderDetalhe(), {
      provedor: { respostaToken: () => new Response("falha", { status: 500 }) },
    });
    const { cookie, identificador } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("descoberta indisponível responde 503 sem encerrar a sessão nem usar token expirado", async () => {
    const ambiente = await cenario(responderDetalhe(), { descobertaIndisponivel: true });
    const { cookie, identificador } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expect(ambiente.servico.obterSessao(identificador)).toBeDefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("configuração OIDC ausente durante a renovação responde 503", async () => {
    const ambiente = await cenario(responderDetalhe(), {
      obterConfiguracao: () => {
        throw new Error("configuração ausente");
      },
    });
    const { cookie } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("falha inesperada na leitura dos parâmetros responde 500 sanitizado", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();
    const request = new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias/${ID}`, { headers: comVinculo({ cookie }) });

    const resposta = await ambiente.detalhe(request, { params: Promise.reject(new Error("detalhe interno")) });

    expect(resposta.status).toBe(500);
    expect(await resposta.json()).toEqual({ codigo: "ERRO_INTERNO", mensagem: "Não foi possível processar a requisição." });
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });
});

describe("GET /api/profissional/ocorrencias/{id} — concorrência com a listagem e com o logout", () => {
  const PAGINA = {
    itens: [{ id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM }],
    page: 0,
    size: 20,
    totalElementos: 1,
    totalPaginas: 1,
  };

  const responderPorCaminho: ComportamentoUpstream = (requisicao, resposta) =>
    responderJson(resposta, 200, requisicao.caminho.startsWith(`/api/v1/ocorrencias/`) ? DETALHE : PAGINA);

  function requisicaoListagem(cookie: string): Request {
    return new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias`, { headers: comVinculo({ cookie }) });
  }

  it("detalhe e listagem simultâneos da mesma sessão compartilham uma única renovação", async () => {
    let liberar!: (resposta: Response) => void;
    const ambiente = await cenario(responderPorCaminho, {
      provedor: {
        respostaToken: () =>
          new Promise<Response>((resolver) => {
            liberar = resolver;
          }),
      },
    });
    const { cookie, identificador } = ambiente.criarSessao({ accessToken: TOKEN_CENTRAL });
    ambiente.avancar(CINCO_MINUTOS);

    const detalhe = ambiente.consultar(ID, { cookie });
    await vi.waitFor(() => expect(ambiente.provedor.requisicoesToken).toHaveLength(1));
    const listagem = ambiente.listagem(requisicaoListagem(cookie));
    const outroDetalhe = ambiente.consultar(ID, { cookie });
    liberar(tokensRenovados(TOKEN_REGULADOR));
    const respostas = await Promise.all([detalhe, listagem, outroDetalhe]);

    expect(respostas.map((resposta) => resposta.status)).toEqual([200, 200, 200]);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.headers.authorization)).toEqual([
      `Bearer ${TOKEN_REGULADOR}`,
      `Bearer ${TOKEN_REGULADOR}`,
      `Bearer ${TOKEN_REGULADOR}`,
    ]);
    expect((await corpoDe(respostas[0] as Response)).podeAvaliar).toBe(true);
    expect(await (respostas[1] as Response).json()).toEqual(PAGINA);
    expect(ambiente.servico.obterSessao(identificador)?.accessToken).toBe(TOKEN_REGULADOR);
  });

  it("logout durante a renovação descarta as credenciais e responde 401 sem consultar a API", async () => {
    let liberar!: (resposta: Response) => void;
    const ambiente = await cenario(responderPorCaminho, {
      provedor: {
        respostaToken: () =>
          new Promise<Response>((resolver) => {
            liberar = resolver;
          }),
      },
    });
    const { cookie, identificador } = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const pendente = ambiente.consultar(ID, { cookie });
    await vi.waitFor(() => expect(ambiente.provedor.requisicoesToken).toHaveLength(1));
    ambiente.servico.invalidarSessao(identificador);
    liberar(tokensRenovados(TOKEN_REGULADOR));
    const resposta = await pendente;

    expect(resposta.status).toBe(401);
    expect(cookieExpirado(resposta)).toBe(false);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("resposta tardia de sessão substituída não expira o cookie nem afeta a nova sessão", async () => {
    let liberar!: (resposta: Response) => void;
    const ambiente = await cenario(responderPorCaminho, {
      provedor: {
        respostaToken: () =>
          new Promise<Response>((resolver) => {
            liberar = resolver;
          }),
      },
    });
    const antiga = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS);

    const pendente = ambiente.consultar(ID, { cookie: antiga.cookie });
    await vi.waitFor(() => expect(ambiente.provedor.requisicoesToken).toHaveLength(1));
    ambiente.servico.invalidarSessao(antiga.identificador);
    const nova = ambiente.criarSessao({ accessToken: TOKEN_CENTRAL });
    liberar(tokensRenovados(TOKEN_REGULADOR));
    const respostaAntiga = await pendente;

    expect(respostaAntiga.status).toBe(401);
    expect(respostaAntiga.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(antiga.identificador)).toBeUndefined();
    expect(ambiente.servico.obterSessao(nova.identificador)?.accessToken).toBe(TOKEN_CENTRAL);

    const respostaNova = await ambiente.consultar(ID, { cookie: nova.cookie });
    expect(respostaNova.status).toBe(200);
    expect((await corpoDe(respostaNova)).podeAvaliar).toBe(false);
    expect(ambiente.upstream.requisicoes.map((recebida) => recebida.headers.authorization)).toEqual([`Bearer ${TOKEN_CENTRAL}`]);
  });

  it("consulta cuja resposta chega após o logout não expõe os dados", async () => {
    let liberarApi!: () => void;
    const ambiente = await cenario((_requisicao, resposta) => {
      liberarApi = () => responderJson(resposta, 200, DETALHE);
    });
    const { cookie, identificador } = ambiente.criarSessao();

    const pendente = ambiente.consultar(ID, { cookie });
    await vi.waitFor(() => expect(ambiente.upstream.requisicoes).toHaveLength(1));
    ambiente.servico.invalidarSessao(identificador);
    liberarApi();
    const resposta = await pendente;

    expect(resposta.status).toBe(401);
    expect(await resposta.text()).not.toContain(DETALHE.descricao);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    const posterior = await ambiente.consultar(ID, { cookie });
    expect(posterior.status).toBe(401);
    expect(ambiente.upstream.requisicoes).toHaveLength(1);
  });
});

describe("GET /api/profissional/ocorrencias/{id} — avaliação registrada", () => {
  const CABECALHO = "x-incluir-avaliacao";
  const AVALIADA_EM = "2026-10-20T16:30:00.654321Z";
  const OBSERVACOES = "Observações sintéticas com acentuação: ação, coração.\nSegunda linha <b>não interpretada</b> 𝄞";
  const AVALIADA = { ...DETALHE, status: "AVALIADA" };

  function responderAvaliada(avaliacao: unknown, base: Record<string, unknown> = AVALIADA): ComportamentoUpstream {
    return responderDetalhe({ ...base, avaliacao });
  }

  it("encaminha somente o cabeçalho fixo aprovado quando o navegador solicita a avaliação", async () => {
    const ambiente = await cenario(responderAvaliada({ observacoes: OBSERVACOES, avaliadaEm: AVALIADA_EM }));
    const { cookie } = ambiente.criarSessao();

    await ambiente.consultar(ID, { cookie, [CABECALHO]: "true" });

    expect(ambiente.upstream.requisicoes).toHaveLength(1);
    expect(ambiente.upstream.requisicoes[0]?.headers[CABECALHO]).toBe("true");
    expect(ambiente.upstream.requisicoes[0]?.headers.authorization).toBe(`Bearer ${TOKEN_REGULADOR}`);
  });

  it.each(["TRUE", "True", "false", "1", "", "true, true", "true,true", " yes"])(
    "não encaminha o cabeçalho nem projeta avaliação para o valor [%s]",
    async (valor) => {
      const ambiente = await cenario(responderAvaliada({ observacoes: OBSERVACOES, avaliadaEm: AVALIADA_EM }));
      const { cookie } = ambiente.criarSessao();

      const resposta = await ambiente.consultar(ID, { cookie, [CABECALHO]: valor });

      expect(resposta.status).toBe(200);
      expect(ambiente.upstream.requisicoes[0]?.headers[CABECALHO]).toBeUndefined();
      expect((await corpoDe(resposta)).ocorrencia).toEqual(AVALIADA);
    },
  );

  it("não encaminha o cabeçalho quando o navegador não o envia", async () => {
    const ambiente = await cenario(responderAvaliada({ observacoes: OBSERVACOES, avaliadaEm: AVALIADA_EM }));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie });

    expect(ambiente.upstream.requisicoes[0]?.headers[CABECALHO]).toBeUndefined();
    expect((await corpoDe(resposta)).ocorrencia).toEqual(AVALIADA);
  });

  it.each([
    ["REGULADOR", TOKEN_REGULADOR],
    ["CENTRAL", TOKEN_CENTRAL],
  ])("projeta somente observações e instante para %s sem conceder capacidade de avaliar", async (_papel, token) => {
    const ambiente = await cenario(
      responderAvaliada({
        observacoes: OBSERVACOES,
        avaliadaEm: AVALIADA_EM,
        avaliadorIssuer: "issuer-confidencial",
        avaliadorSubject: "sub-confidencial",
      }),
    );
    const { cookie } = ambiente.criarSessao({ accessToken: token });

    const resposta = await ambiente.consultar(ID, { cookie, [CABECALHO]: "true" });
    const texto = await resposta.text();

    expect(resposta.status).toBe(200);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(JSON.parse(texto)).toEqual({
      ocorrencia: { ...AVALIADA, avaliacao: { observacoes: OBSERVACOES, avaliadaEm: AVALIADA_EM } },
      podeAvaliar: false,
    });
    expect(texto).not.toContain("confidencial");
  });

  it("aceita observações com exatamente 4.000 pontos de código suplementares", async () => {
    const observacoes = "𝄞".repeat(4000);
    const ambiente = await cenario(responderAvaliada({ observacoes, avaliadaEm: AVALIADA_EM }));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie, [CABECALHO]: "true" });

    expect(resposta.status).toBe(200);
    expect((await corpoDe(resposta)).ocorrencia).toMatchObject({ avaliacao: { observacoes } });
  });

  it("aceita API anterior que não devolve o campo de avaliação", async () => {
    const ambiente = await cenario(responderDetalhe(AVALIADA));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie, [CABECALHO]: "true" });

    expect(resposta.status).toBe(200);
    expect(await corpoDe(resposta)).toEqual({ ocorrencia: AVALIADA, podeAvaliar: false });
  });

  it("ocorrência RECEBIDA sem avaliação permanece sem o campo", async () => {
    const ambiente = await cenario();
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie, [CABECALHO]: "true" });

    expect(resposta.status).toBe(200);
    expect(await corpoDe(resposta)).toEqual({ ocorrencia: DETALHE, podeAvaliar: true });
  });

  it.each([
    ["avaliação nula", null],
    ["avaliação textual", "Observações"],
    ["avaliação em lista", [{ observacoes: OBSERVACOES, avaliadaEm: AVALIADA_EM }]],
    ["observações ausentes", { avaliadaEm: AVALIADA_EM }],
    ["observações vazias", { observacoes: "", avaliadaEm: AVALIADA_EM }],
    ["observações não textuais", { observacoes: 10, avaliadaEm: AVALIADA_EM }],
    ["observações com NUL", { observacoes: "a\u0000b", avaliadaEm: AVALIADA_EM }],
    ["observações com surrogate alto isolado", { observacoes: "a\ud834b", avaliadaEm: AVALIADA_EM }],
    ["observações com surrogate baixo isolado", { observacoes: "a\udd1eb", avaliadaEm: AVALIADA_EM }],
    ["observações acima de 4.000 pontos de código", { observacoes: "𝄞".repeat(4001), avaliadaEm: AVALIADA_EM }],
    ["instante ausente", { observacoes: OBSERVACOES }],
    ["instante sem fuso UTC", { observacoes: OBSERVACOES, avaliadaEm: "2026-10-20T16:30:00" }],
    ["instante inexistente", { observacoes: OBSERVACOES, avaliadaEm: "2026-02-30T16:30:00Z" }],
  ])("responde 502 RESPOSTA_INVALIDA para %s", async (_caso, avaliacao) => {
    const ambiente = await cenario(responderAvaliada(avaliacao));
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie, [CABECALHO]: "true" });

    expect(resposta.status).toBe(502);
    expect(await resposta.json()).toMatchObject({ codigo: "RESPOSTA_INVALIDA" });
  });

  it("não propaga avaliação inconsistente com ocorrência RECEBIDA", async () => {
    const ambiente = await cenario(
      responderAvaliada({ observacoes: OBSERVACOES, avaliadaEm: AVALIADA_EM }, DETALHE),
    );
    const { cookie } = ambiente.criarSessao();

    const resposta = await ambiente.consultar(ID, { cookie, [CABECALHO]: "true" });
    const texto = await resposta.text();

    expect(resposta.status).toBe(502);
    expect(texto).not.toContain("Observações sintéticas");
  });
});
