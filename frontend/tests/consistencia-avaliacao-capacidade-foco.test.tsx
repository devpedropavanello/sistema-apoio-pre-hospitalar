import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { StrictMode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { AreaProfissional } from "../src/features/profissional/area-profissional";
import { padraoDoCartao } from "./helpers/cartao-ocorrencia";

vi.mock("../src/features/profissional/perfil-navegador", () => ({
  garantirMarcadorPerfil: vi.fn(async () => ({ tipo: "preparado" })),
}));


const SESSAO = "GET /api/profissional/auth/sessao";
const ocorrencias = (pagina: number) => `GET /api/profissional/ocorrencias?page=${pagina}&size=20`;
const detalhe = (id: string) => `GET /api/profissional/ocorrencias/${id}`;
const avaliacao = (id: string) => `POST /api/profissional/ocorrencias/${id}/avaliacao`;

const ID_A = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const ID_B = "0b0e1f62-6b0a-4f4e-8a3c-1d2e3f4a5b6c";
const ID_C = "11111111-2222-4333-8444-555555555555";
const ITEM_A = { id: ID_A, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00.123456Z" };
const ITEM_B = { id: ID_B, status: "RECEBIDA", registradaEm: "2026-10-19T03:04:05Z" };
const ITEM_C = { id: ID_C, status: "RECEBIDA", registradaEm: "2026-10-18T03:04:05Z" };
const ITEM_A_AVALIADA = { ...ITEM_A, status: "AVALIADA" };
const TEXTO = "Paciente estável";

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

const sessaoAtiva = (vinculo: string = "csrf-sintetico") => json(200, { autenticado: true, csrfToken: vinculo });

function pagina(page: number, itens: unknown[], totalElementos: number): Response {
  return json(200, { itens, page, size: 20, totalElementos, totalPaginas: Math.ceil(totalElementos / 20) });
}

type OpcoesDetalhe = { status?: "RECEBIDA" | "AVALIADA"; podeAvaliar?: boolean };

function detalheRecebida(id: string, opcoes: OpcoesDetalhe = {}): Response {
  return json(200, {
    ocorrencia: {
      id,
      status: opcoes.status ?? "RECEBIDA",
      registradaEm: "2026-10-20T15:00:00.123456Z",
      descricao: "Descrição sintética.",
      telefoneContato: "+5500000000000",
      localizacao: { latitude: 0, longitude: 0, enderecoInformado: null },
    },
    podeAvaliar: opcoes.podeAvaliar ?? true,
  });
}

const detalheAvaliada = (id: string) => detalheRecebida(id, { status: "AVALIADA", podeAvaliar: false });
const confirmacao = (id: string) => json(200, { id, status: "AVALIADA", avaliadaEm: "2026-11-14T15:00:00.123456Z" });
const rejeicao = (status: number, codigo: string) =>
  json(status, { codigo, mensagem: "mensagem do servidor que não deve aparecer" });

async function resolver(adiada: Adiada, resposta: Response): Promise<void> {
  await act(async () => {
    adiada.resolver(resposta);
  });
}

async function aguardarListagemPronta(): Promise<void> {
  await screen.findByRole("heading", { level: 2, name: "Ocorrências" });
  await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));
}

async function renderizarAutenticado(itens: unknown[] = [ITEM_A, ITEM_B], total = itens.length, token = "csrf-sintetico") {
  programar(SESSAO, sessaoAtiva(token));
  programar(ocorrencias(0), pagina(0, itens, total));
  render(<AreaProfissional />);
  await aguardarListagemPronta();
}

function botaoDetalhe(id: string): HTMLButtonElement {
  return screen.getByRole("button", { name: padraoDoCartao(id) });
}

function secaoDetalhe(): HTMLElement {
  return screen.getByTestId("detalhe-ocorrencia");
}

async function aguardarDetalhe(): Promise<HTMLElement> {
  await waitFor(() => expect(secaoDetalhe().getAttribute("aria-busy")).toBe("false"));
  return secaoDetalhe();
}

async function abrirDetalhe(id: string, resposta: Entrega = detalheRecebida(id)): Promise<HTMLElement> {
  programar(detalhe(id), resposta);
  await userEvent.click(botaoDetalhe(id));
  return aguardarDetalhe();
}

async function fecharDetalhe(): Promise<void> {
  await userEvent.click(within(secaoDetalhe()).getByRole("button", { name: "Fechar detalhe" }));
  expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
}

