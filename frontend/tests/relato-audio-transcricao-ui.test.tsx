import { act, cleanup, fireEvent, render, renderHook, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { RelatoPorAudio } from "../src/features/ocorrencias/relato-por-audio/relato-por-audio";
import { useRelatoPorAudio } from "../src/features/ocorrencias/relato-por-audio/use-relato-por-audio";
import {
  GravadorFalso,
  criarStreamFalso,
  lerBytes,
  limparAmbienteDeAudio,
  prepararAmbienteDeAudio,
  type AmbienteDeAudio,
} from "./helpers/midia-falsa";
import { PROPRIEDADES_DO_RELATO } from "./helpers/propriedades-relato";

const WEBM = "audio/webm;codecs=opus";

type Envio = {
  init: RequestInit;
  responder: (resposta: Response) => Promise<void>;
};

const fetchMock = vi.fn<typeof fetch>();
let ambiente: AmbienteDeAudio;
let envios: Envio[];
let honrarAbort: boolean;
let erroDoConsole: ReturnType<typeof vi.spyOn>;

function json(status: number, corpo: unknown, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(corpo), {
    status,
    headers: { "Content-Type": "application/json", ...headers },
  });
}

function instalarFetchControlavel(): void {
  fetchMock.mockImplementation(
    (_url, init) =>
      new Promise<Response>((resolver, rejeitar) => {
        envios.push({
          init: init ?? {},
          responder: async (resposta) => {
            await act(async () => resolver(resposta));
          },
        });
        if (honrarAbort) {
          init?.signal?.addEventListener("abort", () => rejeitar(new DOMException("abortado", "AbortError")), {
            once: true,
          });
        }
      }),
  );
}

function grupo(): HTMLElement {
  return screen.getByRole("group", { name: /relato por áudio/i });
}

function botao(nome: string | RegExp): HTMLButtonElement {
  return within(grupo()).getByRole("button", { name: nome });
}

function talvezBotao(nome: string | RegExp): HTMLButtonElement | null {
  return within(grupo()).queryByRole("button", { name: nome });
}

function status(): string {
  return grupo().querySelector('[aria-live="polite"]')?.textContent ?? "";
}

function gravador(indice = 0): GravadorFalso {
  const instancia = GravadorFalso.instancias[indice];
  if (instancia === undefined) throw new Error("gravador ausente");
  return instancia;
}

function envio(indice = 0): Envio {
  const encontrado = envios[indice];
  if (encontrado === undefined) throw new Error(`envio ${indice} ausente`);
  return encontrado;
}

async function chegarAoAudioPronto(
  usuario: ReturnType<typeof userEvent.setup>,
  bytes: Uint8Array = Uint8Array.of(10, 20, 30),
): Promise<void> {
  await usuario.click(botao("Gravar relato por áudio"));
  await ambiente.microfone.pedidos.at(-1)?.resolver(criarStreamFalso());
  const ativo = GravadorFalso.instancias.at(-1) as GravadorFalso;
  ativo.emitirDados(bytes);
  await usuario.click(botao("Parar gravação"));
  ativo.emitirParada();
}

async function transcreverComResposta(usuario: ReturnType<typeof userEvent.setup>, resposta: Response): Promise<void> {
  await chegarAoAudioPronto(usuario);
  await usuario.click(botao("Transcrever áudio"));
  await envio().responder(resposta);
}

beforeEach(() => {
  ambiente = prepararAmbienteDeAudio(WEBM);
  envios = [];
  honrarAbort = true;
  fetchMock.mockReset();
  instalarFetchControlavel();
  vi.stubGlobal("fetch", fetchMock);
  erroDoConsole = vi.spyOn(console, "error").mockImplementation(() => undefined);
});

afterEach(() => {
  cleanup();
  expect(erroDoConsole).not.toHaveBeenCalled();
  erroDoConsole.mockRestore();
  limparAmbienteDeAudio();
  vi.useRealTimers();
});

