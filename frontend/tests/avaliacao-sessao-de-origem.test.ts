// @vitest-environment jsdom

import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createElement } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { AreaProfissional } from "../src/features/profissional/area-profissional";
import { criarRenovadorTokens } from "../src/lib/autenticacao/renovacao";
import { criarAvaliacaoOcorrenciaProfissionalHandler } from "../src/lib/ocorrencias/avaliacao-profissional-handler";
import { criarConsultaOcorrenciasProfissionalHandler } from "../src/lib/ocorrencias/consulta-profissional-handler";
import { criarDetalheOcorrenciaProfissionalHandler } from "../src/lib/ocorrencias/detalhe-profissional-handler";
import { criarAmbiente, type AmbienteAutenticacao } from "./helpers/ambiente-autenticacao";
import { nomeDoCartao } from "./helpers/cartao-ocorrencia";
import { CONFIGURACAO, ORIGEM_PUBLICA } from "./helpers/provedor-oidc-falso";
import { criarSessaoDeTeste } from "./helpers/sessao-de-teste";

const ORIGEM_API = "https://api-sintetica.exemplo.test";
const ID = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const AVALIADA_EM = "2026-11-14T15:00:00.123456Z";
const OBSERVACOES_A = "Observação sintética preparada pela sessão A.";
const CINCO_MINUTOS = 300_000;
const ROTA_AVALIACAO = `POST /api/profissional/ocorrencias/${ID}/avaliacao`;
const ROTA_CSRF = "GET /api/profissional/auth/csrf";
const ROTA_LISTAGEM = "GET /api/profissional/ocorrencias";
const ROTA_SESSAO = "GET /api/profissional/auth/sessao";

type ChamadaBff = { chave: string; csrf: string | null; status?: number; codigo?: unknown };

type ChamadaApi = { metodo: string; caminho: string; autorizacao: string | null; corpo: string | undefined };

const fetchMock = vi.fn<typeof fetch>();
const chamadasBff: ChamadaBff[] = [];
const chamadasApi: ChamadaApi[] = [];
const inesperadas: string[] = [];
let cookieAtual: string | undefined;
let statusApi: "RECEBIDA" | "AVALIADA" = "RECEBIDA";
let ambiente: AmbienteAutenticacao;
let rotear: (request: Request, caminho: string, metodo: string) => Promise<Response> | undefined;

function accessToken(assunto: string, papeis: string[], versao = "inicial"): string {
  const payload = Buffer.from(
    JSON.stringify({ sub: assunto, versao, resource_access: { "pre-hospitalar-api": { roles: papeis } } }),
  ).toString("base64url");
  return `cabecalho-sintetico.${payload}.assinatura-sintetica`;
}

function json(status: number, corpo: unknown): Response {
  return new Response(JSON.stringify(corpo), { status, headers: { "content-type": "application/json" } });
}

function responderApi(url: URL, init: RequestInit | undefined): Response {
  const metodo = init?.method ?? "GET";
  chamadasApi.push({
    metodo,
    caminho: url.pathname,
    autorizacao: new Headers(init?.headers).get("authorization"),
    corpo: typeof init?.body === "string" ? init.body : undefined,
  });
  if (metodo === "GET" && url.pathname === "/api/v1/ocorrencias") {
    return json(200, {
      itens: [{ id: ID, status: statusApi, registradaEm: "2026-10-20T15:00:00.123456Z" }],
      page: 0,
      size: 20,
      totalElementos: 1,
      totalPaginas: 1,
    });
  }
  if (metodo === "GET" && url.pathname === `/api/v1/ocorrencias/${ID}`) {
    return json(200, {
      id: ID,
      status: statusApi,
      registradaEm: "2026-10-20T15:00:00.123456Z",
      descricao: "Descrição sintética de teste.",
      telefoneContato: "+5500000000000",
      localizacao: { latitude: null, longitude: null, enderecoInformado: "Rua Fictícia, 100" },
    });
  }
  if (metodo === "POST" && url.pathname === `/api/v1/ocorrencias/${ID}/avaliacao`) {
    statusApi = "AVALIADA";
    return json(200, { id: ID, status: "AVALIADA", avaliadaEm: AVALIADA_EM });
  }
  inesperadas.push(`API ${metodo} ${url.pathname}`);
  return json(500, {});
}

