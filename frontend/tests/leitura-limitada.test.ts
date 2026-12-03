import { describe, expect, it } from "vitest";

import {
  CorpoIlegivelError,
  LeituraInterrompidaError,
  LimiteExcedidoError,
  TamanhoDivergenteError,
  lerTextoLimitado,
} from "../src/lib/ocorrencias/leitura-limitada";

const codificador = new TextEncoder();

function streamDe(pedacos: Uint8Array[], aoCancelar: () => Promise<void> = async () => undefined) {
  const restantes = [...pedacos];
  let cancelado = false;
  const stream = new ReadableStream<Uint8Array>(
    {
      pull(controlador) {
        const proximo = restantes.shift();
        if (proximo === undefined) {
          controlador.close();
        } else {
          controlador.enqueue(proximo);
        }
      },
      cancel() {
        cancelado = true;
        return aoCancelar();
      },
    },
    { highWaterMark: 0 },
  );
  return { stream, cancelado: () => cancelado };
}

function streamPendente(aoCancelar: () => Promise<void> = async () => undefined) {
  let cancelado = false;
  const stream = new ReadableStream<Uint8Array>(
    {
      pull: () => new Promise<void>(() => undefined),
      cancel() {
        cancelado = true;
        return aoCancelar();
      },
    },
    { highWaterMark: 0 },
  );
  return { stream, cancelado: () => cancelado };
}

async function microtarefas(): Promise<void> {
  for (let i = 0; i < 10; i++) {
    await Promise.resolve();
  }
}

describe("lerTextoLimitado: liberação do leitor", () => {
  it("devolve o texto e libera o leitor após o sucesso", async () => {
    const { stream } = streamDe([codificador.encode('{"a":'), codificador.encode("1}")]);

    await expect(lerTextoLimitado(stream, 64)).resolves.toBe('{"a":1}');
    expect(stream.locked).toBe(false);
  });

  it("libera o leitor depois de UTF-8 inválido", async () => {
    const { stream } = streamDe([new Uint8Array([0xff, 0xfe])]);

    await expect(lerTextoLimitado(stream, 64)).rejects.toBeInstanceOf(CorpoIlegivelError);
    expect(stream.locked).toBe(false);
  });

  it.each([
    ["sem sinal", undefined],
    ["com sinal", new AbortController().signal],
  ])("cancela e libera o leitor ao exceder o limite (%s)", async (_nome, sinal) => {
    const { stream, cancelado } = streamDe([codificador.encode("12345"), codificador.encode("6")]);

    await expect(lerTextoLimitado(stream, 5, sinal)).rejects.toBeInstanceOf(LimiteExcedidoError);
    expect(cancelado()).toBe(true);
    expect(stream.locked).toBe(false);
  });

  it("não aguarda indefinidamente um cancelamento que não termina ao exceder o limite sem sinal", async () => {
    const { stream, cancelado } = streamDe(
      [codificador.encode("123456")],
      () => new Promise<void>(() => undefined),
    );

    await expect(lerTextoLimitado(stream, 5)).rejects.toBeInstanceOf(LimiteExcedidoError);
    expect(cancelado()).toBe(true);
    expect(stream.locked).toBe(false);
  });

  it("tolera a rejeição do cancelamento ao exceder o limite", async () => {
    const { stream } = streamDe([codificador.encode("123456")], () => Promise.reject(new Error("falha sintética")));

    await expect(lerTextoLimitado(stream, 5)).rejects.toBeInstanceOf(LimiteExcedidoError);
    await microtarefas();
    expect(stream.locked).toBe(false);
  });

  it("cancela e libera o leitor quando o sinal é acionado durante a leitura, sem esperar o cancelamento", async () => {
    const controlador = new AbortController();
    const { stream, cancelado } = streamPendente(() => new Promise<void>(() => undefined));

    const leitura = lerTextoLimitado(stream, 64, controlador.signal);
    leitura.catch(() => undefined);
    await microtarefas();
    controlador.abort();

    await expect(leitura).rejects.toBeInstanceOf(LeituraInterrompidaError);
    expect(cancelado()).toBe(true);
    expect(stream.locked).toBe(false);
  });

  it("remove o listener do sinal em todos os desfechos", async () => {
    const controlador = new AbortController();
    const adicionados: unknown[] = [];
    const removidos: unknown[] = [];
    const original = controlador.signal;
    const adicionar = original.addEventListener.bind(original);
    const remover = original.removeEventListener.bind(original);
    original.addEventListener = ((tipo: string, ouvinte: EventListenerOrEventListenerObject, opcoes?: unknown) => {
      adicionados.push(ouvinte);
      adicionar(tipo, ouvinte, opcoes as AddEventListenerOptions);
    }) as typeof original.addEventListener;
    original.removeEventListener = ((tipo: string, ouvinte: EventListenerOrEventListenerObject, opcoes?: unknown) => {
      removidos.push(ouvinte);
      remover(tipo, ouvinte, opcoes as EventListenerOptions);
    }) as typeof original.removeEventListener;

    await lerTextoLimitado(streamDe([codificador.encode("{}")]).stream, 64, original);

    expect(adicionados.length).toBeGreaterThan(0);
    expect(removidos).toEqual(expect.arrayContaining(adicionados));
  });
});

describe("lerTextoLimitado: consistência com o tamanho declarado", () => {
  it("aceita o corpo cujo tamanho coincide com o declarado e conta bytes, não caracteres", async () => {
    const texto = '{"a":"ação"}';
    const bytes = codificador.encode(texto);
    const { stream } = streamDe([bytes]);

    await expect(lerTextoLimitado(stream, 64, undefined, bytes.byteLength)).resolves.toBe(texto);
    expect(stream.locked).toBe(false);
  });

  it("rejeita o corpo menor que o declarado e libera o leitor", async () => {
    const { stream } = streamDe([codificador.encode("12345")]);

    await expect(lerTextoLimitado(stream, 64, undefined, 6)).rejects.toBeInstanceOf(TamanhoDivergenteError);
    expect(stream.locked).toBe(false);
  });

  it("rejeita o corpo maior que o declarado assim que o excedente aparece, cancelando o restante", async () => {
    const { stream, cancelado } = streamDe([codificador.encode("1234"), codificador.encode("5678"), codificador.encode("90")]);

    await expect(lerTextoLimitado(stream, 64, undefined, 4)).rejects.toBeInstanceOf(TamanhoDivergenteError);
    expect(cancelado()).toBe(true);
    expect(stream.locked).toBe(false);
  });

  it("mantém o erro de limite excedido quando o corpo supera o limite e o declarado", async () => {
    const { stream } = streamDe([codificador.encode("1234567")]);

    await expect(lerTextoLimitado(stream, 5, undefined, 3)).rejects.toBeInstanceOf(LimiteExcedidoError);
  });

  it("não exige tamanho quando o cabeçalho está ausente", async () => {
    const { stream } = streamDe([codificador.encode("12345")]);

    await expect(lerTextoLimitado(stream, 64)).resolves.toBe("12345");
  });

  it("aceita exatamente o limite e rejeita o limite mais um byte", async () => {
    await expect(lerTextoLimitado(streamDe([new Uint8Array(8).fill(0x20)]).stream, 8, undefined, 8)).resolves.toBe(" ".repeat(8));
    await expect(lerTextoLimitado(streamDe([new Uint8Array(9).fill(0x20)]).stream, 8, undefined, 9)).rejects.toBeInstanceOf(
      LimiteExcedidoError,
    );
  });
});
