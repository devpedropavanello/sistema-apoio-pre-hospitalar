import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { StrictMode } from "react";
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
const AVALIADA_EM = "2026-11-14T15:00:00.123456Z";
const TEXTO = "  Paciente estável <b>sem negrito</b>\nSegunda linha  ";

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

function pagina(page: number, itens: unknown[], totalElementos: number): Response {
  return json(200, { itens, page, size: 20, totalElementos, totalPaginas: Math.ceil(totalElementos / 20) });
}

type OpcoesDetalhe = {
  status?: "RECEBIDA" | "AVALIADA";
  podeAvaliar?: boolean;
  localizacao?: unknown;
  descricao?: string;
  avaliacao?: unknown;
};

function corpoDetalhe(id: string, opcoes: OpcoesDetalhe = {}): unknown {
  return {
    ocorrencia: {
      id,
      status: opcoes.status ?? "RECEBIDA",
      registradaEm: "2026-10-20T15:00:00.123456Z",
      descricao: opcoes.descricao ?? "Descrição sintética.",
      telefoneContato: "+5500000000000",
      localizacao: opcoes.localizacao ?? { latitude: 0, longitude: 0, enderecoInformado: null },
      ...(opcoes.avaliacao === undefined ? {} : { avaliacao: opcoes.avaliacao }),
    },
    podeAvaliar: opcoes.podeAvaliar ?? true,
  };
}

const detalheRecebida = (id: string, opcoes: OpcoesDetalhe = {}) => json(200, corpoDetalhe(id, opcoes));
const detalheAvaliada = (id: string) => json(200, corpoDetalhe(id, { status: "AVALIADA", podeAvaliar: false }));
const confirmacao = (id: string) => json(200, { id, status: "AVALIADA", avaliadaEm: AVALIADA_EM });
const rejeicao = (status: number, codigo: string, extras: object = {}) =>
  json(status, { codigo, mensagem: "mensagem do servidor que não deve aparecer", ...extras });
const incerta = (status: number, codigo: string) => rejeicao(status, codigo, { avaliacaoIncerta: true });

async function resolver(adiada: Adiada, resposta: Response): Promise<void> {
  await act(async () => {
    adiada.resolver(resposta);
  });
}

async function renderizarAutenticado(itens: unknown[] = [ITEM_A, ITEM_B], total = itens.length) {
  programar(SESSAO, sessaoAtiva());
  programar(ocorrencias(0), pagina(0, itens, total));
  const resultado = render(<AreaProfissional />);
  await screen.findByRole("heading", { level: 2, name: "Ocorrências" });
  await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));
  return resultado;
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

function listaDeOcorrencias(): HTMLElement {
  return screen.getByRole("list", { name: /^Ocorrências da página/ });
}

function valorDe(secao: HTMLElement, termo: string): string | null {
  const dt = within(secao).getByText(termo, { selector: "dt" });
  return dt.nextElementSibling?.textContent ?? null;
}

function campo(): HTMLTextAreaElement {
  return screen.getByLabelText("Observações") as HTMLTextAreaElement;
}

function digitar(texto = TEXTO): void {
  fireEvent.change(campo(), { target: { value: texto } });
}

async function revisar(texto = TEXTO): Promise<void> {
  digitar(texto);
  await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));
}

async function confirmar(): Promise<void> {
  await userEvent.click(screen.getByRole("button", { name: "Confirmar avaliação" }));
}

function expectSemFormulario(): void {
  expect(screen.queryByLabelText("Observações")).toBeNull();
  expect(screen.queryByRole("heading", { name: "Revisar avaliação" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Confirmar avaliação" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Revisar avaliação" })).toBeNull();
}

function avisoDetalhe(): HTMLElement {
  return screen.getByTestId("aviso-detalhe");
}

function vinculoDe(chave: string): string | null {
  return new Headers(chamadas.find((chamada) => chamada.chave === chave)?.init.headers).get("x-csrf-token");
}

function corpoDoPost(id: string): unknown {
  const envio = chamadas.find((chamada) => chamada.chave === avaliacao(id));
  return JSON.parse(String(envio?.init.body)) as unknown;
}

async function preparar(opcoes: { estrito?: boolean } = {}): Promise<void> {
  if (opcoes.estrito) {
    adiar(SESSAO);
    programar(SESSAO, sessaoAtiva());
    adiar(ocorrencias(0));
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));
    render(
      <StrictMode>
        <AreaProfissional />
      </StrictMode>,
    );
    await screen.findByRole("heading", { level: 2, name: "Ocorrências" });
    await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));
    adiar(detalhe(ID_A));
  } else {
    await renderizarAutenticado([ITEM_A, ITEM_B], 2);
  }
  await abrirDetalhe(ID_A);
  await revisar();
}

function programarEnvioConfirmado(id: string): void {
  programar(avaliacao(id), confirmacao(id));
  programar(detalhe(id), detalheAvaliada(id));
  programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));
}

