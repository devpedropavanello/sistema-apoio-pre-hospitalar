import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { readFileSync } from "node:fs";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { RegistrarOcorrenciaForm } from "../src/features/ocorrencias/registrar-ocorrencia-form";

const ID = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";
const REGISTRADA_EM = "2026-10-20T15:00:00Z";

const DESCRICAO = "Ocorrência sintética para demonstração.";
const TELEFONE = "+5500000000000";
const ENDERECO = "Rua Fictícia, 100, Cidade Exemplo";
const LATITUDE = -22.123456789;
const LONGITUDE = -44.987654321;

const NOTA_DE_CONFERENCIA =
  "É a posição atual deste aparelho. Confira se corresponde ao local da ocorrência.";

const ROTA_SUGESTAO = "/api/v1/localizacoes/sugestao-endereco";
const METADADOS_GPS = { precisaoMetros: 25, origemCoordenadas: "DISPOSITIVO", dispositivoNoLocal: true } as const;
const METADADOS_ENDERECO = { origemEndereco: "MANUAL", enderecoConfirmado: true } as const;

const fetchMock = vi.fn<typeof fetch>();
const sugestaoMock = vi.fn<typeof fetch>();

function roteador(entrada: RequestInfo | URL, init?: RequestInit): Promise<Response> {
  return String(entrada) === ROTA_SUGESTAO ? sugestaoMock(entrada, init) : fetchMock(entrada, init);
}

type Pedido = {
  sucesso: PositionCallback;
  falha: PositionErrorCallback | null | undefined;
  opcoes: PositionOptions | undefined;
};

const pedidos: Pedido[] = [];
const getCurrentPosition = vi.fn((sucesso: PositionCallback, falha?: PositionErrorCallback | null, opcoes?: PositionOptions) => {
  pedidos.push({ sucesso, falha, opcoes });
});
const watchPosition = vi.fn(() => 1);
const clearWatch = vi.fn();

function instalarGeolocalizacao(): void {
  Object.defineProperty(navigator, "geolocation", {
    value: { getCurrentPosition, watchPosition, clearWatch },
    configurable: true,
  });
}

function posicao(latitude: unknown, longitude: unknown, accuracy: unknown = 25): GeolocationPosition {
  return {
    coords: { latitude, longitude, accuracy, altitude: 7, altitudeAccuracy: 3, heading: null, speed: null },
    timestamp: 1_760_000_000_000,
  } as unknown as GeolocationPosition;
}

function erroDeGeolocalizacao(code: number): GeolocationPositionError {
  return {
    code,
    message: "mensagem técnica do navegador",
    PERMISSION_DENIED: 1,
    POSITION_UNAVAILABLE: 2,
    TIMEOUT: 3,
  } as GeolocationPositionError;
}

function entregarSucesso(indice: number, latitude: unknown = LATITUDE, longitude: unknown = LONGITUDE): void {
  const pedido = pedidos[indice];
  if (pedido === undefined) throw new Error(`pedido ${indice} inexistente`);
  act(() => pedido.sucesso(posicao(latitude, longitude)));
}

function entregarFalha(indice: number, codigo: number): void {
  const pedido = pedidos[indice];
  if (pedido?.falha == null) throw new Error(`pedido ${indice} sem callback de erro`);
  const falha = pedido.falha;
  act(() => falha(erroDeGeolocalizacao(codigo)));
}

function resposta(status: number, corpo?: unknown): Response {
  return new Response(corpo === undefined ? null : JSON.stringify(corpo), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}
function confirmada(): Response {
  return resposta(201, { id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM });
}

type Usuario = ReturnType<typeof userEvent.setup>;

function campoDescricao(): HTMLTextAreaElement {
  return screen.getByLabelText(/o que aconteceu/i) as HTMLTextAreaElement;
}
function campoTelefone(): HTMLInputElement {
  return screen.getByLabelText(/telefone/i) as HTMLInputElement;
}
function campoEndereco(): HTMLInputElement {
  return screen.getByLabelText(/^endereço/i) as HTMLInputElement;
}
function botaoEnviar(): HTMLButtonElement {
  return screen.getByRole("button", { name: /enviar ocorrência|reenviar mesma tentativa|enviando/i }) as HTMLButtonElement;
}
function regiaoStatus(): HTMLElement {
  return screen.getByRole("status");
}
function grupoLocalizacao(): HTMLElement {
  return screen.getByRole("group", { name: /localização do dispositivo/i });
}
function botaoUsarLocalizacao(): HTMLButtonElement {
  return screen.getByRole("button", { name: "Usar minha localização" }) as HTMLButtonElement;
}
function botaoRemover(): HTMLButtonElement {
  return screen.getByRole("button", { name: "Remover localização" }) as HTMLButtonElement;
}
function botaoCancelar(): HTMLButtonElement {
  return screen.getByRole("button", { name: "Cancelar captura" }) as HTMLButtonElement;
}
function temBotao(nome: string): boolean {
  return screen.queryByRole("button", { name: nome }) !== null;
}
function textoDaLocalizacao(): string {
  return grupoLocalizacao().textContent ?? "";
}
function grupoDeclaracao(): HTMLElement {
  return screen.getByRole("radiogroup", { name: "Este aparelho está no local da ocorrência?" });
}
function opcaoDeclaracao(nome: "Sim" | "Não"): HTMLInputElement {
  return within(grupoDeclaracao()).getByRole("radio", { name: nome }) as HTMLInputElement;
}
function botaoConfirmarEndereco(): HTMLButtonElement {
  return screen.getByRole("button", { name: "Confirmar endereço" }) as HTMLButtonElement;
}

async function declarar(usuario: Usuario, nome: "Sim" | "Não"): Promise<void> {
  await usuario.click(opcaoDeclaracao(nome));
}

async function solicitarCaptura(usuario: Usuario): Promise<void> {
  if (!opcaoDeclaracao("Sim").checked) {
    await declarar(usuario, "Sim");
  }
  await usuario.click(botaoUsarLocalizacao());
}

async function confirmarEndereco(usuario: Usuario): Promise<void> {
  await usuario.click(botaoConfirmarEndereco());
}

async function preencherObrigatorios(usuario: Usuario, endereco: string | null = ENDERECO): Promise<void> {
  await usuario.type(campoDescricao(), DESCRICAO);
  await usuario.type(campoTelefone(), TELEFONE);
  if (endereco !== null) {
    await usuario.type(campoEndereco(), endereco);
    if (endereco.trim() !== "") {
      await confirmarEndereco(usuario);
    }
  }
}

async function capturarEntregando(usuario: Usuario, latitude: unknown = LATITUDE, longitude: unknown = LONGITUDE) {
  await declarar(usuario, "Sim");
  await usuario.click(botaoUsarLocalizacao());
  entregarSucesso(pedidos.length - 1, latitude, longitude);
  await screen.findByRole("button", { name: "Remover localização" });
}

function corpoEnviado(chamada = 0): { localizacao: Record<string, unknown> } {
  const init = fetchMock.mock.calls[chamada]?.[1];
  return JSON.parse(String(init?.body)) as { localizacao: Record<string, unknown> };
}

beforeEach(() => {
  pedidos.length = 0;
  getCurrentPosition.mockClear();
  watchPosition.mockClear();
  clearWatch.mockClear();
  fetchMock.mockReset();
  sugestaoMock.mockReset();
  sugestaoMock.mockImplementation(async () => resposta(200, { situacao: "SEM_COBERTURA" }));
  vi.stubGlobal("fetch", vi.fn(roteador));
  instalarGeolocalizacao();
});

afterEach(() => {
  cleanup();
  Reflect.deleteProperty(navigator, "geolocation");
  Reflect.deleteProperty(window, "isSecureContext");
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  window.localStorage.clear();
  window.sessionStorage.clear();
});

describe("Geolocalização — solicitação explícita", () => {
  it("não solicita a localização ao renderizar nem após o tempo passar", async () => {
    render(<RegistrarOcorrenciaForm />);
    await new Promise((resolver) => setTimeout(resolver, 50));

    expect(getCurrentPosition).not.toHaveBeenCalled();
    expect(watchPosition).not.toHaveBeenCalled();
    expect(botaoUsarLocalizacao().getAttribute("type")).toBe("button");
  });

  it("solicita somente após o clique, com getCurrentPosition e opções finitas, sem watchPosition", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);

    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
    const opcoes = pedidos[0]?.opcoes;
    expect(typeof opcoes?.timeout).toBe("number");
    expect(Number.isFinite(opcoes?.timeout)).toBe(true);
    expect(opcoes?.timeout).toBeGreaterThan(0);
    expect(typeof opcoes?.maximumAge).toBe("number");
    expect(Number.isFinite(opcoes?.maximumAge)).toBe(true);
    expect(watchPosition).not.toHaveBeenCalled();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("ignora novo clique enquanto a captura está em andamento, sem nova solicitação", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    await solicitarCaptura(usuario);
    await solicitarCaptura(usuario);

    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
  });

  it("indica a captura em andamento de forma textual e permite cancelá-la", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);

    expect(textoDaLocalizacao()).toMatch(/obtendo a localização/i);
    expect(botaoUsarLocalizacao().getAttribute("aria-disabled")).toBe("true");
    expect(grupoLocalizacao().getAttribute("aria-busy")).toBe("true");
    expect(temBotao("Cancelar captura")).toBe(true);
  });
});

describe("Geolocalização — captura válida", () => {
  it("exibe latitude e longitude com rótulos textuais e a orientação de conferência", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarEntregando(usuario, -22.5, -44.1);

    const grupo = grupoLocalizacao();
    expect(within(grupo).getByText("Latitude").tagName).toBe("DT");
    expect(within(grupo).getByText("Longitude").tagName).toBe("DT");
    expect(textoDaLocalizacao()).toContain("-22,50000");
    expect(textoDaLocalizacao()).toContain("-44,10000");
    expect(textoDaLocalizacao()).toContain(NOTA_DE_CONFERENCIA);
    expect(textoDaLocalizacao()).not.toMatch(/endereço .*identificad/i);
    expect(textoDaLocalizacao()).not.toMatch(/obtendo/i);
    expect(grupo.getAttribute("aria-busy")).not.toBe("true");
  });

  it("anuncia o resultado em uma região de leitura de tela dentro do grupo", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    const regiao = grupoLocalizacao().querySelector('[aria-live="polite"]');
    expect(regiao).not.toBeNull();

    entregarSucesso(0);
    expect(regiao?.textContent).toContain("Latitude");
    expect(regiao?.textContent).toContain(NOTA_DE_CONFERENCIA);
  });

  it("envia as coordenadas originais sem arredondar, mesmo exibindo valores arredondados", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao.latitude).toBe(LATITUDE);
    expect(corpoEnviado().localizacao.longitude).toBe(LONGITUDE);
  });

  it("aceita coordenadas iguais a zero e as envia", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario, 0, 0);
    expect(textoDaLocalizacao()).toContain("Latitude");
    expect(textoDaLocalizacao()).toContain("0,00000");
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toEqual({ latitude: 0, longitude: 0, ...METADADOS_GPS });
  });

  it("aceita os extremos válidos dos intervalos", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarEntregando(usuario, 90, 180);

    expect(textoDaLocalizacao()).toContain("90,00000");
    expect(textoDaLocalizacao()).toContain("180,00000");
  });

  it("permite remover a localização capturada e devolve o foco ao botão de captura", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarEntregando(usuario);
    await usuario.click(botaoRemover());

    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(textoDaLocalizacao()).not.toContain(NOTA_DE_CONFERENCIA);
    expect(temBotao("Remover localização")).toBe(false);
    expect(document.activeElement).toBe(botaoUsarLocalizacao());
  });

  it("não envia coordenadas depois de removidas", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarEntregando(usuario);
    await usuario.click(botaoRemover());
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toEqual({ dispositivoNoLocal: true, enderecoInformado: ENDERECO, ...METADADOS_ENDERECO });
  });

  it("preserva o endereço manual ao capturar e ao remover a localização", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoEndereco(), ENDERECO);
    await capturarEntregando(usuario);
    expect(campoEndereco().value).toBe(ENDERECO);

    await usuario.click(botaoRemover());
    expect(campoEndereco().value).toBe(ENDERECO);
  });

  it("não guarda as coordenadas no navegador nem na URL e não escreve no console", async () => {
    const usuario = userEvent.setup();
    const espioes = (["log", "info", "warn", "error", "debug"] as const).map((nivel) =>
      vi.spyOn(console, nivel).mockImplementation(() => undefined),
    );
    render(<RegistrarOcorrenciaForm />);

    await capturarEntregando(usuario);

    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
    expect(window.location.search).toBe("");
    expect(window.location.hash).toBe("");
    for (const espiao of espioes) {
      expect(espiao).not.toHaveBeenCalled();
    }
  });

  it("o código da geolocalização não usa rastreamento contínuo, armazenamento nem console", () => {
    const fontes = [
      "src/features/ocorrencias/registrar-ocorrencia-form.tsx",
      "src/features/ocorrencias/use-localizacao-atual.ts",
      "src/features/ocorrencias/localizacao-atual.tsx",
    ].map((caminho) => readFileSync(caminho, "utf8"));

    for (const fonte of fontes) {
      expect(fonte).not.toMatch(/watchPosition|localStorage|sessionStorage|indexedDB|console\./);
    }
  });
});

