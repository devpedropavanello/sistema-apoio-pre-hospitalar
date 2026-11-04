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

export async function lerTextoLimitado(
  corpo: ReadableStream<Uint8Array> | null,
  limiteBytes: number,
): Promise<string> {
  if (corpo === null) {
    return "";
  }

  const leitor = corpo.getReader();
  const pedacos: Uint8Array[] = [];
  let total = 0;

  for (;;) {
    const { done, value } = await leitor.read();
    if (done) {
      break;
    }
    total += value.byteLength;
    if (total > limiteBytes) {
      await leitor.cancel().catch(() => undefined);
      throw new LimiteExcedidoError();
    }
    pedacos.push(value);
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