function definirVisibilidade(estado: DocumentVisibilityState): void {
  Object.defineProperty(document, "visibilityState", { configurable: true, get: () => estado });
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

describe("consulta de detalhe", () => {
  it("seleciona a ocorrência, consulta somente o GET do BFF e apresenta o detalhe após a listagem", async () => {
    await renderizarAutenticado();

    const secao = await abrirDetalhe(ID_A, detalheRecebida(ID_A, { descricao: "Texto <b>literal</b> & mais" }));

    expect(within(secao).getByRole("heading", { level: 3, name: "Detalhe da ocorrência" })).toBeTruthy();
    expect(valorDe(secao, "Identificador")).toBe(ID_A);
    expect(valorDe(secao, "Status")).toMatch(/Recebida/);
    expect(valorDe(secao, "Registrada em")).toBe("20/10/2026, 12:00:00 (Brasília)");
    expect(valorDe(secao, "Relato do cidadão")).toBe("Texto <b>literal</b> & mais");
    expect(valorDe(secao, "Contato")).toBe("+5500000000000");
    expect(secao.querySelector("b")).toBeNull();
    const lista = listaDeOcorrencias();
    expect(lista.compareDocumentPosition(secao) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    expect(quantas(ocorrencias(0))).toBe(1);
    expect(quantas(detalhe(ID_A))).toBe(1);
    expect(document.activeElement).toBe(within(secao).getByRole("heading", { level: 3 }));
  });

  it("apresenta o mesmo horário de Brasília na lista e no detalhe, preservando o instante ISO em time[datetime]", async () => {
    await renderizarAutenticado();
    const linha = botaoDetalhe(ID_A).closest("li") as HTMLElement;
    const instanteDaLista = linha.querySelector("time") as HTMLTimeElement;

    const secao = await abrirDetalhe(ID_A);
    const instanteDoDetalhe = secao.querySelector("time") as HTMLTimeElement;

    expect(instanteDaLista.getAttribute("datetime")).toBe("2026-10-20T15:00:00.123456Z");
    expect(instanteDoDetalhe.getAttribute("datetime")).toBe("2026-10-20T15:00:00.123456Z");
    expect(instanteDoDetalhe.textContent).toBe(instanteDaLista.textContent);
    expect(instanteDoDetalhe.textContent).toBe("20/10/2026, 12:00:00 (Brasília)");
  });

  it("preserva coordenadas zero e apresenta campos opcionais ausentes", async () => {
    await renderizarAutenticado();

    const secao = await abrirDetalhe(ID_A);

    expect(valorDe(secao, "Latitude")).toBe("0");
    expect(valorDe(secao, "Longitude")).toBe("0");
    expect(valorDe(secao, "Endereço informado")).toBe("Não informado");
  });

  it("apresenta endereço sem coordenadas", async () => {
    await renderizarAutenticado();

    const secao = await abrirDetalhe(
      ID_A,
      detalheRecebida(ID_A, {
        localizacao: { latitude: null, longitude: null, enderecoInformado: "Rua Fictícia, 10" },
      }),
    );

    expect(valorDe(secao, "Latitude")).toBe("Não informada");
    expect(valorDe(secao, "Longitude")).toBe("Não informada");
    expect(valorDe(secao, "Endereço informado")).toBe("Rua Fictícia, 10");
  });

  it("anuncia o carregamento e não atribui significado clínico ao estado AVALIADA", async () => {
    await renderizarAutenticado();
    const pendente = adiar(detalhe(ID_A));
    await userEvent.click(botaoDetalhe(ID_A));

    expect(secaoDetalhe().getAttribute("aria-busy")).toBe("true");
    expect(secaoDetalhe().textContent).toMatch(/Carregando o detalhe da ocorrência/);

    await resolver(pendente, detalheAvaliada(ID_A));

    const secao = await aguardarDetalhe();
    expect(valorDe(secao, "Status")).toMatch(/Avaliada/);
    expect(secao.textContent).toMatch(/não indica prioridade clínica nem despacho/i);
  });

  it.each([
    ["REGULADOR (podeAvaliar true)", { podeAvaliar: true }, true],
    ["CENTRAL (podeAvaliar false)", { podeAvaliar: false }, false],
  ])("%s: formulário somente quando podeAvaliar é true", async (_caso, opcoes, esperado) => {
    await renderizarAutenticado();

    await abrirDetalhe(ID_A, detalheRecebida(ID_A, opcoes));

    expect(screen.queryByLabelText("Observações") !== null).toBe(esperado);
  });

  it("não apresenta formulário para ocorrência AVALIADA nem quando podeAvaliar está ausente", async () => {
    await renderizarAutenticado();
    await abrirDetalhe(ID_A, detalheAvaliada(ID_A));
    expect(screen.queryByLabelText("Observações")).toBeNull();

    const semCampo = corpoDetalhe(ID_B) as { podeAvaliar?: boolean };
    delete semCampo.podeAvaliar;
    programar(detalhe(ID_B), json(200, semCampo));
    await userEvent.click(botaoDetalhe(ID_B));
    await waitFor(() => expect(valorDe(secaoDetalhe(), "Identificador")).toBe(ID_B));

    expect(screen.queryByLabelText("Observações")).toBeNull();
  });

  it("descarta a resposta da ocorrência anterior ao trocar a seleção durante o carregamento", async () => {
    await renderizarAutenticado();
    const lenta = adiar(detalhe(ID_A));
    await userEvent.click(botaoDetalhe(ID_A));
    programar(detalhe(ID_B), detalheRecebida(ID_B, { descricao: "Descrição de B" }));
    await userEvent.click(botaoDetalhe(ID_B));
    await waitFor(() => expect(valorDe(secaoDetalhe(), "Relato do cidadão")).toBe("Descrição de B"));

    await resolver(lenta, detalheRecebida(ID_A, { descricao: "Descrição de A" }));

    expect(valorDe(secaoDetalhe(), "Identificador")).toBe(ID_B);
    expect(document.body.textContent).not.toContain("Descrição de A");
  });

  it("uma resposta tardia de um detalhe fechado não produz efeitos na listagem", async () => {
    await renderizarAutenticado();
    const pendente = adiar(detalhe(ID_A));
    await userEvent.click(botaoDetalhe(ID_A));
    await userEvent.click(within(secaoDetalhe()).getByRole("button", { name: "Fechar detalhe" }));

    await resolver(pendente, detalheAvaliada(ID_A));

    expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
    expect(within(listaDeOcorrencias()).queryByText("Avaliada")).toBeNull();
    expect(within(listaDeOcorrencias()).getAllByText("Recebida")).toHaveLength(2);
  });

  it("mantém a página atual da listagem ao consultar o detalhe e permite fechar devolvendo o foco", async () => {
    const itensPagina2 = [{ ...ITEM_B, id: "11111111-2222-4333-8444-555555555555" }];
    await renderizarAutenticado([ITEM_A], 21);
    programar(ocorrencias(1), pagina(1, itensPagina2, 21));
    await userEvent.click(screen.getByRole("button", { name: "Próxima" }));
    await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").textContent).toMatch(/página 2 de 2/));
    const idSelecionado = itensPagina2[0]!.id;

    await abrirDetalhe(idSelecionado);
    expect(screen.getByTestId("lista-ocorrencias").textContent).toMatch(/página 2 de 2/);
    expect(quantas(ocorrencias(0))).toBe(1);
    expect(quantas(ocorrencias(1))).toBe(1);

    await userEvent.click(within(secaoDetalhe()).getByRole("button", { name: "Fechar detalhe" }));

    expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
    expect(document.activeElement).toBe(botaoDetalhe(idSelecionado));
    expect(screen.getByTestId("lista-ocorrencias").textContent).toMatch(/página 2 de 2/);
  });

  it.each([
    ["404", () => rejeicao(404, "OCORRENCIA_NAO_ENCONTRADA"), /ocorrência não foi encontrada/i],
    ["403", () => rejeicao(403, "ACESSO_NEGADO"), /não tem permissão para consultar o detalhe/i],
    ["500", () => rejeicao(500, "ERRO_INTERNO"), /falha interna ao consultar o detalhe/i],
    ["504", () => rejeicao(504, "TEMPO_ESGOTADO"), /excedeu o tempo limite/i],
    ["rede", () => new TypeError("Failed to fetch"), /não foi possível comunicar com o servidor/i],
    ["200 incompatível", () => json(200, { ocorrencia: {} }), /formato esperado/i],
  ])("apresenta erro de consulta (%s) sem formulário nem texto do servidor", async (_caso, entrega, mensagem) => {
    await renderizarAutenticado();

    const secao = await abrirDetalhe(ID_A, entrega());

    expect(within(secao).getByRole("alert").textContent).toMatch(mensagem);
    expect(document.body.textContent).not.toContain("mensagem do servidor");
    expect(screen.queryByLabelText("Observações")).toBeNull();
  });

  it("permite tentar novamente depois de um erro de consulta", async () => {
    await renderizarAutenticado();
    await abrirDetalhe(ID_A, rejeicao(500, "ERRO_INTERNO"));
    programar(detalhe(ID_A), detalheRecebida(ID_A));

    await userEvent.click(within(secaoDetalhe()).getByRole("button", { name: "Tentar novamente" }));

    await waitFor(() => expect(valorDe(secaoDetalhe(), "Identificador")).toBe(ID_A));
    expect(quantas(detalhe(ID_A))).toBe(2);
  });

  it("sessão expirada (401) na consulta oculta os dados e solicita nova autenticação", async () => {
    await renderizarAutenticado();
    programar(detalhe(ID_A), rejeicao(401, "SESSAO_AUSENTE", { autenticado: false }));

    await userEvent.click(botaoDetalhe(ID_A));

    expect(await screen.findByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
    expect(screen.queryByTestId("lista-ocorrencias")).toBeNull();
  });

  it("503 do provedor consulta a sessão uma vez: ausente oculta os dados", async () => {
    await renderizarAutenticado();
    programar(detalhe(ID_A), rejeicao(503, "PROVEDOR_INDISPONIVEL"));
    programar(SESSAO, sessaoAusente());

    await userEvent.click(botaoDetalhe(ID_A));

    expect(await screen.findByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
  });

  it("marca a linha selecionada e aceita nova seleção da ocorrência", async () => {
    await renderizarAutenticado();
    await abrirDetalhe(ID_A);

    expect(botaoDetalhe(ID_A).getAttribute("aria-current")).toBe("true");
    expect(botaoDetalhe(ID_B).getAttribute("aria-current")).toBeNull();

    await abrirDetalhe(ID_B);

    expect(botaoDetalhe(ID_B).getAttribute("aria-current")).toBe("true");
    expect(botaoDetalhe(ID_A).getAttribute("aria-current")).toBeNull();
  });
});

describe("avaliação do médico regulador no detalhe", () => {
  const TITULO = "Avaliação do médico regulador";
  const PERSISTIDAS = "Paciente estável, orientação: acionar unidade básica.\nSegunda linha <b>sem negrito</b> & ação 𝄞";
  const REGISTRADA = { observacoes: PERSISTIDAS, avaliadaEm: AVALIADA_EM };
  const detalheComAvaliacao = (id: string, avaliacaoRegistrada: unknown = REGISTRADA) =>
    json(200, corpoDetalhe(id, { status: "AVALIADA", podeAvaliar: false, avaliacao: avaliacaoRegistrada }));

  function secaoAvaliacao(): HTMLElement | null {
    return within(secaoDetalhe()).queryByRole("region", { name: TITULO });
  }

  it("CENTRAL visualiza as observações e a data registradas, sem controles de avaliação", async () => {
    await renderizarAutenticado();

    await abrirDetalhe(ID_A, detalheComAvaliacao(ID_A));

    const registrada = secaoAvaliacao() as HTMLElement;
    expect(registrada).not.toBeNull();
    expect(within(registrada).getByRole("heading", { level: 4, name: TITULO })).toBeTruthy();
    expect(valorDe(registrada, "Observações registradas")).toBe(PERSISTIDAS);
    expect(valorDe(registrada, "Avaliada em")).toBe("14/11/2026, 12:00:00 (Brasília)");
    expect(registrada.querySelector("time")?.getAttribute("datetime")).toBe(AVALIADA_EM);
    expect(registrada.querySelector("b")).toBeNull();
    expect(within(registrada).queryByRole("button")).toBeNull();
    expect(within(registrada).queryByRole("textbox")).toBeNull();
    expectSemFormulario();
    expect(vinculoDe(detalhe(ID_A))).toBe(TOKEN_CSRF);
    const cabecalhos = new Headers(chamadas.find((chamada) => chamada.chave === detalhe(ID_A))?.init.headers);
    expect(cabecalhos.get("x-incluir-avaliacao")).toBe("true");
  });

  it("posiciona a seção imediatamente após o cabeçalho com o status e antes da nota e dos cartões", async () => {
    await renderizarAutenticado();

    const secao = await abrirDetalhe(ID_A, detalheComAvaliacao(ID_A));

    const registrada = secaoAvaliacao() as HTMLElement;
    const cabecalho = registrada.previousElementSibling as HTMLElement;
    expect(within(cabecalho).getByRole("heading", { level: 3, name: "Detalhe da ocorrência" })).toBeTruthy();
    expect(valorDe(cabecalho, "Status")).toMatch(/Avaliada/);
    expect(registrada.nextElementSibling?.textContent).toMatch(/não indica prioridade clínica nem despacho/);
    const relato = within(secao).getByText("Relato do cidadão", { selector: "dt" });
    expect(registrada.compareDocumentPosition(relato) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("apresenta integralmente observações com 4.000 pontos de código", async () => {
    const longas = `${"Observação longa sem quebra ".repeat(100)}${"x".repeat(1200)}`;
    await renderizarAutenticado();

    await abrirDetalhe(ID_A, detalheComAvaliacao(ID_A, { observacoes: longas, avaliadaEm: AVALIADA_EM }));

    expect([...longas].length).toBe(4000);
    expect(valorDe(secaoAvaliacao() as HTMLElement, "Observações registradas")).toBe(longas);
  });

  it("não apresenta a seção para ocorrência RECEBIDA", async () => {
    await renderizarAutenticado();

    await abrirDetalhe(ID_A, detalheRecebida(ID_A, { podeAvaliar: false }));

    expect(secaoAvaliacao()).toBeNull();
    expect(screen.queryByText(TITULO)).toBeNull();
  });

  it("não apresenta a seção quando o BFF anterior não devolve a avaliação", async () => {
    await renderizarAutenticado();

    const secao = await abrirDetalhe(ID_A, detalheAvaliada(ID_A));

    expect(secaoAvaliacao()).toBeNull();
    expect(valorDe(secao, "Status")).toMatch(/Avaliada/);
    expect(secao.textContent).toMatch(/não indica prioridade clínica nem despacho/);
  });

  it("REGULADOR visualiza a avaliação somente após a releitura que confirma o texto persistido", async () => {
    await preparar();
    programar(avaliacao(ID_A), confirmacao(ID_A));
    const releitura = adiar(detalhe(ID_A));
    programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));

    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada/));
    expect(secaoAvaliacao()).toBeNull();
    expect(secaoDetalhe().textContent).not.toContain("sem negrito</b>\nSegunda linha");

    await resolver(releitura, detalheComAvaliacao(ID_A));

    await waitFor(() => expect(secaoAvaliacao()).not.toBeNull());
    expect(valorDe(secaoAvaliacao() as HTMLElement, "Observações registradas")).toBe(PERSISTIDAS);
    expect(valorDe(secaoAvaliacao() as HTMLElement, "Avaliada em")).toBe("14/11/2026, 12:00:00 (Brasília)");
    expectSemFormulario();
    expect(quantas(avaliacao(ID_A))).toBe(1);
    expect(quantas(detalhe(ID_A))).toBe(2);
  });
});

describe("formulário de avaliação", () => {
  it("revisa antes de enviar e envia somente observacoes, com o texto exato e o CSRF vinculado à geração", async () => {
    await preparar();

    expect(screen.getByTestId("revisao-observacoes").textContent).toBe(TEXTO);
    expect(quantas(avaliacao(ID_A))).toBe(0);
    expect(quantas(SESSAO)).toBe(1);
    expect(quantas(CSRF)).toBe(0);

    programarEnvioConfirmado(ID_A);
    await confirmar();

    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));
    expect(corpoDoPost(ID_A)).toEqual({ observacoes: TEXTO });
    expect(Object.keys(corpoDoPost(ID_A) as object)).toEqual(["observacoes"]);
    const envio = chamadas.find((chamada) => chamada.chave === avaliacao(ID_A));
    const cabecalhos = new Headers(envio?.init.headers);
    expect(cabecalhos.get("x-csrf-token")).toBe(TOKEN_CSRF);
    expect(cabecalhos.get("content-type")).toBe("application/json");
    const ordem = chamadas.map((chamada) => chamada.chave);
    expect(ordem.indexOf(SESSAO)).toBeLessThan(ordem.indexOf(ocorrencias(0)));
    expect(vinculoDe(ocorrencias(0))).toBe(TOKEN_CSRF);
    expect(quantas(SESSAO)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
    expect(document.body.textContent).not.toContain(TOKEN_CSRF);
    expect(document.documentElement.outerHTML).not.toContain(TOKEN_CSRF);
  });

  it("volta à edição a partir da revisão sem enviar nada", async () => {
    await preparar();

    await userEvent.click(screen.getByRole("button", { name: "Voltar à edição" }));

    expect(campo().value).toBe(TEXTO);
    expect(quantas(SESSAO)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
    expect(quantas(avaliacao(ID_A))).toBe(0);
  });

  it("não envia observações vazias", async () => {
    await renderizarAutenticado();
    await abrirDetalhe(ID_A);

    await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));

    expect(campo().getAttribute("aria-invalid")).toBe("true");
    expect(quantas(avaliacao(ID_A))).toBe(0);
    expect(quantas(SESSAO)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
  });

  it("um clique duplo e submissões repetidas geram um único POST", async () => {
    await preparar();
    const pendente = adiar(avaliacao(ID_A));
    const botao = screen.getByRole("button", { name: "Confirmar avaliação" });

    await userEvent.dblClick(botao);
    fireEvent.submit(botao.closest("form") as HTMLFormElement);
    fireEvent.submit(botao.closest("form") as HTMLFormElement);
    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));

    expect(quantas(SESSAO)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
    programar(detalhe(ID_A), detalheAvaliada(ID_A));
    programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));
    await resolver(pendente, confirmacao(ID_A));

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada/));
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("submissões disparadas antes da nova renderização geram um único CSRF e um único POST", async () => {
    await preparar();
    const pendente = adiar(avaliacao(ID_A));
    const formulario = screen.getByRole("button", { name: "Confirmar avaliação" }).closest("form") as HTMLFormElement;

    await act(async () => {
      formulario.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true }));
      formulario.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true }));
      formulario.dispatchEvent(new Event("submit", { bubbles: true, cancelable: true }));
    });
    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));

    expect(quantas(SESSAO)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
    programar(detalhe(ID_A), detalheAvaliada(ID_A));
    programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));
    await resolver(pendente, confirmacao(ID_A));
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada/));
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("durante o envio, bloqueia o formulário, o fechamento e a troca de seleção", async () => {
    await preparar();
    const pendente = adiar(avaliacao(ID_A));

    await confirmar();

    await waitFor(() => expect(screen.getByText("Enviando avaliação…")).toBeTruthy());
    expect((screen.getByRole("button", { name: "Confirmar avaliação" }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole("button", { name: "Voltar à edição" }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole("button", { name: "Fechar detalhe" }) as HTMLButtonElement).disabled).toBe(true);
    expect(botaoDetalhe(ID_B).disabled).toBe(true);

    programar(detalhe(ID_A), detalheAvaliada(ID_A));
    programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));
    await resolver(pendente, confirmacao(ID_A));
    await waitFor(() => expect(botaoDetalhe(ID_B).disabled).toBe(false));
  });

  it("não atualiza de forma otimista: o estado só muda após a confirmação do BFF", async () => {
    await preparar();
    const pendente = adiar(avaliacao(ID_A));
    await confirmar();
    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));

    expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Recebida/);
    expect(screen.getByTestId("lista-ocorrencias").textContent).not.toMatch(/Avaliada/);

    programar(detalhe(ID_A), detalheAvaliada(ID_A));
    programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));
    await resolver(pendente, confirmacao(ID_A));
    await waitFor(() => expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Avaliada/));
  });

  it.each([
    ["OBRIGATORIO", /obrigatórias/i],
    ["TAMANHO_EXCEDIDO", /4\.000/],
    ["FORMATO_INVALIDO", /caracteres não permitidos/i],
  ])("422 %s é associado ao campo, devolve à edição com o texto e não repete o POST", async (codigo, mensagem) => {
    await preparar();
    programar(avaliacao(ID_A), rejeicao(422, codigo, { campo: "observacoes" }));

    await confirmar();

    await waitFor(() => expect(campo().getAttribute("aria-invalid")).toBe("true"));
    expect(campo().value).toBe(TEXTO);
    expect(document.activeElement).toBe(campo());
    const descricao = campo().getAttribute("aria-describedby")?.split(" ").at(-1) ?? "";
    expect(document.getElementById(descricao)?.textContent).toMatch(mensagem);
    expect(quantas(avaliacao(ID_A))).toBe(1);
    expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Recebida/);
  });

  it("a confirmação não obtém um novo CSRF: o POST é a única requisição disparada", async () => {
    await preparar();
    const antes = chamadas.length;
    const pendente = adiar(avaliacao(ID_A));

    await confirmar();
    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));

    expect(chamadas.slice(antes).map((chamada) => chamada.chave)).toEqual([avaliacao(ID_A)]);
    programar(detalhe(ID_A), detalheAvaliada(ID_A));
    programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));
    await resolver(pendente, confirmacao(ID_A));
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada/));
    expect(quantas(SESSAO)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
  });
});

