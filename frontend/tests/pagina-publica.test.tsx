import { act, cleanup, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";

import { viewport as viewportDoLayout } from "../src/app/layout";
import PaginaInicial, { viewport as viewportPublico } from "../src/app/page";

afterEach(cleanup);

describe("página pública do cidadão", () => {
  it("mantém um único h1 e a identidade acadêmica no cabeçalho", () => {
    render(<PaginaInicial />);

    expect(screen.getAllByRole("heading", { level: 1 }).map((titulo) => titulo.textContent)).toEqual([
      "Registrar ocorrência",
    ]);
    const cabecalho = screen.getByRole("banner");
    expect(cabecalho.textContent).toContain("Apoio Pré-Hospitalar");
    expect(cabecalho.textContent).toContain("Protótipo acadêmico");
  });

  it("apresenta a nota acadêmica com a orientação de ligar 192 antes do formulário", () => {
    const { container } = render(<PaginaInicial />);

    const aviso = screen.getByRole("note");
    const formulario = container.querySelector("form");
    expect(aviso.textContent).toMatch(/não aciona o SAMU/i);
    expect(aviso.textContent).toContain("ligue 192");
    expect(aviso.classList.contains("aviso")).toBe(false);
    expect(formulario).not.toBeNull();
    expect(aviso.compareDocumentPosition(formulario as Node) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("trata a ambulância do banner como imagem decorativa", () => {
    const { container } = render(<PaginaInicial />);

    const ambulancia = container.querySelector<HTMLImageElement>('img[src*="ambulancia-banner"]');
    expect(ambulancia).not.toBeNull();
    expect(ambulancia?.getAttribute("alt")).toBe("");
    expect(screen.queryByRole("img", { name: /ambulância/i })).toBeNull();
  });

  it("acompanha rótulos e títulos com pictogramas ocultos, sem títulos que repetem os campos", () => {
    const { container } = render(<PaginaInicial />);

    expect(screen.getAllByRole("heading", { level: 2 }).map((titulo) => titulo.textContent)).toEqual([
      "Local da ocorrência",
    ]);
    const rotulos = [
      container.querySelector('label[for$="-descricao"]'),
      container.querySelector('label[for$="-telefone"]'),
      screen.getByRole("heading", { level: 2, name: "Local da ocorrência" }),
      screen.getByRole("group", { name: "Relato por áudio (opcional)" }).querySelector("legend"),
    ];
    for (const rotulo of rotulos) {
      expect(rotulo).toBeInstanceOf(HTMLElement);
      expect(rotulo?.querySelector('svg[aria-hidden="true"]')).toBeInstanceOf(SVGSVGElement);
    }
    expect(screen.getByRole("textbox", { name: "O que aconteceu?" })).toBeTruthy();
    expect(screen.getByRole("textbox", { name: "Telefone de contato" })).toBeTruthy();
    expect(screen.getByRole("textbox", { name: "Endereço" })).toBeTruthy();
  });

  it("mantém toda decoração vetorial oculta e sem nomes acessíveis", () => {
    const { container } = render(<PaginaInicial />);

    const vetores = Array.from(container.querySelectorAll("svg"));
    expect(vetores.length).toBeGreaterThan(0);
    for (const vetor of vetores) {
      expect(vetor.getAttribute("aria-hidden")).toBe("true");
      expect(vetor.querySelector("title")).toBeNull();
    }
    expect(screen.getByRole("button", { name: "Enviar ocorrência" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Confirmar endereço" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Usar minha localização" })).toBeTruthy();
  });

  it("posiciona a instalação no cabeçalho, fora do formulário de registro", () => {
    const { container } = render(<PaginaInicial />);
    const evento = Object.assign(new Event("beforeinstallprompt", { cancelable: true }), {
      platforms: ["web"],
      userChoice: new Promise(() => undefined),
      prompt: () => new Promise(() => undefined),
    });

    act(() => {
      window.dispatchEvent(evento);
    });

    const botao = within(screen.getByRole("banner")).getByRole("button", { name: "Instalar" });
    expect(container.querySelector("form")?.contains(botao)).toBe(false);
    expect(screen.getByRole("button", { name: "Enviar ocorrência" })).toBeTruthy();
  });

  it("aplica o vermelho da identidade somente ao tema da página pública", () => {
    expect(viewportPublico.themeColor).toBe("#B91C1C");
    expect(viewportDoLayout.themeColor).toBe("#0b57d0");
  });
});
