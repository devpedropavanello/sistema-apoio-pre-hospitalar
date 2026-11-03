/** O corpo foi recebido, mas não pode ser lido como texto UTF-8 dentro do limite. */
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

/**
 * Lê um corpo HTTP como texto UTF-8 interrompendo a leitura ao ultrapassar `limiteBytes`.
 * Falha com `LimiteExcedidoError` acima do limite e com `CorpoIlegivelError` para UTF-8 inválido.
 * Erros de rede e abortos do fetch/Request propagam-se sem alteração.
 */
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
