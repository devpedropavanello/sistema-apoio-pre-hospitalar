import { act, cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { InstalarAplicativo } from "../src/features/ocorrencias/instalar-aplicativo";

type Escolha = { readonly outcome: "accepted" | "dismissed"; readonly platform: string };

const SAFARI_IPHONE =
  "Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Mobile/15E148 Safari/604.1";
const CHROME_IPHONE =
  "Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) CriOS/138.0.7204.156 Mobile/15E148 Safari/604.1";
const SAFARI_MACINTOSH =
  "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Safari/605.1.15";

const ACEITA: Escolha = { outcome: "accepted", platform: "web" };
const DISPENSADA: Escolha = { outcome: "dismissed", platform: "web" };

function criarEventoDeInstalacao(resultado: Escolha | Error = ACEITA) {
  const evento = new Event("beforeinstallprompt", { cancelable: true });
  const prompt = vi.fn(() => (resultado instanceof Error ? Promise.reject(resultado) : Promise.resolve(resultado)));
  Object.assign(evento, {
    platforms: ["web"],
    userChoice: resultado instanceof Error ? new Promise<Escolha>(() => undefined) : Promise.resolve(resultado),
    prompt,
  });
  return { evento, prompt };
}

function promessaControlada<T>() {
  let resolver: (valor: T) => void = () => undefined;
  let rejeitar: (motivo: unknown) => void = () => undefined;
  const promessa = new Promise<T>((aoResolver, aoRejeitar) => {
    resolver = aoResolver;
    rejeitar = aoRejeitar;
  });
  return { promessa, resolver, rejeitar };
}

function criarEventoControlado() {
  const abertura = promessaControlada<void>();
  const escolha = promessaControlada<Escolha>();
  const evento = new Event("beforeinstallprompt", { cancelable: true });
  Object.assign(evento, {
    platforms: ["web"],
    userChoice: escolha.promessa,
    prompt: vi.fn(() => abertura.promessa),
  });
  return { evento, abertura, escolha };
}

async function concluirOperacoesPendentes(liberar: () => void) {
  await act(async () => {
    liberar();
    await new Promise((resolver) => setTimeout(resolver, 0));
  });
}

function emitir(evento: Event) {
  act(() => {
    window.dispatchEvent(evento);
  });
}

function simularModoDeExibicao(standalone: boolean) {
  Object.defineProperty(window, "matchMedia", {
    configurable: true,
    writable: true,
    value: (consulta: string) => ({
      matches: standalone && consulta === "(display-mode: standalone)",
      media: consulta,
      onchange: null,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
      addListener: () => undefined,
      removeListener: () => undefined,
      dispatchEvent: () => false,
    }),
  });
}

function simularNavegador(userAgent: string, pontosDeToque = 0, standalone?: boolean) {
  Object.defineProperty(window.navigator, "userAgent", { configurable: true, get: () => userAgent });
  Object.defineProperty(window.navigator, "maxTouchPoints", { configurable: true, get: () => pontosDeToque });
  if (standalone !== undefined) {
    Object.defineProperty(window.navigator, "standalone", { configurable: true, get: () => standalone });
  }
}

function restaurarNavegador() {
  for (const propriedade of ["userAgent", "maxTouchPoints", "standalone"]) {
    Reflect.deleteProperty(window.navigator, propriedade);
  }
  Reflect.deleteProperty(window, "matchMedia");
}

function botaoInstalar() {
  return screen.queryByRole("button", { name: "Instalar" });
}

beforeEach(() => {
  simularModoDeExibicao(false);
});

afterEach(() => {
  cleanup();
  restaurarNavegador();
});

describe("instalação nativa da PWA", () => {
  it("não oferece instalação enquanto o navegador não disponibiliza o evento", () => {
    render(<InstalarAplicativo />);

    expect(botaoInstalar()).toBeNull();
    expect(screen.queryByRole("button")).toBeNull();
  });

  it("oferece o botão ao receber o evento, impedindo o prompt automático sem abri-lo", () => {
    const { evento, prompt } = criarEventoDeInstalacao();
    render(<InstalarAplicativo />);

    emitir(evento);

    expect(evento.defaultPrevented).toBe(true);
    expect(botaoInstalar()).not.toBeNull();
    expect(prompt).not.toHaveBeenCalled();
  });

  it("oferece um botão acessível que não submete formulários e com pictograma decorativo", () => {
    const { evento } = criarEventoDeInstalacao();
    render(<InstalarAplicativo />);

    emitir(evento);

    const botao = botaoInstalar() as HTMLButtonElement;
    expect(botao.type).toBe("button");
    expect(botao.querySelector("svg")?.getAttribute("aria-hidden")).toBe("true");
  });

  it("abre o prompt somente após o clique e consome o evento uma única vez", async () => {
    const usuario = userEvent.setup();
    const { evento, prompt } = criarEventoDeInstalacao(DISPENSADA);
    render(<InstalarAplicativo />);
    emitir(evento);

    await usuario.click(botaoInstalar() as HTMLElement);

    expect(prompt).toHaveBeenCalledTimes(1);
    expect(botaoInstalar()).toBeNull();
  });

  it("não anuncia sucesso com a aceitação antes do evento appinstalled", async () => {
    const usuario = userEvent.setup();
    const { evento } = criarEventoDeInstalacao(ACEITA);
    render(<InstalarAplicativo />);
    emitir(evento);

    await usuario.click(botaoInstalar() as HTMLElement);

    await waitFor(() => expect(botaoInstalar()).toBeNull());
    expect(screen.getByRole("status").textContent).toBe("");

    emitir(new Event("appinstalled"));

    expect(screen.getByRole("status").textContent).toBe("Aplicativo instalado.");
  });

  it("informa a dispensa e mantém o registro disponível pelo navegador", async () => {
    const usuario = userEvent.setup();
    const { evento } = criarEventoDeInstalacao(DISPENSADA);
    render(<InstalarAplicativo />);
    emitir(evento);

    await usuario.click(botaoInstalar() as HTMLElement);

    await waitFor(() => expect(screen.getByRole("status").textContent).toMatch(/instalação cancelada/i));
    expect(screen.getByRole("status").textContent).toMatch(/continua disponível no navegador/i);
    expect(botaoInstalar()).toBeNull();
  });

  it("trata a falha ao abrir o prompt sem oferecer novamente o evento consumido", async () => {
    const usuario = userEvent.setup();
    const { evento, prompt } = criarEventoDeInstalacao(new Error("prompt indisponível"));
    render(<InstalarAplicativo />);
    emitir(evento);

    await usuario.click(botaoInstalar() as HTMLElement);

    await waitFor(() => expect(screen.getByRole("status").textContent).toMatch(/não foi possível abrir a instalação/i));
    expect(prompt).toHaveBeenCalledTimes(1);
    expect(botaoInstalar()).toBeNull();
  });

  it("volta a oferecer a instalação quando o navegador emite um novo evento", async () => {
    const usuario = userEvent.setup();
    const primeiro = criarEventoDeInstalacao(DISPENSADA);
    const segundo = criarEventoDeInstalacao(ACEITA);
    render(<InstalarAplicativo />);
    emitir(primeiro.evento);
    await usuario.click(botaoInstalar() as HTMLElement);
    await waitFor(() => expect(screen.getByRole("status").textContent).toMatch(/cancelada/i));

    emitir(segundo.evento);
    await usuario.click(botaoInstalar() as HTMLElement);

    expect(primeiro.prompt).toHaveBeenCalledTimes(1);
    expect(segundo.prompt).toHaveBeenCalledTimes(1);
  });

  it("oculta a oferta e descarta o evento pendente quando o aplicativo é instalado", () => {
    const { evento, prompt } = criarEventoDeInstalacao();
    render(<InstalarAplicativo />);
    emitir(evento);

    emitir(new Event("appinstalled"));

    expect(botaoInstalar()).toBeNull();
    expect(screen.getByRole("status").textContent).toBe("Aplicativo instalado.");
    expect(prompt).not.toHaveBeenCalled();
  });

  it("preserva a confirmação de instalação quando a dispensa chega depois de appinstalled", async () => {
    const usuario = userEvent.setup();
    const { evento, abertura, escolha } = criarEventoControlado();
    render(<InstalarAplicativo />);
    emitir(evento);
    await usuario.click(botaoInstalar() as HTMLElement);
    await concluirOperacoesPendentes(() => abertura.resolver());

    emitir(new Event("appinstalled"));
    expect(screen.getByRole("status").textContent).toBe("Aplicativo instalado.");

    await concluirOperacoesPendentes(() => escolha.resolver(DISPENSADA));

    expect(screen.getByRole("status").textContent).toBe("Aplicativo instalado.");
    expect(botaoInstalar()).toBeNull();
  });

  it.each([
    ["na abertura do prompt", (controlado: ReturnType<typeof criarEventoControlado>) => controlado.abertura],
    [
      "na escolha do usuário",
      (controlado: ReturnType<typeof criarEventoControlado>) => {
        controlado.abertura.resolver();
        return controlado.escolha;
      },
    ],
  ])("preserva a confirmação de instalação quando a falha %s chega depois de appinstalled", async (_etapa, etapaQueFalha) => {
    const usuario = userEvent.setup();
    const controlado = criarEventoControlado();
    render(<InstalarAplicativo />);
    emitir(controlado.evento);
    await usuario.click(botaoInstalar() as HTMLElement);
    const pendente = etapaQueFalha(controlado);
    await concluirOperacoesPendentes(() => undefined);

    emitir(new Event("appinstalled"));
    expect(screen.getByRole("status").textContent).toBe("Aplicativo instalado.");

    await concluirOperacoesPendentes(() => pendente.rejeitar(new Error("falha tardia")));

    expect(screen.getByRole("status").textContent).toBe("Aplicativo instalado.");
    expect(botaoInstalar()).toBeNull();
  });

  it("não oferece instalação quando a página já está em modo standalone", () => {
    simularModoDeExibicao(true);
    const { evento } = criarEventoDeInstalacao();
    render(<InstalarAplicativo />);

    emitir(evento);

    expect(botaoInstalar()).toBeNull();
    expect(evento.defaultPrevented).toBe(false);
  });

  it("funciona sem matchMedia, oferecendo a instalação pelo evento nativo", () => {
    Reflect.deleteProperty(window, "matchMedia");
    const { evento } = criarEventoDeInstalacao();
    render(<InstalarAplicativo />);

    emitir(evento);

    expect(botaoInstalar()).not.toBeNull();
  });

  it("deixa de ouvir os eventos de instalação após desmontar", () => {
    const { evento } = criarEventoDeInstalacao();
    const { unmount } = render(<InstalarAplicativo />);

    unmount();
    window.dispatchEvent(evento);

    expect(evento.defaultPrevented).toBe(false);
  });
});

describe("orientação manual no iOS", () => {
  it("oferece Como instalar com orientação universal, sem citar fabricantes, sistemas ou navegadores", async () => {
    const usuario = userEvent.setup();
    simularNavegador(SAFARI_IPHONE, 5);
    render(<InstalarAplicativo />);

    const botao = screen.getByRole("button", { name: "Como instalar" });
    expect(botao.getAttribute("aria-expanded")).toBe("false");
    const orientacao = document.getElementById(botao.getAttribute("aria-controls") ?? "");
    expect(orientacao?.hidden).toBe(true);

    await usuario.click(botao);

    expect(botao.getAttribute("aria-expanded")).toBe("true");
    expect(orientacao?.hidden).toBe(false);
    const texto = orientacao?.textContent ?? "";
    expect(texto).toContain("Como instalar o aplicativo");
    expect(texto).toContain("No navegador do seu telefone ou tablet, a instalação é opcional e feita por você.");
    expect(texto).toContain(
      "Quando disponível, acesse o menu do navegador e selecione a opção de instalar o aplicativo ou adicioná-lo à tela inicial.",
    );
    expect(texto).toContain("Você também pode utilizar o sistema diretamente pelo navegador, sem precisar instalar.");
    expect(texto).not.toMatch(/Safari|iPhone|iPad|iOS|Android|Chrome|Apple|Samsung|Firefox|Compartilhar/i);
    expect(botaoInstalar()).toBeNull();
    expect(screen.getByRole("status").textContent).toBe("");
  });

  it("oferece a orientação no iPad que se identifica como computador", () => {
    simularNavegador(SAFARI_MACINTOSH, 5);
    render(<InstalarAplicativo />);

    expect(screen.queryByRole("button", { name: "Como instalar" })).not.toBeNull();
  });

  it("não apresenta instruções do Safari em outros navegadores do iOS", () => {
    simularNavegador(CHROME_IPHONE, 5);
    render(<InstalarAplicativo />);

    expect(screen.queryByRole("button")).toBeNull();
  });

  it("não apresenta instruções do iOS no Safari de computador", () => {
    simularNavegador(SAFARI_MACINTOSH, 0);
    render(<InstalarAplicativo />);

    expect(screen.queryByRole("button")).toBeNull();
  });

  it("não apresenta orientação quando aberto pela Tela de Início", () => {
    simularNavegador(SAFARI_IPHONE, 5, true);
    render(<InstalarAplicativo />);

    expect(screen.queryByRole("button")).toBeNull();
  });
});
