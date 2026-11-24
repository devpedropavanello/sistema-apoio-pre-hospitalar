import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { StrictMode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { RelatoPorAudio } from "../src/features/ocorrencias/relato-por-audio/relato-por-audio";
import {
  GravadorFalso,
  criarStreamFalso,
  definirContextoSeguro,
  instalarGravador,
  lerBytes,
  limparAmbienteDeAudio,
  prepararAmbienteDeAudio,
  removerMicrofone,
  type AmbienteDeAudio,
  type StreamFalso,
} from "./helpers/midia-falsa";
import { PROPRIEDADES_DO_RELATO } from "./helpers/propriedades-relato";

const WEBM = "audio/webm;codecs=opus";
const LIMITE_BYTES = 2_097_152;

const fetchMock = vi.fn<typeof fetch>();
let ambiente: AmbienteDeAudio;
let erroDoConsole: ReturnType<typeof vi.spyOn>;

function grupo(): HTMLElement {
  return screen.getByRole("group", { name: /relato por áudio/i });
}

function botao(nome: string | RegExp): HTMLButtonElement {
  return within(grupo()).getByRole("button", { name: nome });
}

function talvezBotao(nome: string | RegExp): HTMLButtonElement | null {
  return within(grupo()).queryByRole("button", { name: nome });
}

function regiaoDeStatus(): HTMLElement {
  const regiao = grupo().querySelector<HTMLElement>('[aria-live="polite"]');
  if (regiao === null) throw new Error("região de status ausente");
  return regiao;
}

function gravador(indice = 0): GravadorFalso {
  const instancia = GravadorFalso.instancias[indice];
  if (instancia === undefined) throw new Error(`gravador ${indice} inexistente`);
  return instancia;
}

function player(): HTMLAudioElement | null {
  return grupo().querySelector("audio");
}

function faixasEncerradas(stream: StreamFalso): boolean {
  return stream.faixas.every((faixa) => faixa.readyState === "ended");
}

async function comecarAGravar(usuario: ReturnType<typeof userEvent.setup>, stream = criarStreamFalso()): Promise<StreamFalso> {
  await usuario.click(botao("Gravar relato (até 1 min)"));
  const pedido = ambiente.microfone.pedidos.at(-1);
  if (pedido === undefined) throw new Error("getUserMedia não foi chamado");
  await pedido.resolver(stream);
  return stream;
}

async function gravarEPararComAudio(
  usuario: ReturnType<typeof userEvent.setup>,
  bytes: Uint8Array | number = Uint8Array.of(1, 2, 3),
): Promise<StreamFalso> {
  const stream = await comecarAGravar(usuario);
  const ativo = GravadorFalso.instancias.at(-1);
  if (ativo === undefined) throw new Error("gravador ausente");
  ativo.emitirDados(bytes);
  await usuario.click(botao("Parar gravação"));
  ativo.emitirParada();
  return stream;
}

async function cancelarTranscricaoAutomatica(usuario: ReturnType<typeof userEvent.setup>): Promise<void> {
  await usuario.click(botao("Cancelar transcrição"));
}

beforeEach(() => {
  fetchMock.mockReset();
  fetchMock.mockImplementation(() => new Promise<Response>(() => undefined));
  vi.stubGlobal("fetch", fetchMock);
  ambiente = prepararAmbienteDeAudio(WEBM);
  erroDoConsole = vi.spyOn(console, "error").mockImplementation(() => undefined);
});

afterEach(() => {
  cleanup();
  expect(erroDoConsole).not.toHaveBeenCalled();
  erroDoConsole.mockRestore();
  limparAmbienteDeAudio();
  vi.useRealTimers();
});

describe("RelatoPorAudio — disponibilidade", () => {
  it("informa antes da gravação o envio automático, o limite de 60 s, o cancelamento e a revisão obrigatória", () => {
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    const paragrafo = grupo().querySelector("p");
    const aviso = paragrafo?.textContent ?? "";

    expect(aviso).toMatch(/ao parar ou atingir 60 s, o áudio é enviado automaticamente para transcrição/i);
    expect(aviso).toMatch(/cancele antes de finalizar para não enviar/i);
    expect(aviso).toMatch(/também pode digitar/i);
    expect(aviso).toMatch(/revise o texto antes de aplicá-lo/i);
    expect(aviso).not.toMatch(/só é enviada/i);
    expect(
      (paragrafo as Node).compareDocumentPosition(botao("Gravar relato (até 1 min)")) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy();
  });

  it("é opcional: apresenta apenas a ação de gravar e não pede o microfone ao renderizar", () => {
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    expect(botao("Gravar relato (até 1 min)").disabled).toBe(false);
    expect(ambiente.microfone.getUserMedia).not.toHaveBeenCalled();
    expect(GravadorFalso.instancias).toHaveLength(0);
    expect(player()).toBeNull();
  });

  it("mantém a região de status montada e vazia no estado ocioso, reaproveitando o mesmo nó ao receber mensagens", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    const regiaoOciosa = regiaoDeStatus();

    expect(regiaoOciosa.childElementCount).toBe(0);
    expect(regiaoOciosa.textContent).toBe("");
    expect(regiaoOciosa.matches(":empty")).toBe(true);

    await usuario.click(botao("Gravar relato (até 1 min)"));

    expect(regiaoDeStatus()).toBe(regiaoOciosa);
    expect(regiaoOciosa.textContent).toMatch(/aguardando a permissão do microfone/i);

    await usuario.click(botao("Cancelar gravação"));

    expect(regiaoDeStatus()).toBe(regiaoOciosa);
    expect(regiaoOciosa.matches(":empty")).toBe(true);
  });

  it("explica que o microfone só é pedido ao gravar, que o áudio não é guardado e que o texto depende de revisão", () => {
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    expect(grupo().textContent).toMatch(/microfone só ao gravar/i);
    expect(grupo().textContent).toMatch(/áudio não fica salvo no navegador/i);
    expect(grupo().textContent).toMatch(/revise o texto antes de aplicá-lo/i);
  });

  it.each([
    [
      "sem MediaRecorder",
      () => vi.stubGlobal("MediaRecorder", undefined),
      /não oferece gravação de áudio/i,
    ],
    ["sem getUserMedia", () => removerMicrofone(), /não oferece gravação de áudio/i],
    ["em contexto inseguro", () => definirContextoSeguro(false), /conexão segura \(HTTPS\)/i],
    [
      "sem formato aceito",
      () => instalarGravador("audio/x-wav"),
      /não grava em um formato aceito/i,
    ],
  ])("informa a indisponibilidade %s e não oferece gravação", (_nome, preparar, mensagem) => {
    preparar();

    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    expect(grupo().textContent).toMatch(mensagem);
    expect(talvezBotao(/gravar/i)).toBeNull();
    expect(ambiente.microfone.getUserMedia).not.toHaveBeenCalled();
  });
});

describe("RelatoPorAudio — permissão do microfone", () => {
  it("solicita somente áudio, uma única vez, e mostra o estado de espera com opção de cancelar", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await usuario.dblClick(botao("Gravar relato (até 1 min)"));

    expect(ambiente.microfone.getUserMedia).toHaveBeenCalledTimes(1);
    expect(ambiente.microfone.getUserMedia).toHaveBeenCalledWith({ audio: true });
    expect(regiaoDeStatus().textContent).toMatch(/aguardando a permissão do microfone/i);
    expect(talvezBotao("Gravar relato (até 1 min)")).toBeNull();
    expect(botao("Cancelar gravação")).toBeTruthy();
  });

  it.each([
    ["NotAllowedError", /acesso ao microfone foi negado/i],
    ["NotFoundError", /nenhum microfone foi encontrado/i],
    ["NotReadableError", /pode estar em uso por outro aplicativo/i],
    ["QualquerOutra", /não foi possível acessar o microfone/i],
  ])("trata a falha %s sem iniciar gravação e mantém nova tentativa possível", async (nome, mensagem) => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await usuario.click(botao("Gravar relato (até 1 min)"));

    await ambiente.microfone.pedidos[0]?.rejeitar(nome);

    expect(regiaoDeStatus().textContent).toMatch(mensagem);
    expect(regiaoDeStatus().textContent).not.toMatch(/recusado/);
    expect(GravadorFalso.instancias).toHaveLength(0);
    expect(botao("Gravar relato (até 1 min)").disabled).toBe(false);
  });

  it("encerra imediatamente os tracks quando a permissão chega depois do cancelamento", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await usuario.click(botao("Gravar relato (até 1 min)"));
    await usuario.click(botao("Cancelar gravação"));
    const tardio = criarStreamFalso(3);

    await ambiente.microfone.pedidos[0]?.resolver(tardio);

    expect(faixasEncerradas(tardio)).toBe(true);
    expect(GravadorFalso.instancias).toHaveLength(0);
    expect(botao("Gravar relato (até 1 min)")).toBeTruthy();
    expect(talvezBotao("Parar gravação")).toBeNull();
  });

  it("encerra os tracks quando a permissão chega depois da desmontagem", async () => {
    const usuario = userEvent.setup();
    const { unmount } = render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await usuario.click(botao("Gravar relato (até 1 min)"));
    unmount();
    const tardio = criarStreamFalso(2);

    await ambiente.microfone.pedidos[0]?.resolver(tardio);

    expect(faixasEncerradas(tardio)).toBe(true);
    expect(GravadorFalso.instancias).toHaveLength(0);
  });

  it("não deixa uma permissão antiga iniciar gravação depois de cancelar e pedir de novo", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await usuario.click(botao("Gravar relato (até 1 min)"));
    await usuario.click(botao("Cancelar gravação"));
    await usuario.click(botao("Gravar relato (até 1 min)"));
    const antigo = criarStreamFalso();
    const novo = criarStreamFalso();

    await ambiente.microfone.pedidos[0]?.resolver(antigo);
    expect(GravadorFalso.instancias).toHaveLength(0);
    await ambiente.microfone.pedidos[1]?.resolver(novo);

    expect(faixasEncerradas(antigo)).toBe(true);
    expect(faixasEncerradas(novo)).toBe(false);
    expect(GravadorFalso.instancias).toHaveLength(1);
    expect(gravador().stream).toBe(novo);
  });
});