describe("RelatoPorAudio — envio ao BFF", () => {
  it("não envia nada ao concluir a gravação: o envio depende de ação explícita", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await chegarAoAudioPronto(usuario);

    expect(fetchMock).not.toHaveBeenCalled();
    expect(botao("Transcrever áudio").disabled).toBe(false);
  });

  it("envia os bytes originais do Blob com o Content-Type gravado e indica andamento com opção de cancelar", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await chegarAoAudioPronto(usuario, Uint8Array.of(10, 20, 30));

    await usuario.click(botao("Transcrever áudio"));

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0] ?? [];
    expect(url).toBe("/api/v1/transcricoes");
    expect(init?.headers).toEqual({ "Content-Type": WEBM });
    expect(init?.body).toBe(ambiente.urls.criadas[0]?.blob);
    expect(Array.from(await lerBytes(init?.body as Blob))).toEqual([10, 20, 30]);
    expect(status()).toMatch(/transcrevendo/i);
    expect(grupo().getAttribute("aria-busy")).toBe("true");
    expect(talvezBotao("Transcrever áudio")).toBeNull();
    expect(document.activeElement).toBe(botao("Cancelar transcrição"));
  });

  it("bloqueia o duplo envio", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await chegarAoAudioPronto(usuario);

    await usuario.dblClick(botao("Transcrever áudio"));

    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("conclui com HTTP 200 válido exibindo o texto para revisão, sem aplicá-lo, e impede reenvio do mesmo áudio", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await transcreverComResposta(usuario, json(200, { texto: "Texto sintético transcrito." }));

    const revisao = within(grupo()).getByLabelText(/texto transcrito/i) as HTMLTextAreaElement;
    expect(status()).toMatch(/transcrição concluída/i);
    expect(status()).toMatch(/nada foi alterado na descrição/i);
    expect(revisao.value).toBe("Texto sintético transcrito.");
    expect(talvezBotao("Transcrever áudio")).toBeNull();
    expect(document.activeElement).toBe(revisao);
    expect(ambiente.urls.ativas.size).toBe(1);
  });

  it("mantém o texto transcrito apenas em memória, sem alterá-lo, para a etapa seguinte", async () => {
    const { result } = renderHook(() => useRelatoPorAudio());
    await act(async () => {
      void result.current.iniciar();
    });
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    gravador().emitirDados(5);
    act(() => result.current.parar());
    gravador().emitirParada();

    await act(async () => {
      void result.current.transcrever();
    });
    await envio().responder(json(200, { texto: "  linha 1\nlinha 2  " }));

    expect(result.current.estado).toMatchObject({ situacao: "transcrito", texto: "  linha 1\nlinha 2  " });
    expect(window.localStorage.length).toBe(0);
    expect(window.sessionStorage.length).toBe(0);
  });

  it("descarta o texto transcrito ao gravar novamente", async () => {
    const { result } = renderHook(() => useRelatoPorAudio());
    await act(async () => {
      void result.current.iniciar();
    });
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    gravador().emitirDados(5);
    act(() => result.current.parar());
    gravador().emitirParada();
    await act(async () => {
      void result.current.transcrever();
    });
    await envio().responder(json(200, { texto: "antigo" }));

    await act(async () => {
      void result.current.iniciar();
    });

    expect(result.current.estado).toEqual({ situacao: "solicitando-permissao" });
    expect(JSON.stringify(result.current.estado)).not.toContain("antigo");
  });
});

