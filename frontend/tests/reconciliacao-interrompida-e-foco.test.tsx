import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { AreaProfissional } from "../src/features/profissional/area-profissional";

const SESSAO = "GET /api/profissional/auth/sessao";
const CSRF = "GET /api/profissional/auth/csrf";
const ocorrencias = (pagina: number) => `GET /api/profissional/ocorrencias?page=${pagina}&size=20`;
const detalhe = (id: string) => `GET /api/profissional/ocorrencias/${id}`;
const avaliacao = (id: string) => `POST /api/profissional/ocorrencias/${id}/avaliacao`;

const TOKEN_CSRF = "csrf-token-secreto-da-interface";
const ID_A = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const ID_B = "0b0e1f62-6b0a-4f4e-8a3c-1d2e3f4a5b6c";
const ID_C = "11111111-2222-4333-8444-555555555555";
const ITEM_A = { id: ID_A, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" };
const ITEM_B = { id: ID_B, status: "RECEBIDA", registradaEm: "2026-10-19T03:04:05Z" };
const ITEM_C = { id: ID_C, status: "RECEBIDA", registradaEm: "2026-10-18T03:04:05Z" };
const DESCRICAO_A = "Descrição sintética apresentada à sessão A.";
const DESCRICAO_TARDIA = "Dado tardio da sessão anterior";
const RASCUNHO_A = "Observação em edição na sessão A";
const HTML_DO_UPSTREAM = "<html><body>Detalhe arbitrário do upstream</body></html>";

class Adiada {
  readonly promessa: Promise<Response>;
  resolver!: (resposta: Response) => void;

  constructor() {
    this.promessa = new Promise<Response>((resolver) => {
      this.resolver = resolver;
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

const sessaoAtiva = () => json(200, { autenticado: true });
const sessaoAusente = () => json(401, { autenticado: false, codigo: "SESSAO_AUSENTE", mensagem: "x" });
const csrf = () => json(200, { csrfToken: TOKEN_CSRF });
const conflito = () => json(409, { codigo: "OCORRENCIA_JA_AVALIADA", mensagem: "x" });

function pagina(page: number, itens: unknown[], totalElementos: number): Response {
  return json(200, { itens, page, size: 20, totalElementos, totalPaginas: Math.ceil(totalElementos / 20) });
}

function detalheDe(id: string, status: "RECEBIDA" | "AVALIADA", descricao = DESCRICAO_A): Response {
  return json(200, {
    ocorrencia: {
      id,
      status,
      registradaEm: "2026-10-20T15:00:00.123456Z",
      descricao,
      telefoneContato: "+5500000000000",
      localizacao: { latitude: 0, longitude: 0, enderecoInformado: null },
    },
    podeAvaliar: status === "RECEBIDA",
  });
}

const detalheRecebida = (id: string, descricao = DESCRICAO_A) => detalheDe(id, "RECEBIDA", descricao);
const detalheAvaliada = (id: string, descricao = DESCRICAO_A) => detalheDe(id, "AVALIADA", descricao);

async function resolver(adiada: Adiada, resposta: Response): Promise<void> {
  await act(async () => {
    adiada.resolver(resposta);
  });
}

async function aguardarListagem(): Promise<void> {
  await screen.findByRole("heading", { level: 2, name: "Ocorrências registradas" });
  await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));
}

async function renderizarAutenticado(itens: unknown[] = [ITEM_A, ITEM_B], total = itens.length) {
  programar(SESSAO, sessaoAtiva());
  programar(CSRF, csrf());
  programar(ocorrencias(0), pagina(0, itens, total));
  render(<AreaProfissional />);
  await aguardarListagem();
}

function botaoDetalhe(id: string): HTMLButtonElement {
  return screen.getByRole("button", { name: new RegExp(`^(Ver detalhe|Detalhe aberto) da ocorrência ${id}$`) });
}

function secaoDetalhe(): HTMLElement {
  return screen.getByTestId("detalhe-ocorrencia");
}

async function abrirDetalhe(id: string, resposta: Entrega = detalheRecebida(id)): Promise<void> {
  programar(detalhe(id), resposta);
  await userEvent.click(botaoDetalhe(id));
  await waitFor(() => expect(secaoDetalhe().getAttribute("aria-busy")).toBe("false"));
}

function campo(): HTMLTextAreaElement {
  return screen.getByLabelText("Observações da avaliação") as HTMLTextAreaElement;
}

async function prepararRevisao(): Promise<void> {
  await renderizarAutenticado();
  await abrirDetalhe(ID_A);
  fireEvent.change(campo(), { target: { value: RASCUNHO_A } });
  await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));
}

async function confirmar(): Promise<void> {
  await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));
}