describe("RelatoPorAudio — gravação", () => {
  it("entra em gravação com duração visível, indicador textual e foco em Parar gravação", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await comecarAGravar(usuario);

    expect(gravador().state).toBe("recording");
    expect(regiaoDeStatus().textContent).toMatch(/gravando/i);
    expect(within(grupo()).getByRole("timer").textContent).toMatch(/00:00.*01:00/);
    expect(document.activeElement).toBe(botao("Parar gravação"));
    expect(botao("Cancelar gravação")).toBeTruthy();
  });

  it("atualiza a duração exibida sem anunciá-la na região de status", async () => {
    vi.useFakeTimers();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    fireEvent.click(botao("Gravar relato (até 1 min)"));
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    const antes = regiaoDeStatus().textContent;

    act(() => {
      vi.advanceTimersByTime(5_200);
    });

    expect(within(grupo()).getByRole("timer").textContent).toMatch(/00:05.*01:00/);
    expect(regiaoDeStatus().textContent).toBe(antes);
  });

  it("parar finaliza, preserva o último bloco, libera o microfone, prepara a reprodução e inicia a transcrição", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    const stream = await comecarAGravar(usuario);
    gravador().emitirDados(Uint8Array.of(1, 2));

    await usuario.click(botao("Parar gravação"));

    expect(gravador().chamadasDeStop).toBe(1);
    expect(regiaoDeStatus().textContent).toMatch(/finalizando/i);
    expect(player()).toBeNull();
    expect(ambiente.urls.criadas).toHaveLength(0);
    expect(fetchMock).not.toHaveBeenCalled();

    gravador().finalizarComDados(Uint8Array.of(3, 4));

    expect(faixasEncerradas(stream)).toBe(true);
    expect(ambiente.urls.criadas).toHaveLength(1);
    const criada = ambiente.urls.criadas[0];
    expect(Array.from(await lerBytes(criada?.blob as Blob))).toEqual([1, 2, 3, 4]);
    expect(player()?.getAttribute("src")).toBe(criada?.url);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(regiaoDeStatus().textContent).toMatch(/gravação concluída\. transcrevendo o áudio/i);
    expect(document.activeElement).toBe(botao("Cancelar transcrição"));
  });

  it.each([
    ["WebM", ["audio/webm;codecs=opus"], "audio/webm;codecs=opus"],
    ["MP4", ["audio/mp4;codecs=mp4a.40.2", "audio/mp4"], "audio/mp4;codecs=mp4a.40.2"],
    ["Ogg", ["audio/ogg;codecs=opus"], "audio/ogg;codecs=opus"],
  ])("grava em %s conforme o suporte do navegador e mantém o tipo no Blob", async (_nome, suportados, esperado) => {
    instalarGravador(...suportados);
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await gravarEPararComAudio(usuario);

    expect(gravador().opcoes?.mimeType).toBe(esperado);
    expect(ambiente.urls.criadas[0]?.blob.type).toBe(esperado);
  });

  it("recusa a gravação quando o formato efetivo produzido não é aceito pelo contrato", async () => {
    GravadorFalso.mimeTypeEfetivo = "video/webm;codecs=vp8";
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    const stream = await comecarAGravar(usuario);

    expect(regiaoDeStatus().textContent).toMatch(/formato que o serviço de transcrição não aceita/i);
    expect(faixasEncerradas(stream)).toBe(true);
    expect(gravador().chamadasDeStart).toEqual([]);
    expect(ambiente.urls.criadas).toHaveLength(0);
  });

  it("rejeita gravação vazia sem criar URL de reprodução", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    const stream = await gravarEPararComAudio(usuario, 0);

    expect(regiaoDeStatus().textContent).toMatch(/nenhum áudio foi capturado/i);
    expect(faixasEncerradas(stream)).toBe(true);
    expect(ambiente.urls.criadas).toHaveLength(0);
    expect(player()).toBeNull();
  });

  it("aceita áudio exatamente no limite de 2 MiB", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await gravarEPararComAudio(usuario, LIMITE_BYTES);

    expect(ambiente.urls.criadas[0]?.blob.size).toBe(LIMITE_BYTES);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect((fetchMock.mock.calls[0]?.[1]?.body as Blob).size).toBe(LIMITE_BYTES);
    expect(botao("Cancelar transcrição")).toBeTruthy();
  });

  it("interrompe e descarta áudio acima de 2 MiB, liberando o microfone", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    const stream = await comecarAGravar(usuario);

    gravador().emitirDados(LIMITE_BYTES);
    gravador().emitirDados(1);
    gravador().emitirParada();

    expect(gravador().chamadasDeStop).toBe(1);
    expect(regiaoDeStatus().textContent).toMatch(/passou do tamanho máximo de 2 MiB/i);
    expect(faixasEncerradas(stream)).toBe(true);
    expect(ambiente.urls.criadas).toHaveLength(0);
    expect(fetchMock).not.toHaveBeenCalled();
    expect(botao("Gravar relato (até 1 min)")).toBeTruthy();
  });

  it("encerra aos 60 s, preservando o áudio, sem ação do cidadão", async () => {
    vi.useFakeTimers();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    fireEvent.click(botao("Gravar relato (até 1 min)"));
    const stream = criarStreamFalso();
    await ambiente.microfone.pedidos[0]?.resolver(stream);
    gravador().emitirDados(Uint8Array.of(5));

    act(() => {
      vi.advanceTimersByTime(60_000);
    });

    expect(gravador().chamadasDeStop).toBe(1);
    expect(regiaoDeStatus().textContent).toMatch(/finalizando/i);
    gravador().finalizarComDados(Uint8Array.of(6));
    expect(ambiente.urls.criadas).toHaveLength(1);
    expect(faixasEncerradas(stream)).toBe(true);
    expect(within(grupo()).queryByRole("timer")).toBeNull();
  });

  it("trata erro do MediaRecorder: descarta, informa e libera o microfone", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    const stream = await comecarAGravar(usuario);
    gravador().emitirDados(10);

    gravador().emitirErro();

    expect(regiaoDeStatus().textContent).toMatch(/a gravação falhou e foi descartada/i);
    expect(faixasEncerradas(stream)).toBe(true);
    expect(ambiente.urls.criadas).toHaveLength(0);
    expect(botao("Gravar relato (até 1 min)")).toBeTruthy();
  });

  it("não inicia uma segunda gravação enquanto há uma ativa", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await comecarAGravar(usuario);

    expect(talvezBotao("Gravar relato (até 1 min)")).toBeNull();
    expect(ambiente.microfone.getUserMedia).toHaveBeenCalledTimes(1);
    expect(GravadorFalso.instancias).toHaveLength(1);
  });
});