function statusDoDetalhe(): string {
  return within(secaoDetalhe()).getByText("Status", { selector: "dt" }).nextElementSibling?.textContent ?? "";
}

function statusNaLista(id: string): string {
  const cartao = within(screen.getByRole("list", { name: /^Ocorrências da página/ })).getByText(id).closest("li");
  return within(cartao as HTMLElement).getByText(/^(Recebida|Avaliada)$/).textContent ?? "";
}

function formulario(): HTMLElement | null {
  return screen.queryByLabelText("Observações");
}

async function avaliar(): Promise<void> {
  fireEvent.change(screen.getByLabelText("Observações"), { target: { value: TEXTO } });
  await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));
  await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));
}

async function atualizarLista(): Promise<void> {
  await userEvent.click(screen.getByRole("button", { name: "Atualizar lista" }));
}

async function revalidarSessao(token: string, itens: unknown[]): Promise<void> {
  programar(SESSAO, sessaoAtiva(token));
  programar(ocorrencias(0), pagina(0, itens, itens.length));
  const antes = quantas(ocorrencias(0));
  await act(async () => {
    window.dispatchEvent(new Event("focus"));
  });
  await waitFor(() => expect(quantas(ocorrencias(0))).toBe(antes + 1));
  await aguardarListagemPronta();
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
  Object.defineProperty(document, "visibilityState", { configurable: true, get: () => "visible" });
});

afterEach(() => {
  cleanup();
  expect(inesperadas).toEqual([]);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("estado AVALIADA monotônico entre listagem e detalhe", () => {
  it("após o sucesso, fechar e reabrir com GET obsoleto RECEBIDA mantém AVALIADA e sem formulário", async () => {
    await renderizarAutenticado();
    await abrirDetalhe(ID_A);
    programar(avaliacao(ID_A), confirmacao(ID_A));
    programar(detalhe(ID_A), detalheAvaliada(ID_A));
    programar(ocorrencias(0), pagina(0, [ITEM_A_AVALIADA, ITEM_B], 2));
    await avaliar();
    await waitFor(() => expect(quantas(ocorrencias(0))).toBe(2));
    await waitFor(() => expect(statusDoDetalhe()).toMatch(/Avaliada/));
    await fecharDetalhe();

    await abrirDetalhe(ID_A, detalheRecebida(ID_A, { podeAvaliar: true }));

    expect(statusDoDetalhe()).toMatch(/Avaliada/);
    expect(statusNaLista(ID_A)).toBe("Avaliada");
    expect(formulario()).toBeNull();
  });

  it("um GET de detalhe RECEBIDA iniciado antes da listagem observar AVALIADA não a sobrescreve ao chegar", async () => {
    await renderizarAutenticado();
    const lento = adiar(detalhe(ID_A));
    await userEvent.click(botaoDetalhe(ID_A));
    programar(ocorrencias(0), pagina(0, [ITEM_A_AVALIADA, ITEM_B], 2));
    await atualizarLista();
    await waitFor(() => expect(statusNaLista(ID_A)).toBe("Avaliada"));

    await resolver(lento, detalheRecebida(ID_A, { podeAvaliar: true }));

    await aguardarDetalhe();
    expect(statusDoDetalhe()).toMatch(/Avaliada/);
    expect(statusNaLista(ID_A)).toBe("Avaliada");
    expect(formulario()).toBeNull();
  });

  it("AVALIADA observada primeiro no detalhe é refletida na listagem, inclusive diante de listagem obsoleta", async () => {
    await renderizarAutenticado();
    await abrirDetalhe(ID_A, detalheAvaliada(ID_A));
    expect(statusNaLista(ID_A)).toBe("Avaliada");

    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));
    await atualizarLista();
    await waitFor(() => expect(quantas(ocorrencias(0))).toBe(2));
    await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));

    expect(statusNaLista(ID_A)).toBe("Avaliada");
    expect(statusDoDetalhe()).toMatch(/Avaliada/);
  });

  it("AVALIADA observada primeiro na listagem é refletida no detalhe aberto depois, sem formulário", async () => {
    await renderizarAutenticado();
    programar(ocorrencias(0), pagina(0, [ITEM_A_AVALIADA, ITEM_B], 2));
    await atualizarLista();
    await waitFor(() => expect(statusNaLista(ID_A)).toBe("Avaliada"));

    await abrirDetalhe(ID_A, detalheRecebida(ID_A, { podeAvaliar: true }));

    expect(statusDoDetalhe()).toMatch(/Avaliada/);
    expect(formulario()).toBeNull();
  });

  it("mantém AVALIADA ao trocar de página e retornar com listagem obsoleta", async () => {
    await renderizarAutenticado([ITEM_A_AVALIADA], 21);
    programar(ocorrencias(1), pagina(1, [ITEM_C], 21));
    await userEvent.click(screen.getByRole("button", { name: "Próxima" }));
    await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").textContent).toMatch(/página 2 de 2/));
    programar(ocorrencias(0), pagina(0, [ITEM_A], 21));

    await userEvent.click(screen.getByRole("button", { name: "Anterior" }));

    await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").textContent).toMatch(/página 1 de 2/));
    expect(statusNaLista(ID_A)).toBe("Avaliada");
    await abrirDetalhe(ID_A, detalheRecebida(ID_A, { podeAvaliar: true }));
    expect(statusDoDetalhe()).toMatch(/Avaliada/);
    expect(formulario()).toBeNull();
  });

  it("não aplica à geração seguinte o que foi observado na geração anterior", async () => {
    await renderizarAutenticado();
    await abrirDetalhe(ID_A, detalheAvaliada(ID_A));
    await fecharDetalhe();
    expect(statusNaLista(ID_A)).toBe("Avaliada");

    await revalidarSessao("csrf-da-geracao-seguinte", [ITEM_A, ITEM_B]);

    expect(statusNaLista(ID_A)).toBe("Recebida");
    await abrirDetalhe(ID_A, detalheRecebida(ID_A, { podeAvaliar: true }));
    expect(statusDoDetalhe()).toMatch(/Recebida/);
    expect(formulario()).not.toBeNull();
  });
});

