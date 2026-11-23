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

async function confirmarEndereco(usuario: ReturnType<typeof userEvent.setup>): Promise<void> {
  await usuario.click(screen.getByRole("button", { name: "Confirmar este endereço" }));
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
    await confirmarEndereco(usuario);
    await usuario.click(screen.getByRole("button", { name: "Registrar ocorrência" }));

    expect(chamadasPara("/api/v1/ocorrencias")).toBe(1);
    expect(chamadasPara("/api/v1/transcricoes")).toBe(0);
    expect(screen.getByRole("status").textContent).toContain(ID);
  });

  it("gravar, parar e transcrever automaticamente não registram a ocorrência nem alteram nenhum campo", async () => {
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
    await act(async () => undefined);

    expect(chamadasPara("/api/v1/transcricoes")).toBe(1);
    expect(grupoAudio().textContent).toMatch(/transcrição concluída/i);
    expect(valoresDosCampos()).toEqual(antes);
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
    await act(async () => undefined);
    expect(chamadasPara("/api/v1/transcricoes")).toBe(1);
    expect(grupoAudio().textContent).toMatch(/indisponível ou não está habilitado/i);
    expect(valoresDosCampos()).toEqual([DESCRICAO, TELEFONE, ENDERECO]);

    await confirmarEndereco(usuario);
    await usuario.click(screen.getByRole("button", { name: "Registrar ocorrência" }));

    expect(chamadasPara("/api/v1/ocorrencias")).toBe(1);
    expect(screen.getByRole("status").textContent).toContain(ID);
  });

  it("transcrever e aplicar o texto não solicitam o GPS, não consultam a sugestão e não alteram a localização", async () => {
    ambiente = prepararAmbienteDeAudio();
    const getCurrentPosition = vi.fn();
    Object.defineProperty(navigator, "geolocation", { value: { getCurrentPosition }, configurable: true });
    const usuario = userEvent.setup();
    fetchMock.mockImplementation(async () => json(200, { texto: "Texto transcrito." }));
    try {
      render(<RegistrarOcorrenciaForm />);
      await usuario.type(campos().telefone, TELEFONE);
      await usuario.type(campos().endereco, ENDERECO);
      await confirmarEndereco(usuario);
      await usuario.click(botaoAudio("Gravar relato por áudio"));
      await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
      const gravador = GravadorFalso.instancias[0] as GravadorFalso;
      gravador.emitirDados(4);
      await usuario.click(botaoAudio("Parar gravação"));
      gravador.emitirParada();
      await act(async () => undefined);
      await usuario.click(botaoAudio("Usar na descrição"));

      expect(getCurrentPosition).not.toHaveBeenCalled();
      expect(chamadasPara("/api/v1/localizacoes/sugestao-endereco")).toBe(0);
      expect(campos().endereco.value).toBe(ENDERECO);
      expect(screen.getByText("Endereço confirmado por você.")).toBeTruthy();
      expect(campos().descricao.value).toContain("Texto transcrito.");
    } finally {
      Reflect.deleteProperty(navigator, "geolocation");
    }
  });

  it("as validações do registro continuam valendo com uma gravação em transcrição", async () => {
    ambiente = prepararAmbienteDeAudio();
    const usuario = userEvent.setup();
    fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));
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

  it("permite digitar a descrição manualmente enquanto a transcrição está pendente e registra uma única ocorrência por submissão explícita", async () => {
    ambiente = prepararAmbienteDeAudio();
    const usuario = userEvent.setup();
    let resolverTranscricao: (resposta: Response) => void = () => undefined;
    fetchMock.mockImplementation((url) =>
      url === "/api/v1/transcricoes"
        ? new Promise<Response>((resolver) => {
            resolverTranscricao = resolver;
          })
        : Promise.resolve(json(201, { id: ID, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00Z" })),
    );
    render(<RegistrarOcorrenciaForm />);
    await usuario.click(botaoAudio("Gravar relato por áudio"));
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    const gravador = GravadorFalso.instancias[0] as GravadorFalso;
    gravador.emitirDados(4);
    await usuario.click(botaoAudio("Parar gravação"));
    gravador.emitirParada();
    expect(grupoAudio().textContent).toMatch(/transcrevendo/i);

    await preencherFormulario(usuario);
    expect(valoresDosCampos()).toEqual([DESCRICAO, TELEFONE, ENDERECO]);
    expect(document.activeElement).toBe(campos().endereco);
    await act(async () => resolverTranscricao(json(200, { texto: "Texto transcrito para revisão." })));

    expect(valoresDosCampos()).toEqual([DESCRICAO, TELEFONE, ENDERECO]);
    expect(document.activeElement).toBe(campos().endereco);
    expect(chamadasPara("/api/v1/ocorrencias")).toBe(0);

    await confirmarEndereco(usuario);
    await usuario.click(screen.getByRole("button", { name: "Registrar ocorrência" }));

    expect(chamadasPara("/api/v1/ocorrencias")).toBe(1);
    expect(chamadasPara("/api/v1/transcricoes")).toBe(1);
    expect(screen.getByRole("status").textContent).toContain(ID);
    expect(valoresDosCampos()).toEqual(["", "", ""]);
  });

  it("uma nova gravação não altera a descrição já aplicada pelo cidadão nem reaplica o texto anterior", async () => {
    ambiente = prepararAmbienteDeAudio();
    const usuario = userEvent.setup();
    const textos = ["Primeiro texto transcrito.", "Segundo texto transcrito."];
    fetchMock.mockImplementation(async () => json(200, { texto: textos.shift() }));
    render(<RegistrarOcorrenciaForm />);
    await usuario.click(botaoAudio("Gravar relato por áudio"));
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    const primeiro = GravadorFalso.instancias[0] as GravadorFalso;
    primeiro.emitirDados(4);
    await usuario.click(botaoAudio("Parar gravação"));
    primeiro.emitirParada();
    await act(async () => undefined);
    await usuario.click(botaoAudio("Usar na descrição"));
    expect(campos().descricao.value).toBe("Primeiro texto transcrito.");

    await usuario.click(botaoAudio("Gravar novamente"));
    await ambiente.microfone.pedidos[1]?.resolver(criarStreamFalso());
    const segundo = GravadorFalso.instancias[1] as GravadorFalso;
    segundo.emitirDados(4);
    await usuario.click(botaoAudio("Parar gravação"));
    segundo.emitirParada();
    await act(async () => undefined);

    expect(campos().descricao.value).toBe("Primeiro texto transcrito.");
    expect(chamadasPara("/api/v1/transcricoes")).toBe(2);
    expect(chamadasPara("/api/v1/ocorrencias")).toBe(0);
  });

  it("cancelar a transcrição automática não registra a ocorrência nem altera os campos", async () => {
    ambiente = prepararAmbienteDeAudio();
    const usuario = userEvent.setup();
    fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await usuario.click(botaoAudio("Gravar relato por áudio"));
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    const gravador = GravadorFalso.instancias[0] as GravadorFalso;
    gravador.emitirDados(4);
    await usuario.click(botaoAudio("Parar gravação"));
    gravador.emitirParada();

    await usuario.click(botaoAudio("Cancelar transcrição"));
    await act(async () => undefined);

    expect(chamadasPara("/api/v1/transcricoes")).toBe(1);
    expect(chamadasPara("/api/v1/ocorrencias")).toBe(0);
    expect(valoresDosCampos()).toEqual([DESCRICAO, TELEFONE, ENDERECO]);
  });
});
