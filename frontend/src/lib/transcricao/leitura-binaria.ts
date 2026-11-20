import { CorpoIlegivelError, LimiteExcedidoError } from "../ocorrencias/leitura-limitada";

export class LeituraInterrompidaError extends Error {
  constructor() {
    super("Leitura do corpo interrompida");
    this.name = "LeituraInterrompidaError";
  }
}

export async function lerBytesLimitados(
  corpo: ReadableStream<Uint8Array> | null,
  limiteBytes: number,
  sinal: AbortSignal,
): Promise<Uint8Array<ArrayBuffer>> {
  if (corpo === null) {
    return new Uint8Array(0);
  }

  const leitor = corpo.getReader();
  const interromper = () => {
    void leitor.cancel().catch(() => undefined);
  };
  sinal.addEventListener("abort", interromper, { once: true });
  const buffer = new Uint8Array(limiteBytes);
  let total = 0;

  try {
    for (;;) {
      const { done, value } = await leitor.read();
      if (sinal.aborted) {
        throw new LeituraInterrompidaError();
      }
      if (done) {
        break;
      }
      if (total + value.byteLength > limiteBytes) {
        await leitor.cancel().catch(() => undefined);
        throw new LimiteExcedidoError();
      }
      buffer.set(value, total);
      total += value.byteLength;
    }
  } catch (falha) {
    if (falha instanceof LimiteExcedidoError || falha instanceof LeituraInterrompidaError) {
      throw falha;
    }
    if (sinal.aborted) {
      throw new LeituraInterrompidaError();
    }
    throw new CorpoIlegivelError("Falha ao ler o corpo da requisição");
  } finally {
    sinal.removeEventListener("abort", interromper);
  }

  return buffer.subarray(0, total);
}
