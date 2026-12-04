import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { RegistrarOcorrenciaForm } from "../src/features/ocorrencias/registrar-ocorrencia-form";
import { TAMANHO_MAXIMO_DESCRICAO } from "../src/lib/ocorrencias/validacao";
import {
  GravadorFalso,
  criarStreamFalso,
  limparAmbienteDeAudio,
  prepararAmbienteDeAudio,
  type AmbienteDeAudio,
  type StreamFalso,
} from "./helpers/midia-falsa";

const ID = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";
const DESCRICAO = "Descrição digitada pelo cidadão.";
const TELEFONE = "+5500000000000";
const ENDERECO = "Rua Fictícia, 100, Cidade Exemplo";
const TEXTO = "Texto sintético transcrito do relato.";
const SEGUNDO_TEXTO = "Segundo texto sintético transcrito.";
const TEXTO_REVISADO = "Texto revisado pelo cidadão.";
const ROTA_REGISTRO = "/api/v1/ocorrencias";
const ROTA_TRANSCRICAO = "/api/v1/transcricoes";

type Usuario = ReturnType<typeof userEvent.setup>;

type PedidoDeTranscricao = {
  signal: AbortSignal;
  responder: (resposta: Response) => Promise<void>;
};

const fetchMock = vi.fn<typeof fetch>();
let ambiente: AmbienteDeAudio;
let transcricoes: PedidoDeTranscricao[];
let registro: () => Promise<Response>;
let honrarAbortNaTranscricao: boolean;
let espioesDoConsole: ReturnType<typeof vi.spyOn>[];

function json(status: number, corpo: unknown): Response {
  return new Response(JSON.stringify(corpo), { status, headers: { "Content-Type": "application/json" } });
}

function registroConfirmado(): () => Promise<Response> {
  return async () => json(201, { id: ID, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00Z" });
}

function instalarRotas(): void {
  fetchMock.mockImplementation((url, init) => {
    if (url === ROTA_REGISTRO) {
      return registro();
    }
    if (url === ROTA_TRANSCRICAO) {
      return new Promise<Response>((resolver, rejeitar) => {
        const signal = init?.signal as AbortSignal;
        transcricoes.push({
          signal,
          responder: async (resposta) => {
            await act(async () => resolver(resposta));
          },
        });
        if (honrarAbortNaTranscricao) {
          signal.addEventListener("abort", () => rejeitar(new DOMException("abortado", "AbortError")), { once: true });
        }
      });
    }
    throw new Error(`Rota inesperada: ${String(url)}`);
  });
}

function chamadasPara(rota: string): number {
  return fetchMock.mock.calls.filter(([url]) => url === rota).length;
}

function campos() {
  return {
    descricao: screen.getByLabelText(/o que aconteceu/i) as HTMLTextAreaElement,
    telefone: screen.getByLabelText(/telefone de contato/i) as HTMLInputElement,
    endereco: screen.getByLabelText(/^endereço/i) as HTMLInputElement,
  };
}

function grupoAudio(): HTMLElement {
  return screen.getByRole("group", { name: /relato por áudio/i });
}

function botaoAudio(nome: string | RegExp): HTMLButtonElement {
  return within(grupoAudio()).getByRole("button", { name: nome });
}

function talvezBotaoAudio(nome: string | RegExp): HTMLButtonElement | null {
  return within(grupoAudio()).queryByRole("button", { name: nome });
}

function campoDeRevisao(): HTMLTextAreaElement {
  return within(grupoAudio()).getByLabelText(/texto transcrito/i) as HTMLTextAreaElement;
}

function talvezCampoDeRevisao(): HTMLTextAreaElement | null {
  return within(grupoAudio()).queryByLabelText(/texto transcrito/i) as HTMLTextAreaElement | null;
}

function opcao(nome: string): HTMLInputElement {
  return within(grupoAudio()).getByRole("radio", { name: nome }) as HTMLInputElement;
}

function botaoRegistrar(): HTMLButtonElement {
  return screen.getByRole("button", { name: /enviar ocorrência|reenviar mesma tentativa|enviando/i }) as HTMLButtonElement;
}

function desabilitado(botao: HTMLButtonElement): boolean {
  return botao.disabled || botao.getAttribute("aria-disabled") === "true";
}

function ultimoGravador(): GravadorFalso {
  return GravadorFalso.instancias[GravadorFalso.instancias.length - 1] as GravadorFalso;
}

async function preencherContatoEEndereco(usuario: Usuario): Promise<void> {
  const { telefone, endereco } = campos();
  await usuario.type(telefone, TELEFONE);
  await usuario.type(endereco, ENDERECO);
  await usuario.click(screen.getByRole("button", { name: "Confirmar endereço" }));
}

async function preencherTudo(usuario: Usuario): Promise<void> {
  await usuario.type(campos().descricao, DESCRICAO);
  await preencherContatoEEndereco(usuario);
}

async function gravarAudioPronto(usuario: Usuario, bytes = Uint8Array.of(1, 2, 3)): Promise<StreamFalso> {
  await usuario.click(botaoAudio("Gravar relato (até 1 min)"));
  const stream = criarStreamFalso();
  await ambiente.microfone.pedidos[ambiente.microfone.pedidos.length - 1]?.resolver(stream);
  ultimoGravador().emitirDados(bytes);
  await usuario.click(botaoAudio("Parar gravação"));
  ultimoGravador().emitirParada();
  return stream;
}

function transcricaoIniciada(): PedidoDeTranscricao {
  return transcricoes[transcricoes.length - 1] as PedidoDeTranscricao;
}

async function transcrever(usuario: Usuario, texto = TEXTO): Promise<StreamFalso> {
  const stream = await gravarAudioPronto(usuario);
  const pedido = transcricaoIniciada();
  await pedido.responder(json(200, { texto }));
  return stream;
}

async function substituirTextoDaRevisao(usuario: Usuario, texto: string): Promise<void> {
  await usuario.clear(campoDeRevisao());
  await usuario.type(campoDeRevisao(), texto);
}

async function escolherEAplicar(usuario: Usuario, nome: "Acrescentar à descrição" | "Substituir descrição"): Promise<void> {
  await usuario.click(opcao(nome));
  await usuario.click(botaoAudio("Aplicar à descrição"));
}

function definirDescricaoLonga(tamanho: number): string {
  const valor = "a".repeat(tamanho);
  fireEvent.change(campos().descricao, { target: { value: valor } });
  return valor;
}

function textoDoConsole(): string {
  return espioesDoConsole.flatMap((espiao) => espiao.mock.calls.flat()).map(String).join("\n");
}

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal("fetch", fetchMock);
  transcricoes = [];
  registro = registroConfirmado();
  honrarAbortNaTranscricao = false;
  instalarRotas();
  ambiente = prepararAmbienteDeAudio();
  espioesDoConsole = (["log", "info", "warn", "error", "debug"] as const).map((metodo) =>
    vi.spyOn(console, metodo).mockImplementation(() => undefined),
  );
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  expect(textoDoConsole()).toBe("");
  for (const espiao of espioesDoConsole) espiao.mockRestore();
  limparAmbienteDeAudio();
});

