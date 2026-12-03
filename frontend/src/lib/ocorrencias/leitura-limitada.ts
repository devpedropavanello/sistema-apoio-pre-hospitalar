export class CorpoIlegivelError extends Error {
  constructor(mensagem: string) {
    super(mensagem);
    this.name = "CorpoIlegivelError";
  }
}

export class LimiteExcedidoError extends CorpoIlegivelError {
  constructor() {
    super("Limite de tamanho do corpo excedido");
    this.name = "LimiteExcedidoError";
  }
}

export class TamanhoDivergenteError extends CorpoIlegivelError {
  constructor() {
    super("Tamanho do corpo diverge do declarado");
    this.name = "TamanhoDivergenteError";
  }
}

export class LeituraInterrompidaError extends Error {
  constructor() {
    super("Leitura do corpo interrompida");
    this.name = "LeituraInterrompidaError";
  }
}

export function encerrarLeitor(leitor: ReadableStreamDefaultReader<Uint8Array>, cancelar: boolean): void {
  if (cancelar) {
    void leitor.cancel().catch(() => undefined);
  }
  try {
    leitor.releaseLock();
  } catch {
    return;
  }
}

export async function lerTextoLimitado(
  corpo: ReadableStream<Uint8Array> | null,
  limiteBytes: number,
  sinal?: AbortSignal,
  tamanhoDeclarado?: number,
): Promise<string> {
  if (corpo === null) {
    if (tamanhoDeclarado !== undefined && tamanhoDeclarado !== 0) {
      throw new TamanhoDivergenteError();
    }
    return "";
  }
  if (sinal?.aborted) {
    throw new LeituraInterrompidaError();
  }

  const leitor = corpo.getReader();
  const pedacos: Uint8Array[] = [];
  let total = 0;
  let cancelar = false;

  let sinalizarInterrupcao: () => void = () => undefined;
  const interrupcao = new Promise<never>((_, rejeitar) => {
    sinalizarInterrupcao = () => rejeitar(new LeituraInterrompidaError());
  });
  interrupcao.catch(() => undefined);
  sinal?.addEventListener("abort", sinalizarInterrupcao, { once: true });

  try {
    for (;;) {
      const { done, value } = await (sinal === undefined ? leitor.read() : Promise.race([leitor.read(), interrupcao]));
      if (done) {
        break;
      }
      total += value.byteLength;
      if (total > limiteBytes) {
        cancelar = true;
        throw new LimiteExcedidoError();
      }
      if (tamanhoDeclarado !== undefined && total > tamanhoDeclarado) {
        cancelar = true;
        throw new TamanhoDivergenteError();
      }
      pedacos.push(value);
    }
    if (tamanhoDeclarado !== undefined && total !== tamanhoDeclarado) {
      throw new TamanhoDivergenteError();
    }
  } catch (falha) {
    if (falha instanceof LeituraInterrompidaError) {
      cancelar = true;
    }
    throw falha;
  } finally {
    sinal?.removeEventListener("abort", sinalizarInterrupcao);
    encerrarLeitor(leitor, cancelar);
  }

  const decodificador = new TextDecoder("utf-8", { fatal: true });
  try {
    let texto = "";
    for (const pedaco of pedacos) {
      texto += decodificador.decode(pedaco, { stream: true });
    }
    return texto + decodificador.decode();
  } catch {
    throw new CorpoIlegivelError("Corpo não é UTF-8 válido");
  }
}