describe("Geolocalização — combinações aceitas no envio", () => {
  it("registra somente com endereço, sem propriedades de coordenadas", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toEqual({ enderecoInformado: ENDERECO, ...METADADOS_ENDERECO });
    expect(Object.keys(corpoEnviado().localizacao).sort()).toEqual(["enderecoConfirmado", "enderecoInformado", "origemEndereco"]);
  });

  it("continua exigindo o endereço quando não há coordenadas", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
    expect(campoEndereco().required).toBe(true);
  });

  it("registra somente com coordenadas, sem enviar endereço, e deixa de exigi-lo", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    expect(campoEndereco().required).toBe(false);
    expect(campoEndereco().getAttribute("aria-required")).toBe("false");
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toEqual({ latitude: LATITUDE, longitude: LONGITUDE, ...METADADOS_GPS });
    expect(Object.keys(corpoEnviado().localizacao)).not.toContain("enderecoInformado");
  });

  it("orienta a obrigatoriedade do endereço conforme a localização obtida, sem afirmar endereço pelo GPS", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    const dica = () => document.getElementById(campoEndereco().getAttribute("aria-describedby")?.split(" ")[0] ?? "");
    const rotulo = () => document.querySelector(`label[for="${campoEndereco().id}"]`)?.textContent;

    expect(dica()?.textContent).toBe("Obrigatório sem GPS.");
    expect(rotulo()).toBe("Endereço *");
    expect(campoEndereco().required).toBe(true);

    await capturarEntregando(usuario);
    expect(dica()?.textContent).toBe("Opcional com GPS.");
    expect(rotulo()).toBe("Endereço");
    expect(campoEndereco().required).toBe(false);
    expect(campoEndereco().value).toBe("");

    await usuario.click(botaoRemover());
    expect(dica()?.textContent).toBe("Obrigatório sem GPS.");
    expect(campoEndereco().required).toBe(true);
  });

  it("volta a exigir o endereço ao remover as coordenadas", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoRemover());
    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoEndereco().required).toBe(true);
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
  });

  it("omite o endereço em branco quando há coordenadas", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, "   ");
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toEqual({ latitude: LATITUDE, longitude: LONGITUDE, ...METADADOS_GPS });
  });

  it("registra com endereço e coordenadas completas, sem outros atributos", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      enderecoInformado: ENDERECO,
      latitude: LATITUDE,
      longitude: LONGITUDE,
      ...METADADOS_GPS,
      ...METADADOS_ENDERECO,
    });
  });

  it("mantém a validação do endereço longo mesmo com coordenadas", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, "x");
    await usuario.clear(campoEndereco());
    await usuario.click(campoEndereco());
    await usuario.paste("a".repeat(501));
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
  });
});

async function esperarRegistroManualPossivel(usuario: Usuario): Promise<void> {
  fetchMock.mockResolvedValue(confirmada());
  await preencherObrigatorios(usuario);
  await usuario.click(botaoEnviar());
  await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
  expect(corpoEnviado().localizacao).toEqual({ dispositivoNoLocal: true, enderecoInformado: ENDERECO, ...METADADOS_ENDERECO });
}

describe("Geolocalização — falhas de captura", () => {
  it("API indisponível no navegador: explica e não bloqueia o registro manual", async () => {
    Reflect.deleteProperty(navigator, "geolocation");
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);

    expect(textoDaLocalizacao()).toMatch(/não oferece/i);
    expect(textoDaLocalizacao()).toMatch(/endereço/i);
    expect(temBotao("Cancelar captura")).toBe(false);
    await esperarRegistroManualPossivel(usuario);
  });

  it("falha síncrona do navegador ao solicitar: trata como indisponível", async () => {
    getCurrentPosition.mockImplementationOnce(() => {
      throw new DOMException("bloqueado pela política", "SecurityError");
    });
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);

    expect(textoDaLocalizacao()).toMatch(/não oferece/i);
    expect(textoDaLocalizacao()).not.toMatch(/bloqueado pela política|SecurityError/);
    await esperarRegistroManualPossivel(usuario);
  });

  it("permissão negada: mensagem clara e registro manual livre", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    entregarFalha(0, 1);

    expect(textoDaLocalizacao()).toMatch(/permissão.*negada/i);
    expect(textoDaLocalizacao()).not.toMatch(/mensagem técnica do navegador/);
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    await esperarRegistroManualPossivel(usuario);
  });

  it("posição indisponível: mensagem clara e registro manual livre", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    entregarFalha(0, 2);

    expect(textoDaLocalizacao()).toMatch(/não foi possível determinar/i);
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    await esperarRegistroManualPossivel(usuario);
  });

  it("tempo esgotado: mensagem clara e registro manual livre", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    entregarFalha(0, 3);

    expect(textoDaLocalizacao()).toMatch(/demorou demais/i);
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    await esperarRegistroManualPossivel(usuario);
  });

  it("código de erro desconhecido: trata como posição indisponível", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    entregarFalha(0, 99);

    expect(textoDaLocalizacao()).toMatch(/não foi possível determinar/i);
  });

  it.each([
    ["latitude acima de 90", 90.0001, 10],
    ["latitude abaixo de -90", -90.0001, 10],
    ["longitude acima de 180", 10, 180.0001],
    ["longitude abaixo de -180", 10, -180.0001],
    ["latitude NaN", Number.NaN, 10],
    ["longitude Infinity", 10, Number.POSITIVE_INFINITY],
    ["latitude textual", "10", 10],
    ["longitude ausente", 10, undefined],
    ["latitude nula", null, 10],
  ])("coordenadas inválidas (%s): descarta, informa e não envia ao BFF", async (_nome, latitude, longitude) => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await solicitarCaptura(usuario);
    act(() => pedidos[0]?.sucesso(posicao(latitude, longitude)));

    expect(textoDaLocalizacao()).toMatch(/localização inválida/i);
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(temBotao("Remover localização")).toBe(false);

    await usuario.click(botaoEnviar());
    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
  });

  it("resposta sem objeto de coordenadas é tratada como inválida", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    act(() => pedidos[0]?.sucesso({ timestamp: 0 } as unknown as GeolocationPosition));

    expect(textoDaLocalizacao()).toMatch(/localização inválida/i);
  });

  it("não tenta novamente sozinho após uma falha", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const usuario = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    entregarFalha(0, 3);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(120_000);
    });

    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
  });

  it("permite nova solicitação somente por novo clique explícito após uma falha", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    entregarFalha(0, 1);
    expect(getCurrentPosition).toHaveBeenCalledTimes(1);

    await solicitarCaptura(usuario);
    expect(getCurrentPosition).toHaveBeenCalledTimes(2);
    entregarSucesso(1);
    expect(textoDaLocalizacao()).toContain("Latitude");
    expect(textoDaLocalizacao()).not.toMatch(/permissão de localização foi negada/i);
  });
});

describe("Geolocalização — callbacks antigos", () => {
  it("ignora sucesso tardio depois de a captura ser cancelada/removida", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    await usuario.click(botaoCancelar());
    expect(textoDaLocalizacao()).not.toMatch(/obtendo/i);
    expect(document.activeElement).toBe(botaoUsarLocalizacao());

    entregarSucesso(0);

    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(temBotao("Remover localização")).toBe(false);
    await esperarRegistroManualPossivel(usuario);
  });

  it("ignora erro tardio depois de a captura ser cancelada", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    await usuario.click(botaoCancelar());
    entregarFalha(0, 1);

    expect(textoDaLocalizacao()).not.toMatch(/permissão de localização foi negada/i);
  });

  it("ignora sucesso antigo quando há uma solicitação mais recente", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    await usuario.click(botaoCancelar());
    await solicitarCaptura(usuario);
    expect(getCurrentPosition).toHaveBeenCalledTimes(2);

    entregarSucesso(0, 10, 20);
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(textoDaLocalizacao()).toMatch(/obtendo a localização/i);

    entregarSucesso(1, 30, 40);
    expect(textoDaLocalizacao()).toContain("30,00000");
    expect(textoDaLocalizacao()).toContain("40,00000");
    expect(textoDaLocalizacao()).not.toContain("10,00000");
  });

  it("ignora erro antigo quando já há coordenadas da solicitação mais recente", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    await usuario.click(botaoCancelar());
    await solicitarCaptura(usuario);
    entregarSucesso(1, 30, 40);
    entregarFalha(0, 1);

    expect(textoDaLocalizacao()).toContain("30,00000");
    expect(textoDaLocalizacao()).not.toMatch(/permissão de localização foi negada/i);
  });

  it("entrega duplicada do mesmo pedido não sobrescreve a escolha do cidadão após remoção", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarEntregando(usuario, 30, 40);
    await usuario.click(botaoRemover());
    entregarSucesso(0, 50, 60);

    expect(textoDaLocalizacao()).not.toContain("Latitude");
  });
});

describe("Geolocalização — interação com o envio", () => {
  it("ignora callback tardio após o registro confirmado e mantém a confirmação", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await solicitarCaptura(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(regiaoStatus().textContent).toContain(ID));

    entregarSucesso(0);

    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(temBotao("Remover localização")).toBe(false);
    expect(regiaoStatus().textContent).toContain(ID);
    expect(campoEndereco().value).toBe("");
    expect(corpoEnviado().localizacao).toEqual({ dispositivoNoLocal: true, enderecoInformado: ENDERECO, ...METADADOS_ENDERECO });
  });

  it("ignora resultado recebido durante um envio em andamento", async () => {
    const usuario = userEvent.setup();
    let concluir: (r: Response) => void = () => undefined;
    fetchMock.mockReturnValue(new Promise<Response>((resolver) => (concluir = resolver)));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await solicitarCaptura(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(botaoEnviar().disabled).toBe(true));

    entregarSucesso(0);
    expect(textoDaLocalizacao()).not.toContain("Latitude");

    await act(async () => concluir(resposta(504, { codigo: "TEMPO_ESGOTADO", registroIncerto: true })));
    await waitFor(() => expect(botaoEnviar().disabled).toBe(false));
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(corpoEnviado().localizacao).toEqual({ dispositivoNoLocal: true, enderecoInformado: ENDERECO, ...METADADOS_ENDERECO });
  });

  it("desabilita as ações de localização enquanto o envio está em andamento", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockReturnValue(new Promise<Response>(() => undefined));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(botaoEnviar().disabled).toBe(true));

    expect(botaoUsarLocalizacao().disabled).toBe(true);
    expect(botaoRemover().disabled).toBe(true);
  });

  it("não duplica o envio com coordenadas selecionadas", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockReturnValue(new Promise<Response>(() => undefined));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    const formulario = botaoEnviar().closest("form") as HTMLFormElement;
    act(() => {
      formulario.requestSubmit();
      formulario.requestSubmit();
      formulario.requestSubmit();
    });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(corpoEnviado().localizacao).toEqual({ latitude: LATITUDE, longitude: LONGITUDE, ...METADADOS_GPS });
  });

  it("não cancela a captura quando a validação do formulário falha antes do envio", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    await usuario.click(botaoEnviar());
    expect(fetchMock).not.toHaveBeenCalled();

    entregarSucesso(0);
    expect(textoDaLocalizacao()).toContain("Latitude");
  });
});

