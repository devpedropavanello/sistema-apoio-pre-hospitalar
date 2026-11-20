import { act, cleanup, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { RegistrarOcorrenciaForm } from "../src/features/ocorrencias/registrar-ocorrencia-form";
import {
  GravadorFalso,
  criarStreamFalso,
  limparAmbienteDeAudio,
  prepararAmbienteDeAudio,
  type AmbienteDeAudio,
} from "./helpers/midia-falsa";

const ID = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";
const DESCRICAO = "Descrição digitada pelo cidadão, sem relação com o áudio.";
const TELEFONE = "+5500000000000";
const ENDERECO = "Rua Fictícia, 100, Cidade Exemplo";

const fetchMock = vi.fn<typeof fetch>();
let ambiente: AmbienteDeAudio;

function json(status: number, corpo: unknown): Response {
  return new Response(JSON.stringify(corpo), { status, headers: { "Content-Type": "application/json" } });
}

function chamadasPara(rota: string): number {
  return fetchMock.mock.calls.filter(([url]) => url === rota).length;
}

function campos() {
  return {
    descricao: screen.getByLabelText(/descrição da ocorrência/i) as HTMLTextAreaElement,
    telefone: screen.getByLabelText(/telefone de contato/i) as HTMLInputElement,
    endereco: screen.getByLabelText(/endereço da ocorrência/i) as HTMLInputElement,
  };
}

function grupoAudio(): HTMLElement {
  return screen.getByRole("group", { name: /relato por áudio/i });
}

function botaoAudio(nome: string): HTMLButtonElement {
  return within(grupoAudio()).getByRole("button", { name: nome });
}

async function preencherFormulario(usuario: ReturnType<typeof userEvent.setup>): Promise<void> {
  const { descricao, telefone, endereco } = campos();
  await usuario.type(descricao, DESCRICAO);
  await usuario.type(telefone, TELEFONE);
  await usuario.type(endereco, ENDERECO);
}

function valoresDosCampos(): string[] {
  const { descricao, telefone, endereco } = campos();
  return [descricao.value, telefone.value, endereco.value];
}

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal("fetch", fetchMock);
});

afterEach(() => {
  cleanup();
  limparAmbienteDeAudio();
});

describe("RegistrarOcorrenciaForm — relato por áudio opcional", () => {
  it("oferece o relato por áudio como seção opcional dentro do formulário, sem exigir o microfone", () => {
    ambiente = prepararAmbienteDeAudio();

    render(<RegistrarOcorrenciaForm />);

    expect(grupoAudio().closest("form")).not.toBeNull();
    expect(botaoAudio("Gravar relato por áudio")).toBeTruthy();
    expect(ambiente.microfone.getUserMedia).not.toHaveBeenCalled();
    const { descricao } = campos();
    expect(descricao.required).toBe(true);
    expect(grupoAudio().querySelector("input, textarea")).toBeNull();
  });

  it("mantém o registro manual funcionando em navegador sem suporte à gravação", async () => {
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(json(201, { id: ID, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00Z" }));
    render(<RegistrarOcorrenciaForm />);
    expect(grupoAudio().textContent).toMatch(/não oferece gravação de áudio/i);

    await preencherFormulario(usuario);
    await usuario.click(screen.getByRole("button", { name: "Registrar ocorrência" }));

    expect(chamadasPara("/api/v1/ocorrencias")).toBe(1);
    expect(chamadasPara("/api/v1/transcricoes")).toBe(0);
    expect(screen.getByRole("status").textContent).toContain(ID);
  });

  it("gravar, parar e transcrever não registram a ocorrência nem alteram nenhum campo", async () => {
    ambiente = prepararAmbienteDeAudio();
    const usuario = userEvent.setup();
    fetchMock.mockResolvedValue(json(200, { texto: "Texto transcrito que não deve entrar na descrição." }));
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    const antes = valoresDosCampos();

    await usuario.click(botaoAudio("Gravar relato por áudio"));
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    expect(valoresDosCampos()).toEqual(antes);
    const gravador = GravadorFalso.instancias[0] as GravadorFalso;
    gravador.emitirDados(Uint8Array.of(1, 2, 3));
    await usuario.click(botaoAudio("Parar gravação"));
    gravador.emitirParada();
    expect(valoresDosCampos()).toEqual(antes);
    expect(chamadasPara("/api/v1/transcricoes")).toBe(0);

    await act(async () => {
      await usuario.click(botaoAudio("Transcrever áudio"));
    });

    expect(chamadasPara("/api/v1/transcricoes")).toBe(1);
    expect(chamadasPara("/api/v1/ocorrencias")).toBe(0);
    expect(valoresDosCampos()).toEqual(antes);
    expect(screen.getByLabelText(/descrição da ocorrência/i)).toHaveProperty("value", DESCRICAO);
    expect((screen.getByRole("button", { name: "Registrar ocorrência" }) as HTMLButtonElement).disabled).toBe(false);
  });

  it("falha de transcrição não afeta os campos nem o envio manual do registro", async () => {
    ambiente = prepararAmbienteDeAudio();
    const usuario = userEvent.setup();
    fetchMock.mockImplementation(async (url) =>
      url === "/api/v1/transcricoes"
        ? json(503, { codigo: "SERVICO_NAO_CONFIGURADO" })
        : json(201, { id: ID, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00Z" }),
    );
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await usuario.click(botaoAudio("Gravar relato por áudio"));
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    const gravador = GravadorFalso.instancias[0] as GravadorFalso;
    gravador.emitirDados(4);
    await usuario.click(botaoAudio("Parar gravação"));
    gravador.emitirParada();
    await usuario.click(botaoAudio("Transcrever áudio"));
    expect(grupoAudio().textContent).toMatch(/indisponível ou não está habilitado/i);
    expect(valoresDosCampos()).toEqual([DESCRICAO, TELEFONE, ENDERECO]);

    await usuario.click(screen.getByRole("button", { name: "Registrar ocorrência" }));

    expect(chamadasPara("/api/v1/ocorrencias")).toBe(1);
    expect(screen.getByRole("status").textContent).toContain(ID);
  });

  it("as validações do registro continuam valendo com uma gravação pronta", async () => {
    ambiente = prepararAmbienteDeAudio();
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.click(botaoAudio("Gravar relato por áudio"));
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    const gravador = GravadorFalso.instancias[0] as GravadorFalso;
    gravador.emitirDados(4);
    await usuario.click(botaoAudio("Parar gravação"));
    gravador.emitirParada();

    await usuario.click(screen.getByRole("button", { name: "Registrar ocorrência" }));

    expect(chamadasPara("/api/v1/ocorrencias")).toBe(0);
    expect(campos().descricao.getAttribute("aria-invalid")).toBe("true");
    expect(screen.getByRole("status").textContent).toMatch(/corrija os campos/i);
  });

  it("não cria controles de texto adicionais nem altera os controles existentes do formulário", () => {
    ambiente = prepararAmbienteDeAudio();

    render(<RegistrarOcorrenciaForm />);

    expect(screen.getAllByRole("textbox")).toHaveLength(3);
    expect(screen.getAllByRole("status")).toHaveLength(1);
  });
});