describe("negativa ACESSO_NEGADO preservada na geração", () => {
  async function negarAvaliacaoDeA(): Promise<void> {
    await abrirDetalhe(ID_A);
    programar(avaliacao(ID_A), rejeicao(403, "ACESSO_NEGADO"));
    programar(detalhe(ID_A), detalheRecebida(ID_A, { podeAvaliar: true }));
    await avaliar();
    await waitFor(() => expect(quantas(detalhe(ID_A))).toBe(2));
    await waitFor(() =>
      expect(within(secaoDetalhe()).getByTestId("aviso-detalhe").textContent).toMatch(/não tem permissão para avaliar/i),
    );
    expect(formulario()).toBeNull();
  }

  it("mantém o formulário indisponível ao fechar e reabrir, mesmo com GET posterior podeAvaliar true", async () => {
    await renderizarAutenticado();
    await negarAvaliacaoDeA();
    await fecharDetalhe();

    await abrirDetalhe(ID_A, detalheRecebida(ID_A, { podeAvaliar: true }));

    expect(statusDoDetalhe()).toMatch(/Recebida/);
    expect(formulario()).toBeNull();
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("não contamina a capacidade de outra ocorrência", async () => {
    await renderizarAutenticado();
    await negarAvaliacaoDeA();
    await fecharDetalhe();

    await abrirDetalhe(ID_B, detalheRecebida(ID_B, { podeAvaliar: true }));

    expect(formulario()).not.toBeNull();
  });

  it("preserva a negativa durante a paginação e consultas subsequentes", async () => {
    await renderizarAutenticado([ITEM_A], 21);
    await negarAvaliacaoDeA();
    await fecharDetalhe();
    programar(ocorrencias(1), pagina(1, [ITEM_C], 21));
    await userEvent.click(screen.getByRole("button", { name: "Próxima" }));
    await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").textContent).toMatch(/página 2 de 2/));
    programar(ocorrencias(0), pagina(0, [ITEM_A], 21));
    await userEvent.click(screen.getByRole("button", { name: "Anterior" }));
    await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").textContent).toMatch(/página 1 de 2/));

    await abrirDetalhe(ID_A, detalheRecebida(ID_A, { podeAvaliar: true }));

    expect(formulario()).toBeNull();
  });

  it("não reutiliza a negativa depois que a geração autenticada é substituída", async () => {
    await renderizarAutenticado();
    await negarAvaliacaoDeA();
    await fecharDetalhe();

    await revalidarSessao("csrf-da-geracao-seguinte", [ITEM_A, ITEM_B]);
    await abrirDetalhe(ID_A, detalheRecebida(ID_A, { podeAvaliar: true }));

    expect(formulario()).not.toBeNull();
  });

  it("CSRF_INVALIDO não é classificado como negativa de autorização: o formulário volta ao reabrir", async () => {
    await renderizarAutenticado();
    await abrirDetalhe(ID_A);
    programar(avaliacao(ID_A), rejeicao(403, "CSRF_INVALIDO"));
    await avaliar();
    await waitFor(() =>
      expect(within(secaoDetalhe()).getByTestId("aviso-detalhe").textContent).toMatch(/validação de segurança/i),
    );
    await fecharDetalhe();

    await abrirDetalhe(ID_A, detalheRecebida(ID_A, { podeAvaliar: true }));

    expect(formulario()).not.toBeNull();
  });

  it("CENTRAL sem capacidade continua sem formulário e REGULADOR com capacidade continua com formulário", async () => {
    await renderizarAutenticado();

    await abrirDetalhe(ID_A, detalheRecebida(ID_A, { podeAvaliar: false }));
    expect(formulario()).toBeNull();
    await fecharDetalhe();

    await abrirDetalhe(ID_B, detalheRecebida(ID_B, { podeAvaliar: true }));
    expect(formulario()).not.toBeNull();
  });
});

describe("retorno de foco ao fechar o detalhe", () => {
  it("devolve o foco ao botão de origem quando ele ainda existe", async () => {
    await renderizarAutenticado();
    await abrirDetalhe(ID_A);

    await fecharDetalhe();

    expect(document.activeElement).toBe(botaoDetalhe(ID_A));
  });

  it("move o foco para um elemento estável da listagem quando o botão de origem desapareceu na paginação", async () => {
    await renderizarAutenticado([ITEM_A], 21);
    await abrirDetalhe(ID_A);
    programar(ocorrencias(1), pagina(1, [ITEM_C], 21));
    await userEvent.click(screen.getByRole("button", { name: "Próxima" }));
    await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").textContent).toMatch(/página 2 de 2/));
    expect(screen.queryByRole("button", { name: new RegExp(`da ocorrência ${ID_A}$`) })).toBeNull();

    await fecharDetalhe();

    expect(document.activeElement).not.toBe(document.body);
    expect(screen.getByTestId("lista-ocorrencias").contains(document.activeElement)).toBe(true);
    expect(document.activeElement).toBe(screen.getByRole("heading", { level: 2, name: "Ocorrências" }));
    expect(screen.getByTestId("lista-ocorrencias").textContent).toMatch(/página 2 de 2/);
  });
});

describe("propriedades independentes do mecanismo de observação", () => {
  it("um GET AVALIADA isolado não é tratado como sucesso nem autoria de uma tentativa", async () => {
    await renderizarAutenticado();

    await abrirDetalhe(ID_A, detalheAvaliada(ID_A));

    expect(screen.getByTestId("aviso-detalhe").textContent).not.toMatch(/Avaliação registrada/);
    expect(quantas(avaliacao(ID_A))).toBe(0);
    expect(formulario()).toBeNull();
  });

  it("em StrictMode a negativa sobrevive a fechar e reabrir sem repetir o POST", async () => {
    adiar(SESSAO);
    programar(SESSAO, sessaoAtiva());
    adiar(ocorrencias(0));
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));
    render(
      <StrictMode>
        <AreaProfissional />
      </StrictMode>,
    );
    await aguardarListagemPronta();
    adiar(detalhe(ID_A));
    await abrirDetalhe(ID_A);
    programar(avaliacao(ID_A), rejeicao(403, "ACESSO_NEGADO"));
    programar(detalhe(ID_A), detalheRecebida(ID_A, { podeAvaliar: true }));
    await avaliar();
    await waitFor(() => expect(quantas(detalhe(ID_A))).toBe(3));
    await waitFor(() => expect(formulario()).toBeNull());
    await fecharDetalhe();

    adiar(detalhe(ID_A));
    await abrirDetalhe(ID_A, detalheRecebida(ID_A, { podeAvaliar: true }));

    expect(formulario()).toBeNull();
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("não persiste observações em armazenamento do navegador nem em cookies", async () => {
    await renderizarAutenticado();
    await abrirDetalhe(ID_A);
    programar(avaliacao(ID_A), rejeicao(403, "ACESSO_NEGADO"));
    programar(detalhe(ID_A), detalheAvaliada(ID_A));
    await avaliar();
    await waitFor(() => expect(quantas(detalhe(ID_A))).toBe(2));

    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
    expect(document.cookie).toBe("");
  });
});
