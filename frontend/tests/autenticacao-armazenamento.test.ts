import { inspect } from "node:util";

import { describe, expect, it } from "vitest";

import {
  ArmazenamentoEmMemoria,
  CapacidadeEsgotadaError,
  gerarIdentificadorOpaco,
  hashIdentificador,
} from "../src/lib/autenticacao/armazenamento";

const MINUTO = 60_000;

function relogioControlado(inicio = 1_000_000) {
  let agora = inicio;
  return {
    relogio: () => agora,
    avancar: (ms: number) => {
      agora += ms;
    },
  };
}

function armazenamentoDeSessoes(capacidade = 100) {
  const tempo = relogioControlado();
  const armazenamento = new ArmazenamentoEmMemoria<{ nome: string }>({
    capacidade,
    inatividadeMs: 15 * MINUTO,
    absolutoMs: 60 * MINUTO,
    relogio: tempo.relogio,
  });
  return { armazenamento, tempo };
}

function armazenamentoDeTransacoes(capacidade = 100) {
  const tempo = relogioControlado();
  const armazenamento = new ArmazenamentoEmMemoria<{ nome: string }>({
    capacidade,
    absolutoMs: 5 * MINUTO,
    relogio: tempo.relogio,
  });
  return { armazenamento, tempo };
}

describe("identificadores opacos", () => {
  it("têm 256 bits de entropia codificados em base64url", () => {
    const identificador = gerarIdentificadorOpaco();

    expect(identificador).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(Buffer.from(identificador, "base64url")).toHaveLength(32);
  });

  it("não se repetem", () => {
    const identificadores = new Set(Array.from({ length: 2000 }, () => gerarIdentificadorOpaco()));

    expect(identificadores.size).toBe(2000);
  });

  it("geram um hash SHA-256 hexadecimal determinístico e diferente do identificador", () => {
    const identificador = gerarIdentificadorOpaco();
    const hash = hashIdentificador(identificador);

    expect(hash).toMatch(/^[0-9a-f]{64}$/);
    expect(hash).toBe(hashIdentificador(identificador));
    expect(hash).not.toBe(identificador);
  });
});

describe("armazenamento em memória", () => {
  it("devolve o valor associado ao identificador gerado", () => {
    const { armazenamento } = armazenamentoDeSessoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    expect(identificador).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(armazenamento.obter(identificador)).toEqual({ nome: "a" });
  });

  it("não localiza registros pelo hash do identificador nem por identificadores malformados", () => {
    const { armazenamento } = armazenamentoDeSessoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    expect(armazenamento.obter(hashIdentificador(identificador))).toBeUndefined();
    expect(armazenamento.obter("")).toBeUndefined();
    expect(armazenamento.obter("curto")).toBeUndefined();
    expect(armazenamento.obter(`${identificador}x`)).toBeUndefined();
    expect(armazenamento.obter(undefined as unknown as string)).toBeUndefined();
  });

  it("não expõe identificadores nem valores ao serializar ou inspecionar a instância", () => {
    const { armazenamento } = armazenamentoDeSessoes();
    const identificador = armazenamento.inserir({ nome: "valor-confidencial" });
    const hash = hashIdentificador(identificador);

    for (const texto of [JSON.stringify(armazenamento), inspect(armazenamento, { depth: 10, showHidden: true })]) {
      expect(texto).not.toContain(identificador);
      expect(texto).not.toContain(hash);
      expect(texto).not.toContain("valor-confidencial");
    }
  });

  it("não registra nada no console durante as operações", () => {
    const { armazenamento } = armazenamentoDeSessoes(1);
    const original = { log: console.log, warn: console.warn, error: console.error, info: console.info };
    const chamadas: unknown[][] = [];
    console.log = console.warn = console.error = console.info = (...argumentos: unknown[]) => {
      chamadas.push(argumentos);
    };
    try {
      const identificador = armazenamento.inserir({ nome: "a" });
      armazenamento.obter(identificador);
      expect(() => armazenamento.inserir({ nome: "b" })).toThrow(CapacidadeEsgotadaError);
      armazenamento.invalidar(identificador);
    } finally {
      Object.assign(console, original);
    }

    expect(chamadas).toEqual([]);
  });
});