describe("revisão da transcrição — apresentação e edição", () => {
  it("apresenta o texto transcrito em um campo editável rotulado, com aviso de revisão necessária", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await transcrever(usuario, "  linha 1\nlinha 2  ");

    const revisao = campoDeRevisao();
    expect(revisao.tagName).toBe("TEXTAREA");
    expect(revisao.value).toBe("  linha 1\nlinha 2  ");
    expect(revisao.readOnly).toBe(false);
    expect(grupoAudio().contains(revisao)).toBe(true);
    expect(grupoAudio().textContent).toMatch(/transcrição automática/i);
    expect(grupoAudio().textContent).toMatch(/pode conter erros/i);
    expect(grupoAudio().textContent).toMatch(/não é diagnóstico|não é uma informação clínica validada/i);
    expect(campos().descricao.value).toBe("");
    expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
  });

  it("a edição do texto não altera a descrição, não reenvia o áudio e não registra a ocorrência", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, DESCRICAO);
    await transcrever(usuario);

    await usuario.type(campoDeRevisao(), " Correção do cidadão.");

    expect(campoDeRevisao().value).toBe(`${TEXTO} Correção do cidadão.`);
    expect(campos().descricao.value).toBe(DESCRICAO);
    expect(chamadasPara(ROTA_TRANSCRICAO)).toBe(1);
    expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
  });

  it("preserva as edições quando o restante do formulário é atualizado", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await transcrever(usuario);
    await substituirTextoDaRevisao(usuario, "Texto corrigido.");

    await usuario.type(campos().telefone, TELEFONE);
    await usuario.type(campos().descricao, "abc");

    expect(campoDeRevisao().value).toBe("Texto corrigido.");
  });

  it("avisa que descartar a gravação ou gravá-la novamente também descarta o texto em revisão", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await transcrever(usuario);

    expect(grupoAudio().textContent).toMatch(/descartar a gravação ou gravar novamente descarta também este texto/i);
  });

  it("não cria campo de revisão quando a transcrição falha", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await gravarAudioPronto(usuario);
    const pedido = transcricaoIniciada();

    await pedido.responder(json(503, { codigo: "SERVICO_NAO_CONFIGURADO" }));

    expect(talvezCampoDeRevisao()).toBeNull();
    expect(talvezBotaoAudio("Usar na descrição")).toBeNull();
    expect(campos().descricao.value).toBe("");
  });

  it("move o foco para o campo de revisão quando a transcrição é concluída", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await transcrever(usuario);

    expect(document.activeElement).toBe(campoDeRevisao());
  });
});

