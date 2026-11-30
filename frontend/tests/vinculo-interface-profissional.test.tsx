import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { AreaProfissional } from "../src/features/profissional/area-profissional";

const marcador = vi.hoisted(() => ({ resultado: { tipo: "preparado" } as { tipo: string } }));

vi.mock("../src/features/profissional/perfil-navegador", () => ({
  garantirMarcadorPerfil: vi.fn(async () => marcador.resultado),
}));

const SESSAO = "GET /api/profissional/auth/sessao";
const CSRF = "GET /api/profissional/auth/csrf";
const PREPARO = "GET /api/profissional/auth/csrf?finalidade=login";
const LOGOUT = "POST /api/profissional/auth/logout";
const LISTA = "GET /api/profissional/ocorrencias?page=0&size=20";

const VINCULO_A = "vinculo-sintetico-sessao-a";
const VINCULO_B = "vinculo-sintetico-sessao-b";
const ID_A = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const ID_B = "0b0e1f62-6b0a-4f4e-8a3c-1d2e3f4a5b6c";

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

function vinculosEnviados(chave: string): (string | null)[] {
  return chamadas.filter((chamada) => chamada.chave === chave).map((chamada) => new Headers(chamada.init.headers).get("x-csrf-token"));
}

function json(status: number, corpo: unknown): Response {
  return new Response(JSON.stringify(corpo), { status, headers: { "Content-Type": "application/json" } });
}