describe("revisão integrada ao detalhe", () => {
  it("identifica a ocorrência revisada, preserva o texto integral e não envia POST antes da confirmação", async () => {
    await preparar();

    const revisao = screen.getByRole("heading", { level: 4, name: "Revisar avaliação" }).parentElement as HTMLElement;
    expect(within(revisao).getByText(ID_A)).toBeTruthy();
    expect(screen.getByTestId("revisao-observacoes").textContent).toBe(TEXTO);
    expect(within(secaoDetalhe()).getAllByRole("heading", { level: 4 }).map((titulo) => titulo.textContent)).toEqual([
      "Revisar avaliação",
    ]);
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(quantas(avaliacao(ID_A))).toBe(0);

    await userEvent.click(screen.getByRole("button", { name: "Voltar à edição" }));

    expect(campo().value).toBe(TEXTO);
    expect(quantas(avaliacao(ID_A))).toBe(0);
  });
});

describe("sucesso da avaliação", () => {
  it("o comprovante oferece retorno à lista pelo fechamento existente, devolvendo o foco ao card de origem", async () => {
    await preparar();
    programarEnvioConfirmado(ID_A);
    await confirmar();
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada/));

    await userEvent.click(within(avisoDetalhe()).getByRole("button", { name: "Voltar às ocorrências" }));

    expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
    expect(document.activeElement).toBe(botaoDetalhe(ID_A));
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("atualiza o detalhe e a listagem para AVALIADA, encerra a edição e confirma de forma acessível", async () => {
    await preparar();
    programarEnvioConfirmado(ID_A);

    await confirmar();

    await waitFor(() => expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Avaliada/));
    expect(screen.queryByLabelText("Observações")).toBeNull();
    expect(screen.queryByRole("button", { name: "Confirmar avaliação" })).toBeNull();
    expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada.*registrada em 14\/11\/2026, 12:00:00 \(Brasília\)/);
    expect(avisoDetalhe().textContent).toMatch(/não pode ser sobrescrita/i);
    expect(document.activeElement).toBe(
      within(avisoDetalhe())
        .getByText(/Avaliação registrada/)
        .closest("p"),
    );
    await waitFor(() => expect(within(listaDeOcorrencias()).getAllByText("Avaliada")).toHaveLength(1));
    expect(quantas(detalhe(ID_A))).toBe(2);
    expect(quantas(ocorrencias(0))).toBe(2);
  });

  it("uma releitura obsoleta com RECEBIDA não restaura o estado anterior no detalhe nem na listagem", async () => {
    await preparar();
    programar(avaliacao(ID_A), confirmacao(ID_A));
    programar(detalhe(ID_A), detalheRecebida(ID_A));
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));

    await confirmar();

    await waitFor(() => expect(quantas(ocorrencias(0))).toBe(2));
    await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));
    expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Avaliada/);
    expect(within(listaDeOcorrencias()).getAllByText("Avaliada")).toHaveLength(1);
    expectSemFormulario();
  });

  it("preserva a confirmação quando a releitura do detalhe falha e informa a atualização incompleta", async () => {
    await preparar();
    programar(avaliacao(ID_A), confirmacao(ID_A));
    programar(detalhe(ID_A), new TypeError("Failed to fetch"));
    programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));

    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/atualização do detalhe não foi concluída/i));
    expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada/);
    expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Avaliada/);
    expectSemFormulario();
  });

  it("uma resposta tardia da avaliação não altera outra ocorrência selecionada", async () => {
    await preparar();
    const pendente = adiar(avaliacao(ID_A));
    await confirmar();
    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));

    expect(botaoDetalhe(ID_B).disabled).toBe(true);
    programar(detalhe(ID_A), detalheAvaliada(ID_A));
    programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));
    await resolver(pendente, confirmacao(ID_A));
    await waitFor(() => expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Avaliada/));

    expect(valorDe(secaoDetalhe(), "Identificador")).toBe(ID_A);
  });
});