async function responderBff(url: URL, init: RequestInit | undefined): Promise<Response> {
  const metodo = init?.method ?? "GET";
  const headers = new Headers(init?.headers);
  if (cookieAtual !== undefined) {
    headers.set("cookie", cookieAtual);
  }
  if (metodo !== "GET") {
    headers.set("origin", ORIGEM_PUBLICA);
  }
  const chamada: ChamadaBff = { chave: `${metodo} ${url.pathname}`, csrf: headers.get("x-csrf-token") };
  chamadasBff.push(chamada);
  const request = new Request(url, { method: metodo, headers, body: metodo === "GET" ? undefined : init?.body });
  const resposta = await rotear(request, url.pathname, metodo);
  if (resposta === undefined) {
    inesperadas.push(chamada.chave);
    return new Promise<Response>(() => undefined);
  }
  chamada.status = resposta.status;
  if (resposta.status >= 400) {
    chamada.codigo = ((await resposta.clone().json()) as { codigo?: unknown }).codigo;
  }
  return resposta;
}

function criarSessao(assunto: string, papeis: string[] = ["REGULADOR"], marcador?: string) {
  return criarSessaoDeTeste(
    ambiente.servico,
    {
      assunto,
      nivelAutenticacao: 2,
      accessToken: accessToken(assunto, papeis),
      accessTokenExpiraEm: ambiente.relogio() + CINCO_MINUTOS,
      refreshToken: `refresh-sintetico-${assunto}`,
    },
    marcador,
  );
}

function avisoDetalhe(): HTMLElement {
  return screen.getByTestId("aviso-detalhe");
}

function statusNoDetalhe(): string | null {
  const dt = within(screen.getByTestId("detalhe-ocorrencia")).getByText("Status", { selector: "dt" });
  return dt.nextElementSibling?.textContent ?? null;
}

async function aguardarListagem(): Promise<void> {
  await screen.findByRole("heading", { level: 2, name: "Ocorrências" });
  await screen.findByRole("button", { name: nomeDoCartao(ID) });
}

async function abrirDetalhe(): Promise<void> {
  await userEvent.click(screen.getByRole("button", { name: nomeDoCartao(ID) }));
  await waitFor(() => expect(screen.getByTestId("detalhe-ocorrencia").getAttribute("aria-busy")).toBe("false"));
}

async function revisar(texto: string): Promise<void> {
  fireEvent.change(screen.getByLabelText("Observações"), { target: { value: texto } });
  await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));
}

async function confirmar(): Promise<void> {
  await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));
}

async function aguardarOciosidade(): Promise<void> {
  await act(async () => {
    await new Promise((resolver) => setTimeout(resolver, 50));
  });
}

function postsNaApi(): ChamadaApi[] {
  return chamadasApi.filter((chamada) => chamada.metodo === "POST");
}

function prepararBff(opcoesProvedor: Parameters<typeof criarAmbiente>[0] = {}): void {
  ambiente = criarAmbiente(opcoesProvedor);
  const dependencias = {
    servico: ambiente.servico,
    renovador: criarRenovadorTokens({
      servico: ambiente.servico,
      obterConfiguracao: () => CONFIGURACAO,
      obterProvedor: () => ambiente.provedor.provedor,
      relogio: ambiente.relogio,
    }),
    obterOrigem: () => ORIGEM_API,
    timeoutMs: 2000,
  };
  const listagem = criarConsultaOcorrenciasProfissionalHandler(dependencias);
  const detalhe = criarDetalheOcorrenciaProfissionalHandler(dependencias);
  const avaliacao = criarAvaliacaoOcorrenciaProfissionalHandler({ ...dependencias, obterConfiguracao: () => CONFIGURACAO });
  rotear = (request, caminho, metodo) => {
    if (metodo === "GET" && caminho === "/api/profissional/auth/sessao") {
      return ambiente.handlers.sessao(request);
    }
    if (metodo === "GET" && caminho === "/api/profissional/auth/csrf") {
      return ambiente.handlers.csrf(request);
    }
    if (metodo === "GET" && caminho === "/api/profissional/ocorrencias") {
      return listagem(request);
    }
    const ocorrencia = /^\/api\/profissional\/ocorrencias\/([^/]+)(\/avaliacao)?$/.exec(caminho);
    if (ocorrencia !== null) {
      const contexto = { params: Promise.resolve({ id: decodeURIComponent(ocorrencia[1] ?? "") }) };
      if (metodo === "GET" && ocorrencia[2] === undefined) {
        return detalhe(request, contexto);
      }
      if (metodo === "POST" && ocorrencia[2] !== undefined) {
        return avaliacao(request, contexto);
      }
    }
    return undefined;
  };
}

