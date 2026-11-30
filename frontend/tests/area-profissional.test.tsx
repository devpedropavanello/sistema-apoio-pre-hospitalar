import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { StrictMode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { AreaProfissional } from "../src/features/profissional/area-profissional";
import { abreviacaoVisivel, nomeDoCartao } from "./helpers/cartao-ocorrencia";

vi.mock("../src/features/profissional/perfil-navegador", () => ({
  garantirMarcadorPerfil: vi.fn(async () => ({ tipo: "preparado" })),
}));


const SESSAO = "GET /api/profissional/auth/sessao";
const CSRF = "GET /api/profissional/auth/csrf";
const PREPARO = "GET /api/profissional/auth/csrf?finalidade=login";
const LOGOUT = "POST /api/profissional/auth/logout";
const LOGIN = "POST /api/profissional/auth/login";
const ocorrencias = (pagina: number) => `GET /api/profissional/ocorrencias?page=${pagina}&size=20`;

const TOKEN_CSRF = "csrf-token-secreto-da-interface";
const ID_A = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const ID_B = "0b0e1f62-6b0a-4f4e-8a3c-1d2e3f4a5b6c";
const ITEM_A = { id: ID_A, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" };
const ITEM_B = { id: ID_B, status: "RECEBIDA", registradaEm: "2026-10-19T03:04:05Z" };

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

function json(status: number, corpo: unknown): Response {
  return new Response(JSON.stringify(corpo), { status, headers: { "Content-Type": "application/json" } });
}

const sessaoAtiva = (vinculo: string = TOKEN_CSRF) => json(200, { autenticado: true, csrfToken: vinculo });
const sessaoAusente = () => json(401, { autenticado: false, codigo: "SESSAO_AUSENTE", mensagem: "x" });
const csrf = () => json(200, { csrfToken: TOKEN_CSRF });

function pagina(page: number, itens: unknown[], totalElementos: number): Response {
  return json(200, { itens, page, size: 20, totalElementos, totalPaginas: Math.ceil(totalElementos / 20) });
}

function erro(status: number, codigo: string): Response {
  return json(status, { codigo, mensagem: "mensagem do servidor que não deve aparecer" });
}

async function resolver(adiada: Adiada, resposta: Response): Promise<void> {
  await act(async () => {
    adiada.resolver(resposta);
  });
}

function titulo(nome: string): HTMLElement {
  return screen.getByRole("heading", { level: 2, name: nome });
}

function listaDeOcorrencias(): HTMLElement {
  return screen.getByRole("list", { name: /^Ocorrências da página/ });
}

function avisoDaSessao(): HTMLElement {
  return screen.getByTestId("aviso-sessao");
}

async function renderizarAutenticado(primeira: Entrega = pagina(0, [ITEM_A], 1)) {
  programar(SESSAO, sessaoAtiva());
  programar(ocorrencias(0), primeira);
  const resultado = render(<AreaProfissional />);
  await screen.findByRole("heading", { level: 2, name: "Ocorrências" });
  await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));
  return resultado;
}

async function renderizarAnonimo() {
  programar(SESSAO, sessaoAusente());
  const resultado = render(<AreaProfissional />);
  await screen.findByRole("button", { name: "Acessar o sistema" });
  return resultado;
}

function definirVisibilidade(estado: DocumentVisibilityState): void {
  Object.defineProperty(document, "visibilityState", { configurable: true, get: () => estado });
}

let submissoes: HTMLFormElement[] = [];
let camposSubmetidos: [string, FormDataEntryValue][][] = [];

beforeEach(() => {
  filas.clear();
  chamadas.length = 0;
  inesperadas.length = 0;
  submissoes = [];
  camposSubmetidos = [];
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
  vi.spyOn(HTMLFormElement.prototype, "submit").mockImplementation(function (this: HTMLFormElement) {
    submissoes.push(this);
    camposSubmetidos.push([...new FormData(this).entries()]);
  });
  definirVisibilidade("visible");
});