describe("revisão da transcrição — aplicação com descrição vazia", () => {
  it("oferece somente Usar na descrição e não modifica o campo antes do clique", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);

    await transcrever(usuario);

    expect(botaoAudio("Usar na descrição")).toBeTruthy();
    expect(within(grupoAudio()).queryAllByRole("radio")).toHaveLength(0);
    expect(campos().descricao.value).toBe("");
  });

  it("aplica o texto revisado à descrição sem registrar a ocorrência", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await transcrever(usuario);
    await substituirTextoDaRevisao(usuario, "Texto revisado pelo cidadão.");

    await usuario.click(botaoAudio("Usar na descrição"));

    expect(campos().descricao.value).toBe("Texto revisado pelo cidadão.");
    expect(campoDeRevisao().value).toBe("Texto revisado pelo cidadão.");
    expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
    expect(chamadasPara(ROTA_TRANSCRICAO)).toBe(1);
    expect(grupoAudio().textContent).toMatch(/texto aplicado à descrição/i);
    expect(screen.getByRole("status").textContent).toBe("");
  });

  it("não aplica texto vazio nem composto apenas por espaços", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await transcrever(usuario);

    await usuario.clear(campoDeRevisao());
    expect(desabilitado(botaoAudio("Usar na descrição"))).toBe(true);
    await usuario.type(campoDeRevisao(), "   ");
    expect(desabilitado(botaoAudio("Usar na descrição"))).toBe(true);
    await usuario.click(botaoAudio("Usar na descrição"));

    expect(campos().descricao.value).toBe("");
    expect(campoDeRevisao().value).toBe("   ");
  });

  it("trata descrição com apenas espaços como vazia", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, "   ");
    await transcrever(usuario);

    expect(within(grupoAudio()).queryAllByRole("radio")).toHaveLength(0);
    await usuario.click(botaoAudio("Usar na descrição"));

    expect(campos().descricao.value).toBe(TEXTO);
  });

  it("limpa o erro de validação da descrição ao aplicar um texto válido", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherContatoEEndereco(usuario);
    await usuario.click(botaoRegistrar());
    expect(campos().descricao.getAttribute("aria-invalid")).toBe("true");
    await transcrever(usuario);

    await usuario.click(botaoAudio("Usar na descrição"));

    expect(campos().descricao.getAttribute("aria-invalid")).toBe("false");
    expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
  });
});

describe("revisão da transcrição — aplicação com descrição preenchida", () => {
  it("exige escolher a operação: nenhuma vem selecionada e a escolha isolada não altera a descrição", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, DESCRICAO);
    await transcrever(usuario);

    expect(talvezBotaoAudio("Usar na descrição")).toBeNull();
    expect(opcao("Acrescentar à descrição").checked).toBe(false);
    expect(opcao("Substituir descrição").checked).toBe(false);
    expect(desabilitado(botaoAudio("Aplicar à descrição"))).toBe(true);

    await usuario.click(opcao("Acrescentar à descrição"));
    await usuario.click(opcao("Substituir descrição"));

    expect(campos().descricao.value).toBe(DESCRICAO);
    expect(desabilitado(botaoAudio("Aplicar à descrição"))).toBe(false);
  });

  it("inclui cada opção dentro do próprio rótulo, sem incorporar a dica ao nome acessível", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, DESCRICAO);
    await transcrever(usuario);

    for (const nome of ["Acrescentar à descrição", "Substituir descrição"]) {
      expect(opcao(nome).closest("label")?.textContent).toBe(nome);
    }
  });

  it("acrescentar preserva o relato manual e separa o texto por uma linha em branco", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, `${DESCRICAO}  `);
    await transcrever(usuario);

    await escolherEAplicar(usuario, "Acrescentar à descrição");

    expect(campos().descricao.value).toBe(`${DESCRICAO}\n\n${TEXTO}`);
    expect(campoDeRevisao().value).toBe(TEXTO);
    expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
  });

  it("substituir só altera a descrição depois da confirmação e informa que o conteúdo atual será removido", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, DESCRICAO);
    await transcrever(usuario);

    await usuario.click(opcao("Substituir descrição"));

    expect(grupoAudio().textContent).toMatch(/conteúdo atual da descrição será removido/i);
    expect(campos().descricao.value).toBe(DESCRICAO);

    await usuario.click(botaoAudio("Aplicar à descrição"));

    expect(campos().descricao.value).toBe(TEXTO);
  });

  it("aplica o texto revisado, e não o original, em ambas as operações", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, DESCRICAO);
    await transcrever(usuario);
    await substituirTextoDaRevisao(usuario, "Versão corrigida.");

    await escolherEAplicar(usuario, "Acrescentar à descrição");

    expect(campos().descricao.value).toBe(`${DESCRICAO}\n\nVersão corrigida.`);
  });

  it("usa o valor atual da descrição quando o cidadão continua digitando durante a transcrição", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, "Início");
    await gravarAudioPronto(usuario);
    const pedido = transcricaoIniciada();

    await usuario.type(campos().descricao, " e continuação");
    await pedido.responder(json(200, { texto: TEXTO }));
    expect(campos().descricao.value).toBe("Início e continuação");
    await escolherEAplicar(usuario, "Acrescentar à descrição");

    expect(campos().descricao.value).toBe(`Início e continuação\n\n${TEXTO}`);
  });

  it("usa o valor atual da descrição quando ela muda durante a revisão", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, "Início");
    await transcrever(usuario);
    await usuario.click(opcao("Acrescentar à descrição"));

    await usuario.type(campos().descricao, " ampliado");
    await usuario.click(botaoAudio("Aplicar à descrição"));

    expect(campos().descricao.value).toBe(`Início ampliado\n\n${TEXTO}`);
  });

  it("passa a oferecer Usar na descrição se o cidadão apagar a descrição durante a revisão", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, "Início");
    await transcrever(usuario);
    await usuario.click(opcao("Substituir descrição"));

    await usuario.clear(campos().descricao);

    expect(within(grupoAudio()).queryAllByRole("radio")).toHaveLength(0);
    await usuario.click(botaoAudio("Usar na descrição"));
    expect(campos().descricao.value).toBe(TEXTO);
  });
});