beforeEach(() => {
  chamadasBff.length = 0;
  chamadasApi.length = 0;
  inesperadas.length = 0;
  cookieAtual = undefined;
  statusApi = "RECEBIDA";
  prepararBff();
  fetchMock.mockReset();
  fetchMock.mockImplementation((entrada, init) => {
    const url = new URL(String(entrada), ORIGEM_PUBLICA);
    return url.origin === ORIGEM_API ? Promise.resolve(responderApi(url, init)) : responderBff(url, init);
  });
  vi.stubGlobal("fetch", fetchMock);
  Object.defineProperty(document, "visibilityState", { configurable: true, get: () => "visible" });
});

afterEach(() => {
  cleanup();
  expect(inesperadas).toEqual([]);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("avaliação vinculada à sessão de origem, com os handlers reais do BFF", () => {
  it("observações preparadas sob A não são encaminhadas com a sessão B, mesmo sem eventos de revalidação", async () => {
    const sessaoA = criarSessao("profissional-sintetico-a");
    cookieAtual = sessaoA.cookie;
    render(createElement(AreaProfissional));
    await aguardarListagem();
    await abrirDetalhe();
    await revisar(OBSERVACOES_A);

    const sessaoB = criarSessao("profissional-sintetico-b", ["REGULADOR"], sessaoA.marcador);
    expect(ambiente.servico.obterSessao(sessaoA.identificador)).toBeUndefined();
    cookieAtual = sessaoB.cookie;
    const inicioDoEnvio = chamadasBff.length;
    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/validação de segurança/i));
    await aguardarOciosidade();
    const posteriores = chamadasBff.slice(inicioDoEnvio);
    expect(posteriores.map((chamada) => chamada.chave)).toEqual([ROTA_AVALIACAO]);
    expect(posteriores[0]?.csrf).toBe(sessaoA.csrfToken);
    expect(posteriores[0]?.status).toBe(403);
    expect(posteriores[0]?.codigo).toBe("CSRF_INVALIDO");
    expect(postsNaApi()).toEqual([]);
    expect(chamadasApi.some((chamada) => chamada.corpo?.includes(OBSERVACOES_A) === true)).toBe(false);
    expect(document.body.textContent).not.toMatch(/Avaliação registrada/);
    expect(statusNoDetalhe()).toMatch(/Recebida/);
    expect(ambiente.servico.obterSessao(sessaoB.identificador)?.csrfToken).toBe(sessaoB.csrfToken);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
  });

  it("uma nova confirmação depois da rejeição continua usando o vínculo de A e não obtém o CSRF de B", async () => {
    const sessaoA = criarSessao("profissional-sintetico-a");
    cookieAtual = sessaoA.cookie;
    render(createElement(AreaProfissional));
    await aguardarListagem();
    await abrirDetalhe();
    await revisar(OBSERVACOES_A);
    const sessaoB = criarSessao("profissional-sintetico-b", ["REGULADOR"], sessaoA.marcador);
    cookieAtual = sessaoB.cookie;
    const inicioDoEnvio = chamadasBff.length;
    await confirmar();
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/validação de segurança/i));

    await confirmar();
    await waitFor(() => expect(chamadasBff.slice(inicioDoEnvio)).toHaveLength(2));
    await aguardarOciosidade();

    const posteriores = chamadasBff.slice(inicioDoEnvio);
    expect(posteriores.map((chamada) => chamada.chave)).toEqual([ROTA_AVALIACAO, ROTA_AVALIACAO]);
    expect(posteriores.map((chamada) => chamada.csrf)).toEqual([sessaoA.csrfToken, sessaoA.csrfToken]);
    expect(posteriores.map((chamada) => chamada.status)).toEqual([403, 403]);
    expect(chamadasBff.filter((chamada) => chamada.chave === ROTA_CSRF)).toHaveLength(0);
    expect(postsNaApi()).toEqual([]);
    expect(document.body.textContent).not.toMatch(/Avaliação registrada/);
  });

  it("troca para B depois do vínculo e antes de abrir o detalhe: a leitura com o vínculo de A é rejeitada antes da API e a interface prepara a geração de B", async () => {
    const sessaoA = criarSessao("profissional-sintetico-a");
    cookieAtual = sessaoA.cookie;
    render(createElement(AreaProfissional));
    await aguardarListagem();
    const apiAntes = chamadasApi.length;

    const sessaoB = criarSessao("profissional-sintetico-b", ["REGULADOR"], sessaoA.marcador);
    cookieAtual = sessaoB.cookie;
    const inicio = chamadasBff.length;
    await userEvent.click(screen.getByRole("button", { name: nomeDoCartao(ID) }));

    await waitFor(() =>
      expect(chamadasBff.slice(inicio).some((chamada) => chamada.chave === ROTA_LISTAGEM && chamada.csrf === sessaoB.csrfToken)).toBe(true),
    );
    await aguardarListagem();
    await aguardarOciosidade();
    const posteriores = chamadasBff.slice(inicio);
    const detalhe = posteriores.find((chamada) => chamada.chave === `GET /api/profissional/ocorrencias/${ID}`);
    expect(detalhe?.csrf).toBe(sessaoA.csrfToken);
    expect(detalhe?.status).toBe(403);
    expect(detalhe?.codigo).toBe("VINCULO_SESSAO_INVALIDO");
    expect(chamadasApi.slice(apiAntes).filter((chamada) => chamada.caminho === `/api/v1/ocorrencias/${ID}`)).toEqual([]);
    expect(chamadasApi.slice(apiAntes).map((chamada) => chamada.autorizacao)).toEqual([
      `Bearer ${accessToken("profissional-sintetico-b", ["REGULADOR"])}`,
    ]);
    expect(chamadasBff.filter((chamada) => chamada.chave === ROTA_CSRF)).toHaveLength(0);
    expect(postsNaApi()).toEqual([]);
    expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
  });

  it("sessão estável: obtém o vínculo de /auth/sessao antes da listagem, confirma a avaliação com o Bearer da própria sessão e sem nova obtenção", async () => {
    const sessaoA = criarSessao("profissional-sintetico-a");
    cookieAtual = sessaoA.cookie;
    render(createElement(AreaProfissional));
    await aguardarListagem();
    await abrirDetalhe();
    await revisar(OBSERVACOES_A);
    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada.*registrada em 14\/11\/2026, 12:00:00 \(Brasília\)/));
    const chaves = chamadasBff.map((chamada) => chamada.chave);
    expect(chaves.filter((chave) => chave === ROTA_CSRF)).toHaveLength(0);
    expect(chaves.filter((chave) => chave === ROTA_SESSAO)).toHaveLength(1);
    expect(chaves.indexOf(ROTA_SESSAO)).toBeLessThan(chaves.indexOf(ROTA_LISTAGEM));
    expect(chamadasBff.find((chamada) => chamada.chave === ROTA_LISTAGEM)?.csrf).toBe(sessaoA.csrfToken);
    expect(chamadasBff.find((chamada) => chamada.chave === ROTA_AVALIACAO)?.csrf).toBe(sessaoA.csrfToken);
    expect(postsNaApi()).toEqual([
      {
        metodo: "POST",
        caminho: `/api/v1/ocorrencias/${ID}/avaliacao`,
        autorizacao: `Bearer ${accessToken("profissional-sintetico-a", ["REGULADOR"])}`,
        corpo: JSON.stringify({ observacoes: OBSERVACOES_A }),
      },
    ]);
  });

  it("a renovação do access token entre o vínculo e a confirmação preserva o CSRF da sessão", async () => {
    const renovado = accessToken("profissional-sintetico-a", ["REGULADOR"], "renovado");
    prepararBff({
      respostaToken: () =>
        json(200, { access_token: renovado, token_type: "Bearer", expires_in: 300, refresh_token: "refresh-rotacionado" }),
    });
    const sessaoA = criarSessao("profissional-sintetico-a");
    cookieAtual = sessaoA.cookie;
    render(createElement(AreaProfissional));
    await aguardarListagem();

    ambiente.avancar(CINCO_MINUTOS);
    await abrirDetalhe();
    await revisar(OBSERVACOES_A);
    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada/));
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.servico.obterSessao(sessaoA.identificador)?.csrfToken).toBe(sessaoA.csrfToken);
    expect(chamadasBff.find((chamada) => chamada.chave === ROTA_AVALIACAO)?.csrf).toBe(sessaoA.csrfToken);
    expect(postsNaApi().map((chamada) => chamada.autorizacao)).toEqual([`Bearer ${renovado}`]);
  });

  it("perfil CENTRAL não recebe a capacidade de avaliar", async () => {
    const central = criarSessao("profissional-sintetico-central", ["CENTRAL"]);
    cookieAtual = central.cookie;
    render(createElement(AreaProfissional));
    await aguardarListagem();
    await abrirDetalhe();

    expect(screen.queryByLabelText("Observações")).toBeNull();
    expect(screen.queryByRole("button", { name: "Confirmar avaliação" })).toBeNull();
    expect(postsNaApi()).toEqual([]);
  });
});