function avisoDetalhe(): HTMLElement {
  return screen.getByTestId("aviso-detalhe");
}

function avisoDaSessao(): HTMLElement {
  return screen.getByTestId("aviso-sessao");
}

function recuperarFoco(): void {
  act(() => {
    window.dispatchEvent(new Event("focus"));
  });
}

function expectSemConteudoDaSessaoAnterior(): void {
  expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
  expect(screen.queryByLabelText("Observações da avaliação")).toBeNull();
  expect(screen.queryByRole("button", { name: "Revisar avaliação" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Confirmar avaliação" })).toBeNull();
  expect(document.body.textContent).not.toContain(RASCUNHO_A);
  expect(document.body.textContent).not.toContain(DESCRICAO_A);
  expect(document.body.textContent).not.toContain(DESCRICAO_TARDIA);
}

const RECONCILIACAO_NAO_ESCLARECIDA = /resultado dessa tentativa não foi esclarecido/i;
const AFIRMACOES_PROIBIDAS = /Avaliação registrada|não foi registrada|desfeit|cancelad|revertid|sucesso/i;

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
  Object.defineProperty(document, "visibilityState", { configurable: true, get: () => "visible" });
});

afterEach(() => {
  cleanup();
  expect(inesperadas).toEqual([]);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("401 fora do contrato na avaliação", () => {
  const incompativeis: [string, () => Response][] = [
    ["corpo HTML", () => new Response(HTML_DO_UPSTREAM, { status: 401, headers: { "Content-Type": "text/html" } })],
    ["sem JSON", () => new Response(null, { status: 401 })],
    ["código desconhecido", () => json(401, { autenticado: false, codigo: "OUTRO_CODIGO", mensagem: "Mensagem arbitrária" })],
  ];

  it.each(incompativeis)("%s seguido de GET AVALIADA não afirma registro, rollback nem autoria e não repete o POST", async (_caso, resposta) => {
    await prepararRevisao();
    programar(avaliacao(ID_A), resposta());
    programar(detalhe(ID_A), detalheAvaliada(ID_A));

    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/não é possível afirmar/i));
    expect(avisoDetalhe().textContent).toMatch(/não pôde ser confirmado/i);
    expect(avisoDetalhe().textContent).not.toMatch(/Avaliação registrada em|não foi registrada|rejeitou a credencial/i);
    expect(document.body.textContent).not.toContain("Detalhe arbitrário do upstream");
    expect(document.body.textContent).not.toContain("Mensagem arbitrária");
    expect(quantas(avaliacao(ID_A))).toBe(1);
    expect(quantas(detalhe(ID_A))).toBe(2);
    expect(quantas(SESSAO)).toBe(1);
  });

  it.each(incompativeis)("%s seguido de GET RECEBIDA informa que o envio pode ter sido processado e exige nova confirmação", async (_caso, resposta) => {
    await prepararRevisao();
    programar(avaliacao(ID_A), resposta());
    programar(detalhe(ID_A), detalheRecebida(ID_A));

    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/não garante que aquele envio não tenha sido processado/i));
    expect(avisoDetalhe().textContent).not.toMatch(/não foi registrada|revertid|falhou/i);
    expect(screen.queryByRole("button", { name: "Confirmar avaliação" })).toBeNull();
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it.each(incompativeis)("%s com falha na consulta de verificação preserva a incerteza", async (_caso, resposta) => {
    await prepararRevisao();
    programar(avaliacao(ID_A), resposta());
    programar(detalhe(ID_A), json(500, { codigo: "ERRO_INTERNO", mensagem: "x" }));

    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/consulta de verificação também falhou/i));
    expect(avisoDetalhe().textContent).toMatch(/pode ter sido registrada/i);
    expect(avisoDetalhe().textContent).not.toMatch(/não foi registrada/i);
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("não repete o POST automaticamente após o 401 incompatível", async () => {
    await prepararRevisao();
    programar(avaliacao(ID_A), new Response(HTML_DO_UPSTREAM, { status: 401 }));
    programar(detalhe(ID_A), detalheRecebida(ID_A));

    await confirmar();
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/ainda mostra a ocorrência como RECEBIDA/i));
    await act(async () => {
      await new Promise((concluir) => setTimeout(concluir, 50));
    });

    expect(quantas(avaliacao(ID_A))).toBe(1);
    expect(quantas(CSRF)).toBe(1);
  });
});