describe("Geolocalização — desfechos do envio", () => {
  it("preserva campos e coordenadas em resultado incerto, sem reenvio automático", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValueOnce(resposta(504, { codigo: "TEMPO_ESGOTADO", registroIncerto: true }));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i));
    await new Promise((resolver) => setTimeout(resolver, 50));
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(textoDaLocalizacao()).toContain("Latitude");
    expect(textoDaLocalizacao()).toContain("-22,12346");
    expect(campoEndereco().value).toBe(ENDERECO);
    expect(campoDescricao().value).toBe(DESCRICAO);
    expect(campoTelefone().value).toBe(TELEFONE);

    fetchMock.mockResolvedValueOnce(confirmada());
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    expect(corpoEnviado(1).localizacao).toEqual(corpoEnviado(0).localizacao);
    expect(corpoEnviado(1).localizacao).toEqual({
      enderecoInformado: ENDERECO,
      latitude: LATITUDE,
      longitude: LONGITUDE,
      ...METADADOS_GPS,
      ...METADADOS_ENDERECO,
    });
  });

  it.each([
    ["falha de rede", () => Promise.reject(new TypeError("Failed to fetch"))],
    ["HTTP 504 com registroIncerto", () => Promise.resolve(resposta(504, { codigo: "TEMPO_ESGOTADO", registroIncerto: true }))],
  ])("R03: %s seguido do evento online não solicita nova localização, não reenvia e preserva as coordenadas", async (_nome, desfecho) => {
    const usuario = userEvent.setup();
    fetchMock.mockImplementationOnce(desfecho);
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada|não foi possível confirmar/i));
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(getCurrentPosition).toHaveBeenCalledTimes(1);

    await act(async () => {
      window.dispatchEvent(new Event("online"));
      await new Promise((resolver) => setTimeout(resolver, 0));
    });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
    expect(watchPosition).not.toHaveBeenCalled();
    expect(textoDaLocalizacao()).toContain("-22,12346");
    expect(botaoRemover().disabled).toBe(true);
    expect(campoDescricao().value).toBe(DESCRICAO);
    expect(campoTelefone().value).toBe(TELEFONE);
    expect(campoEndereco().value).toBe(ENDERECO);
    expect(regiaoStatus().textContent).not.toMatch(/sucesso|recebid[ao] pelo protótipo/i);
  });

  it("preserva as coordenadas em falha de rede", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockRejectedValueOnce(new TypeError("falha de rede"));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/não foi possível confirmar/i));
    expect(textoDaLocalizacao()).toContain("Latitude");
    expect(botaoRemover().disabled).toBe(true);
  });

  it("preserva as coordenadas quando o backend rejeita o registro com 422", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValueOnce(resposta(422, { campo: "telefoneContato", codigo: "FORMATO_INVALIDO" }));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(campoTelefone().getAttribute("aria-invalid")).toBe("true"));
    expect(textoDaLocalizacao()).toContain("Latitude");
  });

  it("explica de forma adequada um 422 de coordenadas, sem culpar o endereço", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValueOnce(resposta(422, { campo: "latitude", codigo: "FORA_DO_INTERVALO" }));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(campoEndereco().getAttribute("aria-invalid")).toBe("true"));
    const idErro = campoEndereco().getAttribute("aria-describedby")?.split(" ").find((id) => id.endsWith("-erro"));
    const mensagem = document.getElementById(idErro ?? "")?.textContent ?? "";
    expect(mensagem).toMatch(/localização/i);
    expect(mensagem).not.toMatch(/endereço informado é inválido/i);
  });

  it("limpa campos e coordenadas após HTTP 201 válido, mantendo a confirmação", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toContain(ID));
    expect(regiaoStatus().textContent).toMatch(/protótipo/i);
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(textoDaLocalizacao()).not.toContain(NOTA_DE_CONFERENCIA);
    expect(temBotao("Remover localização")).toBe(false);
    expect(campoDescricao().value).toBe("");
    expect(campoTelefone().value).toBe("");
    expect(campoEndereco().value).toBe("");
    expect(campoEndereco().required).toBe(true);
    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
  });

  it("não limpa as coordenadas quando o 201 não confirma o registro", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(201, { id: 123, status: "OUTRA" }));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/não foi possível confirmar/i));
    expect(textoDaLocalizacao()).toContain("Latitude");
  });

  it("não exibe a localização como enviada a central operacional", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarEntregando(usuario);

    expect(textoDaLocalizacao()).not.toMatch(/SAMU|central|ambulância/i);
  });
});

const MENSAGEM_ENDERECO_OBRIGATORIO = "Informe o endereço da ocorrência ou use a localização atual do dispositivo.";
const AVISO_GERAL = "Corrija os campos destacados antes de enviar.";

function textoDoErro(campo: HTMLElement): string | null {
  const id = campo.getAttribute("aria-describedby")?.split(" ").find((parte) => parte.endsWith("-erro"));
  return id === undefined ? null : (document.getElementById(id)?.textContent ?? null);
}

async function colarEndereco(usuario: Usuario, texto: string): Promise<void> {
  await usuario.click(campoEndereco());
  await usuario.paste(texto);
}

describe("Geolocalização — sincronização dos erros de localização", () => {
  it("remove o erro de endereço obrigatório quando coordenadas válidas são capturadas", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await usuario.click(botaoEnviar());
    expect(textoDoErro(campoEndereco())).toContain(MENSAGEM_ENDERECO_OBRIGATORIO);

    await capturarEntregando(usuario);

    expect(textoDoErro(campoEndereco())).toBeNull();
    expect(screen.queryByText(MENSAGEM_ENDERECO_OBRIGATORIO, { exact: false })).toBeNull();
  });

  it("atualiza aria-invalid e aria-describedby do endereço após a captura", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await usuario.click(botaoEnviar());
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");

    await capturarEntregando(usuario);

    expect(campoEndereco().getAttribute("aria-invalid")).toBe("false");
    expect(campoEndereco().getAttribute("aria-describedby")).not.toMatch(/-erro/);
    expect(campoEndereco().required).toBe(false);
  });

  it("remove o aviso geral de validação quando não restam erros", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await usuario.click(botaoEnviar());
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);

    await capturarEntregando(usuario);

    expect(regiaoStatus().textContent).not.toContain(AVISO_GERAL);
    expect(regiaoStatus().textContent).toBe("");
  });

  it("preserva o erro de descrição e o aviso geral quando só o erro de localização some", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoTelefone(), TELEFONE);
    await usuario.click(botaoEnviar());
    expect(campoDescricao().getAttribute("aria-invalid")).toBe("true");
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");

    await capturarEntregando(usuario);

    expect(campoEndereco().getAttribute("aria-invalid")).toBe("false");
    expect(campoDescricao().getAttribute("aria-invalid")).toBe("true");
    expect(textoDoErro(campoDescricao())).toMatch(/descrição/i);
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);
  });

  it("preserva o erro de endereço com tamanho excedido ao capturar coordenadas", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await colarEndereco(usuario, "a".repeat(501));
    await usuario.click(botaoEnviar());
    expect(textoDoErro(campoEndereco())).toMatch(/no máximo/i);

    await capturarEntregando(usuario);

    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
    expect(textoDoErro(campoEndereco())).toMatch(/no máximo/i);
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("preserva o erro de formato inválido do endereço ao capturar coordenadas", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await colarEndereco(usuario, "Rua\u0000Fictícia");
    await usuario.click(botaoEnviar());
    expect(textoDoErro(campoEndereco())).toMatch(/caracteres não permitidos/i);

    await capturarEntregando(usuario);

    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
    expect(textoDoErro(campoEndereco())).toMatch(/caracteres não permitidos/i);
  });

  it("não limpa o erro quando a captura falha ou devolve coordenadas inválidas", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await usuario.click(botaoEnviar());

    await solicitarCaptura(usuario);
    entregarFalha(0, 1);

    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);
  });

  it("remove o erro de coordenadas rejeitadas (422) quando a localização é removida", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValueOnce(resposta(422, { campo: "latitude", codigo: "FORA_DO_INTERVALO" }));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(campoEndereco().getAttribute("aria-invalid")).toBe("true"));
    expect(textoDoErro(campoEndereco())).toMatch(/localização do dispositivo não foi aceita/i);

    await usuario.click(botaoRemover());

    expect(campoEndereco().getAttribute("aria-invalid")).toBe("false");
    expect(textoDoErro(campoEndereco())).toBeNull();
    expect(regiaoStatus().textContent).not.toContain(AVISO_GERAL);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("preserva o erro de telefone de um 422 ao remover a localização", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValueOnce(resposta(422, { campo: "telefoneContato", codigo: "FORMATO_INVALIDO" }));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(campoTelefone().getAttribute("aria-invalid")).toBe("true"));

    await usuario.click(botaoRemover());

    expect(campoTelefone().getAttribute("aria-invalid")).toBe("true");
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);
  });

  it("volta a exigir a localização no próximo envio após capturar e remover as coordenadas", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await usuario.click(botaoEnviar());
    await capturarEntregando(usuario);
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("false");

    await usuario.click(botaoRemover());
    expect(campoEndereco().required).toBe(true);
    expect(fetchMock).not.toHaveBeenCalled();

    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
    expect(textoDoErro(campoEndereco())).toContain(MENSAGEM_ENDERECO_OBRIGATORIO);
    expect(regiaoStatus().textContent).toContain(AVISO_GERAL);
  });

  it("não revalida nem envia automaticamente quando a localização muda", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await usuario.click(botaoEnviar());
    await capturarEntregando(usuario);
    await new Promise((resolver) => setTimeout(resolver, 50));

    expect(fetchMock).not.toHaveBeenCalled();
    expect(regiaoStatus().textContent).not.toMatch(/enviando|sucesso|incerto/i);

    await usuario.click(botaoRemover());
    await new Promise((resolver) => setTimeout(resolver, 50));
    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("false");
  });

  it("não valida o formulário ao capturar coordenadas sem tentativa de envio prévia", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarEntregando(usuario);

    expect(campoDescricao().getAttribute("aria-invalid")).toBe("false");
    expect(campoTelefone().getAttribute("aria-invalid")).toBe("false");
    expect(regiaoStatus().textContent).toBe("");
  });
});

function textoDoErroDaDeclaracao(): string | null {
  return textoDoErro(grupoDeclaracao());
}

