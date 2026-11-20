import { act } from "@testing-library/react";
import { vi } from "vitest";

export class FaixaFalsa {
  readyState: "live" | "ended" = "live";
  readonly parar = vi.fn(() => {
    this.readyState = "ended";
  });

  stop(): void {
    this.parar();
  }
}

export type StreamFalso = MediaStream & { faixas: FaixaFalsa[] };

export function criarStreamFalso(quantidadeDeFaixas = 2): StreamFalso {
  const faixas = Array.from({ length: quantidadeDeFaixas }, () => new FaixaFalsa());
  return { faixas, getTracks: () => faixas, getAudioTracks: () => faixas } as unknown as StreamFalso;
}

export class GravadorFalso {
  static instancias: GravadorFalso[] = [];
  static tiposSuportados = new Set<string>();
  static mimeTypeEfetivo: string | undefined;
  static falharNoConstrutor: Error | undefined;

  static isTypeSupported(tipo: string): boolean {
    return GravadorFalso.tiposSuportados.has(tipo);
  }

  static reiniciar(): void {
    GravadorFalso.instancias = [];
    GravadorFalso.tiposSuportados = new Set();
    GravadorFalso.mimeTypeEfetivo = undefined;
    GravadorFalso.falharNoConstrutor = undefined;
  }

  state: "inactive" | "recording" = "inactive";
  mimeType: string;
  ondataavailable: ((evento: { data: Blob }) => void) | null = null;
  onstop: (() => void) | null = null;
  onerror: ((evento: unknown) => void) | null = null;
  readonly chamadasDeStart: Array<number | undefined> = [];
  chamadasDeStop = 0;
  readonly opcoes: { mimeType?: string; audioBitsPerSecond?: number } | undefined;

  constructor(
    readonly stream: StreamFalso,
    opcoes?: { mimeType?: string; audioBitsPerSecond?: number },
  ) {
    if (GravadorFalso.falharNoConstrutor !== undefined) {
      throw GravadorFalso.falharNoConstrutor;
    }
    this.opcoes = opcoes;
    this.mimeType = GravadorFalso.mimeTypeEfetivo ?? opcoes?.mimeType ?? "";
    GravadorFalso.instancias.push(this);
  }

  start(intervalo?: number): void {
    this.state = "recording";
    this.chamadasDeStart.push(intervalo);
  }

  stop(): void {
    if (this.state === "inactive") {
      throw new DOMException("O gravador está inativo.", "InvalidStateError");
    }
    this.state = "inactive";
    this.chamadasDeStop += 1;
  }

  emitirDados(bytes: Uint8Array | number): void {
    const conteudo = typeof bytes === "number" ? new Uint8Array(bytes).fill(7) : bytes;
    const manipulador = this.ondataavailable;
    if (manipulador !== null) {
      act(() => manipulador({ data: new Blob([conteudo as BlobPart]) }));
    }
  }

  emitirParada(): void {
    const manipulador = this.onstop;
    if (manipulador !== null) {
      act(() => manipulador());
    }
  }

  emitirErro(): void {
    const manipulador = this.onerror;
    if (manipulador !== null) {
      act(() => manipulador({ error: new DOMException("falha", "UnknownError") }));
    }
  }

  finalizarComDados(bytes: Uint8Array | number): void {
    this.emitirDados(bytes);
    this.emitirParada();
  }
}

export type PedidoDeMicrofone = {
  resolver: (stream: StreamFalso) => Promise<void>;
  rejeitar: (nome: string) => Promise<void>;
};

export type MicrofoneFalso = {
  pedidos: PedidoDeMicrofone[];
  getUserMedia: ReturnType<typeof vi.fn>;
};

export function instalarMicrofone(): MicrofoneFalso {
  const pedidos: PedidoDeMicrofone[] = [];
  const getUserMedia = vi.fn(
    () =>
      new Promise<MediaStream>((resolver, rejeitar) => {
        pedidos.push({
          resolver: async (stream) => {
            await act(async () => resolver(stream));
          },
          rejeitar: async (nome) => {
            await act(async () => rejeitar(new DOMException("recusado", nome)));
          },
        });
      }),
  );
  Object.defineProperty(navigator, "mediaDevices", { value: { getUserMedia }, configurable: true });
  return { pedidos, getUserMedia };
}

export function removerMicrofone(): void {
  Object.defineProperty(navigator, "mediaDevices", { value: undefined, configurable: true });
}

export function instalarGravador(...tipos: string[]): void {
  GravadorFalso.reiniciar();
  GravadorFalso.tiposSuportados = new Set(tipos);
  vi.stubGlobal("MediaRecorder", GravadorFalso);
}

export type RegistroDeUrls = {
  ativas: Set<string>;
  criadas: Array<{ url: string; blob: Blob }>;
};

export function instalarUrlsDeObjeto(): RegistroDeUrls {
  const registro: RegistroDeUrls = { ativas: new Set(), criadas: [] };
  let contador = 0;
  Object.defineProperty(URL, "createObjectURL", {
    configurable: true,
    writable: true,
    value: (objeto: Blob) => {
      contador += 1;
      const url = `blob:audio-falso-${contador}`;
      registro.ativas.add(url);
      registro.criadas.push({ url, blob: objeto });
      return url;
    },
  });
  Object.defineProperty(URL, "revokeObjectURL", {
    configurable: true,
    writable: true,
    value: (url: string) => {
      registro.ativas.delete(url);
    },
  });
  return registro;
}

export function definirContextoSeguro(valor: boolean | undefined): void {
  Object.defineProperty(window, "isSecureContext", { value: valor, configurable: true });
}

export async function lerBytes(blob: Blob): Promise<Uint8Array> {
  return new Uint8Array(await blob.arrayBuffer());
}

export type AmbienteDeAudio = {
  microfone: MicrofoneFalso;
  urls: RegistroDeUrls;
};

export function prepararAmbienteDeAudio(...tipos: string[]): AmbienteDeAudio {
  definirContextoSeguro(true);
  instalarGravador(...(tipos.length > 0 ? tipos : ["audio/webm;codecs=opus"]));
  return { microfone: instalarMicrofone(), urls: instalarUrlsDeObjeto() };
}

export function limparAmbienteDeAudio(): void {
  vi.unstubAllGlobals();
  definirContextoSeguro(undefined);
  removerMicrofone();
  GravadorFalso.reiniciar();
}