afterEach(() => {
  cleanup();
  expect(inesperadas).toEqual([]);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("estado da sessão na entrada", () => {
  it("anuncia o carregamento enquanto verifica a sessão", async () => {
    const pendente = adiar(SESSAO);
    render(<AreaProfissional />);

    const secao = titulo("Verificando a sessão").closest("section");
    expect(secao?.getAttribute("aria-busy")).toBe("true");

    await resolver(pendente, sessaoAusente());
    expect(screen.getByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
  });

  it("sem sessão (401) apresenta o acesso por formulário nativo, sem token no documento", async () => {
    await renderizarAnonimo();

    const formulario = screen.getByRole("button", { name: "Acessar o sistema" }).closest("form");
    expect(formulario?.getAttribute("action")).toBe("/api/profissional/auth/login");
    expect(formulario?.getAttribute("method")).toBe("post");
    expect(formulario?.enctype).toBe("application/x-www-form-urlencoded");
    const campo = formulario?.querySelector<HTMLInputElement>('input[name="csrfToken"]');
    expect(campo?.type).toBe("hidden");
    expect(campo?.value).toBe("");
    expect(quantas(CSRF)).toBe(0);
    expect(quantas(PREPARO)).toBe(0);
  });

  it("com sessão (200) apresenta a sessão ativa e consulta a primeira página", async () => {
    await renderizarAutenticado();

    expect(titulo("Sessão profissional ativa")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Encerrar sessão" })).toBeTruthy();
    expect(quantas(ocorrencias(0))).toBe(1);
  });

  it.each([
    ["503", () => erro(503, "PROVEDOR_INDISPONIVEL")],
    ["500", () => erro(500, "ERRO_INTERNO")],
    ["falha de rede", () => new TypeError("Failed to fetch")],
    ["JSON incompatível", () => json(200, { autenticado: "talvez" })],
  ])("resultado %s deixa a sessão indeterminada, sem afirmar encerramento, e permite verificar de novo", async (_caso, entrega) => {
    programar(SESSAO, entrega());
    render(<AreaProfissional />);

    expect(await screen.findByRole("heading", { level: 2, name: "Estado da sessão indeterminado" })).toBeTruthy();
    expect(document.body.textContent).not.toMatch(/sessão encerrada/i);
    expect(screen.queryByRole("button", { name: "Acessar o sistema" })).toBeNull();

    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina(0, [], 0));
    await userEvent.click(screen.getByRole("button", { name: "Verificar novamente" }));

    expect(await screen.findByRole("heading", { level: 2, name: "Sessão profissional ativa" })).toBeTruthy();
  });
});

function fotografia(): HTMLImageElement | null {
  return document.querySelector<HTMLImageElement>('img[src*="ambulancia-entrada-profissional"]');
}

function titulosDeNivel1(): (string | null)[] {
  return screen.getAllByRole("heading", { level: 1 }).map((titulo) => titulo.textContent);
}

describe("entrada profissional", () => {
  it("durante a verificação apresenta o título de acesso e o carregamento, sem formulário nem fotografia", () => {
    adiar(SESSAO);
    render(<AreaProfissional />);

    expect(titulosDeNivel1()).toEqual(["Acesso profissional"]);
    expect(titulo("Verificando a sessão").closest("section")?.getAttribute("aria-busy")).toBe("true");
    expect(document.querySelector("form")).toBeNull();
    expect(fotografia()).toBeNull();
  });

  it("sem sessão apresenta um único formulário nativo, sem campos de credenciais, e a fotografia decorativa", async () => {
    await renderizarAnonimo();

    expect(titulosDeNivel1()).toEqual(["Acesso profissional"]);
    expect(screen.getByText("Você será redirecionado ao provedor de identidade para autenticação.")).toBeTruthy();
    const formularios = document.querySelectorAll("form");
    expect(formularios).toHaveLength(1);
    const campos = [...(formularios[0]?.querySelectorAll("input, select, textarea") ?? [])];
    expect(campos.map((campo) => [campo.getAttribute("type"), campo.getAttribute("name")])).toEqual([["hidden", "csrfToken"]]);
    expect(document.querySelector('input[type="password"], input[type="email"], input[autocomplete]')).toBeNull();
    expect(screen.queryAllByRole("textbox")).toHaveLength(0);
    expect(screen.getByRole("button", { name: "Acessar o sistema" }).getAttribute("type")).toBe("submit");
    expect(fotografia()?.getAttribute("alt")).toBe("");
  });

  it.each([
    ["Enter", "{Enter}"],
    ["Espaço", " "],
  ])("aciona o acesso pelo teclado (%s) com uma única submissão nativa", async (_tecla, sequencia) => {
    await renderizarAnonimo();
    programar(PREPARO, csrf());

    screen.getByRole("button", { name: "Acessar o sistema" }).focus();
    await userEvent.keyboard(sequencia);

    await waitFor(() => expect(submissoes).toHaveLength(1));
    expect(camposSubmetidos).toEqual([[["csrfToken", TOKEN_CSRF]]]);
  });

  it("estado indeterminado mantém o título de acesso, sem formulário, e oferece nova verificação", async () => {
    programar(SESSAO, erro(503, "PROVEDOR_INDISPONIVEL"));
    render(<AreaProfissional />);

    await screen.findByRole("heading", { level: 2, name: "Estado da sessão indeterminado" });
    expect(titulosDeNivel1()).toEqual(["Acesso profissional"]);
    expect(document.querySelector("form")).toBeNull();
    expect(screen.getByRole("button", { name: "Verificar novamente" })).toBeTruthy();
  });

  it("o encerramento oculta o portal sem carregar a fotografia e devolve o foco ao título de acesso", async () => {
    await renderizarAutenticado();
    const logoutPendente = adiar(LOGOUT);

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));

    expect(titulosDeNivel1()).toEqual(["Acesso profissional"]);
    expect(titulo("Encerrando a sessão")).toBeTruthy();
    expect(fotografia()).toBeNull();
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();

    programar(SESSAO, sessaoAusente());
    await resolver(logoutPendente, new Response(null, { status: 204 }));

    await screen.findByRole("button", { name: "Acessar o sistema" });
    expect(document.activeElement).toBe(screen.getByRole("heading", { level: 1, name: "Acesso profissional" }));
  });

  it("a mudança de largura preserva a instância do formulário e não inicia chamadas às APIs profissionais", async () => {
    await renderizarAnonimo();
    const formulario = document.querySelector("form");
    const chamadasAntes = chamadas.length;

    act(() => {
      window.innerWidth = 320;
      window.dispatchEvent(new Event("resize"));
      window.innerWidth = 1586;
      window.dispatchEvent(new Event("resize"));
    });

    expect(document.querySelector("form")).toBe(formulario);
    expect(chamadas).toHaveLength(chamadasAntes);
  });
});

describe("login por navegação nativa", () => {
  it("prepara o perfil, obtém o CSRF pela preparação explícita de login e submete o formulário nativo uma única vez", async () => {
    await renderizarAnonimo();
    programar(PREPARO, csrf());

    await userEvent.click(screen.getByRole("button", { name: "Acessar o sistema" }));

    await waitFor(() => expect(submissoes).toHaveLength(1));
    const formulario = submissoes[0];
    expect(formulario?.getAttribute("action")).toBe("/api/profissional/auth/login");
    expect(formulario?.getAttribute("method")).toBe("post");
    expect(camposSubmetidos).toEqual([[["csrfToken", TOKEN_CSRF]]]);
    expect(chamadas.map((chamada) => chamada.chave)).toEqual([SESSAO, PREPARO]);
    expect(quantas(LOGIN)).toBe(0);
    expect(screen.getByRole("button", { name: "Redirecionando…" }).getAttribute("aria-disabled")).toBe("true");
  });

  it("impede acionamentos duplicados", async () => {
    await renderizarAnonimo();
    const pendente = adiar(PREPARO);
    const usuario = userEvent.setup();

    await usuario.click(screen.getByRole("button", { name: "Acessar o sistema" }));
    await usuario.click(screen.getByRole("button", { name: "Preparando o acesso…" }));
    fireEvent.submit(screen.getByRole("button", { name: "Preparando o acesso…" }).closest("form") as HTMLFormElement);
    await resolver(pendente, csrf());

    await waitFor(() => expect(submissoes).toHaveLength(1));
    expect(quantas(PREPARO)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
  });

  it("não inicia login quando a sessão já está autenticada", async () => {
    await renderizarAnonimo();
    programar(PREPARO, erro(409, "SESSAO_JA_AUTENTICADA"));
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina(0, [ITEM_A], 1));

    await userEvent.click(screen.getByRole("button", { name: "Acessar o sistema" }));

    expect(await screen.findByRole("heading", { level: 2, name: "Sessão profissional ativa" })).toBeTruthy();
    expect(avisoDaSessao().textContent).toMatch(/já existe uma sessão profissional ativa/i);
    expect(submissoes).toHaveLength(0);
    await waitFor(() => expect(quantas(ocorrencias(0))).toBe(1));
    expect(new Headers(chamadas.find((chamada) => chamada.chave === ocorrencias(0))?.init.headers).get("x-csrf-token")).toBe(TOKEN_CSRF);
  });

  it.each([
    ["login em andamento (409)", () => erro(409, "LOGIN_EM_ANDAMENTO"), /login em andamento/i],
    ["indisponibilidade (503)", () => erro(503, "SERVICO_NAO_CONFIGURADO"), /não foi possível preparar o acesso/i],
    ["falha de rede", () => new TypeError("Failed to fetch"), /não foi possível preparar o acesso/i],
    ["perfil não preparado (409)", () => erro(409, "PERFIL_NAO_PREPARADO"), /não foi possível preparar este navegador/i],
  ])("informa %s ao obter o CSRF e permite nova tentativa", async (_caso, entrega, mensagem) => {
    await renderizarAnonimo();
    programar(PREPARO, entrega());

    await userEvent.click(screen.getByRole("button", { name: "Acessar o sistema" }));

    await waitFor(() => expect(avisoDaSessao().textContent).toMatch(mensagem));
    expect(submissoes).toHaveLength(0);
    expect(screen.getByRole("button", { name: "Acessar o sistema" }).getAttribute("aria-disabled")).toBe("false");
  });

  it("não submete quando a preparação aponta sessão autenticada que não pode ser confirmada", async () => {
    await renderizarAnonimo();
    programar(PREPARO, erro(409, "SESSAO_JA_AUTENTICADA"));
    programar(SESSAO, erro(503, "PROVEDOR_INDISPONIVEL"));

    await userEvent.click(screen.getByRole("button", { name: "Acessar o sistema" }));

    await waitFor(() => expect(avisoDaSessao().textContent).toMatch(/não foi possível confirmar o estado da sessão/i));
    expect(submissoes).toHaveLength(0);
  });

  it("descarta a preparação do login quando a interface é desmontada", async () => {
    const { unmount } = await renderizarAnonimo();
    const pendente = adiar(PREPARO);

    await userEvent.click(screen.getByRole("button", { name: "Acessar o sistema" }));
    unmount();
    await act(async () => {
      pendente.resolver(csrf());
    });

    expect(submissoes).toHaveLength(0);
    expect(quantas(SESSAO)).toBe(1);
  });
});

describe("listagem de ocorrências", () => {
  it("exibe os estados RECEBIDA e AVALIADA como texto nos cards da listagem", async () => {
    await renderizarAutenticado(pagina(0, [{ ...ITEM_B, status: "AVALIADA" }, ITEM_A], 2));

    const cartoes = within(listaDeOcorrencias()).getAllByRole("listitem");
    expect(within(cartoes[0] as HTMLElement).getByText("Avaliada")).toBeTruthy();
    expect(within(cartoes[1] as HTMLElement).getByText("Recebida")).toBeTruthy();
  });

  it("apresenta lista semântica de cards somente com id, status, data em horário de Brasília e ação de detalhe, preservando a ordem recebida", async () => {
    await renderizarAutenticado(
      pagina(0, [{ ...ITEM_B, descricao: "texto clínico sintético", telefoneContato: "+5500000000000" }, ITEM_A], 2),
    );

    const lista = listaDeOcorrencias();
    expect(lista.getAttribute("aria-label")).toBe("Ocorrências da página 1 de 1");
    const cartoes = within(lista).getAllByRole("listitem");
    expect(cartoes.map((cartao) => within(cartao).getAllByRole("button").map((botao) => botao.getAttribute("aria-current")))).toEqual([
      [null],
      [null],
    ]);
    expect(cartoes.map((cartao) => within(cartao).getByRole("button").textContent)).toEqual([
      nomeDoCartao(ID_B),
      nomeDoCartao(ID_A),
    ]);
    expect(within(lista).getAllByRole("button").map((botao) => botao.getAttribute("aria-label"))).toEqual([null, null]);
    expect(screen.getByRole("button", { name: nomeDoCartao(ID_B) })).toBeTruthy();
    expect(within(cartoes[1] as HTMLElement).getByText(ID_A)).toBeTruthy();
    expect(within(cartoes[1] as HTMLElement).getByText("Recebida")).toBeTruthy();
    expect(screen.queryByRole("searchbox")).toBeNull();
    expect(screen.queryByRole("textbox")).toBeNull();
    const instante = cartoes[1]?.querySelector("time");
    expect(instante?.getAttribute("datetime")).toBe("2026-10-20T15:00:00.123456Z");
    expect(instante?.textContent).toBe("20/10/2026, 12:00:00 (Brasília)");
    expect(document.body.textContent).not.toContain("texto clínico sintético");
    expect(document.body.textContent).not.toContain("+5500000000000");
  });

  it("pagina com Anterior e Próxima respeitando totalPaginas e numerando a partir de 1", async () => {
    await renderizarAutenticado(pagina(0, [ITEM_A], 45));
    const anterior = () => screen.getByRole("button", { name: "Anterior" });
    const proxima = () => screen.getByRole("button", { name: "Próxima" });

    expect(screen.getByText(/45 ocorrências no total · página 1 de 3/i)).toBeTruthy();
    expect(anterior().hasAttribute("disabled")).toBe(true);

    programar(ocorrencias(1), pagina(1, [ITEM_B], 45));
    await userEvent.click(proxima());
    await screen.findByRole("list", { name: /página 2 de 3/i });

    programar(ocorrencias(2), pagina(2, [ITEM_A], 45));
    await userEvent.click(proxima());
    await screen.findByRole("list", { name: /página 3 de 3/i });
    expect(proxima().hasAttribute("disabled")).toBe(true);

    programar(ocorrencias(1), pagina(1, [ITEM_B], 45));
    await userEvent.click(anterior());
    await screen.findByRole("list", { name: /página 2 de 3/i });
    expect(chamadas.filter((chamada) => chamada.chave.includes("/ocorrencias")).map((chamada) => chamada.chave)).toEqual([
      ocorrencias(0),
      ocorrencias(1),
      ocorrencias(2),
      ocorrencias(1),
    ]);
  });

  it("marca a listagem como ocupada e bloqueia os controles durante a consulta", async () => {
    await renderizarAutenticado(pagina(0, [ITEM_A], 45));
    const pendente = adiar(ocorrencias(1));

    await userEvent.click(screen.getByRole("button", { name: "Próxima" }));

    expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("true");
    for (const nome of ["Anterior", "Próxima", "Atualizar lista"]) {
      expect(screen.getByRole("button", { name: nome }).hasAttribute("disabled")).toBe(true);
    }
    await resolver(pendente, pagina(1, [ITEM_B], 45));
    expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false");
  });

  it("durante a consulta, legenda e resumo continuam descrevendo a página exibida", async () => {
    await renderizarAutenticado(pagina(0, [ITEM_A], 45));
    const pendente = adiar(ocorrencias(1));

    await userEvent.click(screen.getByRole("button", { name: "Próxima" }));

    expect(listaDeOcorrencias().getAttribute("aria-label")).toMatch(/página 1 de 3/i);
    expect(screen.getByText(ID_A)).toBeTruthy();
    await resolver(pendente, pagina(1, [ITEM_B], 45));
    expect(listaDeOcorrencias().getAttribute("aria-label")).toMatch(/página 2 de 3/i);
    expect(screen.getByText(/45 ocorrências no total · página 2 de 3/i)).toBeTruthy();
  });

  it("atualiza manualmente a página atual", async () => {
    await renderizarAutenticado(pagina(0, [ITEM_A], 1));
    programar(ocorrencias(0), pagina(0, [ITEM_B, ITEM_A], 2));

    await userEvent.click(screen.getByRole("button", { name: "Atualizar lista" }));

    expect(await screen.findByText(ID_B)).toBeTruthy();
    expect(quantas(ocorrencias(0))).toBe(2);
  });

  it("distingue o conjunto vazio", async () => {
    await renderizarAutenticado(pagina(0, [], 0));

    expect(screen.getByText("Nenhuma ocorrência registrada.")).toBeTruthy();
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
    expect(screen.getByRole("button", { name: "Próxima" }).hasAttribute("disabled")).toBe(true);
  });

  it("distingue a página vazia além do total e permite ir à última página", async () => {
    await renderizarAutenticado(pagina(0, [ITEM_A], 21));
    programar(ocorrencias(1), json(200, { itens: [], page: 1, size: 20, totalElementos: 20, totalPaginas: 1 }));

    await userEvent.click(screen.getByRole("button", { name: "Próxima" }));

    expect(await screen.findByText(/a página 2 não contém ocorrências/i)).toBeTruthy();
    expect(screen.queryByText("Nenhuma ocorrência registrada.")).toBeNull();
    programar(ocorrencias(0), pagina(0, [ITEM_A], 20));
    await userEvent.click(screen.getByRole("button", { name: "Ir para a última página" }));
    expect(await screen.findByRole("list", { name: /página 1 de 1/i })).toBeTruthy();
  });

  it("403 informa falta de permissão e mantém a sessão", async () => {
    await renderizarAutenticado(erro(403, "ACESSO_NEGADO"));

    expect(screen.getByRole("alert").textContent).toMatch(/não tem permissão para consultar ocorrências/i);
    expect(titulo("Sessão profissional ativa")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Encerrar sessão" })).toBeTruthy();
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
  });

  it("400 informa página inválida e permite voltar à primeira página", async () => {
    await renderizarAutenticado(erro(400, "PAGE_NEGATIVA"));

    expect(screen.getByRole("alert").textContent).toMatch(/página solicitada não é válida/i);
    programar(ocorrencias(0), pagina(0, [ITEM_A], 1));
    await userEvent.click(screen.getByRole("button", { name: "Voltar à primeira página" }));
    expect(await screen.findByRole("list", { name: /^Ocorrências da página/ })).toBeTruthy();
  });

  it.each([
    ["500", () => erro(500, "ERRO_INTERNO"), /falha interna/i],
    ["502", () => erro(502, "FALHA_DE_COMUNICACAO"), /não respondeu de forma válida/i],
    ["503", () => erro(503, "SERVICO_INDISPONIVEL"), /indisponível no momento/i],
    ["504", () => erro(504, "TEMPO_ESGOTADO"), /excedeu o tempo limite/i],
    ["falha de rede", () => new TypeError("Failed to fetch"), /não foi possível comunicar com o servidor/i],
    ["JSON incompatível", () => json(200, { itens: "nenhum" }), /não é compatível com o formato esperado/i],
  ])("falha %s não é confundida com listagem vazia e mantém a sessão", async (_caso, entrega, mensagem) => {
    await renderizarAutenticado(entrega());

    expect(screen.getByRole("alert").textContent).toMatch(mensagem);
    expect(screen.getByRole("alert").textContent).not.toContain("mensagem do servidor");
    expect(screen.queryByText("Nenhuma ocorrência registrada.")).toBeNull();
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
    expect(titulo("Sessão profissional ativa")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Atualizar lista" }).hasAttribute("disabled")).toBe(false);
  });

  it("401 na consulta oculta os dados e apresenta a área não autenticada", async () => {
    await renderizarAutenticado(pagina(0, [ITEM_A], 1));
    programar(ocorrencias(0), sessaoAusente());

    await userEvent.click(screen.getByRole("button", { name: "Atualizar lista" }));

    expect(await screen.findByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
    expect(avisoDaSessao().textContent).toMatch(/não está mais ativa/i);
  });

  it.each([
    ["sessão presente", () => sessaoAtiva(), /sessão continua ativa/i, () => titulo("Sessão profissional ativa")],
    ["sessão ausente", () => sessaoAusente(), /não está mais ativa/i, () => screen.getByRole("button", { name: "Acessar o sistema" })],
    ["sessão indeterminada", () => new TypeError("Failed to fetch"), /não foi possível confirmar a sessão/i, () => titulo("Sessão profissional ativa")],
  ])("503 PROVEDOR_INDISPONIVEL consulta a sessão uma única vez: %s", async (_caso, entrega, mensagem, estado) => {
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), erro(503, "PROVEDOR_INDISPONIVEL"));
    programar(SESSAO, entrega());
    render(<AreaProfissional />);

    expect(await screen.findByText(mensagem)).toBeTruthy();
    expect(estado()).toBeTruthy();
    expect(quantas(SESSAO)).toBe(2);
  });
});

describe("portal autenticado da central", () => {
  it("apresenta um único main, um único h1, navegação profissional única e uma única ação de atualização", async () => {
    await renderizarAutenticado(pagina(0, [ITEM_B, ITEM_A], 2));

    expect(screen.getAllByRole("main")).toHaveLength(1);
    expect(screen.getAllByRole("heading", { level: 1 }).map((titulo) => titulo.textContent)).toEqual(["Central de Regulação"]);
    const navegacao = screen.getByRole("navigation", { name: "Navegação profissional" });
    expect(screen.getAllByRole("navigation", { name: "Navegação profissional" })).toHaveLength(1);
    expect(screen.queryByRole("navigation", { name: "Área pública" })).toBeNull();
    const atual = within(navegacao).getByRole("link", { name: "Ocorrências" });
    expect(atual.getAttribute("aria-current")).toBe("page");
    expect(within(navegacao).getByRole("link", { name: "Área pública" }).getAttribute("href")).toBe("/");
    expect(within(navegacao).getAllByRole("link")).toHaveLength(2);
    expect(screen.getAllByRole("button", { name: /atualizar/i }).map((botao) => botao.textContent)).toEqual(["Atualizar lista"]);
    expect(screen.getByText("2 ocorrências")).toBeTruthy();
  });

  it("não apresenta identidade profissional, busca, filtros nem ações fictícias do mockup", async () => {
    await renderizarAutenticado(pagina(0, [ITEM_B, ITEM_A], 2));

    expect(screen.queryByRole("searchbox")).toBeNull();
    expect(screen.queryByRole("textbox")).toBeNull();
    expect(screen.queryByRole("combobox")).toBeNull();
    expect(screen.queryByRole("img")).toBeNull();
    expect(screen.queryByRole("button", { name: /salvar/i })).toBeNull();
    expect(document.body.textContent).not.toMatch(/Regulador\b|Situação da revisão|Aguardando confirmação|#AH-|Tipo:/);
    expect(screen.getByRole("heading", { level: 2, name: "Sessão profissional ativa" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Encerrar sessão" })).toBeTruthy();
  });

  it("mantém o mesmo main e a mesma região de avisos ao trocar entre o portal e a entrada", async () => {
    await renderizarAutenticado();
    const principal = screen.getByRole("main");
    const regiao = avisoDaSessao();

    await sairComSucesso();

    expect(screen.getByRole("main")).toBe(principal);
    expect(avisoDaSessao()).toBe(regiao);
    expect(regiao.textContent).toMatch(/a sessão que você solicitou encerrar foi encerrada/i);
    expect(screen.queryByRole("navigation", { name: "Navegação profissional" })).toBeNull();
    expect(screen.getByRole("navigation", { name: "Área pública" })).toBeTruthy();
  });

  it("monta os cards apenas com a coleção, sem consultar o detalhe de cada ocorrência", async () => {
    await renderizarAutenticado(pagina(0, [ITEM_B, ITEM_A], 2));

    expect(within(listaDeOcorrencias()).getAllByRole("listitem")).toHaveLength(2);
    expect(chamadas.filter((chamada) => chamada.chave.includes("/ocorrencias/"))).toEqual([]);
    expect(quantas(ocorrencias(0))).toBe(1);
  });

  it("identifica a seleção pelo nome acessível e por aria-current, sem controles interativos aninhados", async () => {
    await renderizarAutenticado(pagina(0, [ITEM_B, ITEM_A], 2));
    adiar(`GET /api/profissional/ocorrencias/${ID_A}`);

    await userEvent.click(screen.getByRole("button", { name: nomeDoCartao(ID_A) }));

    const selecionado = screen.getByRole("button", { name: nomeDoCartao(ID_A, true) });
    expect(selecionado.getAttribute("aria-current")).toBe("true");
    expect(screen.getByRole("button", { name: nomeDoCartao(ID_B) }).hasAttribute("aria-current")).toBe(false);
    for (const cartao of within(listaDeOcorrencias()).getAllByRole("listitem")) {
      expect(cartao.querySelectorAll("button, a, input, textarea, select")).toHaveLength(1);
    }
  });

  it("inicia o nome acessível pela abreviação visível e mantém distinguíveis UUIDs com a mesma abreviação", async () => {
    const ID_COLIDENTE = `${ID_A.slice(0, 8)}-0000-4000-8000-00000000${ID_A.slice(-4)}`;
    await renderizarAutenticado(pagina(0, [ITEM_A, { ...ITEM_A, id: ID_COLIDENTE }], 2));
    adiar(`GET /api/profissional/ocorrencias/${ID_A}`);
    adiar(`GET /api/profissional/ocorrencias/${ID_COLIDENTE}`);

    const [primeiro, segundo] = within(listaDeOcorrencias()).getAllByRole("button");
    expect(abreviacaoVisivel(ID_COLIDENTE)).toBe(abreviacaoVisivel(ID_A));
    for (const botao of [primeiro, segundo] as HTMLElement[]) {
      expect(botao.querySelector('[aria-hidden="true"]')).toBeNull();
      expect(botao.textContent?.startsWith(`${abreviacaoVisivel(ID_A)} `)).toBe(true);
    }
    expect(screen.getByRole("button", { name: nomeDoCartao(ID_A) })).toBe(primeiro);
    expect(screen.getByRole("button", { name: nomeDoCartao(ID_COLIDENTE) })).toBe(segundo);

    (segundo as HTMLElement).focus();
    await userEvent.keyboard("{Enter}");
    expect(screen.getByRole("button", { name: nomeDoCartao(ID_COLIDENTE, true) }).getAttribute("aria-current")).toBe("true");
    expect(screen.getByRole("button", { name: nomeDoCartao(ID_A) }).hasAttribute("aria-current")).toBe(false);

    screen.getByRole("button", { name: nomeDoCartao(ID_A) }).focus();
    await userEvent.keyboard(" ");
    expect(screen.getByRole("button", { name: nomeDoCartao(ID_A, true) }).getAttribute("aria-current")).toBe("true");
    expect(screen.getByRole("button", { name: nomeDoCartao(ID_COLIDENTE) }).hasAttribute("aria-current")).toBe(false);
  });
});

describe("revalidação da sessão", () => {
  it("revalida ao recuperar foco ou visibilidade sem requisições duplicadas", async () => {
    await renderizarAutenticado();
    const pendente = adiar(SESSAO);

    act(() => {
      window.dispatchEvent(new Event("focus"));
      document.dispatchEvent(new Event("visibilitychange"));
      window.dispatchEvent(new Event("focus"));
    });
    programar(ocorrencias(0), pagina(0, [ITEM_A], 1));
    await resolver(pendente, sessaoAtiva());

    expect(await screen.findByRole("list", { name: /^Ocorrências da página/ })).toBeTruthy();
    expect(quantas(SESSAO)).toBe(2);
    expect(quantas(ocorrencias(0))).toBe(2);
  });

  it("ignora a mudança para documento oculto", async () => {
    await renderizarAutenticado();
    definirVisibilidade("hidden");

    act(() => {
      document.dispatchEvent(new Event("visibilitychange"));
    });

    expect(quantas(SESSAO)).toBe(1);
  });

  it("sessão encerrada em outra aba (401) oculta os dados ao recuperar o foco", async () => {
    await renderizarAutenticado();
    programar(SESSAO, sessaoAusente());

    act(() => {
      window.dispatchEvent(new Event("focus"));
    });

    expect(await screen.findByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
  });

  it("falha de comunicação na revalidação não encerra a sessão apresentada, mas descarta o vínculo até nova verificação explícita", async () => {
    await renderizarAutenticado();
    const pendente = adiar(SESSAO);

    act(() => {
      window.dispatchEvent(new Event("focus"));
    });
    await act(async () => {
      pendente.rejeitar(new TypeError("Failed to fetch"));
    });

    expect(titulo("Sessão profissional ativa")).toBeTruthy();
    const verificar = await screen.findByRole("button", { name: "Verificar novamente" });
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
    expect(avisoDaSessao().textContent).toMatch(/não foi possível verificar a sessão atual/i);
    expect(quantas(ocorrencias(0))).toBe(1);

    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina(0, [ITEM_A], 1));
    await userEvent.click(verificar);

    expect(await screen.findByRole("list", { name: /^Ocorrências da página/ })).toBeTruthy();
    expect(quantas(ocorrencias(0))).toBe(2);
  });
});

describe("logout local", () => {
  it("oculta os resultados imediatamente, envia o CSRF da sessão e confirma o encerramento local com 204", async () => {
    await renderizarAutenticado();
    const logoutPendente = adiar(LOGOUT);

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));

    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
    expect(titulo("Encerrando a sessão").closest("section")?.getAttribute("aria-busy")).toBe("true");
    programar(SESSAO, sessaoAusente());
    await resolver(logoutPendente, new Response(null, { status: 204 }));

    await screen.findByRole("button", { name: "Acessar o sistema" });
    const acesso = screen.getByRole("heading", { level: 1, name: "Acesso profissional" });
    const logout = chamadas.find((chamada) => chamada.chave === LOGOUT);
    expect(new Headers(logout?.init.headers).get("x-csrf-token")).toBe(TOKEN_CSRF);
    expect(logout?.init.body).toBeUndefined();
    expect(quantas(CSRF)).toBe(0);
    expect(avisoDaSessao().textContent).toMatch(/não há sessão profissional utilizável neste perfil/i);
    expect(avisoDaSessao().textContent).toMatch(/a sessão que você solicitou encerrar foi encerrada/i);
    expect(avisoDaSessao().textContent).toMatch(/provedor de identidade pode continuar ativa/i);
    expect(document.activeElement).toBe(acesso);
  });

  it("401 apresenta a área não autenticada", async () => {
    await renderizarAutenticado();
    programar(LOGOUT, sessaoAusente());
    programar(SESSAO, sessaoAusente());

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));

    expect(await screen.findByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(avisoDaSessao().textContent).toMatch(/já não estava ativa/i);
    expect(avisoDaSessao().textContent).toMatch(/não há sessão profissional utilizável neste perfil/i);
    expect(quantas(LOGOUT)).toBe(1);
  });

  it("403 (CSRF inválido) verifica a sessão, restaura a área autenticada e permite nova tentativa sem repetir o POST", async () => {
    await renderizarAutenticado();
    programar(LOGOUT, erro(403, "CSRF_INVALIDO"));
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina(0, [ITEM_A], 1));

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));

    expect(await screen.findByRole("list", { name: /^Ocorrências da página/ })).toBeTruthy();
    expect(avisoDaSessao().textContent).toMatch(/recusado pela validação de segurança/i);
    expect(quantas(LOGOUT)).toBe(1);
    expect(screen.getByRole("button", { name: "Encerrar sessão" }).getAttribute("aria-disabled")).toBe("false");
  });

  it.each([
    ["500", () => erro(500, "ERRO_INTERNO")],
    ["503", () => erro(503, "SERVICO_NAO_CONFIGURADO")],
    ["falha de rede", () => new TypeError("Failed to fetch")],
  ])("%s não declara logout concluído e reconcilia com a sessão ainda presente", async (_caso, entrega) => {
    await renderizarAutenticado();
    programar(LOGOUT, entrega());
    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina(0, [ITEM_A], 1));

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));

    await waitFor(() => expect(avisoDaSessao().textContent).toMatch(/não foi possível confirmar o encerramento/i));
    expect(avisoDaSessao().textContent).not.toMatch(/sessão encerrada/i);
    expect(titulo("Sessão profissional ativa")).toBeTruthy();
    expect(quantas(LOGOUT)).toBe(1);
  });

  it("falha do logout com sessão ausente na reconciliação apresenta a área não autenticada", async () => {
    await renderizarAutenticado();
    programar(LOGOUT, erro(500, "ERRO_INTERNO"));
    programar(SESSAO, sessaoAusente());

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));

    expect(await screen.findByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(avisoDaSessao().textContent).toMatch(/não está mais ativa/i);
  });

  it("falha da reconciliação preserva o estado indeterminado", async () => {
    await renderizarAutenticado();
    programar(LOGOUT, new TypeError("Failed to fetch"));
    programar(SESSAO, new TypeError("Failed to fetch"));

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));

    expect(await screen.findByRole("heading", { level: 2, name: "Estado da sessão indeterminado" })).toBeTruthy();
    expect(avisoDaSessao().textContent).toMatch(/não foi possível confirmar o estado da sessão/i);
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
  });

  it("clique duplo envia um único logout", async () => {
    await renderizarAutenticado();
    const pendente = adiar(LOGOUT);
    const botao = screen.getByRole("button", { name: "Encerrar sessão" });

    await userEvent.dblClick(botao);
    programar(SESSAO, sessaoAusente());
    await resolver(pendente, new Response(null, { status: 204 }));

    await screen.findByRole("button", { name: "Acessar o sistema" });
    expect(quantas(CSRF)).toBe(0);
    expect(quantas(LOGOUT)).toBe(1);
  });
});