describe("reconciliação interrompida pela revalidação da sessão", () => {
  const origens: [string, Entrega][] = [
    ["409 OCORRENCIA_JA_AVALIADA", conflito()],
    ["falha de rede no POST", new TypeError("Failed to fetch")],
    ["502 incerto", json(502, { codigo: "FALHA_DE_COMUNICACAO", avaliacaoIncerta: true })],
    ["401 fora do contrato", new Response(HTML_DO_UPSTREAM, { status: 401 })],
  ];

  async function iniciarReconciliacaoPendente(entrega: Entrega): Promise<Adiada> {
    await prepararRevisao();
    programar(avaliacao(ID_A), entrega);
    const consulta = adiar(detalhe(ID_A));
    await confirmar();
    await waitFor(() => expect(quantas(detalhe(ID_A))).toBe(2));
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Consultando o estado atual/i));
    return consulta;
  }

  it.each(origens)("%s, GET pendente e revalidação: preserva aviso genérico, descarta contexto e ignora a resposta tardia", async (_caso, entrega) => {
    const consulta = await iniciarReconciliacaoPendente(entrega);
    const sessao = adiar(SESSAO);

    recuperarFoco();

    expect(avisoDaSessao().textContent).toMatch(RECONCILIACAO_NAO_ESCLARECIDA);
    expect(avisoDaSessao().textContent).not.toMatch(AFIRMACOES_PROIBIDAS);
    expectSemConteudoDaSessaoAnterior();

    programar(CSRF, csrf());
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));
    await resolver(sessao, sessaoAtiva());
    await aguardarListagem();
    await resolver(consulta, detalheAvaliada(ID_A, DESCRICAO_TARDIA));

    expect(avisoDaSessao().textContent).toMatch(RECONCILIACAO_NAO_ESCLARECIDA);
    expectSemConteudoDaSessaoAnterior();
    expect(screen.getByRole("button", { name: `Ver detalhe da ocorrência ${ID_A}` })).toBeTruthy();
    expect(quantas(avaliacao(ID_A))).toBe(1);
    expect(quantas(detalhe(ID_A))).toBe(2);
    expect(quantas(CSRF)).toBe(2);
    expect(document.documentElement.outerHTML).not.toContain(TOKEN_CSRF);
  });

  it("a nova geração carrega dados da sessão vigente e uma nova avaliação exige consulta, edição, revisão e confirmação", async () => {
    const consulta = await iniciarReconciliacaoPendente(conflito());
    programar(SESSAO, sessaoAtiva());
    programar(CSRF, csrf());
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));

    recuperarFoco();
    await aguardarListagem();
    await resolver(consulta, detalheAvaliada(ID_A, DESCRICAO_TARDIA));
    await abrirDetalhe(ID_A, detalheRecebida(ID_A, "Descrição consultada na sessão vigente."));

    expect(screen.getByText("Descrição consultada na sessão vigente.")).toBeTruthy();
    expect(campo().value).toBe("");
    expect(screen.queryByTestId("aviso-incerteza")).toBeNull();
    expect(screen.queryByRole("button", { name: "Confirmar avaliação" })).toBeNull();
    expect(avisoDetalhe().textContent).not.toMatch(/AVALIADA|Avaliação registrada/);
    expect(quantas(avaliacao(ID_A))).toBe(1);
    expect(quantas(detalhe(ID_A))).toBe(3);
  });

  it("sessão ausente na revalidação com reconciliação pendente informa o encerramento e a incerteza", async () => {
    const consulta = await iniciarReconciliacaoPendente(new TypeError("Failed to fetch"));
    programar(SESSAO, sessaoAusente());

    recuperarFoco();
    await screen.findByRole("heading", { level: 2, name: "Entrar na área profissional" });
    await resolver(consulta, detalheAvaliada(ID_A, DESCRICAO_TARDIA));

    expect(avisoDaSessao().textContent).toMatch(/não está mais ativa/i);
    expect(avisoDaSessao().textContent).toMatch(RECONCILIACAO_NAO_ESCLARECIDA);
    expect(avisoDaSessao().textContent).not.toMatch(AFIRMACOES_PROIBIDAS);
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();
    expectSemConteudoDaSessaoAnterior();
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("reconciliação concluída sem esclarecer (GET RECEBIDA) também preserva o aviso quando a revalidação descarta o contexto", async () => {
    await prepararRevisao();
    programar(avaliacao(ID_A), conflito());
    programar(detalhe(ID_A), detalheRecebida(ID_A));
    await confirmar();
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/ainda a apresenta como RECEBIDA/i));
    programar(SESSAO, sessaoAtiva());
    programar(CSRF, csrf());
    programar(ocorrencias(0), pagina(0, [ITEM_A], 1));

    recuperarFoco();
    await aguardarListagem();

    expect(avisoDaSessao().textContent).toMatch(RECONCILIACAO_NAO_ESCLARECIDA);
    expectSemConteudoDaSessaoAnterior();
  });

  it("reconciliação esclarecida (GET AVALIADA) não gera aviso na revalidação posterior", async () => {
    await prepararRevisao();
    programar(avaliacao(ID_A), conflito());
    programar(detalhe(ID_A), detalheAvaliada(ID_A));
    await confirmar();
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/já havia sido avaliada/i));
    programar(SESSAO, sessaoAtiva());
    programar(CSRF, csrf());
    programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }], 1));

    recuperarFoco();
    await aguardarListagem();

    expect(avisoDaSessao().textContent).toBe("");
  });

  it("fechar o detalhe durante a reconciliação não faz uma revalidação posterior alegar interrupção", async () => {
    await iniciarReconciliacaoPendente(conflito());
    await userEvent.click(within(secaoDetalhe()).getByRole("button", { name: "Fechar detalhe" }));
    programar(SESSAO, sessaoAtiva());
    programar(CSRF, csrf());
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));

    recuperarFoco();
    await aguardarListagem();

    expect(avisoDaSessao().textContent).toBe("");
  });
});