describe("expiração de sessões", () => {
  it("expira após 15 minutos de inatividade", () => {
    const { armazenamento, tempo } = armazenamentoDeSessoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    tempo.avancar(15 * MINUTO - 1);
    expect(armazenamento.obter(identificador)).toBeDefined();

    tempo.avancar(15 * MINUTO);
    expect(armazenamento.obter(identificador)).toBeUndefined();
  });

  it("renova o prazo de inatividade a cada acesso", () => {
    const { armazenamento, tempo } = armazenamentoDeSessoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    for (let i = 0; i < 3; i++) {
      tempo.avancar(10 * MINUTO);
      expect(armazenamento.obter(identificador)).toBeDefined();
    }
  });

  it("expira no limite exato de inatividade", () => {
    const { armazenamento, tempo } = armazenamentoDeSessoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    tempo.avancar(15 * MINUTO);

    expect(armazenamento.obter(identificador)).toBeUndefined();
  });

  it("expira por prazo absoluto de 60 minutos mesmo com acessos contínuos", () => {
    const { armazenamento, tempo } = armazenamentoDeSessoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    for (let i = 0; i < 5; i++) {
      tempo.avancar(10 * MINUTO);
      expect(armazenamento.obter(identificador)).toBeDefined();
    }
    tempo.avancar(10 * MINUTO - 1);
    expect(armazenamento.obter(identificador)).toBeDefined();

    tempo.avancar(1);
    expect(armazenamento.obter(identificador)).toBeUndefined();
  });

  it("não ressuscita um registro expirado quando o relógio é mantido", () => {
    const { armazenamento, tempo } = armazenamentoDeSessoes();
    const identificador = armazenamento.inserir({ nome: "a" });
    tempo.avancar(16 * MINUTO);
    armazenamento.obter(identificador);

    expect(armazenamento.obter(identificador)).toBeUndefined();
    expect(armazenamento.tamanho()).toBe(0);
  });
});

describe("expiração de transações", () => {
  it("expira após 5 minutos e o acesso não estende o prazo", () => {
    const { armazenamento, tempo } = armazenamentoDeTransacoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    tempo.avancar(4 * MINUTO);
    expect(armazenamento.obter(identificador)).toBeDefined();

    tempo.avancar(MINUTO);
    expect(armazenamento.obter(identificador)).toBeUndefined();
  });

  it("não consome transações expiradas", () => {
    const { armazenamento, tempo } = armazenamentoDeTransacoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    tempo.avancar(5 * MINUTO);

    expect(armazenamento.consumir(identificador)).toBeUndefined();
  });
});

describe("capacidade", () => {
  it("rejeita novos registros ao atingir o limite com mensagem sanitizada", () => {
    const { armazenamento } = armazenamentoDeSessoes(100);
    for (let i = 0; i < 100; i++) {
      armazenamento.inserir({ nome: `s${i}` });
    }

    let erro: unknown;
    try {
      armazenamento.inserir({ nome: "excedente" });
    } catch (falha) {
      erro = falha;
    }

    expect(erro).toBeInstanceOf(CapacidadeEsgotadaError);
    expect((erro as Error).message).toBe("A capacidade de armazenamento foi esgotada.");
    expect(armazenamento.tamanho()).toBe(100);
  });

  it("libera espaço ao descartar registros expirados", () => {
    const { armazenamento, tempo } = armazenamentoDeSessoes(2);
    armazenamento.inserir({ nome: "a" });
    armazenamento.inserir({ nome: "b" });

    tempo.avancar(15 * MINUTO);

    expect(() => armazenamento.inserir({ nome: "c" })).not.toThrow();
    expect(armazenamento.tamanho()).toBe(1);
  });

  it("libera espaço ao invalidar ou consumir", () => {
    const { armazenamento } = armazenamentoDeSessoes(2);
    const a = armazenamento.inserir({ nome: "a" });
    const b = armazenamento.inserir({ nome: "b" });

    armazenamento.invalidar(a);
    armazenamento.consumir(b);

    expect(armazenamento.tamanho()).toBe(0);
    expect(() => armazenamento.inserir({ nome: "c" })).not.toThrow();
  });
});

describe("consumo e invalidação", () => {
  it("consome o registro uma única vez", () => {
    const { armazenamento } = armazenamentoDeTransacoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    expect(armazenamento.consumir(identificador)).toEqual({ nome: "a" });
    expect(armazenamento.consumir(identificador)).toBeUndefined();
    expect(armazenamento.obter(identificador)).toBeUndefined();
  });

  it("entrega o registro a apenas um dos consumidores concorrentes", async () => {
    const { armazenamento } = armazenamentoDeTransacoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    const resultados = await Promise.all(
      Array.from({ length: 20 }, () => Promise.resolve().then(() => armazenamento.consumir(identificador))),
    );

    expect(resultados.filter((resultado) => resultado !== undefined)).toHaveLength(1);
  });

  it("invalida explicitamente e não restaura o registro", () => {
    const { armazenamento } = armazenamentoDeSessoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    expect(armazenamento.invalidar(identificador)).toBe(true);
    expect(armazenamento.invalidar(identificador)).toBe(false);
    expect(armazenamento.obter(identificador)).toBeUndefined();

    armazenamento.inserir({ nome: "a" });
    expect(armazenamento.obter(identificador)).toBeUndefined();
  });

  it("ignora a invalidação de identificadores desconhecidos ou malformados", () => {
    const { armazenamento } = armazenamentoDeSessoes();
    armazenamento.inserir({ nome: "a" });

    expect(armazenamento.invalidar(gerarIdentificadorOpaco())).toBe(false);
    expect(armazenamento.invalidar("malformado")).toBe(false);
    expect(armazenamento.tamanho()).toBe(1);
  });
});