describe("falhas determinísticas da avaliação", () => {
  async function falhar(entrega: Response): Promise<void> {
    await preparar();
    programar(avaliacao(ID_A), entrega);
    await confirmar();
  }

  it("403 de CSRF informa rejeição de segurança sem afirmar avaliação realizada", async () => {
    await falhar(rejeicao(403, "CSRF_INVALIDO"));

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/validação de segurança/i));
    expect(avisoDetalhe().textContent).not.toMatch(/registrada em/i);
    expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Recebida/);
    expect(document.activeElement).toBe(
      within(avisoDetalhe())
        .getByText(/validação de segurança/i)
        .closest("p"),
    );
  });

  it("403 de autorização remove a capacidade de avaliar e atualiza o detalhe, mesmo que ele ainda indique podeAvaliar", async () => {
    await preparar();
    programar(avaliacao(ID_A), rejeicao(403, "ACESSO_NEGADO"));
    programar(detalhe(ID_A), detalheRecebida(ID_A, { podeAvaliar: true }));

    await confirmar();

    await waitFor(() => expect(quantas(detalhe(ID_A))).toBe(2));
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/não tem permissão para avaliar/i));
    expectSemFormulario();
    expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Recebida/);
  });

  it("404 informa ocorrência não encontrada", async () => {
    await falhar(rejeicao(404, "OCORRENCIA_NAO_ENCONTRADA"));

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/não foi encontrada/i));
    expect(avisoDetalhe().textContent).toMatch(/não foi registrada/i);
  });

  it("400 informa requisição inválida sem registrar avaliação", async () => {
    await falhar(rejeicao(400, "CORPO_INVALIDO"));

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/inválida/i));
    expect(avisoDetalhe().textContent).toMatch(/não foi registrada/i);
  });

  it("500 antes do envio informa que a avaliação não foi registrada, sem tratar como incerta", async () => {
    await falhar(rejeicao(500, "ERRO_INTERNO"));

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/falha interna antes do envio/i));
    expect(avisoDetalhe().textContent).toMatch(/não foi registrada/i);
    expect(quantas(detalhe(ID_A))).toBe(1);
    expect((screen.getByRole("button", { name: "Confirmar avaliação" }) as HTMLButtonElement).disabled).toBe(false);
  });

  it("401 de sessão limpa os dados profissionais e solicita autenticação", async () => {
    await falhar(rejeicao(401, "SESSAO_AUSENTE", { autenticado: false }));

    expect(await screen.findByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(screen.getByTestId("aviso-sessao").textContent).toMatch(/não está mais ativa/i);
    expect(document.body.textContent).not.toContain("Paciente estável");
    expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
  });

  it("401 de Bearer rejeitado revalida a sessão e, estando ausente, solicita autenticação", async () => {
    await preparar();
    programar(avaliacao(ID_A), rejeicao(401, "AUTENTICACAO_REJEITADA", { autenticado: false }));
    programar(SESSAO, sessaoAusente());

    await confirmar();

    expect(await screen.findByRole("button", { name: "Acessar o sistema" })).toBeTruthy();
    expect(quantas(avaliacao(ID_A))).toBe(1);
    expect(document.body.textContent).not.toContain("Paciente estável");
  });

  it("401 de Bearer rejeitado com sessão não confirmada mantém o aviso e não afirma avaliação realizada", async () => {
    await preparar();
    programar(avaliacao(ID_A), rejeicao(401, "AUTENTICACAO_REJEITADA", { autenticado: false }));
    programar(SESSAO, new TypeError("Failed to fetch"));

    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/rejeitou a credencial/i));
    expect(avisoDetalhe().textContent).toMatch(/não foi registrada/i);
    expect(avisoDetalhe().textContent).toMatch(/não foi possível confirmar o estado da sessão/i);
  });
});

