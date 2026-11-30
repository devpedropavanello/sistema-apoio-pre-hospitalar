import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { AreaProfissional } from "../src/features/profissional/area-profissional";
import { nomeDoCartao, padraoDoCartao } from "./helpers/cartao-ocorrencia";

vi.mock("../src/features/profissional/perfil-navegador", () => ({
  garantirMarcadorPerfil: vi.fn(async () => ({ tipo: "preparado" })),
}));

const SESSAO = "GET /api/profissional/auth/sessao";
const CSRF = "GET /api/profissional/auth/csrf";
const LOGOUT = "POST /api/profissional/auth/logout";
const ocorrencias = (pagina: number) => `GET /api/profissional/ocorrencias?page=${pagina}&size=20`;
const detalhe = (id: string) => `GET /api/profissional/ocorrencias/${id}`;
const avaliacao = (id: string) => `POST /api/profissional/ocorrencias/${id}/avaliacao`;

const TOKEN_CSRF = "csrf-token-secreto-da-interface";
const ID_A = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const ID_B = "0b0e1f62-6b0a-4f4e-8a3c-1d2e3f4a5b6c";
const ITEM_A = { id: ID_A, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" };
const ITEM_B = { id: ID_B, status: "RECEBIDA", registradaEm: "2026-10-19T03:04:05Z" };
const DESCRICAO_A = "Descrição sintética apresentada à sessão A.";
const RASCUNHO_A = "Observação em edição na sessão A";

class Adiada {
  readonly promessa: Promise<Response>;
  resolver!: (resposta: Response) => void;
  rejeitar!: (erro: unknown) => void;

  constructor() {
    this.promessa = new Promise<Response>((resolver, rejeitar) => {
      this.resolver = resolver;
      this.rejeitar = rejeitar;
    });
  }
}

type Entrega = Response | Error | Adiada;

const fetchMock = vi.fn<typeof fetch>();
const filas = new Map<string, Entrega[]>();
const chamadas: { chave: string; init: RequestInit }[] = [];
const inesperadas: string[] = [];

function chaveDe(entrada: RequestInfo | URL, init: RequestInit | undefined): string {
  const url = new URL(String(entrada), "https://painel.exemplo.test");
  return `${init?.method ?? "GET"} ${url.pathname}${url.search}`;
}

function programar(chave: string, ...entregas: Entrega[]): void {
  filas.set(chave, [...(filas.get(chave) ?? []), ...entregas]);
}

function adiar(chave: string): Adiada {
  const adiada = new Adiada();
  programar(chave, adiada);
  return adiada;
}

function quantas(chave: string): number {
  return chamadas.filter((chamada) => chamada.chave === chave).length;
}

function sinalDa(chave: string): AbortSignal | null | undefined {
  return chamadas.findLast((chamada) => chamada.chave === chave)?.init.signal;
}

function json(status: number, corpo: unknown): Response {
  return new Response(JSON.stringify(corpo), { status, headers: { "Content-Type": "application/json" } });
}

const sessaoAtiva = (vinculo: string = TOKEN_CSRF) => json(200, { autenticado: true, csrfToken: vinculo });
const sessaoAusente = () => json(401, { autenticado: false, codigo: "SESSAO_AUSENTE", mensagem: "x" });
const csrf = () => json(200, { csrfToken: TOKEN_CSRF });

function pagina(itens: unknown[]): Response {
  return json(200, { itens, page: 0, size: 20, totalElementos: itens.length, totalPaginas: 1 });
}

function detalheRecebida(id: string, descricao = DESCRICAO_A): Response {
  return json(200, {
    ocorrencia: {
      id,
      status: "RECEBIDA",
      registradaEm: "2026-10-20T15:00:00.123456Z",
      descricao,
      telefoneContato: "+5500000000000",
      localizacao: { latitude: 0, longitude: 0, enderecoInformado: null },
    },
    podeAvaliar: true,
  });
}

const confirmacao = (id: string) => json(200, { id, status: "AVALIADA", avaliadaEm: "2026-11-14T15:00:00.123456Z" });

async function resolver(adiada: Adiada, resposta: Response): Promise<void> {
  await act(async () => {
    adiada.resolver(resposta);
  });
}

function definirVisibilidade(estado: DocumentVisibilityState): void {
  Object.defineProperty(document, "visibilityState", { configurable: true, get: () => estado });
}

async function aguardarListagem(): Promise<void> {
  await screen.findByRole("heading", { level: 2, name: "Ocorrências" });
  await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));
}

async function renderizarAutenticado(itens: unknown[] = [ITEM_A, ITEM_B]) {
  programar(SESSAO, sessaoAtiva());
  programar(CSRF, csrf());
  programar(ocorrencias(0), pagina(itens));
  const resultado = render(<AreaProfissional />);
  await aguardarListagem();
  return resultado;
}