describe("Declaração sobre o dispositivo (REG-01-C)", () => {
  it("apresenta a pergunta com Sim e Não, sem seleção inicial e sem solicitar o GPS", () => {
    render(<RegistrarOcorrenciaForm />);

    expect(opcaoDeclaracao("Sim").checked).toBe(false);
    expect(opcaoDeclaracao("Não").checked).toBe(false);
    expect(grupoDeclaracao().closest("fieldset")).not.toBeNull();
    expect(getCurrentPosition).not.toHaveBeenCalled();
  });

  it("inclui cada radio dentro do próprio rótulo, tornando toda a opção selecionável", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    for (const nome of ["Sim", "Não"] as const) {
      expect(opcaoDeclaracao(nome).closest("label")?.textContent).toBe(nome);
    }

    await usuario.click(opcaoDeclaracao("Não").closest("label") as HTMLLabelElement);

    expect(opcaoDeclaracao("Não").checked).toBe(true);
    expect(opcaoDeclaracao("Sim").checked).toBe(false);
    expect(getCurrentPosition).not.toHaveBeenCalled();
  });

  it("nomeia o grupo de localização do dispositivo e mantém a legenda como primeiro elemento da pergunta", () => {
    render(<RegistrarOcorrenciaForm />);

    const grupo = grupoLocalizacao();
    expect(grupo.getAttribute("role")).toBe("group");
    expect(grupo.getAttribute("aria-label")).toBe("Localização do dispositivo (opcional)");
    const pergunta = grupoDeclaracao();
    expect(grupo.contains(pergunta)).toBe(true);
    expect(pergunta.tagName).toBe("FIELDSET");
    expect(pergunta.firstElementChild?.tagName).toBe("LEGEND");
    expect(pergunta.firstElementChild?.textContent).toBe("Este aparelho está no local da ocorrência?");
  });

  it("selecionar Sim não inicia a captura automaticamente", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await declarar(usuario, "Sim");
    await new Promise((resolver) => setTimeout(resolver, 20));

    expect(opcaoDeclaracao("Sim").checked).toBe(true);
    expect(getCurrentPosition).not.toHaveBeenCalled();
    expect(sugestaoMock).not.toHaveBeenCalled();
  });

  it("registra somente com endereço confirmado sem exigir a declaração", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({ enderecoInformado: ENDERECO, ...METADADOS_ENDERECO });
  });

  it("Não antes do GPS: desabilita a captura e envia dispositivoNoLocal=false somente com o endereço", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await declarar(usuario, "Não");
    expect(botaoUsarLocalizacao().disabled).toBe(true);
    await preencherObrigatorios(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      dispositivoNoLocal: false,
      enderecoInformado: ENDERECO,
      ...METADADOS_ENDERECO,
    });
    expect(getCurrentPosition).not.toHaveBeenCalled();
  });

  it("Não exige endereço confirmado: sem endereço não envia e aponta o endereço", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await declarar(usuario, "Não");
    await preencherObrigatorios(usuario, null);
    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
    expect(document.activeElement).toBe(campoEndereco());
  });

  it("Não durante a captura cancela a captura e ignora o resultado tardio", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    await declarar(usuario, "Não");
    entregarSucesso(0);

    expect(textoDaLocalizacao()).not.toMatch(/obtendo/i);
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(temBotao("Remover localização")).toBe(false);
  });

  it("Não depois da captura descarta coordenadas e precisão e pede nova conferência do endereço", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarEntregando(usuario);
    await declarar(usuario, "Não");

    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(textoDaLocalizacao()).not.toMatch(/precisão estimada/i);
    expect(campoEndereco().value).toBe(ENDERECO);
    await usuario.click(botaoEnviar());
    expect(fetchMock).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(botaoConfirmarEndereco());

    await confirmarEndereco(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      dispositivoNoLocal: false,
      enderecoInformado: ENDERECO,
      ...METADADOS_ENDERECO,
    });
  });

  it("Sim após Não não recupera as coordenadas descartadas nem solicita nova captura", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarEntregando(usuario);
    await declarar(usuario, "Não");
    await declarar(usuario, "Sim");

    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
    expect(botaoUsarLocalizacao().disabled).toBe(false);
  });

  it("Sim com falha do GPS permite registrar pelo endereço confirmado, sem inventar coordenadas", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await declarar(usuario, "Sim");
    await usuario.click(botaoUsarLocalizacao());
    entregarFalha(0, 1);
    await preencherObrigatorios(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      dispositivoNoLocal: true,
      enderecoInformado: ENDERECO,
      ...METADADOS_ENDERECO,
    });
  });

  it("sem declaração positiva não há coordenadas: o envio aponta o endereço e, após Sim e nova captura, usa o GPS", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await usuario.click(botaoUsarLocalizacao());
    expect(getCurrentPosition).not.toHaveBeenCalled();
    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
    expect(grupoDeclaracao().getAttribute("aria-invalid")).toBe("false");
    expect(document.activeElement).toBe(campoEndereco());

    await declarar(usuario, "Sim");
    expect(getCurrentPosition).not.toHaveBeenCalled();
    await usuario.click(botaoUsarLocalizacao());
    entregarSucesso(0);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({ latitude: LATITUDE, longitude: LONGITUDE, ...METADADOS_GPS });
  });

  it("remover as coordenadas desfaz o erro da pergunta apontado pelo serviço", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(422, { campo: "dispositivoNoLocal", codigo: "METADADOS_INCOMPATIVEIS" }));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(grupoDeclaracao().getAttribute("aria-invalid")).toBe("true"));

    await usuario.click(botaoRemover());

    expect(grupoDeclaracao().getAttribute("aria-invalid")).toBe("false");
    expect(textoDoErroDaDeclaracao()).toBeNull();
  });

  it("a declaração não é inferida do acionamento da captura", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());

    expect(getCurrentPosition).not.toHaveBeenCalled();
    expect(opcaoDeclaracao("Sim").checked).toBe(false);
    expect(opcaoDeclaracao("Não").checked).toBe(false);
  });

  it("limpa a declaração após HTTP 201 válido e a preserva em resultado incerto", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValueOnce(resposta(504, { codigo: "TEMPO_ESGOTADO", registroIncerto: true }));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i));
    expect(opcaoDeclaracao("Sim").checked).toBe(true);
    expect(textoDaLocalizacao()).toMatch(/precisão estimada/i);

    fetchMock.mockResolvedValueOnce(confirmada());
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(regiaoStatus().textContent).toContain(ID));
    expect(corpoEnviado(1).localizacao).toStrictEqual(corpoEnviado(0).localizacao);
    expect(opcaoDeclaracao("Sim").checked).toBe(false);
    expect(opcaoDeclaracao("Não").checked).toBe(false);
  });

  it("desabilita a pergunta durante o envio", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockReturnValue(new Promise<Response>(() => undefined));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(botaoEnviar().disabled).toBe(true));

    expect(opcaoDeclaracao("Sim").disabled).toBe(true);
    expect(opcaoDeclaracao("Não").disabled).toBe(true);
  });
});

describe("Precisão horizontal (REG-01-C)", () => {
  async function capturarComPrecisao(usuario: Usuario, accuracy: unknown, latitude: unknown = LATITUDE, longitude: unknown = LONGITUDE) {
    await declarar(usuario, "Sim");
    await usuario.click(botaoUsarLocalizacao());
    const pedido = pedidos[pedidos.length - 1];
    const leitura = posicao(latitude, longitude);
    Object.assign(leitura.coords, { accuracy });
    act(() => pedido?.sucesso(leitura));
    await screen.findByRole("button", { name: "Remover localização" });
  }

  it.each([
    ["zero", 0, "± 0 m"],
    ["decimal", 12.75, "± 12,8 m"],
  ])("preserva precisão %s no envio sem arredondar", async (_nome, precisao, exibida) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComPrecisao(usuario, precisao);
    expect(textoDaLocalizacao()).toContain(exibida);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao.precisaoMetros).toBe(precisao);
  });

  it.each([
    ["nula", null],
    ["ausente", undefined],
    ["textual", "10"],
    ["NaN", Number.NaN],
    ["Infinity", Number.POSITIVE_INFINITY],
    ["negativa", -1],
  ])("omite precisão %s sem descartar coordenadas válidas", async (_nome, precisao) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComPrecisao(usuario, precisao);
    expect(textoDaLocalizacao()).toContain("Latitude");
    expect(textoDaLocalizacao()).not.toMatch(/precisão estimada/i);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      latitude: LATITUDE,
      longitude: LONGITUDE,
      origemCoordenadas: "DISPOSITIVO",
      dispositivoNoLocal: true,
    });
  });

  it("preserva latitude e longitude zero com precisão zero (cenário A)", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComPrecisao(usuario, 0, 0, 0);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      latitude: 0,
      longitude: 0,
      precisaoMetros: 0,
      origemCoordenadas: "DISPOSITIVO",
      dispositivoNoLocal: true,
    });
  });

  it("apresenta o resultado como posição atual do aparelho, a ser conferida", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarEntregando(usuario);

    expect(textoDaLocalizacao()).toMatch(/localização obtida/i);
    expect(textoDaLocalizacao()).toMatch(/posição atual deste aparelho\. confira se corresponde ao local da ocorrência/i);
  });

  it("mantém as opções de captura existentes", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);

    expect(pedidos[0]?.opcoes).toEqual({ enableHighAccuracy: true, timeout: 15_000, maximumAge: 0 });
  });
});

describe("Geolocalização — contexto inseguro e desmontagem (REG-01-C)", () => {
  it("contexto inseguro: não solicita a posição, explica e preserva o registro manual", async () => {
    Object.defineProperty(window, "isSecureContext", { value: false, configurable: true });
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoEndereco(), ENDERECO);
    await solicitarCaptura(usuario);

    expect(getCurrentPosition).not.toHaveBeenCalled();
    expect(textoDaLocalizacao()).toMatch(/conexão segura/i);
    expect(campoEndereco().value).toBe(ENDERECO);
    await confirmarEndereco(usuario);
    fetchMock.mockResolvedValue(confirmada());
    await usuario.type(campoDescricao(), DESCRICAO);
    await usuario.type(campoTelefone(), TELEFONE);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
  });

  it("falha do GPS não apaga o endereço manual já preenchido", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoEndereco(), ENDERECO);
    await confirmarEndereco(usuario);
    await solicitarCaptura(usuario);
    entregarFalha(0, 2);

    expect(campoEndereco().value).toBe(ENDERECO);
    expect(screen.getByText("Endereço confirmado por você.")).toBeTruthy();
  });

  it("desmontagem durante a captura ignora o callback tardio sem erros", async () => {
    const erroDoConsole = vi.spyOn(console, "error").mockImplementation(() => undefined);
    const usuario = userEvent.setup();
    const { unmount } = render(<RegistrarOcorrenciaForm />);

    await solicitarCaptura(usuario);
    unmount();
    pedidos[0]?.sucesso(posicao(LATITUDE, LONGITUDE));
    pedidos[0]?.falha?.(erroDeGeolocalizacao(1));

    expect(erroDoConsole).not.toHaveBeenCalled();
    expect(sugestaoMock).not.toHaveBeenCalled();
  });
});

type PedidoDeSugestao = {
  init: RequestInit | undefined;
  responder: (resposta: Response) => Promise<void>;
  rejeitar: (erro: unknown) => Promise<void>;
};

const pedidosDeSugestao: PedidoDeSugestao[] = [];
const ALFA = "Rua Sintética Alfa, 10";
const BETA = "Avenida Sintética Beta, 20";
const TEXTO_SUGESTAO = "Sugestão demonstrativa, ainda não confirmada.";
const TEXTO_SEM_COBERTURA = "Não há sugestão para esta posição. Você pode informar o endereço.";

function sugestoesControladas(): void {
  pedidosDeSugestao.length = 0;
  sugestaoMock.mockImplementation(
    (_url, init) =>
      new Promise<Response>((resolver, rejeitar) => {
        pedidosDeSugestao.push({
          init,
          responder: async (r) => {
            await act(async () => resolver(r));
          },
          rejeitar: async (erro) => {
            await act(async () => rejeitar(erro));
          },
        });
      }),
  );
}

function disponivel(endereco: string): Response {
  return resposta(200, { situacao: "DISPONIVEL", enderecoSugerido: endereco });
}

function pedidoDeSugestao(indice: number): PedidoDeSugestao {
  const pedido = pedidosDeSugestao[indice];
  if (pedido === undefined) throw new Error(`consulta de sugestão ${indice} inexistente`);
  return pedido;
}

function regiaoSugestao(): HTMLElement {
  const regiao = grupoLocalizacao().querySelectorAll('[aria-live="polite"]')[1];
  if (!(regiao instanceof HTMLElement)) throw new Error("região da sugestão inexistente");
  return regiao;
}