describe("logout vinculado à sessão de origem da interface", () => {
  const TOKEN_CSRF_B = "csrf-token-secreto-da-sessao-posterior";

  function vinculoDaUltimaListagem(): string | null {
    return new Headers(chamadas.findLast((chamada) => chamada.chave === ocorrencias(0))?.init.headers).get("x-csrf-token");
  }

  function tokenDoLogout(indice: number): string | null {
    const logout = chamadas.filter((chamada) => chamada.chave === LOGOUT)[indice];
    return new Headers(logout?.init.headers).get("x-csrf-token");
  }

  it("interface de A com o cookie de B: envia o CSRF de A sem obter outro, não repete o POST e revalida", async () => {
    await renderizarAutenticado();
    programar(LOGOUT, erro(403, "CSRF_INVALIDO"));
    programar(SESSAO, sessaoAtiva(TOKEN_CSRF_B));
    programar(ocorrencias(0), pagina(0, [ITEM_B], 1));

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));

    await waitFor(() => expect(quantas(LOGOUT)).toBe(1));
    expect(tokenDoLogout(0)).toBe(TOKEN_CSRF);
    expect(await screen.findByText(ID_B)).toBeTruthy();
    expect(quantas(LOGOUT)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
    expect(vinculoDaUltimaListagem()).toBe(TOKEN_CSRF_B);
    expect(avisoDaSessao().textContent).toMatch(/recusado pela validação de segurança/i);
    expect(titulo("Sessão profissional ativa")).toBeTruthy();
  });

  it("após a revalidação, o logout explícito de B usa o vínculo estabelecido para B", async () => {
    await renderizarAutenticado();
    programar(LOGOUT, erro(403, "CSRF_INVALIDO"));
    programar(SESSAO, sessaoAtiva(TOKEN_CSRF_B));
    programar(ocorrencias(0), pagina(0, [ITEM_B], 1));
    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));
    await screen.findByText(ID_B);
    await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));
    programar(LOGOUT, new Response(null, { status: 204 }));
    programar(SESSAO, sessaoAusente());

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));

    await screen.findByRole("button", { name: "Acessar o sistema" });
    expect(tokenDoLogout(1)).toBe(TOKEN_CSRF_B);
    expect(quantas(LOGOUT)).toBe(2);
    expect(quantas(CSRF)).toBe(0);
  });

  it("sessão alterada entre a revalidação pendente e o clique: usa o vínculo da interface apresentada", async () => {
    await renderizarAutenticado();
    const revalidacao = adiar(SESSAO);
    act(() => {
      window.dispatchEvent(new Event("focus"));
    });
    programar(LOGOUT, erro(403, "CSRF_INVALIDO"));
    programar(SESSAO, sessaoAtiva(TOKEN_CSRF_B));
    programar(ocorrencias(0), pagina(0, [ITEM_B], 1));

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));
    await waitFor(() => expect(quantas(LOGOUT)).toBe(1));
    expect(tokenDoLogout(0)).toBe(TOKEN_CSRF);
    expect(await screen.findByText(ID_B)).toBeTruthy();
    await resolver(revalidacao, sessaoAtiva());

    expect(quantas(LOGOUT)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
    expect(vinculoDaUltimaListagem()).toBe(TOKEN_CSRF_B);
    expect(screen.getByText(ID_B)).toBeTruthy();
  });

  it("sem vínculo (a preparação na retomada falhou) não envia o logout, revalida e permite nova ação explícita", async () => {
    await renderizarAutenticado();
    programar(SESSAO, new TypeError("Failed to fetch"));
    act(() => {
      window.dispatchEvent(new Event("focus"));
    });
    await screen.findByRole("button", { name: "Verificar novamente" });
    programar(SESSAO, sessaoAtiva(TOKEN_CSRF_B));
    programar(ocorrencias(0), pagina(0, [ITEM_B], 1));

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));

    expect(await screen.findByText(ID_B)).toBeTruthy();
    expect(quantas(LOGOUT)).toBe(0);
    expect(quantas(CSRF)).toBe(0);
    expect(avisoDaSessao().textContent).toMatch(/não estava preparada para o encerramento/i);
    expect(avisoDaSessao().textContent).not.toMatch(/foi encerrada/i);

    programar(LOGOUT, new Response(null, { status: 204 }));
    programar(SESSAO, sessaoAusente());
    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));
    await screen.findByRole("button", { name: "Acessar o sistema" });
    expect(tokenDoLogout(0)).toBe(TOKEN_CSRF_B);
    expect(quantas(LOGOUT)).toBe(1);
  });

  it.each([
    ["503 da consulta", () => erro(503, "SERVICO_INDISPONIVEL")],
    ["403 por ausência de papel autorizado", () => erro(403, "ACESSO_NEGADO")],
  ])("%s não impede o logout com o vínculo já estabelecido", async (_caso, entrega) => {
    await renderizarAutenticado(entrega());
    programar(LOGOUT, new Response(null, { status: 204 }));
    programar(SESSAO, sessaoAusente());

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));

    await screen.findByRole("button", { name: "Acessar o sistema" });
    expect(tokenDoLogout(0)).toBe(TOKEN_CSRF);
    expect(quantas(CSRF)).toBe(0);
  });
});