describe("reconciliação de conflitos e resultados indeterminados", () => {
  async function enviarCom(entrega: Entrega, programarDepois: () => void = () => undefined): Promise<void> {
    await preparar();
    programar(avaliacao(ID_A), entrega);
    programarDepois();
    await confirmar();
  }

  const listaAvaliada = () => programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));

  it("409 consulta novamente o detalhe sem repetir o POST e informa que a ocorrência já está avaliada", async () => {
    await enviarCom(rejeicao(409, "OCORRENCIA_JA_AVALIADA"), () => {
      programar(detalhe(ID_A), detalheAvaliada(ID_A));
      listaAvaliada();
    });

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/já havia sido avaliada/i));
    expect(avisoDetalhe().textContent).toMatch(/nenhuma avaliação foi sobrescrita/i);
    expect(avisoDetalhe().textContent).not.toMatch(/Avaliação registrada/);
    expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Avaliada/);
    expectSemFormulario();
    expect(quantas(avaliacao(ID_A))).toBe(1);
    expect(quantas(detalhe(ID_A))).toBe(2);
  });

  it("409 com a consulta ainda RECEBIDA informa a divergência sem repetir o POST", async () => {
    await enviarCom(rejeicao(409, "OCORRENCIA_JA_AVALIADA"), () => programar(detalhe(ID_A), detalheRecebida(ID_A)));

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/ainda a apresenta como RECEBIDA/i));
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("409 com falha na consulta mantém a informação do serviço e oferece nova consulta", async () => {
    await enviarCom(rejeicao(409, "OCORRENCIA_JA_AVALIADA"), () =>
      programar(detalhe(ID_A), new TypeError("Failed to fetch")),
    );

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/não foi possível atualizar a consulta/i));
    expect(screen.getByRole("button", { name: "Consultar novamente" })).toBeTruthy();
    expect((screen.getByRole("button", { name: "Revisar avaliação" }) as HTMLButtonElement).disabled).toBe(true);
  });

  it("resultado indeterminado seguido de GET AVALIADA não atribui sucesso nem autoria à tentativa", async () => {
    await enviarCom(incerta(502, "FALHA_DE_COMUNICACAO"), () => {
      programar(detalhe(ID_A), detalheAvaliada(ID_A));
      listaAvaliada();
    });

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/não é possível afirmar/i));
    expect(avisoDetalhe().textContent).toMatch(/não pôde ser confirmado/i);
    expect(avisoDetalhe().textContent).toMatch(/AVALIADA/);
    expect(avisoDetalhe().textContent).not.toMatch(/Avaliação registrada/);
    expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Avaliada/);
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("resultado indeterminado seguido de GET RECEBIDA informa apenas que ainda aparece recebida e exige nova revisão e confirmação", async () => {
    await enviarCom(incerta(504, "TEMPO_ESGOTADO"), () => programar(detalhe(ID_A), detalheRecebida(ID_A)));

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/ainda mostra a ocorrência como RECEBIDA/i));
    expect(avisoDetalhe().textContent).not.toMatch(/falhou|revertid/i);
    expect(screen.queryByRole("button", { name: "Confirmar avaliação" })).toBeNull();
    expect(campo().value).toBe(TEXTO);
    expect(quantas(avaliacao(ID_A))).toBe(1);

    await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));
    expect(screen.getByTestId("aviso-incerteza").textContent).toMatch(/não foi confirmado/i);
    expect(quantas(avaliacao(ID_A))).toBe(1);

    programarEnvioConfirmado(ID_A);
    await confirmar();

    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(2));
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada/));
    expect(quantas(SESSAO)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
  });

  it("200 com avaliadaEm inválido é incerto: não exibe comprovante, reconcilia e preserva o rascunho sem novo POST", async () => {
    await preparar();
    programar(avaliacao(ID_A), json(200, { id: ID_A, status: "AVALIADA", avaliadaEm: "ontem" }));
    programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));
    const consulta = adiar(detalhe(ID_A));

    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Verificando a ocorrência/));
    expect(valorDe(secaoDetalhe(), "Status")).toMatch(/Recebida/);
    expect(screen.queryByText(/Avaliação registrada/)).toBeNull();
    expect(screen.queryByText(/Horário inválido/)).toBeNull();
    expect(quantas(avaliacao(ID_A))).toBe(1);

    await resolver(consulta, detalheRecebida(ID_A));

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/ainda mostra a ocorrência como RECEBIDA/i));
    expect(screen.queryByText(/Avaliação registrada/)).toBeNull();
    expect(screen.queryByText(/Horário inválido/)).toBeNull();
    expect(campo().value).toBe(TEXTO);
    expect(screen.queryByRole("button", { name: "Confirmar avaliação" })).toBeNull();

    await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));
    expect(screen.getByTestId("aviso-incerteza").textContent).toMatch(/não foi confirmado/i);
    expect(screen.getByRole("button", { name: "Confirmar avaliação" })).toBeTruthy();
    expect(quantas(avaliacao(ID_A))).toBe(1);

    filas.delete(ocorrencias(0));
  });

  it("falha na reconciliação mantém a incerteza, bloqueia nova tentativa e permite apenas nova consulta", async () => {
    await enviarCom(incerta(502, "RESPOSTA_INVALIDA"), () => programar(detalhe(ID_A), rejeicao(500, "ERRO_INTERNO")));

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/consulta de verificação também falhou/i));
    expect(avisoDetalhe().textContent).toMatch(/pode ter sido registrada/i);
    expect((screen.getByRole("button", { name: "Revisar avaliação" }) as HTMLButtonElement).disabled).toBe(true);

    programar(detalhe(ID_A), detalheRecebida(ID_A));
    await userEvent.click(screen.getByRole("button", { name: "Consultar novamente" }));

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/ainda mostra a ocorrência como RECEBIDA/i));
    expect((screen.getByRole("button", { name: "Revisar avaliação" }) as HTMLButtonElement).disabled).toBe(false);
    expect(quantas(avaliacao(ID_A))).toBe(1);
    expect(quantas(detalhe(ID_A))).toBe(3);
  });

  it("falha de rede no POST é tratada como indeterminada, sem retry automático", async () => {
    await enviarCom(new TypeError("Failed to fetch"), () => programar(detalhe(ID_A), detalheRecebida(ID_A)));

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/ainda mostra a ocorrência como RECEBIDA/i));
    await act(async () => {
      await new Promise((resolver) => setTimeout(resolver, 50));
    });

    expect(quantas(avaliacao(ID_A))).toBe(1);
    expect(quantas(SESSAO)).toBe(1);
    expect(quantas(CSRF)).toBe(0);
  });

  it("anuncia a consulta de verificação enquanto aguarda a resposta", async () => {
    let consulta!: Adiada;
    await enviarCom(incerta(502, "FALHA_DE_COMUNICACAO"), () => {
      consulta = adiar(detalhe(ID_A));
    });

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Consultando o estado atual/i));

    await resolver(consulta, detalheRecebida(ID_A));
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/ainda mostra a ocorrência como RECEBIDA/i));
  });
});