function botaoDetalhe(id: string): HTMLButtonElement {
  return screen.getByRole("button", { name: padraoDoCartao(id) });
}

async function abrirDetalhe(id: string, resposta: Entrega = detalheRecebida(id)): Promise<void> {
  programar(detalhe(id), resposta);
  await userEvent.click(botaoDetalhe(id));
  await waitFor(() => expect(screen.getByTestId("detalhe-ocorrencia").getAttribute("aria-busy")).toBe("false"));
}

function campo(): HTMLTextAreaElement {
  return screen.getByLabelText("Observações") as HTMLTextAreaElement;
}

async function prepararRascunho(): Promise<void> {
  await renderizarAutenticado();
  await abrirDetalhe(ID_A);
  fireEvent.change(campo(), { target: { value: RASCUNHO_A } });
}

async function prepararRevisao(): Promise<void> {
  await prepararRascunho();
  await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));
}

function recuperarFoco(): void {
  act(() => {
    window.dispatchEvent(new Event("focus"));
  });
}

function avisoDaSessao(): HTMLElement {
  return screen.getByTestId("aviso-sessao");
}

function expectSemConteudoDaSessaoAnterior(): void {
  expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
  expect(screen.queryByLabelText("Observações")).toBeNull();
  expect(screen.queryByRole("button", { name: "Revisar avaliação" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Confirmar avaliação" })).toBeNull();
  expect(document.body.textContent).not.toContain(RASCUNHO_A);
  expect(document.body.textContent).not.toContain(DESCRICAO_A);
}

beforeEach(() => {
  filas.clear();
  chamadas.length = 0;
  inesperadas.length = 0;
  fetchMock.mockReset();
  fetchMock.mockImplementation((entrada, init) => {
    const chave = chaveDe(entrada, init);
    chamadas.push({ chave, init: init ?? {} });
    const proxima = filas.get(chave)?.shift();
    if (proxima === undefined) {
      inesperadas.push(chave);
      return new Promise<Response>(() => undefined);
    }
    if (proxima instanceof Adiada) {
      return proxima.promessa;
    }
    return proxima instanceof Error ? Promise.reject(proxima) : Promise.resolve(proxima);
  });
  vi.stubGlobal("fetch", fetchMock);
  vi.spyOn(HTMLFormElement.prototype, "submit").mockImplementation(() => undefined);
  definirVisibilidade("visible");
});

afterEach(() => {
  cleanup();
  expect(inesperadas).toEqual([]);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("revalidação sem continuidade comprovada da sessão", () => {
  it("logout em outra aba seguido de outro usuário (200 indistinguível) descarta detalhe, rascunho e capacidade e reconsulta a listagem", async () => {
    await prepararRascunho();
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina([ITEM_B]));

    recuperarFoco();

    await screen.findByRole("button", { name: nomeDoCartao(ID_B) });
    expectSemConteudoDaSessaoAnterior();
    expect(screen.queryByText(ID_A)).toBeNull();
    expect(screen.getByRole("heading", { level: 2, name: "Sessão profissional ativa" })).toBeTruthy();
    expect(quantas(SESSAO)).toBe(2);
    expect(quantas(ocorrencias(0))).toBe(2);
  });

  it("enquanto a revalidação está pendente, o conteúdo profissional anterior não fica disponível e nada é consultado", async () => {
    await prepararRevisao();
    const pendente = adiar(SESSAO);

    recuperarFoco();

    expectSemConteudoDaSessaoAnterior();
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
    expect(screen.queryByText(/^\d+ ocorrências?$/)).toBeNull();
    expect(screen.queryByRole("button", { name: "Atualizar lista" })).toBeNull();
    expect(screen.getAllByRole("main")).toHaveLength(1);
    expect(screen.getAllByRole("heading", { level: 1 }).map((titulo) => titulo.textContent)).toEqual(["Central de Regulação"]);
    expect(quantas(ocorrencias(0))).toBe(1);
    expect(screen.getByRole("button", { name: "Encerrar sessão" })).toBeTruthy();

    programar(ocorrencias(0), pagina([ITEM_A]));
    await resolver(pendente, sessaoAtiva());
    await aguardarListagem();
    expectSemConteudoDaSessaoAnterior();
  });

  it("move o foco ao título persistente da central quando o elemento focado é removido pela invalidação", async () => {
    await prepararRascunho();
    campo().focus();
    const pendente = adiar(SESSAO);

    recuperarFoco();

    const titulo = screen.getByRole("heading", { level: 1, name: "Central de Regulação" });
    expect(document.activeElement).toBe(titulo);
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();

    programar(ocorrencias(0), pagina([ITEM_A, ITEM_B]));
    await resolver(pendente, sessaoAtiva());
    await aguardarListagem();

    expect(screen.getByRole("heading", { level: 1, name: "Central de Regulação" })).toBe(titulo);
    expect(document.activeElement).toBe(titulo);
  });

  it("retomada legítima da mesma sessão também descarta o rascunho (perda conservadora) e reabre o detalhe vazio", async () => {
    await prepararRascunho();
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina([ITEM_A, ITEM_B]));

    recuperarFoco();
    await aguardarListagem();
    expectSemConteudoDaSessaoAnterior();

    await abrirDetalhe(ID_A, detalheRecebida(ID_A, "Descrição consultada na sessão vigente."));
    expect(campo().value).toBe("");
    expect(screen.getByText("Descrição consultada na sessão vigente.")).toBeTruthy();
    expect(quantas(detalhe(ID_A))).toBe(2);
  });

  it("observações antigas não são enviadas sob a nova sessão", async () => {
    await prepararRevisao();
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina([ITEM_A]));

    recuperarFoco();
    await aguardarListagem();
    await abrirDetalhe(ID_A);
    await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));

    expect(screen.getByText("As observações são obrigatórias.")).toBeTruthy();
    expect(quantas(SESSAO)).toBe(2);
    expect(quantas(avaliacao(ID_A))).toBe(0);
  });

  it("falha de comunicação na revalidação mantém a sessão apresentada, descarta conteúdo e vínculo e só reconsulta após verificação explícita", async () => {
    await prepararRascunho();
    const pendente = adiar(SESSAO);

    recuperarFoco();
    await act(async () => {
      pendente.rejeitar(new TypeError("Failed to fetch"));
    });
    const verificar = await screen.findByRole("button", { name: "Verificar novamente" });

    expect(screen.getByRole("heading", { level: 2, name: "Sessão profissional ativa" })).toBeTruthy();
    expect(avisoDaSessao().textContent).toContain("Não foi possível verificar a sessão atual.");
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();
    expectSemConteudoDaSessaoAnterior();
    expect(quantas(ocorrencias(0))).toBe(1);

    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina([ITEM_A]));
    await userEvent.click(verificar);
    await aguardarListagem();

    expectSemConteudoDaSessaoAnterior();
    expect(quantas(ocorrencias(0))).toBe(2);
  });

  it("restauração do cache de navegação (pageshow persistido) também invalida o conteúdo anterior", async () => {
    await prepararRascunho();
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina([ITEM_B]));

    act(() => {
      window.dispatchEvent(new PageTransitionEvent("pageshow", { persisted: true }));
    });

    await screen.findByRole("button", { name: nomeDoCartao(ID_B) });
    expectSemConteudoDaSessaoAnterior();
  });
});

