import { act, cleanup, render, screen, waitFor, within } from "@testing-library/react";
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
  "A localização obtida é a posição atual deste dispositivo. Confira se ela corresponde ao local da ocorrência.";

const fetchMock = vi.fn<typeof fetch>();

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

function posicao(latitude: unknown, longitude: unknown): GeolocationPosition {
  return {
    coords: { latitude, longitude, accuracy: 25, altitude: 7, altitudeAccuracy: 3, heading: null, speed: null },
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
  return screen.getByLabelText(/descrição/i) as HTMLTextAreaElement;
}
function campoTelefone(): HTMLInputElement {
  return screen.getByLabelText(/telefone/i) as HTMLInputElement;
}
function campoEndereco(): HTMLInputElement {
  return screen.getByLabelText(/endereço/i) as HTMLInputElement;
}
function botaoEnviar(): HTMLButtonElement {
  return screen.getByRole("button", { name: /registrar ocorrência|enviando/i }) as HTMLButtonElement;
}
function regiaoStatus(): HTMLElement {
  return screen.getByRole("status");
}
function grupoLocalizacao(): HTMLElement {
  return screen.getByRole("group", { name: /localização do dispositivo/i });
}
function botaoUsarLocalizacao(): HTMLButtonElement {
  return screen.getByRole("button", { name: "Usar minha localização atual" }) as HTMLButtonElement;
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

async function preencherObrigatorios(usuario: Usuario, endereco: string | null = ENDERECO): Promise<void> {
  await usuario.type(campoDescricao(), DESCRICAO);
  await usuario.type(campoTelefone(), TELEFONE);
  if (endereco !== null) {
    await usuario.type(campoEndereco(), endereco);
  }
}

async function capturarEntregando(usuario: Usuario, latitude: unknown = LATITUDE, longitude: unknown = LONGITUDE) {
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
  vi.stubGlobal("fetch", fetchMock);
  instalarGeolocalizacao();
});

afterEach(() => {
  cleanup();
  Reflect.deleteProperty(navigator, "geolocation");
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

    await usuario.click(botaoUsarLocalizacao());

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

    await usuario.click(botaoUsarLocalizacao());
    await usuario.click(botaoUsarLocalizacao());
    await usuario.click(botaoUsarLocalizacao());

    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
  });

  it("indica a captura em andamento de forma textual e permite cancelá-la", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());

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

    await usuario.click(botaoUsarLocalizacao());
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
    expect(corpoEnviado().localizacao).toEqual({ latitude: 0, longitude: 0 });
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
    expect(corpoEnviado().localizacao).toEqual({ enderecoInformado: ENDERECO });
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
    expect(corpoEnviado().localizacao).toEqual({ enderecoInformado: ENDERECO });
    expect(Object.keys(corpoEnviado().localizacao)).toEqual(["enderecoInformado"]);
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
    expect(corpoEnviado().localizacao).toEqual({ latitude: LATITUDE, longitude: LONGITUDE });
    expect(Object.keys(corpoEnviado().localizacao).sort()).toEqual(["latitude", "longitude"]);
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
    expect(corpoEnviado().localizacao).toEqual({ latitude: LATITUDE, longitude: LONGITUDE });
  });

  it("registra com endereço e coordenadas completas, sem outros atributos", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await capturarEntregando(usuario);
    await usuario.click(botaoEnviar());

    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1));
    expect(corpoEnviado().localizacao).toEqual({
      enderecoInformado: ENDERECO,
      latitude: LATITUDE,
      longitude: LONGITUDE,
    });
    expect(Object.keys(corpoEnviado().localizacao).sort()).toEqual(["enderecoInformado", "latitude", "longitude"]);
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
  expect(corpoEnviado().localizacao).toEqual({ enderecoInformado: ENDERECO });
}