describe("substituição condicional", () => {
  it("substitui o valor somente quando o registro ainda contém o valor esperado", () => {
    const { armazenamento } = armazenamentoDeSessoes();
    const original = { nome: "a" };
    const identificador = armazenamento.inserir(original);
    const atualizado = { nome: "b" };

    expect(armazenamento.substituir(identificador, original, atualizado)).toBe(true);
    expect(armazenamento.obter(identificador)).toBe(atualizado);
    expect(armazenamento.substituir(identificador, original, { nome: "c" })).toBe(false);
    expect(armazenamento.obter(identificador)).toBe(atualizado);
  });

  it("compara por identidade e não por conteúdo equivalente", () => {
    const { armazenamento } = armazenamentoDeSessoes();
    const identificador = armazenamento.inserir({ nome: "a" });

    expect(armazenamento.substituir(identificador, { nome: "a" }, { nome: "b" })).toBe(false);
    expect(armazenamento.obter(identificador)).toEqual({ nome: "a" });
  });

  it("não restaura registro invalidado nem cria registro para identificador desconhecido", () => {
    const { armazenamento } = armazenamentoDeSessoes();
    const original = { nome: "a" };
    const identificador = armazenamento.inserir(original);
    armazenamento.invalidar(identificador);

    expect(armazenamento.substituir(identificador, original, { nome: "b" })).toBe(false);
    expect(armazenamento.substituir(gerarIdentificadorOpaco(), original, { nome: "b" })).toBe(false);
    expect(armazenamento.substituir("malformado", original, { nome: "b" })).toBe(false);
    expect(armazenamento.obter(identificador)).toBeUndefined();
    expect(armazenamento.tamanho()).toBe(0);
  });

  it("não restaura registro expirado por inatividade", () => {
    const { armazenamento, tempo } = armazenamentoDeSessoes();
    const original = { nome: "a" };
    const identificador = armazenamento.inserir(original);
    tempo.avancar(15 * MINUTO);

    expect(armazenamento.substituir(identificador, original, { nome: "b" })).toBe(false);
    expect(armazenamento.obter(identificador)).toBeUndefined();
  });

  it("não restaura registro com expiração absoluta atingida", () => {
    const { armazenamento, tempo } = armazenamentoDeSessoes();
    const original = { nome: "a" };
    const identificador = armazenamento.inserir(original);
    for (let minuto = 0; minuto < 60; minuto += 10) {
      tempo.avancar(10 * MINUTO);
      armazenamento.obter(identificador);
    }

    expect(armazenamento.substituir(identificador, original, { nome: "b" })).toBe(false);
    expect(armazenamento.tamanho()).toBe(0);
  });

  it("preserva a criação e o último acesso: a substituição não prolonga a sessão", () => {
    const { armazenamento, tempo } = armazenamentoDeSessoes();
    const original = { nome: "a" };
    const identificador = armazenamento.inserir(original);
    tempo.avancar(14 * MINUTO);

    expect(armazenamento.substituir(identificador, original, { nome: "b" })).toBe(true);
    tempo.avancar(MINUTO);

    expect(armazenamento.obter(identificador)).toBeUndefined();
  });
});

describe("verificação de vigência", () => {
  it("confirma o valor vigente sem renovar a janela de inatividade", () => {
    const { armazenamento, tempo } = armazenamentoDeSessoes();
    const original = { nome: "a" };
    const identificador = armazenamento.inserir(original);
    tempo.avancar(14 * MINUTO);

    expect(armazenamento.vigente(identificador, original)).toBe(true);
    expect(armazenamento.vigente(identificador, { nome: "a" })).toBe(false);
    tempo.avancar(MINUTO);

    expect(armazenamento.vigente(identificador, original)).toBe(false);
  });

  it("não considera vigente registro invalidado ou identificador malformado", () => {
    const { armazenamento } = armazenamentoDeSessoes();
    const original = { nome: "a" };
    const identificador = armazenamento.inserir(original);
    armazenamento.invalidar(identificador);

    expect(armazenamento.vigente(identificador, original)).toBe(false);
    expect(armazenamento.vigente("malformado", original)).toBe(false);
  });
});
