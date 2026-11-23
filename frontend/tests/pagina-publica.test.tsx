import { act, cleanup, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";

import { viewport as viewportDoLayout } from "../src/app/layout";
import PaginaInicial, { viewport as viewportPublico } from "../src/app/page";

afterEach(cleanup);

describe("página pública do cidadão", () => {
  it("mantém um único h1 e a identidade acadêmica no cabeçalho", () => {
    render(<PaginaInicial />);

    expect(screen.getAllByRole("heading", { level: 1 }).map((titulo) => titulo.textContent)).toEqual([
      "Registro de ocorrências",
    ]);
    const cabecalho = screen.getByRole("banner");
    expect(cabecalho.textContent).toContain("Apoio Pré-Hospitalar");
    expect(cabecalho.textContent).toContain("Protótipo acadêmico");
  });

  it("apresenta o aviso acadêmico com a orientação de ligar 192 antes do formulário", () => {
    const { container } = render(<PaginaInicial />);

    const aviso = screen.getByRole("note");
    const formulario = container.querySelector("form");
    expect(aviso.textContent).toContain("ligue 192");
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

  it("acompanha os títulos das seções com pictogramas ocultos da tecnologia assistiva", () => {
    render(<PaginaInicial />);

    for (const nome of ["O que aconteceu", "Contato", "Local da ocorrência"]) {
      const titulo = screen.getByRole("heading", { level: 2, name: nome });
      expect(titulo.querySelector('svg[aria-hidden="true"]')).not.toBeNull();
    }
  });

  it("mantém toda decoração vetorial oculta e sem nomes acessíveis", () => {
    const { container } = render(<PaginaInicial />);

    const vetores = Array.from(container.querySelectorAll("svg"));
    expect(vetores.length).toBeGreaterThan(0);
    for (const vetor of vetores) {
      expect(vetor.getAttribute("aria-hidden")).toBe("true");
      expect(vetor.querySelector("title")).toBeNull();
    }
    expect(screen.getByRole("button", { name: "Registrar ocorrência" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Confirmar este endereço" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Usar minha localização atual" })).toBeTruthy();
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

    const botao = within(screen.getByRole("banner")).getByRole("button", { name: "Instalar aplicativo" });
    expect(container.querySelector("form")?.contains(botao)).toBe(false);
    expect(screen.getByRole("button", { name: "Registrar ocorrência" })).toBeTruthy();
  });

  it("aplica o vermelho da identidade somente ao tema da página pública", () => {
    expect(viewportPublico.themeColor).toBe("#B91C1C");
    expect(viewportDoLayout.themeColor).toBe("#0b57d0");
  });
});