type NomeDaOpcao = "Acrescentar à descrição" | "Substituir descrição";

const OPCOES_DE_APLICACAO: readonly (readonly [NomeDaOpcao, string])[] = [
  ["Acrescentar à descrição", `${DESCRICAO}\n\n${TEXTO_REVISADO}`],
  ["Substituir descrição", TEXTO_REVISADO],
];

function focar(elemento: HTMLElement): void {
  act(() => elemento.focus());
}

async function prepararRevisaoComRelatoManual(usuario: Usuario): Promise<void> {
  await preencherTudo(usuario);
  await transcrever(usuario);
  await substituirTextoDaRevisao(usuario, TEXTO_REVISADO);
}

describe("revisão da transcrição — teclado nas opções de aplicação", () => {
  it.each(OPCOES_DE_APLICACAO)(
    "Enter no radio %s não registra a ocorrência, preserva descrição e revisão e a aplicação posterior continua explícita",
    async (nome, descricaoEsperada) => {
      const usuario = userEvent.setup();
      render(<RegistrarOcorrenciaForm />);
      await prepararRevisaoComRelatoManual(usuario);
      await usuario.click(opcao(nome));
      expect(document.activeElement).toBe(opcao(nome));

      await usuario.keyboard("{Enter}");

      expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
      expect(campos().descricao.value).toBe(DESCRICAO);
      expect(campoDeRevisao().value).toBe(TEXTO_REVISADO);
      expect(opcao(nome).checked).toBe(true);
      expect(screen.queryByRole("status")?.textContent ?? "").not.toContain(ID);

      await usuario.click(botaoAudio("Aplicar à descrição"));

      expect(campos().descricao.value).toBe(descricaoEsperada);
      expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
    },
  );

  it.each(OPCOES_DE_APLICACAO)(
    "Enter no radio %s ainda não escolhido não o seleciona, não registra e não altera a descrição",
    async (nome) => {
      const usuario = userEvent.setup();
      render(<RegistrarOcorrenciaForm />);
      await prepararRevisaoComRelatoManual(usuario);
      focar(opcao(nome));

      await usuario.keyboard("{Enter}");

      expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
      expect(opcao(nome).checked).toBe(false);
      expect(campos().descricao.value).toBe(DESCRICAO);
      expect(campoDeRevisao().value).toBe(TEXTO_REVISADO);
      expect(desabilitado(botaoAudio("Aplicar à descrição"))).toBe(true);
    },
  );

  it.each(OPCOES_DE_APLICACAO)("Space seleciona o radio %s sem alterar a descrição nem registrar", async (nome) => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await prepararRevisaoComRelatoManual(usuario);
    focar(opcao(nome));

    await usuario.keyboard(" ");

    expect(opcao(nome).checked).toBe(true);
    expect(campos().descricao.value).toBe(DESCRICAO);
    expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
    expect(desabilitado(botaoAudio("Aplicar à descrição"))).toBe(false);
  });

  it("as setas navegam entre as opções sem alterar a descrição nem registrar", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await prepararRevisaoComRelatoManual(usuario);
    await usuario.click(opcao("Acrescentar à descrição"));

    await usuario.keyboard("{ArrowDown}");
    expect(opcao("Substituir descrição").checked).toBe(true);
    expect(opcao("Acrescentar à descrição").checked).toBe(false);

    await usuario.keyboard("{ArrowUp}");
    expect(opcao("Acrescentar à descrição").checked).toBe(true);
    expect(opcao("Substituir descrição").checked).toBe(false);

    expect(campos().descricao.value).toBe(DESCRICAO);
    expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
  });

  it("Enter no botão de aplicação aplica o texto uma única vez e não registra a ocorrência", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await prepararRevisaoComRelatoManual(usuario);
    await usuario.click(opcao("Acrescentar à descrição"));
    focar(botaoAudio("Aplicar à descrição"));

    await usuario.keyboard("{Enter}");

    expect(campos().descricao.value).toBe(`${DESCRICAO}\n\n${TEXTO_REVISADO}`);
    expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
  });

  it("Enter no botão de registrar registra com a descrição aplicada e descarta áudio e revisão após o HTTP 201", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await prepararRevisaoComRelatoManual(usuario);
    await escolherEAplicar(usuario, "Substituir descrição");
    focar(botaoRegistrar());

    await usuario.keyboard("{Enter}");
    await waitFor(() => expect(screen.getByRole("status").textContent).toContain(ID));

    expect(chamadasPara(ROTA_REGISTRO)).toBe(1);
    const corpo = JSON.parse(String(fetchMock.mock.calls.find(([url]) => url === ROTA_REGISTRO)?.[1]?.body)) as {
      descricao: string;
    };
    expect(corpo.descricao).toBe(TEXTO_REVISADO);
    expect(talvezCampoDeRevisao()).toBeNull();
    expect(document.querySelector("audio")).toBeNull();
    expect(campos().descricao.value).toBe("");
  });

  it("Enter no botão de registrar com falha preserva gravação, revisão e descrição", async () => {
    const usuario = userEvent.setup();
    registro = async () => json(500, { codigo: "ERRO_INTERNO" });
    render(<RegistrarOcorrenciaForm />);
    await prepararRevisaoComRelatoManual(usuario);
    focar(botaoRegistrar());

    await usuario.keyboard("{Enter}");
    await waitFor(() => expect(chamadasPara(ROTA_REGISTRO)).toBe(1));
    await waitFor(() => expect(desabilitado(botaoRegistrar())).toBe(false));

    expect(campoDeRevisao().value).toBe(TEXTO_REVISADO);
    expect(campos().descricao.value).toBe(DESCRICAO);
    expect(document.querySelector("audio")).not.toBeNull();
  });
});