describe("RelatoPorAudio — cancelamento e desmontagem", () => {
  it("cancelar durante a gravação libera todos os tracks, descarta os dados e devolve o foco", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const usuario = userEvent.setup({ advanceTimers: (ms) => vi.advanceTimersByTime(ms) });
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    const stream = await comecarAGravar(usuario, criarStreamFalso(3));
    gravador().emitirDados(10);

    await usuario.click(botao("Cancelar gravação"));
    gravador().finalizarComDados(10);

    expect(gravador().chamadasDeStop).toBe(1);
    expect(faixasEncerradas(stream)).toBe(true);
    expect(ambiente.urls.criadas).toHaveLength(0);
    expect(player()).toBeNull();
    expect(document.activeElement).toBe(botao("Gravar relato (até 1 min)"));
    act(() => {
      vi.advanceTimersByTime(120_000);
    });
    expect(gravador().chamadasDeStop).toBe(1);
    expect(regiaoDeStatus().textContent).toBe("");
  });

  it("cancelar durante a finalização descarta o áudio que chegaria em seguida", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    const stream = await comecarAGravar(usuario);
    gravador().emitirDados(10);
    await usuario.click(botao("Parar gravação"));

    await usuario.click(botao("Cancelar gravação"));
    gravador().finalizarComDados(10);

    expect(faixasEncerradas(stream)).toBe(true);
    expect(ambiente.urls.criadas).toHaveLength(0);
    expect(botao("Gravar relato (até 1 min)")).toBeTruthy();
  });

  it("desmontar durante a gravação libera o microfone e o gravador sem atualizar o estado", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const usuario = userEvent.setup({ advanceTimers: (ms) => vi.advanceTimersByTime(ms) });
    const { unmount } = render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    const stream = await comecarAGravar(usuario, criarStreamFalso(3));
    gravador().emitirDados(10);

    unmount();
    gravador().finalizarComDados(10);
    gravador().emitirErro();

    expect(faixasEncerradas(stream)).toBe(true);
    expect(gravador().chamadasDeStop).toBe(1);
    expect(ambiente.urls.criadas).toHaveLength(0);
    act(() => {
      vi.advanceTimersByTime(120_000);
    });
    expect(gravador().chamadasDeStop).toBe(1);
  });

  it("desmontar durante a finalização não cria URL de reprodução", async () => {
    const usuario = userEvent.setup();
    const { unmount } = render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    const stream = await comecarAGravar(usuario);
    gravador().emitirDados(10);
    await usuario.click(botao("Parar gravação"));

    unmount();
    gravador().finalizarComDados(10);

    expect(faixasEncerradas(stream)).toBe(true);
    expect(ambiente.urls.criadas).toHaveLength(0);
  });
});