describe("Geolocalização — falhas de captura", () => {
  it("API indisponível no navegador: explica e não bloqueia o registro manual", async () => {
    Reflect.deleteProperty(navigator, "geolocation");
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());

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

    await usuario.click(botaoUsarLocalizacao());

    expect(textoDaLocalizacao()).toMatch(/não oferece/i);
    expect(textoDaLocalizacao()).not.toMatch(/bloqueado pela política|SecurityError/);
    await esperarRegistroManualPossivel(usuario);
  });

  it("permissão negada: mensagem clara e registro manual livre", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());
    entregarFalha(0, 1);

    expect(textoDaLocalizacao()).toMatch(/permissão.*negada/i);
    expect(textoDaLocalizacao()).not.toMatch(/mensagem técnica do navegador/);
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    await esperarRegistroManualPossivel(usuario);
  });

  it("posição indisponível: mensagem clara e registro manual livre", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());
    entregarFalha(0, 2);

    expect(textoDaLocalizacao()).toMatch(/não foi possível determinar/i);
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    await esperarRegistroManualPossivel(usuario);
  });

  it("tempo esgotado: mensagem clara e registro manual livre", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());
    entregarFalha(0, 3);

    expect(textoDaLocalizacao()).toMatch(/demorou demais/i);
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    await esperarRegistroManualPossivel(usuario);
  });

  it("código de erro desconhecido: trata como posição indisponível", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());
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
    await usuario.click(botaoUsarLocalizacao());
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

    await usuario.click(botaoUsarLocalizacao());
    act(() => pedidos[0]?.sucesso({ timestamp: 0 } as unknown as GeolocationPosition));

    expect(textoDaLocalizacao()).toMatch(/localização inválida/i);
  });

  it("não tenta novamente sozinho após uma falha", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const usuario = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());
    entregarFalha(0, 3);
    await act(async () => {
      await vi.advanceTimersByTimeAsync(120_000);
    });

    expect(getCurrentPosition).toHaveBeenCalledTimes(1);
  });

  it("permite nova solicitação somente por novo clique explícito após uma falha", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());
    entregarFalha(0, 1);
    expect(getCurrentPosition).toHaveBeenCalledTimes(1);

    await usuario.click(botaoUsarLocalizacao());
    expect(getCurrentPosition).toHaveBeenCalledTimes(2);
    entregarSucesso(1);
    expect(textoDaLocalizacao()).toContain("Latitude");
    expect(textoDaLocalizacao()).not.toMatch(/permissão/i);
  });
});

describe("Geolocalização — callbacks antigos", () => {
  it("ignora sucesso tardio depois de a captura ser cancelada/removida", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(confirmada());
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());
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

    await usuario.click(botaoUsarLocalizacao());
    await usuario.click(botaoCancelar());
    entregarFalha(0, 1);

    expect(textoDaLocalizacao()).not.toMatch(/permissão/i);
  });

  it("ignora sucesso antigo quando há uma solicitação mais recente", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());
    await usuario.click(botaoCancelar());
    await usuario.click(botaoUsarLocalizacao());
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

    await usuario.click(botaoUsarLocalizacao());
    await usuario.click(botaoCancelar());
    await usuario.click(botaoUsarLocalizacao());
    entregarSucesso(1, 30, 40);
    entregarFalha(0, 1);

    expect(textoDaLocalizacao()).toContain("30,00000");
    expect(textoDaLocalizacao()).not.toMatch(/permissão/i);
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
    await usuario.click(botaoUsarLocalizacao());
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(regiaoStatus().textContent).toContain(ID));

    entregarSucesso(0);

    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(temBotao("Remover localização")).toBe(false);
    expect(regiaoStatus().textContent).toContain(ID);
    expect(campoEndereco().value).toBe("");
    expect(corpoEnviado().localizacao).toEqual({ enderecoInformado: ENDERECO });
  });

  it("ignora resultado recebido durante um envio em andamento", async () => {
    const usuario = userEvent.setup();
    let concluir: (r: Response) => void = () => undefined;
    fetchMock.mockReturnValue(new Promise<Response>((resolver) => (concluir = resolver)));
    render(<RegistrarOcorrenciaForm />);

    await preencherObrigatorios(usuario);
    await usuario.click(botaoUsarLocalizacao());
    await usuario.click(botaoEnviar());
    await waitFor(() => expect(botaoEnviar().disabled).toBe(true));

    entregarSucesso(0);
    expect(textoDaLocalizacao()).not.toContain("Latitude");

    await act(async () => concluir(resposta(504, { codigo: "TEMPO_ESGOTADO", registroIncerto: true })));
    await waitFor(() => expect(botaoEnviar().disabled).toBe(false));
    expect(textoDaLocalizacao()).not.toContain("Latitude");
    expect(corpoEnviado().localizacao).toEqual({ enderecoInformado: ENDERECO });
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
    expect(corpoEnviado().localizacao).toEqual({ latitude: LATITUDE, longitude: LONGITUDE });
  });

  it("não cancela a captura quando a validação do formulário falha antes do envio", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await usuario.click(botaoUsarLocalizacao());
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
    expect(botaoRemover().disabled).toBe(false);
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
    expect(botaoRemover().disabled).toBe(false);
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

    await usuario.click(botaoUsarLocalizacao());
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