describe("revisão da transcrição — limite da descrição", () => {
  it("não aplica ao acrescentar quando o resultado excede o limite, preservando descrição e texto editado", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    const longa = definirDescricaoLonga(TAMANHO_MAXIMO_DESCRICAO - 10);
    await transcrever(usuario, "Este texto passa do limite.");

    await escolherEAplicar(usuario, "Acrescentar à descrição");

    expect(campos().descricao.value).toBe(longa);
    expect(campoDeRevisao().value).toBe("Este texto passa do limite.");
    expect(grupoAudio().textContent).toMatch(/reduza o texto/i);
    expect(grupoAudio().textContent).toContain(String(TAMANHO_MAXIMO_DESCRICAO));
  });

  it("permite corrigir o texto e aplicar depois de reduzi-lo", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    definirDescricaoLonga(TAMANHO_MAXIMO_DESCRICAO - 10);
    await transcrever(usuario, "Este texto passa do limite.");
    await escolherEAplicar(usuario, "Acrescentar à descrição");

    await substituirTextoDaRevisao(usuario, "Curto.");
    expect(grupoAudio().textContent).not.toMatch(/reduza o texto/i);
    await usuario.click(botaoAudio("Aplicar à descrição"));

    expect(campos().descricao.value.endsWith("\n\nCurto.")).toBe(true);
  });

  it("aceita exatamente o limite e recusa um caractere a mais ao substituir", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await transcrever(usuario, "x".repeat(TAMANHO_MAXIMO_DESCRICAO + 1));

    await usuario.click(botaoAudio("Usar na descrição"));
    expect(campos().descricao.value).toBe("");
    expect(grupoAudio().textContent).toMatch(/reduza o texto/i);

    fireEvent.change(campoDeRevisao(), { target: { value: "x".repeat(TAMANHO_MAXIMO_DESCRICAO) } });
    await usuario.click(botaoAudio("Usar na descrição"));

    expect(campos().descricao.value).toBe("x".repeat(TAMANHO_MAXIMO_DESCRICAO));
  });

  it("não confirma a aplicação ao acrescentar quando a descrição manual contém caractere nulo", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    fireEvent.change(campos().descricao, { target: { value: "Relato\u0000manual." } });
    await transcrever(usuario);

    await escolherEAplicar(usuario, "Acrescentar à descrição");

    expect(campos().descricao.value).toBe("Relato\u0000manual.");
    expect(campoDeRevisao().value).toBe(TEXTO);
    expect(grupoAudio().textContent).toMatch(/caractere que não é permitido/i);
    expect(grupoAudio().textContent).not.toMatch(/texto aplicado à descrição/i);
  });

  it("não trunca silenciosamente o conteúdo longo exibido para revisão", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    const longo = "y".repeat(TAMANHO_MAXIMO_DESCRICAO + 50);

    await transcrever(usuario, longo);

    expect(campoDeRevisao().value).toBe(longo);
    expect(campoDeRevisao().getAttribute("maxlength")).toBeNull();
  });
});