describe("RelatoPorAudio — reprodução e descarte", () => {
  it("expõe um player nativo com rótulo acessível apontando para a URL temporária", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await gravarEPararComAudio(usuario);

    const elemento = player();
    expect(elemento?.controls).toBe(true);
    expect(elemento?.getAttribute("aria-label")).toBe("Reprodução da gravação");
    expect(ambiente.urls.ativas.size).toBe(1);
  });

  it("não revoga a URL enquanto o player depende dela e mantém uma única URL ativa", async () => {
    const usuario = userEvent.setup();
    const { rerender } = render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await gravarEPararComAudio(usuario);
    rerender(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    expect(ambiente.urls.criadas).toHaveLength(1);
    expect(ambiente.urls.ativas.size).toBe(1);
  });

  it("descartar revoga a URL, remove o player e devolve a opção de gravar", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await gravarEPararComAudio(usuario);
    await cancelarTranscricaoAutomatica(usuario);

    await usuario.click(botao("Descartar gravação"));

    expect(ambiente.urls.ativas.size).toBe(0);
    expect(player()).toBeNull();
    expect(document.activeElement).toBe(botao("Gravar relato (até 1 min)"));
  });

  it("gravar novamente revoga a URL anterior e cria uma única nova, com microfone novo", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    const primeiro = await gravarEPararComAudio(usuario, Uint8Array.of(1));
    const urlAnterior = ambiente.urls.criadas[0]?.url;
    await cancelarTranscricaoAutomatica(usuario);

    await usuario.click(botao("Gravar novamente"));
    expect(ambiente.urls.ativas.has(urlAnterior as string)).toBe(false);
    const segundo = criarStreamFalso();
    await ambiente.microfone.pedidos[1]?.resolver(segundo);
    gravador(1).emitirDados(Uint8Array.of(2));
    await usuario.click(botao("Parar gravação"));
    gravador(1).emitirParada();

    expect(faixasEncerradas(primeiro)).toBe(true);
    expect(faixasEncerradas(segundo)).toBe(true);
    expect(ambiente.urls.criadas).toHaveLength(2);
    expect(Array.from(ambiente.urls.ativas)).toEqual([ambiente.urls.criadas[1]?.url]);
  });

  it("desmontar com áudio pronto revoga a URL temporária", async () => {
    const usuario = userEvent.setup();
    const { unmount } = render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await gravarEPararComAudio(usuario);
    expect(ambiente.urls.ativas.size).toBe(1);

    unmount();

    expect(ambiente.urls.ativas.size).toBe(0);
  });

  it("não persiste a gravação em armazenamento do navegador", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await gravarEPararComAudio(usuario);

    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
  });
});

describe("RelatoPorAudio — StrictMode", () => {
  it("funciona com a dupla execução de efeitos e libera tudo ao desmontar", async () => {
    const usuario = userEvent.setup();
    const { unmount } = render(
      <StrictMode>
        <RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />
      </StrictMode>,
    );

    const stream = await gravarEPararComAudio(usuario);
    expect(botao("Cancelar transcrição")).toBeTruthy();
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(ambiente.urls.ativas.size).toBe(1);

    unmount();

    expect(faixasEncerradas(stream)).toBe(true);
    expect(ambiente.urls.ativas.size).toBe(0);
  });
});