describe("preparação do envio versus POST iniciado", () => {
  it("revalidação com a revisão aberta e nenhum POST iniciado não afirma possibilidade de registro", async () => {
    await prepararRevisao();
    programar(SESSAO, sessaoAtiva());
    programar(CSRF, csrf());
    programar(ocorrencias(0), pagina(0, [ITEM_A], 1));

    recuperarFoco();
    await aguardarListagem();

    expect(avisoDaSessao().textContent).toBe("");
    expectSemConteudoDaSessaoAnterior();
    expect(quantas(avaliacao(ID_A))).toBe(0);
  });

  it("com o POST iniciado e pendente, o aviso é o de envio não confirmado e não o de reconciliação", async () => {
    await prepararRevisao();
    adiar(avaliacao(ID_A));
    await confirmar();
    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));
    programar(SESSAO, sessaoAtiva());
    programar(CSRF, csrf());
    programar(ocorrencias(0), pagina(0, [ITEM_A], 1));

    recuperarFoco();
    await aguardarListagem();

    expect(avisoDaSessao().textContent).toMatch(/enquanto uma avaliação era enviada/i);
    expect(avisoDaSessao().textContent).toMatch(/pode ter sido registrada/i);
    expect(avisoDaSessao().textContent).not.toMatch(RECONCILIACAO_NAO_ESCLARECIDA);
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("a confirmação usa o CSRF original da geração e não obtém outro", async () => {
    await prepararRevisao();
    programar(avaliacao(ID_A), json(403, { codigo: "CSRF_INVALIDO", mensagem: "x" }));

    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/validação de segurança/i));
    const envio = chamadas.find((chamada) => chamada.chave === avaliacao(ID_A));
    expect(new Headers(envio?.init.headers).get("x-csrf-token")).toBe(TOKEN_CSRF);
    expect(quantas(CSRF)).toBe(1);
  });
});