const sessao = (vinculo: string) => json(200, { autenticado: true, csrfToken: vinculo });
const ausente = () => json(401, { autenticado: false, codigo: "SESSAO_AUSENTE", mensagem: "x" });
const pagina = (id: string) =>
  json(200, { itens: [{ id, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00Z" }], page: 0, size: 20, totalElementos: 1, totalPaginas: 1 });

function aviso(): HTMLElement {
  return screen.getByTestId("aviso-sessao");
}

async function entregar(adiada: Adiada, resposta: Response): Promise<void> {
  await act(async () => {
    adiada.resolver(resposta);
  });
}

async function renderizarComSessao(vinculo = VINCULO_A, id = ID_A) {
  programar(SESSAO, sessao(vinculo));
  programar(LISTA, pagina(id));
  render(<AreaProfissional />);
  await screen.findByRole("heading", { level: 2, name: "Ocorrências" });
  await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));
}

function definirVisibilidade(estado: DocumentVisibilityState): void {
  Object.defineProperty(document, "visibilityState", { configurable: true, get: () => estado });
}

let submissoes = 0;

beforeEach(() => {
  filas.clear();
  chamadas.length = 0;
  submissoes = 0;
  marcador.resultado = { tipo: "preparado" };
  fetchMock.mockReset();
  fetchMock.mockImplementation((entrada, init) => {
    const chave = chaveDe(entrada, init);
    chamadas.push({ chave, init: init ?? {} });
    const proxima = filas.get(chave)?.shift();
    if (proxima === undefined) {
      return new Promise<Response>(() => undefined);
    }
    if (proxima instanceof Adiada) {
      return proxima.promessa;
    }
    return proxima instanceof Error ? Promise.reject(proxima) : Promise.resolve(proxima);
  });
  vi.stubGlobal("fetch", fetchMock);
  vi.spyOn(HTMLFormElement.prototype, "submit").mockImplementation(() => {
    submissoes += 1;
  });
  definirVisibilidade("visible");
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe("R1-01/R1-03 — preparação do vínculo pela área profissional", () => {
  it("prepara sessão e vínculo com uma única resposta de /auth/sessao, sem consultar /auth/csrf", async () => {
    await renderizarComSessao();

    expect(quantas(SESSAO)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
    expect(vinculosEnviados(LISTA)).toEqual([VINCULO_A]);
    expect(vinculosEnviados(SESSAO)).toEqual([null]);
  });

  it("falha da preparação não habilita operações e oferece recuperação explícita", async () => {
    programar(SESSAO, json(500, {}));
    render(<AreaProfissional />);

    const botao = await screen.findByRole("button", { name: "Verificar novamente" });
    expect(quantas(LISTA)).toBe(0);
    expect(screen.queryByRole("button", { name: /Encerrar sessão/ })).toBeNull();

    programar(SESSAO, sessao(VINCULO_A));
    programar(LISTA, pagina(ID_A));
    await userEvent.click(botao);

    await screen.findByRole("heading", { level: 2, name: "Ocorrências" });
    await waitFor(() => expect(vinculosEnviados(LISTA)).toEqual([VINCULO_A]));
  });

  it("vínculo recusado pela listagem suspende o conteúdo e prepara uma nova geração pela /auth/sessao", async () => {
    programar(SESSAO, sessao(VINCULO_A));
    programar(LISTA, json(403, { codigo: "VINCULO_SESSAO_INVALIDO", mensagem: "x" }));
    programar(SESSAO, sessao(VINCULO_B));
    programar(LISTA, pagina(ID_B));
    render(<AreaProfissional />);

    await waitFor(() => expect(vinculosEnviados(LISTA)).toEqual([VINCULO_A, VINCULO_B]));
    expect(screen.queryByText(/não tem permissão/)).toBeNull();
    expect(quantas(CSRF)).toBe(0);
  });

  it("falha da preparação durante a retomada descarta o vínculo e oferece Verificar novamente no portal", async () => {
    await renderizarComSessao();
    programar(SESSAO, new TypeError("rede"));

    await act(async () => {
      fireEvent.focus(window);
    });

    await screen.findByRole("button", { name: "Verificar novamente" });
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();
    expect(aviso().textContent).toContain("Não foi possível verificar a sessão atual.");
  });

  it("resposta antiga da listagem não é aplicada à nova geração mesmo quando o aborto não é respeitado", async () => {
    vi.spyOn(AbortController.prototype, "abort").mockImplementation(() => undefined);
    programar(SESSAO, sessao(VINCULO_A));
    const antiga = adiar(LISTA);
    render(<AreaProfissional />);
    await waitFor(() => expect(quantas(LISTA)).toBe(1));

    programar(SESSAO, sessao(VINCULO_B));
    programar(LISTA, pagina(ID_B));
    await act(async () => {
      fireEvent.focus(window);
    });
    await waitFor(() => expect(vinculosEnviados(LISTA)).toEqual([VINCULO_A, VINCULO_B]));
    await screen.findByText(ID_B, { exact: false });
    await entregar(antiga, pagina(ID_A));

    expect(screen.queryByText(ID_A, { exact: false })).toBeNull();
  });
});

describe("R1-02 — revalidação após o logout", () => {
  async function sair(): Promise<Adiada> {
    const logout = adiar(LOGOUT);
    await userEvent.click(screen.getByRole("button", { name: /Encerrar sessão/ }));
    return logout;
  }

  it("204 com outra sessão ativa no perfil: confirma o encerramento solicitado e apresenta a sessão corrente", async () => {
    await renderizarComSessao();
    const logout = await sair();
    programar(SESSAO, sessao(VINCULO_B));
    programar(LISTA, pagina(ID_B));

    await entregar(logout, new Response(null, { status: 204 }));

    await waitFor(() => expect(aviso().textContent).toContain("A sessão que você solicitou encerrar foi encerrada."));
    expect(aviso().textContent).toContain("Há uma sessão profissional ativa neste perfil.");
    expect(aviso().textContent).not.toMatch(/todas as sessões/i);
    await waitFor(() => expect(vinculosEnviados(LISTA)).toEqual([VINCULO_A, VINCULO_B]));
    expect(vinculosEnviados(LOGOUT)).toEqual([VINCULO_A]);
    expect(vinculosEnviados(SESSAO)).toEqual([null, null]);
    expect(quantas(CSRF)).toBe(0);
  });

  it("204 seguido de 401 apresenta a entrada profissional e informa a ausência de sessão utilizável", async () => {
    await renderizarComSessao();
    const logout = await sair();
    programar(SESSAO, ausente());

    await entregar(logout, new Response(null, { status: 204 }));

    await screen.findByRole("button", { name: "Acessar o sistema" });
    expect(aviso().textContent).toContain("A sessão que você solicitou encerrar foi encerrada.");
    expect(aviso().textContent).toContain("Não há sessão profissional utilizável neste perfil.");
    expect(quantas(LOGOUT)).toBe(1);
  });

  it("204 seguido de falha de rede preserva a confirmação e informa que a sessão atual não foi verificada, sem novo POST", async () => {
    await renderizarComSessao();
    const logout = await sair();
    programar(SESSAO, new TypeError("rede"));

    await entregar(logout, new Response(null, { status: 204 }));

    await screen.findByRole("button", { name: "Verificar novamente" });
    expect(aviso().textContent).toContain("A sessão que você solicitou encerrar foi encerrada.");
    expect(aviso().textContent).toContain("Não foi possível verificar a sessão atual.");
    expect(quantas(LOGOUT)).toBe(1);
  });

  it("durante a revalidação pendente, o logout explícito usa somente o vínculo da última sessão apresentada", async () => {
    await renderizarComSessao();
    const retomada = adiar(SESSAO);
    await act(async () => {
      fireEvent.focus(window);
    });
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();

    const logout = await sair();
    programar(SESSAO, ausente());
    await entregar(logout, new Response(null, { status: 204 }));
    await entregar(retomada, sessao(VINCULO_B));

    await screen.findByRole("button", { name: "Acessar o sistema" });
    expect(vinculosEnviados(LOGOUT)).toEqual([VINCULO_A]);
    expect(vinculosEnviados(LISTA)).toEqual([VINCULO_A]);
  });
});

describe("R1-03 — preparação do login", () => {
  it.each([
    ["indisponivel", /recursos necessários/],
    ["invalido", /Não foi possível preparar este navegador/],
    ["falha", /Não foi possível preparar este navegador/],
  ])("marcador %s: não consulta o BFF nem submete o login", async (tipo, mensagem) => {
    programar(SESSAO, ausente());
    render(<AreaProfissional />);
    const botao = await screen.findByRole("button", { name: "Acessar o sistema" });
    marcador.resultado = { tipo };

    await userEvent.click(botao);

    await waitFor(() => expect(aviso().textContent).toMatch(mensagem));
    expect(quantas(PREPARO)).toBe(0);
    expect(quantas(CSRF)).toBe(0);
    expect(submissoes).toBe(0);
  });

  it("falha persistente da preparação explícita não submete; nova ação explícita recupera", async () => {
    programar(SESSAO, ausente());
    render(<AreaProfissional />);
    const botao = await screen.findByRole("button", { name: "Acessar o sistema" });
    programar(PREPARO, json(500, {}));

    await userEvent.click(botao);
    await waitFor(() => expect(aviso().textContent).toContain("Não foi possível preparar o acesso."));
    expect(submissoes).toBe(0);

    programar(PREPARO, json(200, { csrfToken: "contexto-sintetico" }));
    await userEvent.click(screen.getByRole("button", { name: "Acessar o sistema" }));

    await waitFor(() => expect(submissoes).toBe(1));
    expect(quantas(PREPARO)).toBe(2);
    expect(quantas(CSRF)).toBe(0);
  });
});
