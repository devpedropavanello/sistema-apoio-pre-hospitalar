import { cleanup, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import PaginaInicial from "../src/app/page";
import PaginaProfissional, { metadata } from "../src/app/profissional/page";

const fetchMock = vi.fn<typeof fetch>();

beforeEach(() => {
  fetchMock.mockReset();
  fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));
  vi.stubGlobal("fetch", fetchMock);
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("página /profissional", () => {
  it("apresenta a entrada com um único main, um único título de nível 1, identidade institucional e aviso acadêmico", () => {
    render(<PaginaProfissional />);

    expect(screen.getAllByRole("main")).toHaveLength(1);
    expect(screen.getAllByRole("heading", { level: 1 }).map((titulo) => titulo.textContent)).toEqual(["Acesso profissional"]);
    expect(screen.getByText("Acesse o portal da central de regulação.")).toBeTruthy();
    const marca = screen.getByRole("banner");
    expect(marca.textContent).toMatch(/Apoio Pré-Hospitalar/);
    expect(marca.textContent).toMatch(/Portal da Central/);
    const aviso = screen.getByRole("note");
    expect(aviso.textContent).toMatch(/protótipo acadêmico/i);
    expect(aviso.textContent).toMatch(/sem integração operacional com o SAMU/i);
    expect(aviso.textContent).toMatch(/sem homologação com o provedor de identidade institucional/i);
    expect(aviso.textContent).toMatch(/dados sintéticos/i);
    expect(aviso.textContent).toMatch(/não utilize esta área em atendimentos reais/i);
    expect(screen.getByText("Uso restrito a profissionais autorizados.")).toBeTruthy();
    expect(metadata.title).toBe("Área profissional");
  });

  it("oferece link de retorno à área pública", () => {
    render(<PaginaProfissional />);

    const navegacao = screen.getByRole("navigation", { name: "Área pública" });
    const link = within(navegacao).getByRole("link", { name: "Voltar à área pública" });
    expect(link.getAttribute("href")).toBe("/");
  });

  it("não apresenta formulário nem carrega a fotografia enquanto verifica a sessão", () => {
    render(<PaginaProfissional />);

    expect(document.querySelector("form")).toBeNull();
    expect(document.querySelector('img[src*="ambulancia-entrada-profissional"]')).toBeNull();
    expect(screen.queryByRole("button", { name: "Acessar o sistema" })).toBeNull();
  });

  it("verifica a sessão ao entrar, anunciando o carregamento", () => {
    render(<PaginaProfissional />);

    expect(screen.getByRole("heading", { level: 2, name: "Verificando a sessão" })).toBeTruthy();
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(String(fetchMock.mock.calls[0]?.[0])).toBe("/api/profissional/auth/sessao");
  });
});

describe("página pública preservada", () => {
  it("mantém o formulário do cidadão sem conteúdo nem requisições profissionais", () => {
    render(<PaginaInicial />);

    expect(screen.getByRole("heading", { level: 1, name: "Registrar ocorrência" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Enviar ocorrência" })).toBeTruthy();
    expect(document.body.textContent).not.toMatch(/área profissional/i);
    expect(fetchMock).not.toHaveBeenCalled();
  });
});