function botaoAplicar(): HTMLButtonElement {
  return screen.getByRole("button", { name: "Aplicar sugestão" }) as HTMLButtonElement;
}

function textoDaConfirmacao(): string {
  const id = campoEndereco().getAttribute("aria-describedby")?.split(" ").find((parte) => parte.endsWith("-confirmacao"));
  return document.getElementById(id ?? "")?.textContent ?? "";
}

async function capturarComDeclaracao(usuario: Usuario, latitude: number, longitude: number): Promise<void> {
  await declarar(usuario, "Sim");
  await usuario.click(botaoUsarLocalizacao());
  entregarSucesso(pedidos.length - 1, latitude, longitude);
}

describe("Sugestão de endereço — consulta (REG-01-C)", () => {
  beforeEach(sugestoesControladas);

  it("não consulta ao carregar, ao digitar o endereço nem com captura sem declaração positiva", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoEndereco(), ALFA);
    await usuario.click(botaoUsarLocalizacao());
    await declarar(usuario, "Não");
    await usuario.click(botaoUsarLocalizacao());

    expect(getCurrentPosition).not.toHaveBeenCalled();
    expect(sugestaoMock).not.toHaveBeenCalled();
  });

  it("consulta uma vez a rota relativa somente com latitude e longitude, sem credenciais nem Origin manual", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoDescricao(), DESCRICAO);
    await usuario.type(campoTelefone(), TELEFONE);
    await capturarComDeclaracao(usuario, 0, 0);

    expect(sugestaoMock).toHaveBeenCalledTimes(1);
    const [url, init] = sugestaoMock.mock.calls[0] ?? [];
    expect(url).toBe(ROTA_SUGESTAO);
    expect(init?.method).toBe("POST");
    expect(init?.body).toBe('{"latitude":0,"longitude":0}');
    expect(init?.credentials).toBe("same-origin");
    expect(init?.cache).toBe("no-store");
    expect(init?.redirect).toBe("error");
    expect(init?.signal).toBeInstanceOf(AbortSignal);
    const cabecalhos = new Headers(init?.headers);
    expect([...cabecalhos.keys()].sort()).toEqual(["accept", "content-type"]);
    expect(cabecalhos.get("content-type")).toBe("application/json");
    expect(cabecalhos.get("accept")).toBe("application/json");
    expect(String(url)).not.toMatch(/latitude|longitude|\?/);
    expect(regiaoSugestao().textContent).toMatch(/consultando/i);
  });

  it("captura antes da declaração Sim não ocorre; após Sim, só o clique posterior consulta, uma única vez", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());
    expect(getCurrentPosition).not.toHaveBeenCalled();
    expect(sugestaoMock).not.toHaveBeenCalled();

    await declarar(usuario, "Sim");
    expect(getCurrentPosition).not.toHaveBeenCalled();
    expect(sugestaoMock).not.toHaveBeenCalled();

    await usuario.click(botaoUsarLocalizacao());
    entregarSucesso(0, 0, 0);
    expect(sugestaoMock).toHaveBeenCalledTimes(1);
    await usuario.type(campoEndereco(), "Rua");
    expect(sugestaoMock).toHaveBeenCalledTimes(1);
  });

  it.each([
    [0, 0, ALFA],
    [12.5, -45.25, BETA],
  ])("DISPONIVEL (%s, %s): exibe a sugestão separada, sem preencher o endereço", async (latitude, longitude, endereco) => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, latitude, longitude);
    await pedidoDeSugestao(0).responder(disponivel(endereco));

    expect(regiaoSugestao().textContent).toContain(TEXTO_SUGESTAO);
    expect(regiaoSugestao().textContent).toContain(endereco);
    expect(regiaoSugestao().textContent).not.toMatch(/consultando/i);
    expect(campoEndereco().value).toBe("");
    expect(botaoAplicar().getAttribute("type")).toBe("button");
    expect(screen.getByRole("button", { name: "Ignorar sugestão" }).getAttribute("type")).toBe("button");
  });

  it("não envia as coordenadas arredondadas à consulta", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, LATITUDE, LONGITUDE);

    expect(JSON.parse(String(pedidoDeSugestao(0).init?.body))).toStrictEqual({ latitude: LATITUDE, longitude: LONGITUDE });
  });

  it("SEM_COBERTURA informa e permite registrar somente com as coordenadas", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComDeclaracao(usuario, 1, 2);
    await pedidoDeSugestao(0).responder(resposta(200, { situacao: "SEM_COBERTURA" }));

    expect(regiaoSugestao().textContent).toContain(TEXTO_SEM_COBERTURA);
    expect(regiaoStatus().textContent).toBe("");
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({ latitude: 1, longitude: 2, ...METADADOS_GPS });
  });
});

describe("Sugestão de endereço — falhas auxiliares (REG-01-C)", () => {
  beforeEach(sugestoesControladas);

  async function esperarFalhaAuxiliarSemEfeitosNoRegistro(usuario: Usuario): Promise<void> {
    expect(regiaoSugestao().textContent).toMatch(/não foi possível obter uma sugestão|demorou demais|muitas consultas/i);
    expect(regiaoSugestao().textContent).not.toMatch(/consultando/i);
    expect(textoDaLocalizacao()).toContain("Latitude");
    expect(textoDaLocalizacao()).toMatch(/precisão estimada/i);
    expect(regiaoStatus().textContent).toBe("");
    expect(campoDescricao().value).toBe(DESCRICAO);
    expect(campoTelefone().value).toBe(TELEFONE);
    expect(campoEndereco().value).toBe(ENDERECO);
    expect(textoDaConfirmacao()).toBe("Endereço confirmado por você.");
    expect(campoDescricao().getAttribute("aria-invalid")).toBe("false");
    expect(campoTelefone().getAttribute("aria-invalid")).toBe("false");
    expect(fetchMock).not.toHaveBeenCalled();

    fetchMock.mockResolvedValue(confirmada());
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      latitude: LATITUDE,
      longitude: LONGITUDE,
      ...METADADOS_GPS,
      enderecoInformado: ENDERECO,
      ...METADADOS_ENDERECO,
    });
    expect(sugestaoMock).toHaveBeenCalledTimes(1);
  }

  it.each([400, 403, 413, 415, 429, 499, 503, 504])(
    "HTTP %i: encerra a consulta, preserva o rascunho e não bloqueia o registro",
    async (status) => {
      const usuario = userEvent.setup();
      render(<RegistrarOcorrenciaForm />);

      await preencherObrigatorios(usuario);
      await capturarComDeclaracao(usuario, LATITUDE, LONGITUDE);
      await pedidoDeSugestao(0).responder(resposta(status, { codigo: "CODIGO_TECNICO", mensagem: "detalhe-tecnico" }));

      await esperarFalhaAuxiliarSemEfeitosNoRegistro(usuario);
      expect(document.body.textContent).not.toMatch(/CODIGO_TECNICO|detalhe-tecnico/);
    },
  );

  it("falha de rede: não bloqueia o registro", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarComDeclaracao(usuario, LATITUDE, LONGITUDE);
    await pedidoDeSugestao(0).rejeitar(new TypeError("Failed to fetch"));

    await esperarFalhaAuxiliarSemEfeitosNoRegistro(usuario);
    expect(document.body.textContent).not.toMatch(/failed to fetch/i);
  });

  it.each([
    ["JSON malformado", () => new Response("{nao json", { status: 200, headers: { "Content-Type": "application/json" } })],
    ["corpo vazio", () => new Response(null, { status: 200 })],
    ["envelope desconhecido", () => resposta(200, { situacao: "OUTRA" })],
    ["lista", () => resposta(200, [{ situacao: "SEM_COBERTURA" }])],
    ["SEM_COBERTURA com propriedade extra", () => resposta(200, { situacao: "SEM_COBERTURA", enderecoSugerido: ALFA })],
    ["DISPONIVEL com propriedade extra", () => resposta(200, { situacao: "DISPONIVEL", enderecoSugerido: ALFA, x: 1 })],
    ["DISPONIVEL sem endereço", () => resposta(200, { situacao: "DISPONIVEL" })],
    ["endereço vazio", () => disponivel("")],
    ["endereço em branco", () => disponivel("   ")],
    ["endereço não textual", () => resposta(200, { situacao: "DISPONIVEL", enderecoSugerido: 10 })],
    ["endereço com caractere de controle", () => disponivel("Rua\u0007Alfa")],
    ["endereço com quebra de linha", () => disponivel("Rua\nAlfa")],
    ["endereço longo demais", () => disponivel("a".repeat(501))],
  ])("resposta inválida (%s): trata como falha auxiliar", async (_nome, criar) => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarComDeclaracao(usuario, LATITUDE, LONGITUDE);
    await pedidoDeSugestao(0).responder(criar());

    expect(screen.queryByRole("button", { name: "Aplicar sugestão" })).toBeNull();
    await esperarFalhaAuxiliarSemEfeitosNoRegistro(usuario);
  });

  it("tempo limite do cliente: aborta após cerca de 5 s, informa e descarta a resposta tardia", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const usuario = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarComDeclaracao(usuario, LATITUDE, LONGITUDE);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(4_000);
    });
    expect(pedidoDeSugestao(0).init?.signal?.aborted).toBe(false);
    expect(regiaoSugestao().textContent).toMatch(/consultando/i);

    await act(async () => {
      await vi.advanceTimersByTimeAsync(1_500);
    });
    expect(pedidoDeSugestao(0).init?.signal?.aborted).toBe(true);
    expect(regiaoSugestao().textContent).toMatch(/demorou demais/i);

    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    expect(regiaoSugestao().textContent).not.toContain(ALFA);
    await esperarFalhaAuxiliarSemEfeitosNoRegistro(usuario);
  });

  it("429 com Retry-After não agenda nova consulta automática", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const usuario = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, LATITUDE, LONGITUDE);
    await pedidoDeSugestao(0).responder(
      new Response(JSON.stringify({ codigo: "QUOTA_EXCEDIDA" }), { status: 429, headers: { "Retry-After": "2" } }),
    );
    await act(async () => {
      await vi.advanceTimersByTimeAsync(120_000);
    });

    expect(sugestaoMock).toHaveBeenCalledTimes(1);
    expect(regiaoSugestao().textContent).toMatch(/muitas consultas/i);
  });
});

