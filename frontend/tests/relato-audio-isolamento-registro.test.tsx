import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { RegistrarOcorrenciaForm } from "../src/features/ocorrencias/registrar-ocorrencia-form";
import {
  GravadorFalso,
  criarStreamFalso,
  lerBytes,
  limparAmbienteDeAudio,
  prepararAmbienteDeAudio,
  type AmbienteDeAudio,
  type StreamFalso,
} from "./helpers/midia-falsa";

const ID = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";
const SEGUNDO_ID = "0a9d8c7b-6e5f-4d3c-8b2a-1f0e9d8c7b6a";
const DESCRICAO = "Descrição digitada pelo cidadão, sem relação com o áudio.";
const TELEFONE = "+5500000000000";
const ENDERECO = "Rua Fictícia, 100, Cidade Exemplo";
const TEXTO_TRANSCRITO = "Texto sintético transcrito do registro anterior.";
const ROTA_REGISTRO = "/api/v1/ocorrencias";
const ROTA_TRANSCRICAO = "/api/v1/transcricoes";

type Usuario = ReturnType<typeof userEvent.setup>;

type PedidoDeTranscricao = {
  signal: AbortSignal;
  corpo: Blob;
  responder: (resposta: Response) => Promise<void>;
};

type Gravacao = { stream: StreamFalso; gravador: GravadorFalso };

const fetchMock = vi.fn<typeof fetch>();
let ambiente: AmbienteDeAudio;
let transcricoes: PedidoDeTranscricao[];
let registro: () => Promise<Response>;
let honrarAbortNaTranscricao: boolean;
let erroDoConsole: ReturnType<typeof vi.spyOn>;

function json(status: number, corpo: unknown): Response {
  return new Response(JSON.stringify(corpo), { status, headers: { "Content-Type": "application/json" } });
}

function registroConfirmado(id = ID): () => Promise<Response> {
  return async () => json(201, { id, status: "RECEBIDA", registradaEm: "2026-10-20T15:00:00Z" });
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
          corpo: init?.body as Blob,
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
    descricao: screen.getByLabelText(/descrição da ocorrência/i) as HTMLTextAreaElement,
    telefone: screen.getByLabelText(/telefone de contato/i) as HTMLInputElement,
    endereco: screen.getByLabelText(/endereço da ocorrência/i) as HTMLInputElement,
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

function botaoRegistrar(): HTMLButtonElement {
  return screen.getByRole("button", { name: /registrar ocorrência|enviando/i }) as HTMLButtonElement;
}

function playerDoAudio(): HTMLAudioElement | null {
  return document.querySelector("audio");
}

async function preencherFormulario(usuario: Usuario): Promise<void> {
  const { descricao, telefone, endereco } = campos();
  for (const [campo, valor] of [
    [descricao, DESCRICAO],
    [telefone, TELEFONE],
    [endereco, ENDERECO],
  ] as const) {
    await usuario.click(campo);
    await usuario.paste(valor);
  }
}

function ultimoGravador(): GravadorFalso {
  return GravadorFalso.instancias[GravadorFalso.instancias.length - 1] as GravadorFalso;
}

async function iniciarGravacao(usuario: Usuario): Promise<Gravacao> {
  await usuario.click(botaoAudio("Gravar relato por áudio"));
  const stream = criarStreamFalso();
  const pedido = ambiente.microfone.pedidos[ambiente.microfone.pedidos.length - 1];
  await pedido?.resolver(stream);
  return { stream, gravador: ultimoGravador() };
}

async function gravarAudioPronto(usuario: Usuario, bytes = Uint8Array.of(1, 2, 3)): Promise<Gravacao> {
  const gravacao = await iniciarGravacao(usuario);
  gravacao.gravador.emitirDados(bytes);
  await usuario.click(botaoAudio("Parar gravação"));
  gravacao.gravador.emitirParada();
  return gravacao;
}

async function transcreverAteConcluir(usuario: Usuario): Promise<void> {
  await usuario.click(botaoAudio("Transcrever áudio"));
  const pedido = transcricoes[transcricoes.length - 1] as PedidoDeTranscricao;
  await pedido.responder(json(200, { texto: TEXTO_TRANSCRITO }));
}

async function registrarEEsperarSucesso(usuario: Usuario, id = ID): Promise<void> {
  await usuario.click(botaoRegistrar());
  await waitFor(() => expect(screen.getByRole("status").textContent).toContain(id));
}

function expectarComponenteDeAudioInicial(): void {
  expect(botaoAudio("Gravar relato por áudio")).toBeTruthy();
  expect(playerDoAudio()).toBeNull();
  for (const nome of [
    /parar gravação/i,
    /cancelar gravação/i,
    /transcrever áudio/i,
    /tentar transcrever novamente/i,
    /cancelar transcrição/i,
    /gravar novamente/i,
    /descartar gravação/i,
  ]) {
    expect(talvezBotaoAudio(nome)).toBeNull();
  }
  expect(within(grupoAudio()).queryByRole("timer")).toBeNull();
  expect(grupoAudio().textContent).not.toMatch(/transcrição concluída|gravando|gravação pronta|transcrevendo/i);
  expect(grupoAudio().textContent).not.toContain(TEXTO_TRANSCRITO);
}

function expectarTodasAsFaixasEncerradas(stream: StreamFalso): void {
  expect(stream.faixas.length).toBeGreaterThan(0);
  for (const faixa of stream.faixas) {
    expect(faixa.readyState).toBe("ended");
  }
}

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal("fetch", fetchMock);
  transcricoes = [];
  registro = registroConfirmado();
  honrarAbortNaTranscricao = false;
  instalarRotas();
  ambiente = prepararAmbienteDeAudio();
  erroDoConsole = vi.spyOn(console, "error").mockImplementation(() => undefined);
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  erroDoConsole.mockRestore();
  limparAmbienteDeAudio();
});