describe("revisão da transcrição — aplicação duplicada", () => {
  it("duplo clique em Aplicar à descrição acrescenta o texto uma única vez", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, DESCRICAO);
    await transcrever(usuario);
    await usuario.click(opcao("Acrescentar à descrição"));

    await usuario.dblClick(botaoAudio("Aplicar à descrição"));

    expect(campos().descricao.value).toBe(`${DESCRICAO}\n\n${TEXTO}`);
  });

  it("cliques repetidos em Usar na descrição não alteram a descrição já aplicada", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await transcrever(usuario);

    await usuario.dblClick(botaoAudio("Usar na descrição"));
    await usuario.click(botaoAudio("Usar na descrição"));

    expect(campos().descricao.value).toBe(TEXTO);
  });

  it("mantém o controle focado e marcado como indisponível depois de aplicar, sem roubar o foco", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, DESCRICAO);
    await transcrever(usuario);
    await escolherEAplicar(usuario, "Acrescentar à descrição");

    const aplicar = botaoAudio("Aplicar à descrição");
    expect(document.activeElement).toBe(aplicar);
    expect(aplicar.getAttribute("aria-disabled")).toBe("true");
    expect(grupoAudio().textContent).toMatch(/texto aplicado à descrição/i);
  });

  it("permite nova aplicação somente depois de editar o texto ou a descrição", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, "A");
    await transcrever(usuario, "T");
    await escolherEAplicar(usuario, "Acrescentar à descrição");
    expect(campos().descricao.value).toBe("A\n\nT");

    await usuario.type(campoDeRevisao(), "2");
    expect(desabilitado(botaoAudio("Aplicar à descrição"))).toBe(false);
    await usuario.click(botaoAudio("Aplicar à descrição"));
    expect(campos().descricao.value).toBe("A\n\nT\n\nT2");

    await usuario.type(campos().descricao, "!");
    expect(desabilitado(botaoAudio("Aplicar à descrição"))).toBe(false);
  });

  it("não aplica durante o envio do registro", async () => {
    const usuario = userEvent.setup();
    let concluirRegistro: (resposta: Response) => void = () => undefined;
    registro = () => new Promise<Response>((resolver) => (concluirRegistro = resolver));
    render(<RegistrarOcorrenciaForm />);
    await preencherTudo(usuario);
    await transcrever(usuario);
    await usuario.click(opcao("Acrescentar à descrição"));

    await usuario.click(botaoRegistrar());

    expect(desabilitado(botaoAudio("Aplicar à descrição"))).toBe(true);
    await act(async () => concluirRegistro(json(400, { codigo: "CORPO_INVALIDO" })));
    expect(desabilitado(botaoAudio("Aplicar à descrição"))).toBe(false);
    expect(campos().descricao.value).toBe(DESCRICAO);
  });
});

describe("revisão da transcrição — tentativa de registro bloqueada por incerteza", () => {
  it("mantém a aplicação bloqueada enquanto há resultado incerto e não altera a descrição", async () => {
    const usuario = userEvent.setup();
    registro = async () => json(503, { codigo: "OUTRO" });
    render(<RegistrarOcorrenciaForm />);
    await preencherTudo(usuario);
    await transcrever(usuario);
    await usuario.click(opcao("Acrescentar à descrição"));

    await usuario.click(botaoRegistrar());
    await waitFor(() => expect(screen.getByRole("status").textContent).toMatch(/pode ter sido registrada/i));

    expect(desabilitado(botaoAudio("Aplicar à descrição"))).toBe(true);
    expect(campos().descricao.value).toBe(DESCRICAO);
  });
});