async function sairComSucesso(): Promise<void> {
  programar(LOGOUT, new Response(null, { status: 204 }));
  programar(SESSAO, sessaoAusente());
  await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));
  await screen.findByRole("button", { name: "Acessar o sistema" });
}

describe("respostas obsoletas", () => {
  it("200 tardio da listagem não restaura dados após o logout e o sinal da consulta é abortado", async () => {
    await renderizarAutenticado();
    const tardia = adiar(ocorrencias(0));
    await userEvent.click(screen.getByRole("button", { name: "Atualizar lista" }));
    const sinal = chamadas.at(-1)?.init.signal;

    await sairComSucesso();
    await resolver(tardia, pagina(0, [ITEM_B], 1));

    expect(sinal?.aborted).toBe(true);
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
    expect(screen.queryByText(ID_B)).toBeNull();
    expect(avisoDaSessao().textContent).toMatch(/a sessão que você solicitou encerrar foi encerrada/i);
  });

  it("401 tardio de uma geração anterior não encerra a sessão restabelecida", async () => {
    await renderizarAutenticado();
    const tardia = adiar(ocorrencias(0));
    await userEvent.click(screen.getByRole("button", { name: "Atualizar lista" }));
    await sairComSucesso();

    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina(0, [ITEM_A], 1));
    act(() => {
      window.dispatchEvent(new Event("focus"));
    });
    await screen.findByRole("list", { name: /^Ocorrências da página/ });
    await resolver(tardia, sessaoAusente());

    expect(titulo("Sessão profissional ativa")).toBeTruthy();
    expect(screen.getByRole("list", { name: /^Ocorrências da página/ })).toBeTruthy();
  });

  it("503 tardio não dispara verificação de sessão após o logout", async () => {
    await renderizarAutenticado();
    const tardia = adiar(ocorrencias(0));
    await userEvent.click(screen.getByRole("button", { name: "Atualizar lista" }));
    await sairComSucesso();

    expect(quantas(SESSAO)).toBe(2);
    await resolver(tardia, erro(503, "PROVEDOR_INDISPONIVEL"));

    expect(quantas(SESSAO)).toBe(2);
    expect(screen.getByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
  });

  it("rejeição de rede tardia não sobrescreve a consulta mais recente", async () => {
    await renderizarAutenticado(pagina(0, [ITEM_A], 45));
    const antiga = adiar(ocorrencias(1));
    await userEvent.click(screen.getByRole("button", { name: "Próxima" }));
    await sairComSucesso();
    programar(SESSAO, sessaoAtiva());
    const atual = adiar(ocorrencias(0));
    act(() => {
      window.dispatchEvent(new Event("focus"));
    });
    await screen.findByRole("heading", { level: 2, name: "Ocorrências" });

    await act(async () => {
      antiga.rejeitar(new TypeError("Failed to fetch"));
    });
    expect(screen.queryByRole("alert")).toBeNull();
    expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("true");

    await resolver(atual, pagina(0, [ITEM_B], 1));
    expect(screen.getByText(ID_B)).toBeTruthy();
    expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false");
  });

  it("verificação de sessão tardia (200) não restaura a área autenticada após o logout", async () => {
    await renderizarAutenticado();
    const tardia = adiar(SESSAO);
    act(() => {
      window.dispatchEvent(new Event("focus"));
    });
    const sinal = chamadas.at(-1)?.init.signal;

    await sairComSucesso();
    await resolver(tardia, sessaoAtiva());

    expect(sinal?.aborted).toBe(true);
    expect(screen.getByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
  });

  it("em StrictMode, as consultas descartadas pela remontagem não alteram o estado vigente", async () => {
    adiar(SESSAO);
    const sessaoVigente = adiar(SESSAO);
    render(
      <StrictMode>
        <AreaProfissional />
      </StrictMode>,
    );
    await act(async () => undefined);
    expect(titulo("Verificando a sessão")).toBeTruthy();

    adiar(ocorrencias(0));
    const consultaVigente = adiar(ocorrencias(0));
    await resolver(sessaoVigente, sessaoAtiva());
    await act(async () => undefined);

    expect(screen.queryByRole("alert")).toBeNull();
    expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("true");
    await resolver(consultaVigente, pagina(0, [ITEM_A], 1));
    expect(screen.getByRole("list", { name: /^Ocorrências da página/ })).toBeTruthy();
  });

  it("desmontagem aborta as consultas pendentes e descarta seus resultados", async () => {
    programar(SESSAO, sessaoAtiva());
    const consulta = adiar(ocorrencias(0));
    const { unmount } = render(<AreaProfissional />);
    await screen.findByRole("heading", { level: 2, name: "Ocorrências" });
    await waitFor(() => expect(quantas(ocorrencias(0))).toBe(1));
    const sinal = chamadas.at(-1)?.init.signal;

    unmount();
    await resolver(consulta, pagina(0, [ITEM_A], 1));

    expect(sinal?.aborted).toBe(true);
    expect(document.body.textContent).toBe("");
  });
});

function montarEmStrictMode(vigente: Entrega) {
  const vinculoDescartado = adiar(SESSAO);
  programar(SESSAO, sessaoAtiva());
  const consultaDescartada = adiar(ocorrencias(0));
  programar(ocorrencias(0), vigente);
  const resultado = render(
    <StrictMode>
      <AreaProfissional />
    </StrictMode>,
  );
  return { ...resultado, vinculoDescartado, consultaDescartada };
}

async function renderizarAutenticadoEmStrictMode(vigente: Entrega = pagina(0, [ITEM_A], 1)) {
  const montagem = montarEmStrictMode(vigente);
  await screen.findByRole("heading", { level: 2, name: "Ocorrências" });
  await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));
  return montagem;
}