describe("RegistrarOcorrenciaForm — isolamento do relato por áudio após o registro confirmado", () => {
  it("descarta o áudio pronto: player, Object URL, Blob e controles anteriores deixam de existir", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    const { stream } = await gravarAudioPronto(usuario, Uint8Array.of(9, 9, 9));
    expect(playerDoAudio()).not.toBeNull();
    expect(ambiente.urls.ativas.size).toBe(1);

    await registrarEEsperarSucesso(usuario);

    expect(playerDoAudio()).toBeNull();
    expect(ambiente.urls.ativas.size).toBe(0);
    expectarTodasAsFaixasEncerradas(stream);
    expectarComponenteDeAudioInicial();
    expect(chamadasPara(ROTA_TRANSCRICAO)).toBe(0);
    expect(chamadasPara(ROTA_REGISTRO)).toBe(1);
  });

  it("o próximo registro começa sem gravação anterior e só envia a nova gravação para transcrição", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await gravarAudioPronto(usuario, Uint8Array.of(9, 9, 9));
    await registrarEEsperarSucesso(usuario);
    expect(campos().descricao.value).toBe("");

    await gravarAudioPronto(usuario, Uint8Array.of(4, 5));
    expect(ambiente.urls.criadas).toHaveLength(2);
    expect(ambiente.urls.ativas.size).toBe(1);
    await usuario.click(botaoAudio("Transcrever áudio"));

    expect(transcricoes).toHaveLength(1);
    expect(Array.from(await lerBytes(transcricoes[0]?.corpo as Blob))).toEqual([4, 5]);
  });

  it("encerra uma gravação ativa: faixas interrompidas, gravador parado e eventos tardios ignorados", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    const { stream, gravador } = await iniciarGravacao(usuario);
    gravador.emitirDados(Uint8Array.of(1, 2, 3));
    expect(botaoAudio("Parar gravação")).toBeTruthy();

    await registrarEEsperarSucesso(usuario);

    expectarTodasAsFaixasEncerradas(stream);
    expect(gravador.state).toBe("inactive");
    expect(gravador.chamadasDeStop).toBe(1);
    expectarComponenteDeAudioInicial();

    gravador.emitirDados(Uint8Array.of(7, 7));
    gravador.emitirParada();
    gravador.emitirErro();

    expectarComponenteDeAudioInicial();
    expect(ambiente.urls.criadas).toHaveLength(0);
    expect(ambiente.urls.ativas.size).toBe(0);
  });

  it("invalida a permissão pendente: a permissão concedida tardiamente encerra as faixas e não inicia gravador", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await usuario.click(botaoAudio("Gravar relato por áudio"));
    expect(ambiente.microfone.pedidos).toHaveLength(1);
    expect(grupoAudio().textContent).toMatch(/aguardando a permissão/i);

    await registrarEEsperarSucesso(usuario);
    expectarComponenteDeAudioInicial();

    const streamTardio = criarStreamFalso();
    await ambiente.microfone.pedidos[0]?.resolver(streamTardio);

    expectarTodasAsFaixasEncerradas(streamTardio);
    expect(GravadorFalso.instancias).toHaveLength(0);
    expectarComponenteDeAudioInicial();
  });

  it("ignora a recusa tardia de uma permissão pendente do registro anterior", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await usuario.click(botaoAudio("Gravar relato por áudio"));
    await registrarEEsperarSucesso(usuario);

    await ambiente.microfone.pedidos[0]?.rejeitar("NotAllowedError");

    expectarComponenteDeAudioInicial();
    expect(grupoAudio().textContent).not.toMatch(/foi negado/i);
    expect(within(grupoAudio()).queryByText(/foi negado/i)).toBeNull();
  });

  it("aborta a transcrição em andamento e ignora a resposta tardia do registro anterior", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await gravarAudioPronto(usuario);
    await usuario.click(botaoAudio("Transcrever áudio"));
    const pedido = transcricoes[0] as PedidoDeTranscricao;
    expect(pedido.signal.aborted).toBe(false);
    expect(grupoAudio().textContent).toMatch(/transcrevendo/i);

    await registrarEEsperarSucesso(usuario);

    expect(pedido.signal.aborted).toBe(true);
    expect(ambiente.urls.ativas.size).toBe(0);
    expectarComponenteDeAudioInicial();

    await pedido.responder(json(200, { texto: TEXTO_TRANSCRITO }));

    expectarComponenteDeAudioInicial();
    expect(document.body.textContent).not.toContain(TEXTO_TRANSCRITO);
    expect(campos().descricao.value).toBe("");
    expect(chamadasPara(ROTA_TRANSCRICAO)).toBe(1);
  });

  it("aborta a transcrição em andamento mesmo quando o navegador rejeita a requisição ao abortar", async () => {
    honrarAbortNaTranscricao = true;
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await gravarAudioPronto(usuario);
    await usuario.click(botaoAudio("Transcrever áudio"));
    const pedido = transcricoes[0] as PedidoDeTranscricao;

    await registrarEEsperarSucesso(usuario);

    expect(pedido.signal.aborted).toBe(true);
    await act(async () => {
      await Promise.resolve();
    });
    expectarComponenteDeAudioInicial();
    expect(grupoAudio().textContent).not.toMatch(/cancelad|não foi possível|falha/i);
  });

  it("descarta Blob, texto e player de uma transcrição concluída e inicia o próximo registro limpo", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await gravarAudioPronto(usuario);
    await transcreverAteConcluir(usuario);
    expect(grupoAudio().textContent).toMatch(/transcrição concluída/i);
    expect(playerDoAudio()).not.toBeNull();

    await registrarEEsperarSucesso(usuario);

    expect(playerDoAudio()).toBeNull();
    expect(ambiente.urls.ativas.size).toBe(0);
    expectarComponenteDeAudioInicial();
    expect(campos().descricao.value).toBe("");
    expect(campos().telefone.value).toBe("");
    expect(campos().endereco.value).toBe("");
    expect(document.body.textContent).not.toContain(TEXTO_TRANSCRITO);
  });

  it("descarta também um erro de transcrição que ainda retinha o áudio para nova tentativa", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await gravarAudioPronto(usuario);
    await usuario.click(botaoAudio("Transcrever áudio"));
    await (transcricoes[0] as PedidoDeTranscricao).responder(json(503, { codigo: "SERVICO_NAO_CONFIGURADO" }));
    expect(botaoAudio(/tentar transcrever novamente/i)).toBeTruthy();
    expect(playerDoAudio()).not.toBeNull();

    await registrarEEsperarSucesso(usuario);

    expect(playerDoAudio()).toBeNull();
    expect(ambiente.urls.ativas.size).toBe(0);
    expectarComponenteDeAudioInicial();
  });

  it("uma segunda confirmação de registro, com nova gravação, descarta novamente sem erros nem registros extras", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    const primeira = await gravarAudioPronto(usuario);
    await registrarEEsperarSucesso(usuario);

    await preencherFormulario(usuario);
    registro = registroConfirmado(SEGUNDO_ID);
    const segunda = await gravarAudioPronto(usuario, Uint8Array.of(8, 8));
    expect(ambiente.urls.ativas.size).toBe(1);
    await registrarEEsperarSucesso(usuario, SEGUNDO_ID);

    expectarTodasAsFaixasEncerradas(primeira.stream);
    expectarTodasAsFaixasEncerradas(segunda.stream);
    expect(ambiente.urls.ativas.size).toBe(0);
    expect(ambiente.urls.criadas).toHaveLength(2);
    expectarComponenteDeAudioInicial();
    expect(chamadasPara(ROTA_REGISTRO)).toBe(2);
    expect(erroDoConsole).not.toHaveBeenCalled();
  });

  it("envios simultâneos do formulário confirmam um único registro e descartam o áudio uma única vez", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    const { stream } = await gravarAudioPronto(usuario);
    const formulario = grupoAudio().closest("form") as HTMLFormElement;

    await act(async () => {
      fireEvent.submit(formulario);
      fireEvent.submit(formulario);
    });
    await waitFor(() => expect(screen.getByRole("status").textContent).toContain(ID));

    expect(chamadasPara(ROTA_REGISTRO)).toBe(1);
    expectarTodasAsFaixasEncerradas(stream);
    expect(ambiente.urls.ativas.size).toBe(0);
    expectarComponenteDeAudioInicial();
    expect(erroDoConsole).not.toHaveBeenCalled();
  });

  it("nunca usa outra rota além do registro e da transcrição do BFF local", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await gravarAudioPronto(usuario);
    await transcreverAteConcluir(usuario);
    await registrarEEsperarSucesso(usuario);

    const rotas = new Set(fetchMock.mock.calls.map(([url]) => String(url)));
    expect([...rotas].sort()).toEqual([ROTA_REGISTRO, ROTA_TRANSCRICAO]);
  });
});