describe("RelatoPorAudio — cancelamento, operações obsoletas e desmontagem", () => {
  it("cancelar a transcrição aborta o fetch, preserva a gravação e informa que o serviço pode ter processado", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await chegarAoAudioPronto(usuario);
    await usuario.click(botao("Transcrever áudio"));

    await usuario.click(botao("Cancelar transcrição"));

    expect(envio().init.signal?.aborted).toBe(true);
    expect(status()).toMatch(/cancelada neste dispositivo/i);
    expect(status()).toMatch(/pode já ter recebido ou processado/i);
    expect(botao("Transcrever áudio").disabled).toBe(false);
    expect(grupo().querySelector("audio")).not.toBeNull();
    expect(ambiente.urls.ativas.size).toBe(1);
  });

  it("ignora a resposta tardia de uma transcrição cancelada", async () => {
    honrarAbort = false;
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await chegarAoAudioPronto(usuario);
    await usuario.click(botao("Transcrever áudio"));
    await usuario.click(botao("Cancelar transcrição"));

    await envio().responder(json(200, { texto: "resposta tardia" }));

    expect(status()).not.toMatch(/transcrição concluída/i);
    expect(botao("Transcrever áudio")).toBeTruthy();
  });

  it("resposta antiga não substitui o resultado de uma operação mais recente", async () => {
    honrarAbort = false;
    const { result } = renderHook(() => useRelatoPorAudio());
    await act(async () => {
      void result.current.iniciar();
    });
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    gravador().emitirDados(5);
    act(() => result.current.parar());
    gravador().emitirParada();

    await act(async () => {
      void result.current.transcrever();
    });
    act(() => result.current.cancelarTranscricao());
    await act(async () => {
      void result.current.transcrever();
    });
    expect(envios).toHaveLength(2);

    await envio(0).responder(json(200, { texto: "antigo" }));
    expect(result.current.estado.situacao).toBe("transcrevendo");
    await envio(1).responder(json(200, { texto: "novo" }));

    expect(result.current.estado).toMatchObject({ situacao: "transcrito", texto: "novo" });
  });

  it("resposta de erro antiga também não sobrescreve o resultado mais recente", async () => {
    honrarAbort = false;
    const { result } = renderHook(() => useRelatoPorAudio());
    await act(async () => {
      void result.current.iniciar();
    });
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    gravador().emitirDados(5);
    act(() => result.current.parar());
    gravador().emitirParada();
    await act(async () => {
      void result.current.transcrever();
    });
    act(() => result.current.cancelarTranscricao());
    await act(async () => {
      void result.current.transcrever();
    });

    await envio(1).responder(json(200, { texto: "novo" }));
    await envio(0).responder(json(503, { codigo: "TRANSCRICAO_INDISPONIVEL" }));

    expect(result.current.estado).toMatchObject({ situacao: "transcrito", texto: "novo" });
  });

  it("desmontar durante a transcrição aborta o fetch, revoga a URL e ignora a resposta tardia", async () => {
    honrarAbort = false;
    const usuario = userEvent.setup();
    const { unmount } = render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await chegarAoAudioPronto(usuario);
    await usuario.click(botao("Transcrever áudio"));

    unmount();

    expect(envio().init.signal?.aborted).toBe(true);
    expect(ambiente.urls.ativas.size).toBe(0);
    await envio().responder(json(200, { texto: "tardio" }));
  });

  it("aplica o prazo local de 35 s: aborta, informa o tempo esgotado e não repete o POST", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await chegarAoAudioPronto(usuario);
    vi.useFakeTimers();
    fireEvent.click(botao("Transcrever áudio"));

    await act(async () => {
      vi.advanceTimersByTime(34_900);
    });
    expect(envio().init.signal?.aborted).toBe(false);
    expect(status()).toMatch(/transcrevendo/i);

    await act(async () => {
      vi.advanceTimersByTime(100);
    });
    expect(envio().init.signal?.aborted).toBe(true);
    expect(status()).toMatch(/demorou mais que o esperado/i);
    expect(status()).toMatch(/pode ter processado/i);

    await act(async () => {
      vi.advanceTimersByTime(300_000);
    });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("cancelar a transcrição elimina o prazo: o tempo seguinte não produz erro de tempo esgotado", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await chegarAoAudioPronto(usuario);
    vi.useFakeTimers();
    fireEvent.click(botao("Transcrever áudio"));

    fireEvent.click(botao("Cancelar transcrição"));
    await act(async () => {
      vi.advanceTimersByTime(120_000);
    });

    expect(status()).toMatch(/cancelada neste dispositivo/i);
    expect(status()).not.toMatch(/demorou mais que o esperado/i);
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});

describe("RelatoPorAudio — erros do BFF", () => {
  it.each([
    [400, { codigo: "VAZIO" }, {}, /não conseguiu ler o áudio/i, false],
    [403, { codigo: "ORIGEM_NAO_PERMITIDA" }, {}, /não foi aceita pelo serviço de transcrição/i, false],
    [408, { codigo: "ENVIO_EXPIRADO" }, {}, /envio do áudio não terminou a tempo/i, true],
    [413, { codigo: "TAMANHO_EXCEDIDO" }, {}, /ultrapassa o tamanho máximo de 2 MiB/i, false],
    [415, { codigo: "FORMATO_NAO_ACEITO" }, {}, /formato do áudio não é aceito/i, false],
    [422, { codigo: "TRANSCRICAO_INUTILIZAVEL" }, {}, /texto utilizável/i, false],
    [429, { codigo: "CONCORRENCIA_EXCEDIDA" }, {}, /transcrições demais em andamento/i, true],
    [429, { codigo: "QUOTA_EXCEDIDA" }, { "Retry-After": "30" }, /limite de transcrições foi atingido/i, true],
    [429, { codigo: "LIMITE_EXCEDIDO" }, {}, /limite de uso/i, true],
    [499, { codigo: "REQUISICAO_CANCELADA" }, {}, /solicitação foi cancelada/i, true],
    [502, { codigo: "FALHA_DE_COMUNICACAO" }, {}, /não foi possível obter a resposta/i, true],
    [502, { codigo: "RESPOSTA_INVALIDA" }, {}, /não foi possível obter a resposta/i, true],
    [503, { codigo: "TRANSCRICAO_INDISPONIVEL" }, {}, /indisponível ou não está habilitado/i, true],
    [503, { codigo: "SERVICO_NAO_CONFIGURADO" }, {}, /indisponível ou não está habilitado/i, true],
    [504, { codigo: "TEMPO_ESGOTADO" }, {}, /não respondeu a tempo/i, true],
    [401, { title: "Unauthorized" }, {}, /respondeu de forma inesperada/i, true],
    [500, { detail: "NullPointerException em Servico.java" }, {}, /respondeu de forma inesperada/i, true],
  ])(
    "HTTP %i %j: mensagem pública, sem retry automático e gravação preservada",
    async (statusHttp, corpo, headers, mensagem, podeTentar) => {
      const usuario = userEvent.setup();
      render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

      await transcreverComResposta(usuario, json(statusHttp, corpo, headers));

      expect(status()).toMatch(mensagem);
      expect(status()).not.toMatch(/NullPointer|Servico\.java|Unauthorized|autentica|sessão|login|stack/i);
      expect(status()).not.toMatch(/diagn/i);
      expect(talvezBotao("Tentar transcrever novamente") !== null).toBe(podeTentar);
      expect(botao("Gravar novamente")).toBeTruthy();
      expect(grupo().querySelector("audio")).not.toBeNull();
      await new Promise((resolver) => setTimeout(resolver, 30));
      expect(fetchMock).toHaveBeenCalledTimes(1);
    },
  );

  it("apresenta o Retry-After como orientação, sem garantia de disponibilidade", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await transcreverComResposta(usuario, json(429, { codigo: "QUOTA_EXCEDIDA" }, { "Retry-After": "120" }));

    expect(status()).toMatch(/aguarde cerca de 2 minutos/i);
    expect(status()).toMatch(/orientação.*não garante/i);
  });

  it("não menciona espera quando o Retry-After é inválido", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await transcreverComResposta(usuario, json(429, { codigo: "QUOTA_EXCEDIDA" }, { "Retry-After": "amanhã" }));

    expect(status()).not.toMatch(/aguarde/i);
  });

  it("trata resposta 200 sem texto válido como resposta inesperada", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);

    await transcreverComResposta(usuario, json(200, { texto: "   " }));

    expect(status()).toMatch(/respondeu de forma inesperada/i);
    expect(status()).not.toMatch(/transcrição concluída/i);
  });

  it("trata falha de rede sem repetir o envio", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await chegarAoAudioPronto(usuario);
    fetchMock.mockReset();
    fetchMock.mockRejectedValue(new TypeError("Failed to fetch"));

    await usuario.click(botao("Transcrever áudio"));

    expect(status()).toMatch(/falha de conexão/i);
    await new Promise((resolver) => setTimeout(resolver, 30));
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(botao("Tentar transcrever novamente")).toBeTruthy();
  });

  it("permite nova tentativa somente por ação explícita, enviando de novo o mesmo áudio", async () => {
    const usuario = userEvent.setup();
    render(<RelatoPorAudio {...PROPRIEDADES_DO_RELATO} />);
    await transcreverComResposta(usuario, json(503, { codigo: "TRANSCRICAO_INDISPONIVEL" }));

    await usuario.click(botao("Tentar transcrever novamente"));

    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(envio(1).init.body).toBe(envio(0).init.body);
    await envio(1).responder(json(200, { texto: "agora foi" }));
    expect(status()).toMatch(/transcrição concluída/i);
  });

  it("ignora chamadas concorrentes de transcrição feitas antes de uma nova renderização", async () => {
    const { result } = renderHook(() => useRelatoPorAudio());
    await act(async () => {
      void result.current.iniciar();
    });
    await ambiente.microfone.pedidos[0]?.resolver(criarStreamFalso());
    gravador().emitirDados(5);
    act(() => result.current.parar());
    gravador().emitirParada();
    expect(result.current.estado.situacao).toBe("audio-pronto");

    await act(async () => {
      void result.current.transcrever();
      void result.current.transcrever();
    });

    expect(fetchMock).toHaveBeenCalledTimes(1);
  });
});