function prepararNovaListagemEmStrictMode(vigente: Entrega): Adiada {
  const consultaDescartada = adiar(ocorrencias(0));
  programar(ocorrencias(0), vigente);
  return consultaDescartada;
}

function expectarListagemVigenteIntacta(): void {
  expect(titulo("Sessão profissional ativa")).toBeTruthy();
  expect(screen.getByText(ID_A)).toBeTruthy();
  expect(screen.queryByRole("alert")).toBeNull();
  expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false");
  expect(screen.getByRole("button", { name: "Atualizar lista" }).hasAttribute("disabled")).toBe(false);
}

describe("StrictMode e geração do ciclo de sessão", () => {
  it("monta e remonta os efeitos descartando a primeira verificação e a primeira consulta da listagem", async () => {
    await renderizarAutenticadoEmStrictMode();

    expect(quantas(SESSAO)).toBe(2);
    expect(quantas(CSRF)).toBe(0);
    expect(quantas(ocorrencias(0))).toBe(2);
    expect(
      chamadas.filter((chamada) => chamada.chave === ocorrencias(0)).map((chamada) => new Headers(chamada.init.headers).get("x-csrf-token")),
    ).toEqual([TOKEN_CSRF, TOKEN_CSRF]);
    expectarListagemVigenteIntacta();
  });

  it("401 vigente da listagem oculta os dados, encerra o carregamento e apresenta o acesso profissional", async () => {
    await renderizarAutenticadoEmStrictMode();
    expect(screen.getByText(ID_A)).toBeTruthy();
    programar(ocorrencias(0), sessaoAusente());

    await userEvent.click(screen.getByRole("button", { name: "Atualizar lista" }));

    await screen.findByRole("button", { name: "Acessar o sistema" });
    const acesso = screen.getByRole("heading", { level: 1, name: "Acesso profissional" });
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
    expect(screen.queryByText(ID_A)).toBeNull();
    expect(document.querySelector('[aria-busy="true"]')).toBeNull();
    expect(avisoDaSessao().textContent).toMatch(/não está mais ativa/i);
    expect(screen.getByRole("button", { name: "Acessar o sistema" }).getAttribute("aria-disabled")).toBe("false");
    expect(document.activeElement).toBe(acesso);
  });

  it("401 vigente da primeira página também é processado em StrictMode", async () => {
    montarEmStrictMode(sessaoAusente());

    expect(await screen.findByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();
    expect(avisoDaSessao().textContent).toMatch(/não está mais ativa/i);
  });

  it.each([
    ["200 com outro vínculo", (tardia: Adiada) => resolver(tardia, sessaoAtiva("csrf-tardio-descartado"))],
    ["401 SESSAO_AUSENTE", (tardia: Adiada) => resolver(tardia, sessaoAusente())],
    ["503 PROVEDOR_INDISPONIVEL", (tardia: Adiada) => resolver(tardia, erro(503, "PROVEDOR_INDISPONIVEL"))],
    ["rejeição da Promise", (tardia: Adiada) => act(async () => tardia.rejeitar(new TypeError("Failed to fetch")))],
  ])("%s tardio da preparação descartada pela remontagem não altera a listagem vigente", async (_caso, entregar) => {
    const { vinculoDescartado, consultaDescartada } = await renderizarAutenticadoEmStrictMode();

    await entregar(vinculoDescartado);
    await resolver(consultaDescartada, pagina(0, [ITEM_B], 1));

    expectarListagemVigenteIntacta();
    expect(screen.queryByText(ID_B)).toBeNull();
    expect(quantas(SESSAO)).toBe(2);
    expect(quantas(ocorrencias(0))).toBe(2);
  });

  it("logout durante a listagem e nova sessão: o 401 tardio é descartado e o 401 vigente é processado", async () => {
    await renderizarAutenticadoEmStrictMode();
    const tardia = adiar(ocorrencias(0));
    await userEvent.click(screen.getByRole("button", { name: "Atualizar lista" }));
    const sinalAnterior = chamadas.at(-1)?.init.signal;
    await sairComSucesso();
    expect(sinalAnterior?.aborted).toBe(true);

    programar(SESSAO, sessaoAtiva());
    prepararNovaListagemEmStrictMode(pagina(0, [ITEM_B], 1));
    act(() => {
      window.dispatchEvent(new Event("focus"));
    });
    await screen.findByText(ID_B);
    await resolver(tardia, sessaoAusente());
    expect(titulo("Sessão profissional ativa")).toBeTruthy();
    expect(screen.getByText(ID_B)).toBeTruthy();

    programar(ocorrencias(0), sessaoAusente());
    await userEvent.click(screen.getByRole("button", { name: "Atualizar lista" }));

    expect(await screen.findByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();
    expect(screen.queryByText(ID_B)).toBeNull();
  });

  it("o finally de uma verificação de geração anterior não libera a verificação vigente", async () => {
    await renderizarAutenticadoEmStrictMode();
    const anterior = adiar(SESSAO);
    act(() => {
      window.dispatchEvent(new Event("focus"));
    });
    await sairComSucesso();

    const vigente = adiar(SESSAO);
    act(() => {
      window.dispatchEvent(new Event("focus"));
    });
    expect(quantas(SESSAO)).toBe(5);

    await resolver(anterior, sessaoAtiva());
    act(() => {
      window.dispatchEvent(new Event("focus"));
    });
    expect(screen.getByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(quantas(SESSAO)).toBe(5);

    prepararNovaListagemEmStrictMode(pagina(0, [ITEM_B], 1));
    await resolver(vigente, sessaoAtiva());
    expect(await screen.findByText(ID_B)).toBeTruthy();
    expect(titulo("Sessão profissional ativa")).toBeTruthy();
  });

  it("desmontagem efetiva aborta a consulta vigente e descarta o resultado tardio", async () => {
    const { unmount } = await renderizarAutenticadoEmStrictMode();
    const pendente = adiar(ocorrencias(0));
    await userEvent.click(screen.getByRole("button", { name: "Atualizar lista" }));
    const sinal = chamadas.at(-1)?.init.signal;

    unmount();
    await resolver(pendente, pagina(0, [ITEM_B], 1));

    expect(sinal?.aborted).toBe(true);
    expect(document.body.textContent).toBe("");
  });

  it("apresenta uma listagem válida após desmontar e montar novamente a área", async () => {
    const primeira = await renderizarAutenticadoEmStrictMode();
    primeira.unmount();
    expect(document.body.textContent).toBe("");

    await renderizarAutenticadoEmStrictMode(pagina(0, [ITEM_B], 1));

    expect(screen.getByText(ID_B)).toBeTruthy();
    expect(screen.queryByText(ID_A)).toBeNull();
    expect(screen.getByRole("list", { name: /^Ocorrências da página/ })).toBeTruthy();
  });
});

describe("confidencialidade na interface", () => {
  it("não expõe o token CSRF nem persiste credenciais no navegador", async () => {
    await renderizarAutenticado();
    programar(LOGOUT, new Response(null, { status: 204 }));
    programar(SESSAO, sessaoAusente());

    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));
    await screen.findByRole("button", { name: "Acessar o sistema" });

    expect(document.documentElement.outerHTML).not.toContain(TOKEN_CSRF);
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
    expect(document.cookie).toBe("");
  });
});