describe("RegistrarOcorrenciaForm — o trabalho de áudio é preservado quando o registro não é confirmado", () => {
  type FalhaDeRegistro = { nome: string; resposta: () => Promise<Response>; mensagem: RegExp };

  const falhas: FalhaDeRegistro[] = [
    {
      nome: "erro HTTP 422 de validação",
      resposta: async () => json(422, { campo: "descricao", codigo: "OBRIGATORIO" }),
      mensagem: /corrija os campos/i,
    },
    {
      nome: "erro HTTP 400",
      resposta: async () => json(400, { codigo: "REQUISICAO_INVALIDA" }),
      mensagem: /não foi confirmado/i,
    },
    {
      nome: "erro HTTP 503 de serviço não configurado",
      resposta: async () => json(503, { codigo: "SERVICO_NAO_CONFIGURADO" }),
      mensagem: /indisponível no momento/i,
    },
    {
      nome: "resultado indeterminado por HTTP 502",
      resposta: async () => json(502, { codigo: "FALHA_NO_BACKEND" }),
      mensagem: /não foi possível confirmar/i,
    },
    {
      nome: "resultado indeterminado por HTTP 201 com corpo não confirmado",
      resposta: async () => json(201, { id: "nao-e-uuid", status: "RECEBIDA" }),
      mensagem: /não foi possível confirmar/i,
    },
    {
      nome: "falha de rede",
      resposta: async () => {
        throw new TypeError("falha de rede");
      },
      mensagem: /não foi possível confirmar/i,
    },
  ];

  it.each(falhas)("preserva o áudio pronto após $nome", async ({ resposta, mensagem }) => {
    registro = resposta;
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await gravarAudioPronto(usuario);
    const urlAntes = playerDoAudio()?.getAttribute("src");

    await usuario.click(botaoRegistrar());
    await waitFor(() => expect(screen.getByRole("status").textContent).toMatch(mensagem));

    expect(playerDoAudio()?.getAttribute("src")).toBe(urlAntes);
    expect(ambiente.urls.ativas.size).toBe(1);
    expect(botaoAudio("Transcrever áudio")).toBeTruthy();
    expect(chamadasPara(ROTA_REGISTRO)).toBe(1);

    await usuario.click(botaoAudio("Transcrever áudio"));
    expect(transcricoes).toHaveLength(1);
    expect(transcricoes[0]?.signal.aborted).toBe(false);
  });

  it("preserva uma gravação ativa, com as faixas ligadas, quando o registro é rejeitado", async () => {
    registro = async () => json(422, { campo: "telefoneContato", codigo: "FORMATO_INVALIDO" });
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    const { stream, gravador } = await iniciarGravacao(usuario);

    await usuario.click(botaoRegistrar());
    await waitFor(() => expect(screen.getByRole("status").textContent).toMatch(/corrija os campos/i));

    for (const faixa of stream.faixas) {
      expect(faixa.readyState).toBe("live");
    }
    expect(gravador.state).toBe("recording");
    expect(botaoAudio("Parar gravação")).toBeTruthy();
  });

  it("preserva a transcrição em andamento quando o registro falha por rede", async () => {
    registro = async () => {
      throw new TypeError("falha de rede");
    };
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await gravarAudioPronto(usuario);
    await usuario.click(botaoAudio("Transcrever áudio"));
    const pedido = transcricoes[0] as PedidoDeTranscricao;

    await usuario.click(botaoRegistrar());
    await waitFor(() => expect(screen.getByRole("status").textContent).toMatch(/não foi possível confirmar/i));

    expect(pedido.signal.aborted).toBe(false);
    await pedido.responder(json(200, { texto: TEXTO_TRANSCRITO }));
    expect(grupoAudio().textContent).toMatch(/transcrição concluída/i);
    expect(playerDoAudio()).not.toBeNull();
  });

  it("preserva o áudio pronto quando o tempo limite do registro se esgota", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);
    await gravarAudioPronto(usuario);
    fetchMock.mockImplementation((url, init) => {
      if (url !== ROTA_REGISTRO) {
        throw new Error(`Rota inesperada: ${String(url)}`);
      }
      return new Promise<Response>((_resolver, rejeitar) => {
        init?.signal?.addEventListener("abort", () => rejeitar(new DOMException("abortado", "AbortError")), {
          once: true,
        });
      });
    });
    vi.useFakeTimers();

    fireEvent.click(botaoRegistrar());
    await act(async () => {
      await vi.advanceTimersByTimeAsync(15_000);
    });
    vi.useRealTimers();

    await waitFor(() => expect(screen.getByRole("status").textContent).toMatch(/não foi possível confirmar/i));
    expect(playerDoAudio()).not.toBeNull();
    expect(ambiente.urls.ativas.size).toBe(1);
    expect(botaoAudio("Transcrever áudio")).toBeTruthy();
  });

  it("não descarta o áudio quando a validação local recusa o envio", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await gravarAudioPronto(usuario);

    await usuario.click(botaoRegistrar());

    expect(screen.getByRole("status").textContent).toMatch(/corrija os campos/i);
    expect(chamadasPara(ROTA_REGISTRO)).toBe(0);
    expect(playerDoAudio()).not.toBeNull();
    expect(ambiente.urls.ativas.size).toBe(1);
    expect(botaoAudio("Transcrever áudio")).toBeTruthy();
  });

  it("preserva o cancelamento explícito: descartar a gravação continua dependendo apenas do cidadão", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await gravarAudioPronto(usuario);

    await usuario.click(botaoAudio("Descartar gravação"));

    expect(playerDoAudio()).toBeNull();
    expect(ambiente.urls.ativas.size).toBe(0);
    expectarComponenteDeAudioInicial();
  });
});

describe("RegistrarOcorrenciaForm — registro manual sem uso do áudio", () => {
  it("continua registrando e limpando os campos sem tocar no microfone nem na transcrição", async () => {
    const usuario = userEvent.setup();
    render(<RegistrarOcorrenciaForm />);
    await preencherFormulario(usuario);

    await registrarEEsperarSucesso(usuario);

    expect(chamadasPara(ROTA_REGISTRO)).toBe(1);
    expect(chamadasPara(ROTA_TRANSCRICAO)).toBe(0);
    expect(ambiente.microfone.getUserMedia).not.toHaveBeenCalled();
    expect(campos().descricao.value).toBe("");
    expect(campos().telefone.value).toBe("");
    expect(campos().endereco.value).toBe("");
    expectarComponenteDeAudioInicial();
    expect(erroDoConsole).not.toHaveBeenCalled();
  });
});