describe("respostas da sessão anterior após a invalidação", () => {
  it("detalhe tardio não restaura conteúdo e sua requisição é abortada", async () => {
    await renderizarAutenticado();
    const tardio = adiar(detalhe(ID_A));
    await userEvent.click(botaoDetalhe(ID_A));
    const sinal = sinalDa(detalhe(ID_A));
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina([ITEM_B]));

    recuperarFoco();
    await screen.findByRole("button", { name: nomeDoCartao(ID_B) });
    await resolver(tardio, detalheRecebida(ID_A, "Dado tardio da sessão anterior"));

    expect(sinal?.aborted).toBe(true);
    expect(document.body.textContent).not.toContain("Dado tardio da sessão anterior");
    expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
  });

  it("listagem pendente durante a revalidação é abortada e sua resposta tardia é descartada", async () => {
    await renderizarAutenticado([ITEM_A]);
    const tardia = adiar(ocorrencias(0));
    await userEvent.click(screen.getByRole("button", { name: "Atualizar lista" }));
    const sinal = sinalDa(ocorrencias(0));
    const sessao = adiar(SESSAO);

    recuperarFoco();
    programar(ocorrencias(0), pagina([ITEM_B]));
    await resolver(sessao, sessaoAtiva());
    await screen.findByRole("button", { name: nomeDoCartao(ID_B) });
    await resolver(tardia, pagina([ITEM_A]));

    expect(sinal?.aborted).toBe(true);
    expect(screen.queryByText(ID_A)).toBeNull();
    expect(screen.getByText(ID_B)).toBeTruthy();
  });
});