describe("Sugestão de endereço — aplicação, proveniência e confirmação (REG-01-C)", () => {
  beforeEach(sugestoesControladas);

  it("sugestão exibida não está confirmada nem é enviada sem aplicação", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComDeclaracao(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({ latitude: 0, longitude: 0, ...METADADOS_GPS });
  });

  it("aplicar preenche o campo, leva o foco a ele e não confirma; o envio exige confirmação", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComDeclaracao(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    await usuario.click(botaoAplicar());

    expect(campoEndereco().value).toBe(ALFA);
    expect(campoDescricao().value).toBe(DESCRICAO);
    expect(campoTelefone().value).toBe(TELEFONE);
    expect(document.activeElement).toBe(campoEndereco());
    expect(textoDaConfirmacao()).toMatch(/sugestão demonstrativa/i);
    expect(textoDaConfirmacao()).toMatch(/ainda não confirmado/i);
    expect(screen.queryByRole("button", { name: "Aplicar sugestão" })).toBeNull();

    await usuario.click(botaoEnviar());
    expect(fetchMock).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(botaoConfirmarEndereco());
    expect(textoDoErro(campoEndereco())).toMatch(/confirme o endereço/i);

    await confirmarEndereco(usuario);
    expect(textoDaConfirmacao()).toMatch(/confirmado por você/i);
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      latitude: 0,
      longitude: 0,
      ...METADADOS_GPS,
      enderecoInformado: ALFA,
      origemEndereco: "SUGESTAO",
      enderecoConfirmado: true,
    });
  });

  it("sugestão corrigida e confirmada é enviada como SUGESTAO_CORRIGIDA (cenário F)", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComDeclaracao(usuario, 12.5, -45.25);
    await pedidoDeSugestao(0).responder(disponivel(BETA));
    await usuario.click(botaoAplicar());
    await usuario.clear(campoEndereco());
    await usuario.type(campoEndereco(), "Avenida Sintética Beta, 22");
    expect(textoDaConfirmacao()).toMatch(/corrigido por você/i);
    await confirmarEndereco(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      latitude: 12.5,
      longitude: -45.25,
      ...METADADOS_GPS,
      enderecoInformado: "Avenida Sintética Beta, 22",
      origemEndereco: "SUGESTAO_CORRIGIDA",
      enderecoConfirmado: true,
    });
  });

  it("digitar manualmente o texto de uma fixture continua sendo MANUAL", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, ALFA);
    await capturarComDeclaracao(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao.origemEndereco).toBe("MANUAL");
  });

  it("sugestão após digitação manual não sobrescreve, não muda o foco e avisa que aplicar substituirá", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoEndereco(), ENDERECO);
    await confirmarEndereco(usuario);
    await capturarComDeclaracao(usuario, 0, 0);
    const focoAntes = document.activeElement;
    await pedidoDeSugestao(0).responder(disponivel(ALFA));

    expect(campoEndereco().value).toBe(ENDERECO);
    expect(textoDaConfirmacao()).toBe("Endereço confirmado por você.");
    expect(document.activeElement).toBe(focoAntes);
    expect(regiaoSugestao().textContent).toMatch(/aplicar substituirá o endereço digitado/i);

    await usuario.click(botaoAplicar());
    expect(campoEndereco().value).toBe(ALFA);
    expect(textoDaConfirmacao()).toMatch(/ainda não confirmado/i);
  });

  it("ignorar descarta a sugestão sem nova consulta e devolve o foco à ação de captura", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    await usuario.click(screen.getByRole("button", { name: "Ignorar sugestão" }));

    expect(regiaoSugestao().textContent).not.toContain(ALFA);
    expect(campoEndereco().value).toBe("");
    expect(document.activeElement).toBe(botaoUsarLocalizacao());
    await new Promise((resolver) => setTimeout(resolver, 20));
    expect(sugestaoMock).toHaveBeenCalledTimes(1);
  });

  it("informar outro endereço abandona a sugestão, limpa o campo e exige nova confirmação", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComDeclaracao(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    await usuario.click(botaoAplicar());
    await confirmarEndereco(usuario);
    await usuario.click(screen.getByRole("button", { name: "Informar outro endereço" }));

    expect(campoEndereco().value).toBe("");
    expect(document.activeElement).toBe(campoEndereco());
    expect(screen.queryByRole("button", { name: "Informar outro endereço" })).toBeNull();
    await usuario.type(campoEndereco(), ALFA);
    expect(textoDaConfirmacao()).toMatch(/ainda não confirmado/i);
    await confirmarEndereco(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao.origemEndereco).toBe("MANUAL");
  });

  it("nova captura invalida a confirmação do endereço vindo de sugestão e descarta a sugestão antiga", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    await usuario.click(botaoAplicar());
    await confirmarEndereco(usuario);
    await usuario.click(botaoUsarLocalizacao());

    expect(campoEndereco().value).toBe(ALFA);
    expect(textoDaConfirmacao()).toMatch(/confirmação anterior foi desfeita/i);
    expect(regiaoSugestao().textContent).not.toContain(ALFA);
    entregarSucesso(1, 12.5, -45.25);
    expect(sugestaoMock).toHaveBeenCalledTimes(2);
    expect(JSON.parse(String(pedidoDeSugestao(1).init?.body))).toStrictEqual({ latitude: 12.5, longitude: -45.25 });
  });

  it("nova captura preserva a confirmação de um endereço manual", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoEndereco(), ENDERECO);
    await confirmarEndereco(usuario);
    await capturarComDeclaracao(usuario, 0, 0);
    await usuario.click(botaoUsarLocalizacao());

    expect(textoDaConfirmacao()).toBe("Endereço confirmado por você.");
  });

  it("selecionar Não descarta a sugestão não aplicada", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    await declarar(usuario, "Não");

    expect(regiaoSugestao().textContent).toBe("");
    expect(screen.queryByRole("button", { name: "Aplicar sugestão" })).toBeNull();
  });
});

describe("Confirmação do endereço no formulário (REG-01-C)", () => {
  it("endereço manual pendente bloqueia o envio, mantém o rascunho e foca a confirmação", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoDescricao(), DESCRICAO);
    await usuario.type(campoTelefone(), TELEFONE);
    await usuario.type(campoEndereco(), ENDERECO);
    expect(textoDaConfirmacao()).toMatch(/ainda não confirmado/i);
    await usuario.click(botaoEnviar());

    expect(fetchMock).not.toHaveBeenCalled();
    expect(campoEndereco().value).toBe(ENDERECO);
    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
    expect(document.activeElement).toBe(botaoConfirmarEndereco());
    expect(botaoConfirmarEndereco().getAttribute("aria-describedby")).toMatch(/-erro$/);
  });

  it("edição após confirmar invalida; voltar ao texto anterior exige nova confirmação", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    expect(textoDaConfirmacao()).toBe("Endereço confirmado por você.");
    expect(screen.getByRole("button", { name: "Endereço confirmado" })).toBeTruthy();
    await usuario.type(campoEndereco(), "X");
    expect(textoDaConfirmacao()).toMatch(/confirmação anterior foi desfeita/i);
    expect(screen.queryByRole("button", { name: "Endereço confirmado" })).toBeNull();
    expect(botaoConfirmarEndereco()).toBeTruthy();
    await usuario.type(campoEndereco(), "{Backspace}");
    expect(campoEndereco().value).toBe(ENDERECO);
    expect(textoDaConfirmacao()).toMatch(/confirmação anterior foi desfeita/i);

    await usuario.click(botaoEnviar());
    expect(fetchMock).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(botaoConfirmarEndereco());
  });

  it("apagar o endereço remove a confirmação e permite registrar somente com coordenadas elegíveis", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await usuario.type(campoDescricao(), DESCRICAO);
    await usuario.type(campoTelefone(), TELEFONE);
    await usuario.type(campoEndereco(), ENDERECO);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());
    expect(fetchMock).not.toHaveBeenCalled();

    await usuario.clear(campoEndereco());
    expect(textoDaConfirmacao()).toBe("");
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({ latitude: LATITUDE, longitude: LONGITUDE, ...METADADOS_GPS });
  });

  it.each([
    ["vazio", "", /digite o endereço/i],
    ["em branco", "   ", /digite o endereço/i],
  ])("recusa confirmar endereço %s e foca o campo", async (_nome, texto, mensagem) => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    if (texto !== "") await usuario.type(campoEndereco(), texto);
    await confirmarEndereco(usuario);

    expect(campoEndereco().getAttribute("aria-invalid")).toBe("true");
    expect(textoDoErro(campoEndereco())).toMatch(mensagem);
    expect(document.activeElement).toBe(campoEndereco());
  });

  it("recusa confirmar endereço longo demais", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await colarEndereco(usuario, "a".repeat(501));
    await confirmarEndereco(usuario);

    expect(textoDoErro(campoEndereco())).toMatch(/no máximo 500/i);
    expect(textoDaConfirmacao()).toMatch(/ainda não confirmado/i);
  });

  it("editar a descrição não altera a localização nem a confirmação", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarEntregando(usuario);
    await usuario.type(campoDescricao(), " complemento");

    expect(textoDaConfirmacao()).toBe("Endereço confirmado por você.");
    expect(textoDaLocalizacao()).toContain("Latitude");
    expect(opcaoDeclaracao("Sim").checked).toBe(true);
    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
    expect(sugestaoMock).toHaveBeenCalledTimes(1);
  });

  it("a confirmação não envia a ocorrência", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);

    expect(fetchMock).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Endereço confirmado" }).getAttribute("type")).toBe("button");
    expect(regiaoStatus().textContent).toBe("");
  });
});

describe("Sugestão de endereço — respostas obsoletas (REG-01-C)", () => {
  beforeEach(sugestoesControladas);

  async function capturarNovamente(usuario: Usuario, latitude: number, longitude: number): Promise<void> {
    await usuario.click(botaoUsarLocalizacao());
    entregarSucesso(pedidos.length - 1, latitude, longitude);
  }

  it("captura A seguida de B: resposta de A após B é descartada", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, 0, 0);
    await capturarNovamente(usuario, 12.5, -45.25);
    expect(pedidoDeSugestao(0).init?.signal?.aborted).toBe(true);

    await pedidoDeSugestao(1).responder(disponivel(BETA));
    await pedidoDeSugestao(0).responder(disponivel(ALFA));

    expect(regiaoSugestao().textContent).toContain(BETA);
    expect(regiaoSugestao().textContent).not.toContain(ALFA);
  });

  it("captura B seguida de A: a resposta antiga que chega primeiro não encerra a consulta vigente", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, 12.5, -45.25);
    await capturarNovamente(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(disponivel(BETA));

    expect(regiaoSugestao().textContent).toMatch(/consultando/i);
    expect(regiaoSugestao().textContent).not.toContain(BETA);

    await pedidoDeSugestao(1).responder(disponivel(ALFA));
    expect(regiaoSugestao().textContent).toContain(ALFA);
  });

  it("erro antigo após nova captura não substitui o estado atual", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, 0, 0);
    await capturarNovamente(usuario, 12.5, -45.25);
    await pedidoDeSugestao(1).responder(disponivel(BETA));
    await pedidoDeSugestao(0).rejeitar(new DOMException("abortado", "AbortError"));
    await pedidoDeSugestao(0).rejeitar(new TypeError("falha"));

    expect(regiaoSugestao().textContent).toContain(BETA);
    expect(regiaoSugestao().textContent).not.toMatch(/não foi possível/i);
  });

  it("duas capturas com o mesmo par geram duas consultas e só a mais recente vale", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, 0, 0);
    await capturarNovamente(usuario, 0, 0);
    expect(sugestaoMock).toHaveBeenCalledTimes(2);

    await pedidoDeSugestao(0).responder(resposta(200, { situacao: "SEM_COBERTURA" }));
    expect(regiaoSugestao().textContent).toMatch(/consultando/i);
    await pedidoDeSugestao(1).responder(disponivel(ALFA));
    expect(regiaoSugestao().textContent).toContain(ALFA);
  });

  it("aborto que não interrompe a Promise: a resposta tardia não é aplicada após remover a localização", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, 0, 0);
    await usuario.click(botaoRemover());
    expect(pedidoDeSugestao(0).init?.signal?.aborted).toBe(true);
    expect(regiaoSugestao().textContent).toBe("");

    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    expect(regiaoSugestao().textContent).toBe("");
    expect(screen.queryByRole("button", { name: "Aplicar sugestão" })).toBeNull();
  });

  it("a leitura do JSON concluída após a invalidação também é descartada", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    let liberarJson: (valor: unknown) => void = () => undefined;
    const respostaLenta = resposta(200, {});
    vi.spyOn(respostaLenta, "json").mockReturnValue(new Promise((resolver) => (liberarJson = resolver)));

    await capturarComDeclaracao(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(respostaLenta);
    await declarar(usuario, "Não");
    await act(async () => liberarJson({ situacao: "DISPONIVEL", enderecoSugerido: ALFA }));

    expect(regiaoSugestao().textContent).toBe("");
  });

  it("trocar a declaração para Não durante a consulta aborta e ignora o retorno", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, 0, 0);
    await declarar(usuario, "Não");
    expect(pedidoDeSugestao(0).init?.signal?.aborted).toBe(true);

    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    expect(regiaoSugestao().textContent).toBe("");
    expect(textoDaLocalizacao()).not.toContain("Latitude");
  });

  it("submit válido durante a consulta envia sem aguardar, aborta a sugestão e ignora o retorno", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(resposta(504, { codigo: "TEMPO_ESGOTADO", registroIncerto: true }));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComDeclaracao(usuario, 0, 0);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(pedidoDeSugestao(0).init?.signal?.aborted).toBe(true);
    expect(corpoEnviado().localizacao).toStrictEqual({ latitude: 0, longitude: 0, ...METADADOS_GPS });
    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i));

    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    expect(regiaoSugestao().textContent).not.toContain(ALFA);
    expect(campoEndereco().value).toBe("");
    expect(sugestaoMock).toHaveBeenCalledTimes(1);
    expect(textoDaLocalizacao()).toContain("Latitude");
  });

  it("submit válido com SEM_COBERTURA ou após 503 da sugestão segue o fluxo normal de registro", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComDeclaracao(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(resposta(503, { codigo: "SUGESTAO_INDISPONIVEL" }));
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toContain(ID));
    expect(regiaoSugestao().textContent).toBe("");
    expect(textoDaLocalizacao()).not.toContain("Latitude");
  });

  it("desmontagem durante a consulta aborta e não gera erros", async () => {
    const erroDoConsole = vi.spyOn(console, "error").mockImplementation(() => undefined);
    const usuario = userEvent.setup();
    const { unmount } = render(<RegistrarOcorrenciaForm />);

    await capturarComDeclaracao(usuario, 0, 0);
    unmount();
    expect(pedidoDeSugestao(0).init?.signal?.aborted).toBe(true);
    await pedidoDeSugestao(0).responder(disponivel(ALFA));

    expect(erroDoConsole).not.toHaveBeenCalled();
  });

  it("registro confirmado limpa a sugestão disponível e a proveniência", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComDeclaracao(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    await usuario.click(botaoAplicar());
    await confirmarEndereco(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(regiaoStatus().textContent).toContain(ID));
    expect(regiaoSugestao().textContent).toBe("");
    expect(campoEndereco().value).toBe("");
    expect(textoDaConfirmacao()).toBe("");
    expect(screen.queryByRole("button", { name: "Informar outro endereço" })).toBeNull();
  });
});