describe("sessão e concorrência", () => {
  async function sair(): Promise<void> {
    programar(LOGOUT, new Response(null, { status: 204 }));
    programar(SESSAO, sessaoAusente());
    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));
    await screen.findByRole("button", { name: "Acessar o sistema" });
  }

  it("logout durante a consulta de detalhe descarta a resposta tardia", async () => {
    await renderizarAutenticado();
    const pendente = adiar(detalhe(ID_A));
    await userEvent.click(botaoDetalhe(ID_A));

    await sair();
    await resolver(pendente, detalheRecebida(ID_A, { descricao: "Dado profissional tardio" }));

    expect(document.body.textContent).not.toContain("Dado profissional tardio");
    expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
  });

  it("logout durante o envio descarta a resposta tardia, as observações e não reconsulta", async () => {
    await preparar();
    const pendente = adiar(avaliacao(ID_A));
    await confirmar();
    await waitFor(() => expect(quantas(avaliacao(ID_A))).toBe(1));

    await sair();
    await resolver(pendente, confirmacao(ID_A));

    expect(document.body.textContent).not.toContain("Paciente estável");
    expect(document.body.textContent).not.toMatch(/Avaliação registrada/);
    expect(screen.queryByTestId("detalhe-ocorrencia")).toBeNull();
    expect(quantas(detalhe(ID_A))).toBe(1);
  });

  it("logout durante a reconciliação descarta a consulta tardia", async () => {
    await preparar();
    programar(avaliacao(ID_A), incerta(502, "FALHA_DE_COMUNICACAO"));
    const consulta = adiar(detalhe(ID_A));
    await confirmar();
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Consultando o estado atual/i));

    await sair();
    await resolver(consulta, detalheAvaliada(ID_A));

    expect(document.body.textContent).not.toMatch(/AVALIADA|Avaliada/);
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });

  it("a desmontagem descarta dados e observações sem usar armazenamento do navegador", async () => {
    const definir = vi.spyOn(Storage.prototype, "setItem");
    const { unmount } = await renderizarAutenticado();
    await abrirDetalhe(ID_A);
    digitar("Observação confidencial");

    unmount();

    expect(document.body.textContent).toBe("");
    expect(definir).not.toHaveBeenCalled();
    expect(document.cookie).toBe("");
  });

  it("em StrictMode, a avaliação completa envia um único POST", async () => {
    await preparar({ estrito: true });
    programarEnvioConfirmado(ID_A);

    await confirmar();

    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada/));
    expect(quantas(avaliacao(ID_A))).toBe(1);
  });
});