describe("revisão da transcrição — novas gravações, descarte e respostas obsoletas", () => {
  it("gravar novamente descarta a revisão anterior e a nova transcrição não reaproveita o texto antigo", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await transcrever(usuario);
    await substituirTextoDaRevisao(usuario, "Edição da primeira gravação.");

    await usuario.click(botaoAudio("Gravar novamente"));
    await ambiente.microfone.pedidos[1]?.resolver(criarStreamFalso());
    expect(talvezCampoDeRevisao()).toBeNull();
    ultimoGravador().emitirDados(Uint8Array.of(7));
    await usuario.click(botaoAudio("Parar gravação"));
    ultimoGravador().emitirParada();
    expect(talvezCampoDeRevisao()).toBeNull();
    const pedido = transcricaoIniciada();
    await pedido.responder(json(200, { texto: SEGUNDO_TEXTO }));

    expect(campoDeRevisao().value).toBe(SEGUNDO_TEXTO);
    expect(campos().descricao.value).toBe("");
  });

  it("descartar a gravação remove a revisão e não altera a descrição", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, DESCRICAO);
    await transcrever(usuario);

    await usuario.click(botaoAudio("Descartar gravação"));

    expect(talvezCampoDeRevisao()).toBeNull();
    expect(talvezBotaoAudio("Aplicar à descrição")).toBeNull();
    expect(grupoAudio().textContent).not.toContain(TEXTO);
    expect(campos().descricao.value).toBe(DESCRICAO);
  });

  it("descartar a gravação depois de aplicar preserva o texto já aplicado à descrição", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await transcrever(usuario);
    await usuario.click(botaoAudio("Usar na descrição"));

    await usuario.click(botaoAudio("Descartar gravação"));

    expect(campos().descricao.value).toBe(TEXTO);
    expect(talvezCampoDeRevisao()).toBeNull();
  });

  it("nova transcrição depois de uma aplicação anterior exige nova decisão e acrescenta sem apagar", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await transcrever(usuario);
    await usuario.click(botaoAudio("Usar na descrição"));

    await usuario.click(botaoAudio("Gravar novamente"));
    await ambiente.microfone.pedidos[1]?.resolver(criarStreamFalso());
    ultimoGravador().emitirDados(Uint8Array.of(7));
    await usuario.click(botaoAudio("Parar gravação"));
    ultimoGravador().emitirParada();
    const pedido = transcricaoIniciada();
    await pedido.responder(json(200, { texto: SEGUNDO_TEXTO }));

    expect(campos().descricao.value).toBe(TEXTO);
    expect(desabilitado(botaoAudio("Aplicar à descrição"))).toBe(true);
    await escolherEAplicar(usuario, "Acrescentar à descrição");

    expect(campos().descricao.value).toBe(`${TEXTO}\n\n${SEGUNDO_TEXTO}`);
  });

  it("resposta tardia de uma transcrição cancelada não cria revisão nem altera a descrição", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, DESCRICAO);
    await gravarAudioPronto(usuario);
    const pedido = transcricaoIniciada();

    await usuario.click(botaoAudio("Cancelar transcrição"));
    await pedido.responder(json(200, { texto: "Texto tardio." }));

    expect(talvezCampoDeRevisao()).toBeNull();
    expect(grupoAudio().textContent).not.toContain("Texto tardio.");
    expect(campos().descricao.value).toBe(DESCRICAO);
  });

  it("resposta tardia de uma gravação anterior não substitui a revisão da gravação atual", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await gravarAudioPronto(usuario, Uint8Array.of(1));
    const antigo = transcricaoIniciada();
    await usuario.click(botaoAudio("Cancelar transcrição"));
    await usuario.click(botaoAudio("Gravar novamente"));
    await ambiente.microfone.pedidos[1]?.resolver(criarStreamFalso());
    ultimoGravador().emitirDados(Uint8Array.of(2));
    await usuario.click(botaoAudio("Parar gravação"));
    ultimoGravador().emitirParada();
    const atual = transcricaoIniciada();

    await atual.responder(json(200, { texto: SEGUNDO_TEXTO }));
    await antigo.responder(json(200, { texto: "Texto da gravação antiga." }));

    expect(campoDeRevisao().value).toBe(SEGUNDO_TEXTO);
    expect(grupoAudio().textContent).not.toContain("Texto da gravação antiga.");
    expect(campos().descricao.value).toBe("");
  });

  it("gravar, finalizar e transcrever não alteram a descrição manual em nenhuma etapa", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await usuario.type(campos().descricao, DESCRICAO);

    await usuario.click(botaoAudio("Gravar relato (até 1 min)"));
    expect(campos().descricao.value).toBe(DESCRICAO);
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    ultimoGravador().emitirDados(Uint8Array.of(1));
    await usuario.click(botaoAudio("Parar gravação"));
    ultimoGravador().emitirParada();
    expect(campos().descricao.value).toBe(DESCRICAO);
    const pedido = transcricaoIniciada();
    expect(campos().descricao.value).toBe(DESCRICAO);
    await pedido.responder(json(200, { texto: TEXTO }));
    expect(campos().descricao.value).toBe(DESCRICAO);
    await usuario.type(campoDeRevisao(), " mais");
    expect(campos().descricao.value).toBe(DESCRICAO);
  });
});