describe("Captura exige declaração positiva (REG-01-C-R1)", () => {
  beforeEach(sugestoesControladas);

  it("declaração ausente: a captura fica indisponível, o clique não solicita o GPS e o registro manual segue válido", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    expect(botaoUsarLocalizacao().disabled).toBe(true);
    await usuario.click(botaoUsarLocalizacao());
    expect(getCurrentPosition).not.toHaveBeenCalled();
    expect(textoDaLocalizacao()).not.toMatch(/obtendo/i);
    expect(campoEndereco().readOnly).toBe(false);

    await preencherObrigatorios(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({ enderecoInformado: ENDERECO, ...METADADOS_ENDERECO });
    expect(getCurrentPosition).not.toHaveBeenCalled();
    expect(sugestaoMock).not.toHaveBeenCalled();
  });

  it("declaração Não: o clique não solicita o GPS", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await declarar(usuario, "Não");
    await usuario.click(botaoUsarLocalizacao());

    expect(botaoUsarLocalizacao().disabled).toBe(true);
    expect(getCurrentPosition).not.toHaveBeenCalled();
    expect(sugestaoMock).not.toHaveBeenCalled();
  });

  it("selecionar Sim habilita a captura sem iniciá-la; somente o clique posterior solicita o GPS uma vez", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await declarar(usuario, "Sim");
    await new Promise((resolver) => setTimeout(resolver, 20));
    expect(botaoUsarLocalizacao().disabled).toBe(false);
    expect(getCurrentPosition).not.toHaveBeenCalled();

    await usuario.click(botaoUsarLocalizacao());
    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
  });

  it("Não durante a captura descarta o callback antigo e não consulta sugestão", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await declarar(usuario, "Sim");
    await usuario.click(botaoUsarLocalizacao());
    await declarar(usuario, "Não");
    entregarSucesso(0);

    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(temBotao("Remover localização")).toBe(false);
    expect(sugestaoMock).not.toHaveBeenCalled();
  });

  it("Sim → Não → Sim não reutiliza a captura anterior e exige novo clique", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await declarar(usuario, "Sim");
    await usuario.click(botaoUsarLocalizacao());
    await declarar(usuario, "Não");
    await declarar(usuario, "Sim");
    entregarSucesso(0);

    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(textoDaLocalizacao()).not.toMatch(/obtendo/i);
    expect(sugestaoMock).not.toHaveBeenCalled();

    await usuario.click(botaoUsarLocalizacao());
    expect(getCurrentPosition).toHaveBeenCalledTimes(2);
    entregarSucesso(1, 1, 2);

    expect(textoDaLocalizacao()).toContain("Latitude");
    expect(sugestaoMock).toHaveBeenCalledTimes(1);
    expect(JSON.parse(String(pedidoDeSugestao(0).init?.body))).toStrictEqual({ latitude: 1, longitude: 2 });
  });

  it("nenhuma sugestão é consultada sem captura elegível", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());
    await declarar(usuario, "Não");
    await usuario.click(botaoUsarLocalizacao());
    await declarar(usuario, "Sim");
    await usuario.click(botaoUsarLocalizacao());
    entregarFalha(0, 1);
    await new Promise((resolver) => setTimeout(resolver, 20));

    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
    expect(sugestaoMock).not.toHaveBeenCalled();
  });

  it("o manipulador da captura também exige a declaração Sim, mesmo que o controle visual seja contornado", async () => {
    vi.resetModules();
    vi.doMock("../src/features/ocorrencias/localizacao-atual", () => ({
      LocalizacaoAtual: (props: { aoCapturar: () => void; aoDeclarar: (valor: boolean) => void }) => (
        <div>
          <button type="button" onClick={props.aoCapturar}>
            Forçar captura
          </button>
          <button type="button" onClick={() => props.aoDeclarar(true)}>
            Declarar Sim
          </button>
          <button type="button" onClick={() => props.aoDeclarar(false)}>
            Declarar Não
          </button>
        </div>
      ),
    }));
    try {
      const { RegistrarOcorrenciaForm: FormularioSemControleVisual } = await import(
        "../src/features/ocorrencias/registrar-ocorrencia-form"
      );
      const usuario = userEvent.setup();
      render(<FormularioSemControleVisual />);
      const forcar = () => usuario.click(screen.getByRole("button", { name: "Forçar captura" }));

      await forcar();
      expect(getCurrentPosition).not.toHaveBeenCalled();

      await usuario.click(screen.getByRole("button", { name: "Declarar Não" }));
      await forcar();
      expect(getCurrentPosition).not.toHaveBeenCalled();

      await usuario.click(screen.getByRole("button", { name: "Declarar Sim" }));
      await forcar();
      expect(getCurrentPosition).toHaveBeenCalledTimes(1);
    } finally {
      vi.doUnmock("../src/features/ocorrencias/localizacao-atual");
      vi.resetModules();
    }
  });
});

describe("Endereço de sugestão de captura anterior (REG-01-C-R1)", () => {
  beforeEach(sugestoesControladas);

  const AVISO_CAPTURA_ANTERIOR =
    "Este endereço veio de uma sugestão de localização anterior. Confira se corresponde ao local da ocorrência antes de confirmar.";

  async function aplicarAlfaNaCapturaA(usuario: Usuario): Promise<void> {
    await preencherObrigatorios(usuario, null);
    await capturarComDeclaracao(usuario, 0, 0);
    await pedidoDeSugestao(0).responder(disponivel(ALFA));
    await usuario.click(botaoAplicar());
  }

  async function capturarB(usuario: Usuario): Promise<void> {
    await usuario.click(botaoUsarLocalizacao());
    entregarSucesso(pedidos.length - 1, 12.5, -45.25);
  }

  it("Alfa pendente e nova captura B: preserva Alfa, avisa, Beta não sobrescreve e o envio segue bloqueado", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await aplicarAlfaNaCapturaA(usuario);
    expect(textoDaConfirmacao()).not.toContain(AVISO_CAPTURA_ANTERIOR);

    await capturarB(usuario);
    expect(campoEndereco().value).toBe(ALFA);
    expect(textoDaConfirmacao()).toContain(AVISO_CAPTURA_ANTERIOR);
    expect(textoDaConfirmacao()).toMatch(/ainda não confirmado/i);

    await pedidoDeSugestao(1).responder(disponivel(BETA));
    expect(campoEndereco().value).toBe(ALFA);
    expect(regiaoSugestao().textContent).toContain(BETA);
    expect(regiaoSugestao().textContent).toMatch(/aplicar substituirá o endereço digitado/i);
    expect(textoDaConfirmacao()).toContain(AVISO_CAPTURA_ANTERIOR);

    await usuario.click(botaoEnviar());
    expect(fetchMock).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(botaoConfirmarEndereco());

    await usuario.click(botaoAplicar());
    expect(campoEndereco().value).toBe(BETA);
    expect(textoDaConfirmacao()).not.toContain(AVISO_CAPTURA_ANTERIOR);
    expect(textoDaConfirmacao()).toMatch(/ainda não confirmado/i);
  });

  it("Alfa confirmada e nova captura B: invalida a confirmação, avisa e só envia após nova confirmação", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await aplicarAlfaNaCapturaA(usuario);
    await confirmarEndereco(usuario);
    expect(textoDaConfirmacao()).not.toContain(AVISO_CAPTURA_ANTERIOR);

    await capturarB(usuario);
    expect(campoEndereco().value).toBe(ALFA);
    expect(textoDaConfirmacao()).toContain(AVISO_CAPTURA_ANTERIOR);
    expect(textoDaConfirmacao()).toMatch(/confirmação anterior foi desfeita/i);

    await usuario.click(botaoEnviar());
    expect(fetchMock).not.toHaveBeenCalled();

    await confirmarEndereco(usuario);
    expect(textoDaConfirmacao()).not.toContain(AVISO_CAPTURA_ANTERIOR);
    expect(textoDaConfirmacao()).toMatch(/confirmado por você/i);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      latitude: 12.5,
      longitude: -45.25,
      ...METADADOS_GPS,
      enderecoInformado: ALFA,
      origemEndereco: "SUGESTAO",
      enderecoConfirmado: true,
    });
  });

  it("nova captura pendente e depois falha: o aviso não afirma sucesso, preserva Alfa e a confirmação segue necessária", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await aplicarAlfaNaCapturaA(usuario);
    await confirmarEndereco(usuario);

    await usuario.click(botaoUsarLocalizacao());
    expect(textoDaLocalizacao()).toMatch(/obtendo a localização/i);
    expect(textoDaConfirmacao()).toContain(AVISO_CAPTURA_ANTERIOR);
    expect(textoDaConfirmacao()).not.toMatch(/localização foi atualizada/i);

    entregarFalha(pedidos.length - 1, 3);
    expect(campoEndereco().value).toBe(ALFA);
    expect(textoDaConfirmacao()).toContain(AVISO_CAPTURA_ANTERIOR);
    expect(textoDaConfirmacao()).not.toMatch(/localização foi atualizada/i);
    expect(textoDaConfirmacao()).toMatch(/confirmação anterior foi desfeita/i);

    await confirmarEndereco(usuario);
    expect(textoDaConfirmacao()).not.toContain(AVISO_CAPTURA_ANTERIOR);
    expect(textoDaConfirmacao()).toMatch(/confirmado por você/i);
  });

  it("nova captura cancelada: o aviso continua verdadeiro, preserva Alfa e não confirma automaticamente", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await aplicarAlfaNaCapturaA(usuario);
    await confirmarEndereco(usuario);

    await usuario.click(botaoUsarLocalizacao());
    await usuario.click(botaoCancelar());
    expect(campoEndereco().value).toBe(ALFA);
    expect(textoDaConfirmacao()).toContain(AVISO_CAPTURA_ANTERIOR);
    expect(textoDaConfirmacao()).not.toMatch(/localização foi atualizada/i);
    expect(textoDaConfirmacao()).toMatch(/confirmação anterior foi desfeita/i);

    await usuario.click(botaoEnviar());
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("informar outro endereço remove a associação com a sugestão anterior", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await aplicarAlfaNaCapturaA(usuario);
    await capturarB(usuario);
    expect(textoDaConfirmacao()).toContain(AVISO_CAPTURA_ANTERIOR);

    await usuario.click(screen.getByRole("button", { name: "Informar outro endereço" }));
    await usuario.type(campoEndereco(), ENDERECO);

    expect(textoDaConfirmacao()).not.toContain(AVISO_CAPTURA_ANTERIOR);
    expect(textoDaConfirmacao()).toMatch(/ainda não confirmado/i);
  });

  it("endereço exclusivamente manual não recebe o aviso em nova captura", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarComDeclaracao(usuario, 0, 0);
    await capturarB(usuario);

    expect(campoEndereco().value).toBe(ENDERECO);
    expect(textoDaConfirmacao()).toBe("Endereço confirmado por você.");
  });
});