describe("avaliação em andamento durante a revalidação", () => {
  it("não usa o resultado, descarta as observações, não repete o POST e informa resultado não confirmado", async () => {
    await prepararRevisao();
    const post = adiar(avaliacao(ID_A));
    await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));
    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));
    const sinal = sinalDa(avaliacao(ID_A));
    const sessao = adiar(SESSAO);

    recuperarFoco();

    expect(avisoDaSessao().textContent).toMatch(/não foi confirmado/i);
    expect(avisoDaSessao().textContent).toMatch(/pode ter sido registrada/i);
    expect(avisoDaSessao().textContent).not.toMatch(/não foi registrada|cancelad|desfeit/i);
    expectSemConteudoDaSessaoAnterior();

    programar(ocorrencias(0), pagina([ITEM_A]));
    await resolver(sessao, sessaoAtiva());
    await aguardarListagem();
    await resolver(post, confirmacao(ID_A));

    expect(sinal?.aborted).toBe(true);
    expect(document.body.textContent).not.toMatch(/Avaliação registrada/);
    expect(avisoDaSessao().textContent).toMatch(/não foi confirmado/i);
    expectSemConteudoDaSessaoAnterior();
    expect(quantas(avaliacao(ID_A))).toBe(1);
    expect(quantas(SESSAO)).toBe(2);
    expect(quantas(detalhe(ID_A))).toBe(1);
  });

  it("sessão ausente na revalidação com POST pendente informa o encerramento e o resultado não confirmado", async () => {
    await prepararRevisao();
    const post = adiar(avaliacao(ID_A));
    await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));
    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));
    programar(SESSAO, sessaoAusente());

    recuperarFoco();
    await screen.findByRole("button", { name: "Acessar o sistema" });
    await resolver(post, confirmacao(ID_A));

    expect(avisoDaSessao().textContent).toMatch(/não está mais ativa/i);
    expect(avisoDaSessao().textContent).toMatch(/não foi confirmado/i);
    expect(document.body.textContent).not.toMatch(/Avaliação registrada/);
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();
    expectSemConteudoDaSessaoAnterior();
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("um envio descartado por outra mudança de geração não produz aviso falso em revalidação posterior", async () => {
    await prepararRevisao();
    adiar(avaliacao(ID_A));
    await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));
    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));
    programar(LOGOUT, json(403, { codigo: "CSRF_INVALIDO", mensagem: "x" }));
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina([ITEM_A]));
    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));
    await aguardarListagem();
    expect(avisoDaSessao().textContent).toMatch(/recusado pela validação de segurança/i);
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina([ITEM_A]));

    recuperarFoco();
    await aguardarListagem();

    expect(avisoDaSessao().textContent).toMatch(/recusado pela validação de segurança/i);
    expect(avisoDaSessao().textContent).not.toMatch(/não foi confirmado/i);
  });

  it("um envio já concluído antes da revalidação não gera aviso de resultado não confirmado", async () => {
    await prepararRevisao();
    programar(avaliacao(ID_A), json(403, { codigo: "CSRF_INVALIDO", mensagem: "x" }));
    await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));
    await waitFor(() => expect(screen.getByTestId("aviso-detalhe").textContent).toMatch(/validação de segurança/i));
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina([ITEM_A]));

    recuperarFoco();
    await aguardarListagem();

    expect(avisoDaSessao().textContent).toBe("");
    expectSemConteudoDaSessaoAnterior();
  });
});

describe("fluxos preservados", () => {
  it("logout local durante a revalidação pendente continua disponível e descarta a verificação tardia", async () => {
    await prepararRascunho();
    const tardia = adiar(SESSAO);
    recuperarFoco();
    programar(LOGOUT, new Response(null, { status: 204 }));
    programar(SESSAO, sessaoAusente());

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));
    await screen.findByRole("button", { name: "Acessar o sistema" });
    await resolver(tardia, sessaoAtiva());

    expect(screen.getByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(new Headers(chamadas.find((chamada) => chamada.chave === LOGOUT)?.init.headers).get("x-csrf-token")).toBe(TOKEN_CSRF);
    expect(avisoDaSessao().textContent).toMatch(/A sessão que você solicitou encerrar foi encerrada\./);
    expect(avisoDaSessao().textContent).toMatch(/Não há sessão profissional utilizável neste perfil\./);
    expectSemConteudoDaSessaoAnterior();
  });

  it("revalidação na área não autenticada não consulta dados profissionais antes da confirmação", async () => {
    programar(SESSAO, sessaoAusente());
    render(<AreaProfissional />);
    await screen.findByRole("button", { name: "Acessar o sistema" });
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina([ITEM_B]));

    recuperarFoco();

    await screen.findByRole("button", { name: nomeDoCartao(ID_B) });
    expect(quantas(ocorrencias(0))).toBe(1);
  });

  it("a invalidação não expõe token CSRF nem usa armazenamento do navegador", async () => {
    const definir = vi.spyOn(Storage.prototype, "setItem");
    await prepararRevisao();
    adiar(avaliacao(ID_A));
    await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));
    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina([ITEM_A]));

    recuperarFoco();
    await aguardarListagem();

    expect(document.documentElement.outerHTML).not.toContain(TOKEN_CSRF);
    expect(definir).not.toHaveBeenCalled();
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
    expect(document.cookie).toBe("");
  });
});
