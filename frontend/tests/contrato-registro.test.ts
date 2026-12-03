import { describe, expect, it } from "vitest";

import { ehErroDeCampoDoRegistro, ehInstanteValido } from "../src/lib/ocorrencias/contrato-registro";

const PARES_DO_BACKEND: ReadonlyArray<readonly [string, string]> = [
  ["descricao", "OBRIGATORIO"],
  ["descricao", "TAMANHO_EXCEDIDO"],
  ["descricao", "FORMATO_INVALIDO"],
  ["telefoneContato", "OBRIGATORIO"],
  ["telefoneContato", "FORMATO_INVALIDO"],
  ["localizacao", "OBRIGATORIO"],
  ["localizacao", "COORDENADAS_INCOMPLETAS"],
  ["localizacao", "LOCALIZACAO_INSUFICIENTE"],
  ["latitude", "FORA_DO_INTERVALO"],
  ["longitude", "FORA_DO_INTERVALO"],
  ["enderecoInformado", "TAMANHO_EXCEDIDO"],
  ["enderecoInformado", "FORMATO_INVALIDO"],
  ["precisaoMetros", "FORA_DO_INTERVALO"],
  ["precisaoMetros", "METADADOS_INCOMPATIVEIS"],
  ["origemCoordenadas", "METADADOS_INCOMPATIVEIS"],
  ["origemEndereco", "METADADOS_INCOMPATIVEIS"],
  ["enderecoConfirmado", "METADADOS_INCOMPATIVEIS"],
  ["dispositivoNoLocal", "METADADOS_INCOMPATIVEIS"],
];

describe("ehErroDeCampoDoRegistro", () => {
  it.each(PARES_DO_BACKEND)("reconhece o par emitido pelo backend %s/%s", (campo, codigo) => {
    expect(ehErroDeCampoDoRegistro(campo, codigo)).toBe(true);
  });

  it.each([
    ["campo desconhecido", "campoInexistente", "FORMATO_INVALIDO"],
    ["código desconhecido", "descricao", "CODIGO_INEXISTENTE"],
    ["combinação inválida de valores conhecidos", "descricao", "METADADOS_INCOMPATIVEIS"],
    ["combinação inválida com coordenadas", "latitude", "OBRIGATORIO"],
    ["campo de outro contrato", "Idempotency-Key", "CHAVE_IDEMPOTENCIA_INVALIDA"],
    ["propriedade herdada de Object", "constructor", "FORMATO_INVALIDO"],
    ["código herdado de Object", "descricao", "toString"],
    ["campo vazio", "", "OBRIGATORIO"],
  ])("rejeita %s", (_nome, campo, codigo) => {
    expect(ehErroDeCampoDoRegistro(campo, codigo)).toBe(false);
  });
});

describe("ehInstanteValido", () => {
  it.each([
    "2026-10-20T15:00:00Z",
    "2026-10-20T15:00:00.123456Z",
    "2026-10-20T15:00:00.123456789Z",
    "2026-10-20T12:00:00-03:00",
    "2028-02-29T00:00:00Z",
  ])("aceita %s", (texto) => {
    expect(ehInstanteValido(texto)).toBe(true);
  });

  it.each([
    "2026-02-30T00:00:00Z",
    "2026-02-29T00:00:00Z",
    "2026-04-31T00:00:00Z",
    "2026-13-01T00:00:00Z",
    "2026-00-10T00:00:00Z",
    "2026-10-00T00:00:00Z",
    "2026-10-20T25:00:00Z",
    "2026-10-20 15:00:00Z",
    "2026-10-20T15:00:00",
    "ontem",
    "",
  ])("rejeita %j", (texto) => {
    expect(ehInstanteValido(texto)).toBe(false);
  });
});