describe("vínculo do CSRF com a geração autenticada", () => {
  const TOKEN_GERACAO_ANTERIOR = "csrf-sintetico-da-geracao-anterior";
  const TOKEN_GERACAO_ATUAL = "csrf-sintetico-da-geracao-atual";

  function vinculosDe(chave: string): (string | null)[] {
    return chamadas
      .filter((chamada) => chamada.chave === chave)
      .map((chamada) => new Headers(chamada.init.headers).get("x-csrf-token"));
  }

  function csrfDoPost(id: string): string | null {
    const envio = chamadas.find((chamada) => chamada.chave === avaliacao(id));
    return new Headers(envio?.init.headers).get("x-csrf-token");
  }

  async function aguardarListagemPronta(): Promise<void> {
    await screen.findByRole("button", { name: nomeDoCartao(ID_A) });
    await waitFor(() => expect(screen.getByTestId("lista-ocorrencias").getAttribute("aria-busy")).toBe("false"));
  }

  async function avaliarComSucesso(): Promise<void> {
    await abrirDetalhe(ID_A);
    await revisar();
    programar(avaliacao(ID_A), confirmacao(ID_A));
    programar(detalhe(ID_A), detalheAvaliada(ID_A));
    programar(ocorrencias(0), pagina(0, [{ ...ITEM_A, status: "AVALIADA" }, ITEM_B], 2));
    await confirmar();
    await waitFor(() => expect(avisoDetalhe().textContent).toMatch(/Avaliação registrada/));
  }

  it("obtém o vínculo pela /auth/sessao antes de consultar a listagem e não apresenta conteúdo enquanto a preparação está pendente", async () => {
    const preparacao = adiar(SESSAO);
    render(<AreaProfissional />);

    await waitFor(() => expect(quantas(SESSAO)).toBe(1));
    expect(quantas(ocorrencias(0))).toBe(0);
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
    expect(screen.queryByLabelText("Observações")).toBeNull();

    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));
    await resolver(preparacao, sessaoAtiva());
    await aguardarListagemPronta();

    const ordem = chamadas.map((chamada) => chamada.chave);
    expect(ordem).toEqual([SESSAO, ocorrencias(0)]);
    expect(vinculoDe(ocorrencias(0))).toBe(TOKEN_CSRF);
    expect(vinculoDe(SESSAO)).toBeNull();
  });

  it.each([
    ["indisponibilidade do serviço", () => rejeicao(503, "SERVICO_NAO_CONFIGURADO")],
    ["resposta autenticada sem vínculo", () => json(200, { autenticado: true })],
    ["falha de rede", () => new TypeError("Failed to fetch")],
  ])("falha na preparação por %s impede a consulta e a avaliação até nova verificação explícita", async (_caso, entrega) => {
    programar(SESSAO, entrega());
    render(<AreaProfissional />);

    const verificar = await screen.findByRole("button", { name: "Verificar novamente" });
    expect(quantas(ocorrencias(0))).toBe(0);
    expect(screen.queryByRole("list", { name: /^Ocorrências da página/ })).toBeNull();
    expect(screen.queryByRole("button", { name: "Atualizar lista" })).toBeNull();
    expect(screen.queryByLabelText("Observações")).toBeNull();

    programar(SESSAO, sessaoAtiva());
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));
    await userEvent.click(verificar);
    await aguardarListagemPronta();

    expect(quantas(SESSAO)).toBe(2);
    expect(quantas(CSRF)).toBe(0);
    const ordem = chamadas.map((chamada) => chamada.chave);
    expect(ordem.lastIndexOf(SESSAO)).toBeLessThan(ordem.indexOf(ocorrencias(0)));
    expect(vinculoDe(ocorrencias(0))).toBe(TOKEN_CSRF);
  });

  it("resposta tardia da preparação descartada não vincula a geração vigente, mesmo sem aborto efetivo", async () => {
    vi.spyOn(AbortController.prototype, "abort").mockImplementation(() => undefined);
    const tardia = adiar(SESSAO);
    programar(SESSAO, sessaoAtiva(TOKEN_GERACAO_ATUAL));
    adiar(ocorrencias(0));
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));
    render(
      <StrictMode>
        <AreaProfissional />
      </StrictMode>,
    );
    await aguardarListagemPronta();
    await resolver(tardia, sessaoAtiva(TOKEN_GERACAO_ANTERIOR));
    adiar(detalhe(ID_A));
    await avaliarComSucesso();

    expect(csrfDoPost(ID_A)).toBe(TOKEN_GERACAO_ATUAL);
    expect(quantas(CSRF)).toBe(0);
  });

  it("revalidação invalida o vínculo anterior e a nova geração usa o próprio vínculo", async () => {
    programar(SESSAO, sessaoAtiva(TOKEN_GERACAO_ANTERIOR));
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));
    render(<AreaProfissional />);
    await aguardarListagemPronta();
    programar(SESSAO, sessaoAtiva(TOKEN_GERACAO_ATUAL));
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));

    await act(async () => {
      window.dispatchEvent(new Event("focus"));
    });
    await waitFor(() => expect(quantas(ocorrencias(0))).toBe(2));
    await aguardarListagemPronta();
    await avaliarComSucesso();

    expect(csrfDoPost(ID_A)).toBe(TOKEN_GERACAO_ATUAL);
    expect(vinculosDe(ocorrencias(0)).slice(0, 2)).toEqual([TOKEN_GERACAO_ANTERIOR, TOKEN_GERACAO_ATUAL]);
    expect(quantas(SESSAO)).toBe(2);
    expect(quantas(CSRF)).toBe(0);
  });

  it("logout descarta o vínculo e a sessão seguinte estabelece outro antes de consultar", async () => {
    programar(SESSAO, sessaoAtiva(TOKEN_GERACAO_ANTERIOR));
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));
    render(<AreaProfissional />);
    await aguardarListagemPronta();
    programar(LOGOUT, new Response(null, { status: 204 }));
    programar(SESSAO, sessaoAusente());
    await userEvent.click(screen.getByRole("button", { name: "Encerrar sessão" }));
    await screen.findByRole("button", { name: "Acessar o sistema" });
    programar(SESSAO, sessaoAtiva(TOKEN_GERACAO_ATUAL));
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));

    await act(async () => {
      window.dispatchEvent(new Event("focus"));
    });
    await aguardarListagemPronta();
    await avaliarComSucesso();

    expect(vinculoDe(LOGOUT)).toBe(TOKEN_GERACAO_ANTERIOR);
    expect(csrfDoPost(ID_A)).toBe(TOKEN_GERACAO_ATUAL);
    expect(quantas(CSRF)).toBe(0);
  });

  it("uma remontagem legítima estabelece um novo vínculo", async () => {
    programar(SESSAO, sessaoAtiva(TOKEN_GERACAO_ANTERIOR));
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));
    const { unmount } = render(<AreaProfissional />);
    await aguardarListagemPronta();
    unmount();
    programar(SESSAO, sessaoAtiva(TOKEN_GERACAO_ATUAL));
    programar(ocorrencias(0), pagina(0, [ITEM_A, ITEM_B], 2));

    render(<AreaProfissional />);
    await aguardarListagemPronta();
    await avaliarComSucesso();

    expect(csrfDoPost(ID_A)).toBe(TOKEN_GERACAO_ATUAL);
    expect(quantas(SESSAO)).toBe(2);
    expect(quantas(CSRF)).toBe(0);
  });
});