describe("revisão da transcrição — registro confirmado e privacidade", () => {
  it("registro confirmado descarta áudio, texto original, texto editado e estado de aplicação", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherContatoEEndereco(usuario);
    const stream = await transcrever(usuario);
    await substituirTextoDaRevisao(usuario, "Texto editado pelo cidadão.");
    await usuario.click(botaoAudio("Usar na descrição"));
    expect(campos().descricao.value).toBe("Texto editado pelo cidadão.");

    await usuario.click(botaoRegistrar());
    await waitFor(() => expect(screen.getByRole("status").textContent).toContain(ID));

    expect(talvezCampoDeRevisao()).toBeNull();
    expect(document.querySelector("audio")).toBeNull();
    expect(ambiente.urls.ativas.size).toBe(0);
    for (const faixa of stream.faixas) expect(faixa.readyState).toBe("ended");
    expect(botaoAudio("Gravar relato (até 1 min)")).toBeTruthy();
    expect(grupoAudio().textContent).not.toContain(TEXTO);
    expect(grupoAudio().textContent).not.toContain("Texto editado pelo cidadão.");
    expect(document.body.textContent).not.toContain("Texto editado pelo cidadão.");
    expect(campos().descricao.value).toBe("");
    expect(chamadasPara(ROTA_REGISTRO)).toBe(1);
  });

  it("devolve o foco ao botão de registrar quando o registro confirmado remonta o grupo que o continha", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherTudo(usuario);
    await transcrever(usuario);
    await usuario.click(opcao("Acrescentar à descrição"));
    expect(grupoAudio().contains(document.activeElement)).toBe(true);

    act(() => botaoRegistrar().form?.requestSubmit());
    await waitFor(() => expect(screen.getByRole("status").textContent).toContain(ID));

    await waitFor(() => expect(document.activeElement).toBe(botaoRegistrar()));
  });

  it("não rouba o foco do registro confirmado quando ele permanece em um campo fora do grupo de áudio", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherTudo(usuario);
    await transcrever(usuario);
    await usuario.click(campos().telefone);

    await usuario.keyboard("{Enter}");
    await waitFor(() => expect(screen.getByRole("status").textContent).toContain(ID));

    expect(document.activeElement).toBe(campos().telefone);
  });

  it("o próximo registro começa sem revisão e sem estado de aplicação da ocorrência anterior", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherContatoEEndereco(usuario);
    await transcrever(usuario);
    await usuario.click(botaoAudio("Usar na descrição"));
    await usuario.click(botaoRegistrar());
    await waitFor(() => expect(screen.getByRole("status").textContent).toContain(ID));
    await preencherContatoEEndereco(usuario);

    await gravarAudioPronto(usuario, Uint8Array.of(8));
    const pedido = transcricaoIniciada();
    await pedido.responder(json(200, { texto: TEXTO }));

    expect(transcricoes).toHaveLength(2);
    expect(campoDeRevisao().value).toBe(TEXTO);
    expect(campos().descricao.value).toBe("");
    expect(desabilitado(botaoAudio("Usar na descrição"))).toBe(false);
    expect(grupoAudio().textContent).not.toMatch(/texto aplicado à descrição/i);
  });

  it("transcrição pendente é abortada e resposta tardia não afeta o próximo registro", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherTudo(usuario);
    await gravarAudioPronto(usuario);
    const pendente = transcricaoIniciada();

    await usuario.click(botaoRegistrar());
    await waitFor(() => expect(screen.getByRole("status").textContent).toContain(ID));
    await pendente.responder(json(200, { texto: "Texto tardio do registro anterior." }));

    expect(pendente.signal.aborted).toBe(true);
    expect(talvezCampoDeRevisao()).toBeNull();
    expect(document.body.textContent).not.toContain("Texto tardio do registro anterior.");
    expect(campos().descricao.value).toBe("");
  });

  it("permissão de microfone pendente é invalidada pelo registro confirmado", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherTudo(usuario);
    await usuario.click(botaoAudio("Gravar relato (até 1 min)"));

    await usuario.click(botaoRegistrar());
    await waitFor(() => expect(screen.getByRole("status").textContent).toContain(ID));
    const tardia = criarStreamFalso();
    await ambiente.microfone.pedidos[0]?.resolver(tardia);

    for (const faixa of tardia.faixas) expect(faixa.readyState).toBe("ended");
    expect(GravadorFalso.instancias).toHaveLength(0);
    expect(botaoAudio("Gravar relato (até 1 min)")).toBeTruthy();
  });

  const falhasDoRegistro: [string, () => Promise<Response>][] = [
    ["validação do servidor (422)", async () => json(422, { campo: "descricao", codigo: "TAMANHO_EXCEDIDO" })],
    ["requisição inválida (400)", async () => json(400, { codigo: "REQUISICAO_INVALIDA" })],
    ["serviço indisponível (503)", async () => json(503, { codigo: "OUTRO" })],
    ["bad gateway (502)", async () => json(502, {})],
    ["falha de rede", async () => Promise.reject(new TypeError("rede"))],
    ["201 com corpo inválido", async () => json(201, { id: "não-é-uuid" })],
  ];

  it.each(falhasDoRegistro)("preserva gravação, revisão editada e descrição quando o registro falha: %s", async (_nome, falha) => {
    const usuario = userEvent.setup();
    registro = falha;
    render(<RegistrarOcorrenciaForm />);
    await preencherContatoEEndereco(usuario);
    await transcrever(usuario);
    await substituirTextoDaRevisao(usuario, "Texto editado pelo cidadão.");
    await usuario.click(botaoAudio("Usar na descrição"));

    await usuario.click(botaoRegistrar());
    await waitFor(() => expect(chamadasPara(ROTA_REGISTRO)).toBe(1));
    await waitFor(() => expect(botaoRegistrar().disabled).toBe(false));

    expect(campoDeRevisao().value).toBe("Texto editado pelo cidadão.");
    expect(campos().descricao.value).toBe("Texto editado pelo cidadão.");
    expect(document.querySelector("audio")).not.toBeNull();
    expect(ambiente.urls.ativas.size).toBe(1);
    expect(chamadasPara(ROTA_REGISTRO)).toBe(1);
    expect(chamadasPara(ROTA_TRANSCRICAO)).toBe(1);
  });

  it("validação local recusada preserva a revisão e a descrição", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await transcrever(usuario);
    await usuario.click(botaoAudio("Usar na descrição"));

    await usuario.click(botaoRegistrar());

    expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
    expect(campoDeRevisao().value).toBe(TEXTO);
    expect(campos().descricao.value).toBe(TEXTO);
  });
});