describe("foco ao fechar o detalhe durante a paginação assíncrona", () => {
  async function abrirComPaginaSeguintePendente() {
    await renderizarAutenticado([ITEM_A], 21);
    await abrirDetalhe(ID_A);
    const proxima = adiar(ocorrencias(1));
    await userEvent.click(screen.getByRole("button", { name: "Próxima" }));
    await waitFor(() => expect(quantas(ocorrencias(1))).toBe(1));
    return proxima;
  }

  const tituloDaListagem = () => screen.getByRole("heading", { level: 2, name: "Ocorrências registradas" });

  it("fechar antes da resposta da nova página leva o foco a um destino estável, e não ao botão que será removido", async () => {
    const proxima = await abrirComPaginaSeguintePendente();

    await userEvent.click(within(secaoDetalhe()).getByRole("button", { name: "Fechar detalhe" }));

    expect(document.activeElement).toBe(tituloDaListagem());

    await resolver(proxima, pagina(1, [ITEM_C], 21));

    expect(screen.queryByRole("button", { name: new RegExp(`da ocorrência ${ID_A}$`) })).toBeNull();
    expect(document.activeElement).not.toBe(document.body);
    expect(document.activeElement).toBe(tituloDaListagem());
    expect(screen.getByTestId("lista-ocorrencias").textContent).toMatch(/página 2 de 2/);
    expect(screen.getByRole("button", { name: `Ver detalhe da ocorrência ${ID_C}` })).toBeTruthy();
  });

  it("a resposta tardia da paginação não rouba o foco de uma ação posterior do usuário", async () => {
    const proxima = await abrirComPaginaSeguintePendente();
    await userEvent.click(within(secaoDetalhe()).getByRole("button", { name: "Fechar detalhe" }));
    const sair = screen.getByRole("button", { name: "Sair" });
    sair.focus();

    await resolver(proxima, pagina(1, [ITEM_C], 21));

    expect(document.activeElement).toBe(sair);
  });

  it("fechar depois da paginação concluída continua levando o foco ao título quando o botão de origem não existe mais", async () => {
    const proxima = await abrirComPaginaSeguintePendente();
    await resolver(proxima, pagina(1, [ITEM_C], 21));

    await userEvent.click(within(secaoDetalhe()).getByRole("button", { name: "Fechar detalhe" }));

    expect(document.activeElement).toBe(tituloDaListagem());
    expect(screen.getByTestId("lista-ocorrencias").textContent).toMatch(/página 2 de 2/);
  });

  it("em condições normais o foco retorna ao botão de origem", async () => {
    await renderizarAutenticado([ITEM_A, ITEM_B]);
    await abrirDetalhe(ID_A);

    await userEvent.click(within(secaoDetalhe()).getByRole("button", { name: "Fechar detalhe" }));

    expect(document.activeElement).toBe(botaoDetalhe(ID_A));
  });
});