describe("continuidade do foco quando o layout recolhe regiões", () => {
  type Layout = {
    recolher: (regioes: Element[], opcoes?: { navegadorDesfocou?: boolean }) => void;
    expandir: (regioes?: Element[], opcoes?: { navegadorDesfocou?: boolean }) => void;
  };

  function simularLayout(): Layout {
    let recolhido = false;
    const ouvintes = new Set<() => void>();
    const ocultas = new Set<Element>();
    const consulta = {
      media: "(max-width: 63.99rem)",
      get matches() {
        return recolhido;
      },
      addEventListener: (_tipo: string, ouvinte: () => void) => ouvintes.add(ouvinte),
      removeEventListener: (_tipo: string, ouvinte: () => void) => ouvintes.delete(ouvinte),
    };
    Object.defineProperty(window, "matchMedia", { configurable: true, value: vi.fn(() => consulta) });
    vi.spyOn(Element.prototype, "getClientRects").mockImplementation(function (this: Element) {
      const oculto = [...ocultas].some((regiao) => regiao.contains(this));
      return { length: oculto ? 0 : 1 } as DOMRectList;
    });
    const notificar = () =>
      act(() => {
        ouvintes.forEach((ouvinte) => ouvinte());
      });
    const ocultar = (regioes: Element[], navegadorDesfocou: boolean) => {
      regioes.forEach((regiao) => ocultas.add(regiao));
      const ativo = document.activeElement;
      if (navegadorDesfocou && ativo instanceof HTMLElement && regioes.some((regiao) => regiao.contains(ativo))) {
        ativo.blur();
      }
    };
    return {
      recolher(regioes, { navegadorDesfocou = true } = {}) {
        ocultas.clear();
        ocultar(regioes, navegadorDesfocou);
        recolhido = true;
        notificar();
      },
      expandir(regioes = [], { navegadorDesfocou = true } = {}) {
        ocultas.clear();
        ocultar(regioes, navegadorDesfocou);
        recolhido = false;
        notificar();
      },
    };
  }

  function alternadorDoMenu(): HTMLElement {
    return screen.getByRole("button", { name: "Menu profissional" });
  }

  function menuProfissional(): Element {
    return document.getElementById(alternadorDoMenu().getAttribute("aria-controls") ?? "") as Element;
  }

  function linkOcorrencias(): HTMLElement {
    return screen.getByRole("link", { name: "Ocorrências" });
  }

  afterEach(() => {
    Reflect.deleteProperty(window, "matchMedia");
  });

  it.each([
    ["depois de o navegador mover o foco para o documento", true],
    ["antes de o navegador mover o foco", false],
  ])("leva ao alternador do menu o foco de um link ocultado pelo menu recolhido, %s", async (_caso, navegadorDesfocou) => {
    const layout = simularLayout();
    await renderizarAutenticado();
    screen.getByRole("link", { name: "Área pública" }).focus();

    layout.recolher([menuProfissional()], { navegadorDesfocou });

    expect(document.activeElement).toBe(screen.getByRole("button", { name: "Menu profissional" }));
  });

  it("leva ao título do detalhe o foco do card ocultado, sem novas requisições", async () => {
    const layout = simularLayout();
    await renderizarAutenticado();
    await abrirDetalhe(ID_A);
    botaoDetalhe(ID_A).focus();
    const requisicoes = chamadas.length;

    layout.recolher([listaDeOcorrencias().closest("section") as Element, menuProfissional()]);

    expect(document.activeElement).toBe(screen.getByRole("heading", { level: 3, name: "Detalhe da ocorrência" }));
    expect(chamadas.length).toBe(requisicoes);
  });

  it("preserva o foco, o rascunho e o próprio campo de observações que continua visível", async () => {
    const layout = simularLayout();
    await renderizarAutenticado();
    await abrirDetalhe(ID_A);
    const campo = screen.getByLabelText("Observações");
    await userEvent.type(campo, "Rascunho sintético");
    const requisicoes = chamadas.length;

    layout.recolher([listaDeOcorrencias().closest("section") as Element, menuProfissional()]);
    layout.expandir();

    expect(document.activeElement).toBe(campo);
    expect(screen.getByLabelText("Observações")).toBe(campo);
    expect((campo as HTMLTextAreaElement).value).toBe("Rascunho sintético");
    expect(chamadas.length).toBe(requisicoes);
  });

  it("preserva o foco na revisão que continua visível, sem enviar a avaliação", async () => {
    const layout = simularLayout();
    await renderizarAutenticado();
    await abrirDetalhe(ID_A);
    await userEvent.type(screen.getByLabelText("Observações"), "Texto sintético");
    await userEvent.click(screen.getByRole("button", { name: "Revisar avaliação" }));
    const confirmar = screen.getByRole("button", { name: "Confirmar avaliação" });
    confirmar.focus();

    layout.recolher([listaDeOcorrencias().closest("section") as Element, menuProfissional()]);

    expect(document.activeElement).toBe(confirmar);
    expect(quantas(avaliacao(ID_A))).toBe(0);
  });

  it("não interfere quando o controle focado continua visível", async () => {
    const layout = simularLayout();
    await renderizarAutenticado();
    botaoDetalhe(ID_A).focus();

    layout.recolher([menuProfissional()]);

    expect(document.activeElement).toBe(botaoDetalhe(ID_A));
  });

  it("não move o foco quando ele já havia deixado o controle antes da mudança de layout", async () => {
    const layout = simularLayout();
    await renderizarAutenticado();
    const link = screen.getByRole("link", { name: "Área pública" });
    link.focus();
    link.blur();

    layout.recolher([menuProfissional()]);

    expect(document.activeElement).toBe(document.body);
  });

  it("não move o foco ao retornar ao layout amplo", async () => {
    const layout = simularLayout();
    await renderizarAutenticado();
    await abrirDetalhe(ID_A);
    botaoDetalhe(ID_A).focus();
    layout.recolher([listaDeOcorrencias().closest("section") as Element]);
    const titulo = screen.getByRole("heading", { level: 3, name: "Detalhe da ocorrência" });

    layout.expandir();

    expect(document.activeElement).toBe(titulo);
  });

  it.each([
    ["depois de o navegador mover o foco para o documento", true],
    ["antes de o navegador mover o foco", false],
  ])("leva ao link Ocorrências o foco do alternador ocultado pelo layout amplo, %s", async (_caso, navegadorDesfocou) => {
    const layout = simularLayout();
    await renderizarAutenticado();
    layout.recolher([menuProfissional()]);
    alternadorDoMenu().focus();
    const requisicoes = chamadas.length;

    layout.expandir([alternadorDoMenu()], { navegadorDesfocou });

    expect(document.activeElement).toBe(linkOcorrencias());
    expect(chamadas.length).toBe(requisicoes);
  });

  it("preserva o foco no botão Atualizar lista que continua visível no layout amplo", async () => {
    const layout = simularLayout();
    await renderizarAutenticado();
    layout.recolher([menuProfissional()]);
    const atualizar = screen.getByRole("button", { name: "Atualizar lista" });
    atualizar.focus();

    layout.expandir([alternadorDoMenu()]);

    expect(document.activeElement).toBe(atualizar);
  });

  it("não captura o foco quando ele já havia deixado o alternador antes do layout amplo", async () => {
    const layout = simularLayout();
    await renderizarAutenticado();
    layout.recolher([menuProfissional()]);
    const alternador = alternadorDoMenu();
    alternador.focus();
    alternador.blur();

    layout.expandir([alternador]);

    expect(document.activeElement).toBe(document.body);
  });

  it("não captura o foco levado a outro controle antes do layout amplo", async () => {
    const layout = simularLayout();
    await renderizarAutenticado();
    layout.recolher([menuProfissional()]);
    alternadorDoMenu().focus();
    botaoDetalhe(ID_A).focus();

    layout.expandir([alternadorDoMenu()]);

    expect(document.activeElement).toBe(botaoDetalhe(ID_A));
  });

  it("mantém destinos coerentes em redimensionamentos consecutivos, sem novas requisições", async () => {
    const layout = simularLayout();
    await renderizarAutenticado();
    layout.recolher([menuProfissional()]);
    alternadorDoMenu().focus();
    const requisicoes = chamadas.length;

    layout.expandir([alternadorDoMenu()]);
    expect(document.activeElement).toBe(linkOcorrencias());

    layout.recolher([menuProfissional()]);
    expect(document.activeElement).toBe(alternadorDoMenu());

    layout.expandir([alternadorDoMenu()]);
    expect(document.activeElement).toBe(linkOcorrencias());

    layout.expandir([alternadorDoMenu()]);
    expect(document.activeElement).toBe(linkOcorrencias());
    expect(chamadas.length).toBe(requisicoes);
  });
});