describe("Sugestão de endereço — contrato de saída do BFF (REG-01-C-R1)", () => {
  beforeEach(sugestoesControladas);

  const UNICODE_VALIDO = "Rua São João, 10 — Ñandú 😀 Çedilha";

  async function capturarComEndereco(usuario: Usuario): Promise<void> {
    await preencherObrigatorios(usuario);
    await capturarComDeclaracao(usuario, LATITUDE, LONGITUDE);
  }

  async function registrarComGpsEEndereco(usuario: Usuario): Promise<void> {
    fetchMock.mockResolvedValue(confirmada());
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      latitude: LATITUDE,
      longitude: LONGITUDE,
      ...METADADOS_GPS,
      enderecoInformado: ENDERECO,
      ...METADADOS_ENDERECO,
    });
  }

  it.each([
    ["500 pontos de código", "😀".repeat(500)],
    ["500 letras", "a".repeat(500)],
    ["caracteres Unicode", UNICODE_VALIDO],
  ])("candidato compatível (%s): é apresentado e aplicado sem alteração", async (_nome, endereco) => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComDeclaracao(usuario, LATITUDE, LONGITUDE);
    await pedidoDeSugestao(0).responder(disponivel(endereco));

    expect(regiaoSugestao().textContent).toContain(endereco);
    await usuario.click(botaoAplicar());
    expect(campoEndereco().value).toBe(endereco);
    await confirmarEndereco(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({
      latitude: LATITUDE,
      longitude: LONGITUDE,
      ...METADADOS_GPS,
      enderecoInformado: endereco,
      origemEndereco: "SUGESTAO",
      enderecoConfirmado: true,
    });
  });

  it.each([
    ["501 pontos de código", () => disponivel("😀".repeat(501))],
    ["500 letras seguidas de espaço final", () => disponivel(`${"a".repeat(500)} `)],
    ["somente NBSP", () => disponivel(" ")],
    ["somente NBSP repetido", () => disponivel("   ")],
    ["string vazia", () => disponivel("")],
    ["somente espaços", () => disponivel("     ")],
    ["TAB", () => disponivel("Rua\tAlfa, 10")],
    ["NUL", () => disponivel("Rua\u0000Alfa, 10")],
    ["DEL", () => disponivel("Rua\u007FAlfa, 10")],
    ["controle C1", () => disponivel("Rua\u0085Alfa, 10")],
    ["U+2028", () => disponivel("Rua Alfa, 10")],
    ["U+2029", () => disponivel("Rua Alfa, 10")],
    ["envelope com propriedade extra", () => resposta(200, { situacao: "DISPONIVEL", enderecoSugerido: ALFA, extra: true })],
    ["situação de tipo inesperado", () => resposta(200, { situacao: 1, enderecoSugerido: ALFA })],
    ["endereço de tipo inesperado", () => resposta(200, { situacao: "DISPONIVEL", enderecoSugerido: [ALFA] })],
    ["envelope sem o endereço e com outra chave", () => resposta(200, { situacao: "DISPONIVEL", endereco: ALFA })],
  ])("candidato incompatível (%s): falha auxiliar sem preencher o campo nem bloquear o registro", async (_nome, criar) => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await capturarComEndereco(usuario);
    await pedidoDeSugestao(0).responder(criar());

    expect(screen.queryByRole("button", { name: "Aplicar sugestão" })).toBeNull();
    expect(regiaoSugestao().textContent).toMatch(/não foi possível obter uma sugestão/i);
    expect(campoEndereco().value).toBe(ENDERECO);
    expect(textoDaConfirmacao()).toBe("Endereço confirmado por você.");
    await registrarComGpsEEndereco(usuario);
  });

  it("candidato incompatível não impede o registro somente com GPS", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario, null);
    await capturarComDeclaracao(usuario, LATITUDE, LONGITUDE);
    await pedidoDeSugestao(0).responder(disponivel(" "));
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({ latitude: LATITUDE, longitude: LONGITUDE, ...METADADOS_GPS });
  });
});

function botaoPorNome(nome: string): HTMLButtonElement {
  return screen.getByRole("button", { name: nome }) as HTMLButtonElement;
}

function corpoBruto(chamada: number): string {
  return String(fetchMock.mock.calls[chamada]?.[1]?.body);
}

async function enviarComCapturaPendenteEFicarIncerto(usuario: Usuario): Promise<void> {
  fetchMock.mockRejectedValueOnce(new TypeError("falha de rede"));
  await preencherObrigatorios(usuario);
  await declarar(usuario, "Sim");
  await usuario.click(botaoUsarLocalizacao());
  expect(pedidos).toHaveLength(1);
  await usuario.click(botaoEnviar());
  await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i));
}

describe("Geolocalização e sugestão — eventos atrasados diante de uma tentativa congelada", () => {
  it("uma posição entregue após o bloqueio não altera o rascunho nem o reenvio da mesma tentativa", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await enviarComCapturaPendenteEFicarIncerto(usuario);
    const antes = corpoBruto(0);

    entregarSucesso(0);

    expect(screen.queryByRole("button", { name: "Remover localização" })).toBeNull();
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    fetchMock.mockResolvedValueOnce(confirmada());
    await usuario.click(botaoPorNome("Reenviar mesma tentativa"));
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    expect(corpoBruto(1)).toBe(antes);
    expect(corpoBruto(1)).not.toContain(String(LATITUDE));
  });

  it("uma falha de posição entregue após o bloqueio não altera a mensagem nem o estado da localização", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await enviarComCapturaPendenteEFicarIncerto(usuario);
    const mensagem = regiaoStatus().textContent;
    const localizacaoAntes = textoDaLocalizacao();

    entregarFalha(0, 1);

    expect(regiaoStatus().textContent).toBe(mensagem);
    expect(textoDaLocalizacao()).toBe(localizacaoAntes);
  });

  it("uma sugestão de endereço respondida após o bloqueio não aparece nem altera o endereço", async () => {
    const usuario = userEvent.setup();
    let responderSugestao: (resposta: Response) => void = () => undefined;
    sugestaoMock.mockImplementation(() => new Promise<Response>((resolver) => (responderSugestao = resolver)));
    fetchMock.mockRejectedValueOnce(new TypeError("falha de rede"));
    render(<RegistrarOcorrenciaForm />);
    await preencherObrigatorios(usuario);
    await capturarEntregando(usuario, 0, 0);
    await waitFor(() => expect(sugestaoMock).toHaveBeenCalledTimes(1));
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i));
    const antes = corpoBruto(0);

    await act(async () => responderSugestao(resposta(200, { situacao: "DISPONIVEL", enderecoSugerido: "Rua Sintética Alfa, 10" })));

    expect(screen.queryByText(/sugestão demonstrativa, ainda não confirmada/i)).toBeNull();
    expect(campoEndereco().value).toBe(ENDERECO);
    fetchMock.mockResolvedValueOnce(confirmada());
    await usuario.click(botaoPorNome("Reenviar mesma tentativa"));
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    expect(corpoBruto(1)).toBe(antes);
  });

  it("eventos da tentativa descartada não modificam a tentativa seguinte", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await enviarComCapturaPendenteEFicarIncerto(usuario);
    await usuario.click(botaoPorNome("Iniciar nova tentativa"));
    await usuario.click(botaoPorNome("Confirmar nova tentativa"));

    entregarSucesso(0);

    expect(screen.queryByRole("button", { name: "Remover localização" })).toBeNull();
    fetchMock.mockResolvedValueOnce(confirmada());
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    expect(corpoBruto(1)).not.toContain(String(LATITUDE));
  });
});

describe("Geolocalização — atualização enfileirada imediatamente antes do envio (DEPLOY-03.2-B-R1)", () => {
  function entregarSemFlush(indice: number): void {
    const pedido = pedidos[indice];
    if (pedido === undefined) throw new Error(`pedido ${indice} inexistente`);
    const ambiente = globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean };
    const anterior = ambiente.IS_REACT_ACT_ENVIRONMENT;
    ambiente.IS_REACT_ACT_ENVIRONMENT = false;
    try {
      pedido.sucesso(posicao(LATITUDE, LONGITUDE));
    } finally {
      ambiente.IS_REACT_ACT_ENVIRONMENT = anterior;
    }
  }

  function formulario(): HTMLFormElement {
    return botaoEnviar().closest("form") as HTMLFormElement;
  }

  function corpoBruto(chamada: number): string {
    return String(fetchMock.mock.calls[chamada]?.[1]?.body);
  }

  it("o rascunho bloqueado corresponde ao JSON serializado e os reenvios o preservam", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockRejectedValueOnce(new TypeError("falha de rede"));
    render(<RegistrarOcorrenciaForm />);
    await preencherObrigatorios(usuario);
    await declarar(usuario, "Sim");
    await usuario.click(botaoUsarLocalizacao());
    expect(pedidos).toHaveLength(1);

    entregarSemFlush(0);
    await act(async () => {
      fireEvent.submit(formulario());
    });

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/pode ter sido registrada/i));
    const serializado = corpoEnviado().localizacao;
    const serializouCoordenadas = serializado.latitude !== undefined || serializado.longitude !== undefined;
    expect(serializouCoordenadas).toBe(false);
    expect(serializado.precisaoMetros).toBeUndefined();
    expect(serializado.origemCoordenadas).toBeUndefined();
    expect(temBotao("Remover localização")).toBe(false);
    expect(textoDaLocalizacao()).not.toContain(String(LATITUDE));
    expect(campoDescricao().readOnly).toBe(true);

    const primeiro = corpoBruto(0);
    fetchMock.mockRejectedValueOnce(new TypeError("falha de rede"));
    await usuario.click(screen.getByRole("button", { name: "Reenviar mesma tentativa" }));
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(regiaoStatus().textContent).toMatch(/ainda pode ter sido registrada/i));
    fetchMock.mockResolvedValueOnce(confirmada());
    await usuario.click(screen.getByRole("button", { name: "Reenviar mesma tentativa" }));
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(3));
    expect(corpoBruto(1)).toBe(primeiro);
    expect(corpoBruto(2)).toBe(primeiro);
    const chaves = [0, 1, 2].map((i) => new Headers(fetchMock.mock.calls[i]?.[1]?.headers).get("idempotency-key"));
    expect(new Set(chaves).size).toBe(1);
    expect(temBotao("Remover localização")).toBe(false);
  });

  it("sem endereço, o envio sobre o estado anterior é recusado e o GPS entregue em seguida entra no envio seguinte", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);
    await preencherObrigatorios(usuario, null);
    await declarar(usuario, "Sim");
    await usuario.click(botaoUsarLocalizacao());

    entregarSemFlush(0);
    await act(async () => {
      fireEvent.submit(formulario());
    });

    expect(fetchMock).not.toHaveBeenCalled();
    await waitFor(() => expect(temBotao("Remover localização")).toBe(true));
    expect(campoDescricao().readOnly).toBe(false);

    await usuario.click(botaoEnviar());
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toStrictEqual({ latitude: LATITUDE, longitude: LONGITUDE, ...METADADOS_GPS });
  });
});
