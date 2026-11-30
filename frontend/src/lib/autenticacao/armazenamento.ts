import "server-only";

import { createHash, randomBytes } from "node:crypto";

const BYTES_IDENTIFICADOR = 32;
const FORMATO_IDENTIFICADOR = /^[A-Za-z0-9_-]{43}$/;

export function gerarIdentificadorOpaco(): string {
  return randomBytes(BYTES_IDENTIFICADOR).toString("base64url");
}

export function hashIdentificador(identificador: string): string {
  return createHash("sha256").update(identificador, "utf8").digest("hex");
}

export class CapacidadeEsgotadaError extends Error {
  constructor() {
    super("A capacidade de armazenamento foi esgotada.");
    this.name = "CapacidadeEsgotadaError";
  }
}

export type OpcoesArmazenamento = {
  capacidade: number;
  absolutoMs: number;
  inatividadeMs?: number;
  relogio?: () => number;
};

type Registro<T> = {
  valor: T;
  criadoEm: number;
  ultimoAcessoEm: number;
};

export class ArmazenamentoEmMemoria<T> {
  readonly #registros = new Map<string, Registro<T>>();
  readonly #capacidade: number;
  readonly #absolutoMs: number;
  readonly #inatividadeMs: number | undefined;
  readonly #relogio: () => number;

  constructor(opcoes: OpcoesArmazenamento) {
    this.#capacidade = opcoes.capacidade;
    this.#absolutoMs = opcoes.absolutoMs;
    this.#inatividadeMs = opcoes.inatividadeMs;
    this.#relogio = opcoes.relogio ?? Date.now;
  }

  inserir(valor: T): string {
    const agora = this.#relogio();
    this.#descartarExpirados(agora);
    if (this.#registros.size >= this.#capacidade) {
      throw new CapacidadeEsgotadaError();
    }
    const identificador = gerarIdentificadorOpaco();
    this.#registros.set(hashIdentificador(identificador), { valor, criadoEm: agora, ultimoAcessoEm: agora });
    return identificador;
  }

  obter(identificador: string): T | undefined {
    const agora = this.#relogio();
    this.#descartarExpirados(agora);
    const registro = this.#localizar(identificador);
    if (registro === undefined) {
      return undefined;
    }
    registro.ultimoAcessoEm = agora;
    return registro.valor;
  }

  consumir(identificador: string): T | undefined {
    this.#descartarExpirados(this.#relogio());
    const chave = this.#chave(identificador);
    if (chave === undefined) {
      return undefined;
    }
    const registro = this.#registros.get(chave);
    if (registro === undefined) {
      return undefined;
    }
    this.#registros.delete(chave);
    return registro.valor;
  }

  substituir(identificador: string, esperado: T, novo: T): boolean {
    this.#descartarExpirados(this.#relogio());
    const registro = this.#localizar(identificador);
    if (registro === undefined || registro.valor !== esperado) {
      return false;
    }
    registro.valor = novo;
    return true;
  }

  inspecionar(identificador: string): T | undefined {
    this.#descartarExpirados(this.#relogio());
    return this.#localizar(identificador)?.valor;
  }

  algum(predicado: (valor: T) => boolean): boolean {
    this.#descartarExpirados(this.#relogio());
    for (const registro of this.#registros.values()) {
      if (predicado(registro.valor)) {
        return true;
      }
    }
    return false;
  }

  removerSe(predicado: (valor: T) => boolean): number {
    let removidos = 0;
    for (const [chave, registro] of this.#registros) {
      if (predicado(registro.valor)) {
        this.#registros.delete(chave);
        removidos += 1;
      }
    }
    return removidos;
  }

  possuiVaga(): boolean {
    this.#descartarExpirados(this.#relogio());
    return this.#registros.size < this.#capacidade;
  }

  vigente(identificador: string, esperado: T): boolean {
    this.#descartarExpirados(this.#relogio());
    return this.#localizar(identificador)?.valor === esperado;
  }

  invalidar(identificador: string): boolean {
    const chave = this.#chave(identificador);
    return chave !== undefined && this.#registros.delete(chave);
  }

  tamanho(): number {
    this.#descartarExpirados(this.#relogio());
    return this.#registros.size;
  }

  #chave(identificador: string): string | undefined {
    if (typeof identificador !== "string" || !FORMATO_IDENTIFICADOR.test(identificador)) {
      return undefined;
    }
    return hashIdentificador(identificador);
  }

  #localizar(identificador: string): Registro<T> | undefined {
    const chave = this.#chave(identificador);
    return chave === undefined ? undefined : this.#registros.get(chave);
  }

  #expirou(registro: Registro<T>, agora: number): boolean {
    if (agora >= registro.criadoEm + this.#absolutoMs) {
      return true;
    }
    return this.#inatividadeMs !== undefined && agora >= registro.ultimoAcessoEm + this.#inatividadeMs;
  }

  #descartarExpirados(agora: number): void {
    for (const [chave, registro] of this.#registros) {
      if (this.#expirou(registro, agora)) {
        this.#registros.delete(chave);
      }
    }
  }
}
