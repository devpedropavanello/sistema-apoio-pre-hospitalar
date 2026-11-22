import { describe, expect, it } from "vitest";

import {
  contarPontosDeCodigo,
  montarPayloadRegistro,
  removerEspacosComoJava,
  validarRegistro,
} from "../src/lib/ocorrencias/validacao";
import type { RegistroOcorrenciaPayload } from "../src/lib/ocorrencias/tipos";

const DESCRICAO = "Ocorrência sintética para demonstração.";
const TELEFONE = "+5500000000000";
const ENDERECO = "Local fictício";

function payloadValido(
  sobrescritas: Partial<RegistroOcorrenciaPayload> = {},
): RegistroOcorrenciaPayload {
  return {
    descricao: DESCRICAO,
    telefoneContato: TELEFONE,
    localizacao: { enderecoInformado: ENDERECO },
    ...sobrescritas,
  };
}

describe("montarPayloadRegistro (estrutura)", () => {
  it("aceita o payload de referência e devolve somente as propriedades permitidas", () => {
    const resultado = montarPayloadRegistro({
      descricao: DESCRICAO,
      telefoneContato: TELEFONE,
      localizacao: { enderecoInformado: ENDERECO },
    });

    expect(resultado).toEqual({ ok: true, payload: payloadValido() });
  });

  it("preserva os valores sem trim nem normalização", () => {
    const resultado = montarPayloadRegistro({
      descricao: "  texto  ",
      telefoneContato: " +5500000000000 ",
      localizacao: { enderecoInformado: "  rua  " },
    });

    expect(resultado).toEqual({
      ok: true,
      payload: {
        descricao: "  texto  ",
        telefoneContato: " +5500000000000 ",
        localizacao: { enderecoInformado: "  rua  " },
      },
    });
  });

  it("aceita localização por coordenadas, inclusive zero, e coexistência com endereço", () => {
    const resultado = montarPayloadRegistro({
      descricao: DESCRICAO,
      telefoneContato: TELEFONE,
      localizacao: { latitude: 0, longitude: 0, enderecoInformado: ENDERECO },
    });

    expect(resultado).toEqual({
      ok: true,
      payload: payloadValido({
        localizacao: { latitude: 0, longitude: 0, enderecoInformado: ENDERECO },
      }),
    });
  });

  it("não inclui chaves opcionais ausentes", () => {
    const resultado = montarPayloadRegistro({
      descricao: DESCRICAO,
      telefoneContato: TELEFONE,
      localizacao: { latitude: 1, longitude: 2 },
    });

    expect(resultado.ok).toBe(true);
    if (resultado.ok) {
      expect(Object.keys(resultado.payload.localizacao)).toEqual(["latitude", "longitude"]);
    }
  });

  it.each([
    ["entrada nula", null, "corpo"],
    ["entrada array", [], "corpo"],
    ["entrada string", "texto", "corpo"],
    ["propriedade extra na raiz", { ...payloadValido(), status: "RECEBIDA" }, "status"],
    [
      "propriedade extra na localização",
      { ...payloadValido(), localizacao: { enderecoInformado: ENDERECO, pais: "BR" } },
      "localizacao.pais",
    ],
    ["descricao ausente", { telefoneContato: TELEFONE, localizacao: { enderecoInformado: ENDERECO } }, "descricao"],
    ["descricao numérica", { ...payloadValido(), descricao: 123 }, "descricao"],
    ["descricao nula", { ...payloadValido(), descricao: null }, "descricao"],
    ["telefone nulo", { ...payloadValido(), telefoneContato: null }, "telefoneContato"],
    ["localizacao nula", { ...payloadValido(), localizacao: null }, "localizacao"],
    ["propriedade desconhecida nula na raiz", { ...payloadValido(), extra: null }, "extra"],
    [
      "propriedade desconhecida nula na localização",
      { ...payloadValido(), localizacao: { enderecoInformado: ENDERECO, pais: null } },
      "localizacao.pais",
    ],
    [
      "longitude como string",
      { ...payloadValido(), localizacao: { latitude: 1, longitude: "2" } },
      "localizacao.longitude",
    ],
    [
      "longitude como string com latitude nula",
      { ...payloadValido(), localizacao: { latitude: null, longitude: "2" } },
      "localizacao.longitude",
    ],
    ["localizacao ausente", { descricao: DESCRICAO, telefoneContato: TELEFONE }, "localizacao"],
    ["localizacao array", { ...payloadValido(), localizacao: [] }, "localizacao"],
    ["endereço numérico", { ...payloadValido(), localizacao: { enderecoInformado: 1 } }, "localizacao.enderecoInformado"],
    ["latitude como string", { ...payloadValido(), localizacao: { latitude: "1.5", longitude: 2 } }, "localizacao.latitude"],
    ["longitude NaN", { ...payloadValido(), localizacao: { latitude: 1, longitude: Number.NaN } }, "localizacao.longitude"],
    [
      "latitude infinita",
      { ...payloadValido(), localizacao: { latitude: Number.POSITIVE_INFINITY, longitude: 2 } },
      "localizacao.latitude",
    ],
  ])("rejeita estruturalmente: %s", (_nome, entrada, campo) => {
    expect(montarPayloadRegistro(entrada)).toEqual({ ok: false, campo });
  });
});

describe("campos opcionais de localização ausentes ou nulos (contrato do backend)", () => {
  function montar(localizacao: Record<string, unknown>) {
    return montarPayloadRegistro({ descricao: DESCRICAO, telefoneContato: TELEFONE, localizacao });
  }

  function montarEValidar(localizacao: Record<string, unknown>) {
    const resultado = montar(localizacao);
    if (!resultado.ok) {
      throw new Error(`estrutura rejeitada em ${resultado.campo}`);
    }
    return { payload: resultado.payload, erros: validarRegistro(resultado.payload) };
  }

  it("aceita endereço nulo com coordenadas válidas e o trata como ausente", () => {
    const { payload, erros } = montarEValidar({ enderecoInformado: null, latitude: 1.5, longitude: -2.5 });

    expect(payload.localizacao).toEqual({ latitude: 1.5, longitude: -2.5 });
    expect("enderecoInformado" in payload.localizacao).toBe(false);
    expect(erros).toEqual([]);
  });

  it("aceita coordenadas nulas com endereço válido e as trata como ausentes", () => {
    const { payload, erros } = montarEValidar({ enderecoInformado: ENDERECO, latitude: null, longitude: null });

    expect(payload.localizacao).toEqual({ enderecoInformado: ENDERECO });
    expect(erros).toEqual([]);
  });

  it("aceita coordenadas zero com endereço nulo", () => {
    const { payload, erros } = montarEValidar({ enderecoInformado: null, latitude: 0, longitude: 0 });

    expect(payload.localizacao).toEqual({ latitude: 0, longitude: 0 });
    expect(erros).toEqual([]);
  });

  it("aceita endereço e coordenadas completas coexistindo", () => {
    const { payload, erros } = montarEValidar({ enderecoInformado: ENDERECO, latitude: 1, longitude: 2 });

    expect(payload.localizacao).toEqual({ enderecoInformado: ENDERECO, latitude: 1, longitude: 2 });
    expect(erros).toEqual([]);
  });

  it.each([
    ["os três ausentes", {}],
    ["os três nulos", { enderecoInformado: null, latitude: null, longitude: null }],
    ["endereço nulo sem coordenadas", { enderecoInformado: null }],
  ])("é estruturalmente válido mas insuficiente para o domínio: %s", (_nome, localizacao) => {
    const { payload, erros } = montarEValidar(localizacao);

    expect(payload.localizacao).toEqual({});
    expect(erros).toEqual([{ campo: "localizacao", codigo: "LOCALIZACAO_INSUFICIENTE" }]);
  });

  it.each([
    ["latitude nula e longitude preenchida", { latitude: null, longitude: 1, enderecoInformado: ENDERECO }],
    ["latitude preenchida e longitude nula", { latitude: 1, longitude: null, enderecoInformado: ENDERECO }],
    ["latitude preenchida e longitude ausente", { latitude: 1, enderecoInformado: ENDERECO }],
    ["longitude preenchida e latitude ausente", { longitude: 1, enderecoInformado: null }],
  ])("mantém coordenadas incompletas inválidas, mesmo com endereço válido: %s", (_nome, localizacao) => {
    const { erros } = montarEValidar(localizacao);

    expect(erros).toEqual([{ campo: "localizacao", codigo: "COORDENADAS_INCOMPLETAS" }]);
  });
});

describe("metadados opcionais de localização (estrutura)", () => {
  function montar(localizacao: Record<string, unknown>) {
    return montarPayloadRegistro({ descricao: DESCRICAO, telefoneContato: TELEFONE, localizacao });
  }

  const COMPLETA = {
    latitude: -23.5,
    longitude: -46.6,
    enderecoInformado: ENDERECO,
    precisaoMetros: 12.5,
    origemCoordenadas: "DISPOSITIVO",
    origemEndereco: "SUGESTAO_CORRIGIDA",
    enderecoConfirmado: false,
    dispositivoNoLocal: true,
  };

  it("aceita e reconstrói os cinco metadados aprovados", () => {
    const resultado = montar(COMPLETA);

    expect(resultado).toEqual({
      ok: true,
      payload: { descricao: DESCRICAO, telefoneContato: TELEFONE, localizacao: COMPLETA },
    });
  });

  it("mantém o payload legado sem acrescentar metadados", () => {
    const resultado = montar({ enderecoInformado: ENDERECO, latitude: 1, longitude: 2 });

    expect(resultado).toEqual({
      ok: true,
      payload: {
        descricao: DESCRICAO,
        telefoneContato: TELEFONE,
        localizacao: { enderecoInformado: ENDERECO, latitude: 1, longitude: 2 },
      },
    });
  });

  it("preserva false e zero e descarta nulos como ausentes", () => {
    const resultado = montar({
      latitude: 0,
      longitude: 0,
      precisaoMetros: 0,
      origemCoordenadas: "DISPOSITIVO",
      dispositivoNoLocal: true,
      enderecoConfirmado: false,
      origemEndereco: null,
    });

    expect(resultado.ok && resultado.payload.localizacao).toEqual({
      latitude: 0,
      longitude: 0,
      precisaoMetros: 0,
      origemCoordenadas: "DISPOSITIVO",
      dispositivoNoLocal: true,
      enderecoConfirmado: false,
    });
  });

  it("aceita nulos explícitos em todos os metadados e os trata como ausentes", () => {
    const resultado = montar({
      enderecoInformado: ENDERECO,
      precisaoMetros: null,
      origemCoordenadas: null,
      origemEndereco: null,
      enderecoConfirmado: null,
      dispositivoNoLocal: null,
    });

    expect(resultado.ok && resultado.payload.localizacao).toEqual({ enderecoInformado: ENDERECO });
  });

  it("não aplica regras de dependência entre metadados, delegadas ao backend", () => {
    const resultado = montar({ latitude: 1, longitude: 2, precisaoMetros: 5, dispositivoNoLocal: false });

    expect(resultado.ok && resultado.payload.localizacao).toEqual({
      latitude: 1,
      longitude: 2,
      precisaoMetros: 5,
      dispositivoNoLocal: false,
    });
  });

  it.each([
    ["precisão como string", { enderecoInformado: ENDERECO, precisaoMetros: "5" }, "localizacao.precisaoMetros"],
    ["precisão NaN", { enderecoInformado: ENDERECO, precisaoMetros: Number.NaN }, "localizacao.precisaoMetros"],
    [
      "precisão infinita",
      { enderecoInformado: ENDERECO, precisaoMetros: Number.POSITIVE_INFINITY },
      "localizacao.precisaoMetros",
    ],
    ["precisão booleana", { enderecoInformado: ENDERECO, precisaoMetros: true }, "localizacao.precisaoMetros"],
    ["origemCoordenadas desconhecida", { enderecoInformado: ENDERECO, origemCoordenadas: "GPS" }, "localizacao.origemCoordenadas"],
    [
      "origemCoordenadas em minúsculas",
      { enderecoInformado: ENDERECO, origemCoordenadas: "dispositivo" },
      "localizacao.origemCoordenadas",
    ],
    ["origemCoordenadas ordinal", { enderecoInformado: ENDERECO, origemCoordenadas: 0 }, "localizacao.origemCoordenadas"],
    ["origemCoordenadas vazia", { enderecoInformado: ENDERECO, origemCoordenadas: "" }, "localizacao.origemCoordenadas"],
    ["origemEndereco desconhecida", { enderecoInformado: ENDERECO, origemEndereco: "AUTOMATICO" }, "localizacao.origemEndereco"],
    ["origemEndereco ordinal", { enderecoInformado: ENDERECO, origemEndereco: 1 }, "localizacao.origemEndereco"],
    ["origemEndereco vazia", { enderecoInformado: ENDERECO, origemEndereco: "" }, "localizacao.origemEndereco"],
    [
      "enderecoConfirmado textual",
      { enderecoInformado: ENDERECO, enderecoConfirmado: "true" },
      "localizacao.enderecoConfirmado",
    ],
    ["enderecoConfirmado numérico", { enderecoInformado: ENDERECO, enderecoConfirmado: 1 }, "localizacao.enderecoConfirmado"],
    [
      "dispositivoNoLocal textual",
      { enderecoInformado: ENDERECO, dispositivoNoLocal: "false" },
      "localizacao.dispositivoNoLocal",
    ],
    ["dispositivoNoLocal numérico", { enderecoInformado: ENDERECO, dispositivoNoLocal: 0 }, "localizacao.dispositivoNoLocal"],
    ["metadado desconhecido", { enderecoInformado: ENDERECO, precisaoKm: 1 }, "localizacao.precisaoKm"],
    ["metadado com caixa incorreta", { enderecoInformado: ENDERECO, PrecisaoMetros: 1 }, "localizacao.PrecisaoMetros"],
  ])("rejeita estruturalmente: %s", (_nome, localizacao, campo) => {
    expect(montar(localizacao)).toEqual({ ok: false, campo });
  });
});

describe("removerEspacosComoJava e contarPontosDeCodigo", () => {
  it("remove espaços na definição de Character.isWhitespace do Java", () => {
    expect(removerEspacosComoJava(" \t\n\u000B\f\r\u001C\u001F  　x ")).toBe("x");
  });

  it("não remove espaços não separáveis nem BOM, que o strip() do Java preserva", () => {
    expect(removerEspacosComoJava(" x ")).toBe(" x ");
    expect(removerEspacosComoJava(" x ")).toBe(" x ");
    expect(removerEspacosComoJava("﻿x﻿")).toBe("﻿x﻿");
  });

  it("conta pontos de código Unicode, não unidades UTF-16", () => {
    expect(contarPontosDeCodigo("a😀b")).toBe(3);
    expect("a😀b".length).toBe(4);
  });
});

describe("validarRegistro (regras de domínio)", () => {
  it("não devolve erros para o payload de referência", () => {
    expect(validarRegistro(payloadValido())).toEqual([]);
  });

  it.each([
    ["vazia", ""],
    ["somente espaços", "   \t\n"],
  ])("exige descrição não vazia: %s", (_nome, descricao) => {
    expect(validarRegistro(payloadValido({ descricao }))).toContainEqual({
      campo: "descricao",
      codigo: "OBRIGATORIO",
    });
  });

  it("não considera espaço não separável como descrição vazia (como o backend)", () => {
    expect(validarRegistro(payloadValido({ descricao: " " }))).toEqual([]);
  });

  it("aceita descrição com exatamente 4.000 pontos de código", () => {
    expect(validarRegistro(payloadValido({ descricao: "a".repeat(4000) }))).toEqual([]);
  });

  it("rejeita descrição com 4.001 pontos de código", () => {
    expect(validarRegistro(payloadValido({ descricao: "a".repeat(4001) }))).toEqual([
      { campo: "descricao", codigo: "TAMANHO_EXCEDIDO" },
    ]);
  });

  it("conta emojis como um ponto de código no limite da descrição", () => {
    expect(validarRegistro(payloadValido({ descricao: "😀".repeat(4000) }))).toEqual([]);
    expect(validarRegistro(payloadValido({ descricao: "😀".repeat(4001) }))).toEqual([
      { campo: "descricao", codigo: "TAMANHO_EXCEDIDO" },
    ]);
  });

  it("mede o limite após remover os espaços das bordas", () => {
    expect(validarRegistro(payloadValido({ descricao: ` ${"a".repeat(4000)} ` }))).toEqual([]);
  });

  it("rejeita NUL na descrição", () => {
    expect(validarRegistro(payloadValido({ descricao: "antes\u0000depois" }))).toEqual([
      { campo: "descricao", codigo: "FORMATO_INVALIDO" },
    ]);
  });

  it.each([
    ["vazio", "", "OBRIGATORIO"],
    ["sem sinal de mais", "5500000000000", "FORMATO_INVALIDO"],
    ["com letras", "+55abc", "FORMATO_INVALIDO"],
    ["começa com zero após o sinal", "+0123456789", "FORMATO_INVALIDO"],
    ["um único dígito", "+5", "FORMATO_INVALIDO"],
    ["mais de 15 dígitos", "+1234567890123456", "FORMATO_INVALIDO"],
    ["com separadores", "+55 (11) 99999-0000", "FORMATO_INVALIDO"],
    ["dígitos não ASCII", "+５５００００００００００", "FORMATO_INVALIDO"],
  ])("rejeita telefone inválido: %s", (_nome, telefoneContato, codigo) => {
    expect(validarRegistro(payloadValido({ telefoneContato }))).toEqual([
      { campo: "telefoneContato", codigo },
    ]);
  });

  it("aceita telefone E.164 com 2 e com 15 dígitos e com espaços nas bordas", () => {
    expect(validarRegistro(payloadValido({ telefoneContato: "+12" }))).toEqual([]);
    expect(validarRegistro(payloadValido({ telefoneContato: "+123456789012345" }))).toEqual([]);
    expect(validarRegistro(payloadValido({ telefoneContato: "  +5500000000000  " }))).toEqual([]);
  });

  it("aceita localização somente por endereço", () => {
    expect(validarRegistro(payloadValido({ localizacao: { enderecoInformado: ENDERECO } }))).toEqual([]);
  });

  it("aceita localização somente por coordenadas", () => {
    expect(
      validarRegistro(payloadValido({ localizacao: { latitude: -23.55052, longitude: -46.633308 } })),
    ).toEqual([]);
  });

  it("aceita coordenadas zero como válidas", () => {
    expect(validarRegistro(payloadValido({ localizacao: { latitude: 0, longitude: 0 } }))).toEqual([]);
  });

  it("aceita os extremos de latitude e longitude", () => {
    expect(validarRegistro(payloadValido({ localizacao: { latitude: 90, longitude: 180 } }))).toEqual([]);
    expect(validarRegistro(payloadValido({ localizacao: { latitude: -90, longitude: -180 } }))).toEqual([]);
  });

  it("aceita endereço e coordenadas coexistindo", () => {
    expect(
      validarRegistro(
        payloadValido({ localizacao: { latitude: 1, longitude: 2, enderecoInformado: ENDERECO } }),
      ),
    ).toEqual([]);
  });

  it.each([
    ["somente latitude", { latitude: 1 }],
    ["somente longitude", { longitude: 1 }],
    ["latitude com endereço", { latitude: 1, enderecoInformado: ENDERECO }],
  ])("rejeita coordenadas incompletas: %s", (_nome, localizacao) => {
    expect(validarRegistro(payloadValido({ localizacao }))).toEqual([
      { campo: "localizacao", codigo: "COORDENADAS_INCOMPLETAS" },
    ]);
  });

  it.each([
    ["sem nada", {}],
    ["endereço vazio", { enderecoInformado: "" }],
    ["endereço só com espaços", { enderecoInformado: "   " }],
  ])("exige endereço ou coordenadas completas: %s", (_nome, localizacao) => {
    expect(validarRegistro(payloadValido({ localizacao }))).toEqual([
      { campo: "localizacao", codigo: "LOCALIZACAO_INSUFICIENTE" },
    ]);
  });

  it("rejeita latitude e longitude fora do intervalo", () => {
    expect(validarRegistro(payloadValido({ localizacao: { latitude: 90.0001, longitude: 0 } }))).toEqual([
      { campo: "latitude", codigo: "FORA_DO_INTERVALO" },
    ]);
    expect(validarRegistro(payloadValido({ localizacao: { latitude: 0, longitude: -180.5 } }))).toEqual([
      { campo: "longitude", codigo: "FORA_DO_INTERVALO" },
    ]);
  });

  it("rejeita coordenadas não finitas como fora do intervalo", () => {
    expect(
      validarRegistro(payloadValido({ localizacao: { latitude: Number.NaN, longitude: 0 } })),
    ).toEqual([{ campo: "latitude", codigo: "FORA_DO_INTERVALO" }]);
    expect(
      validarRegistro(payloadValido({ localizacao: { latitude: 0, longitude: Number.POSITIVE_INFINITY } })),
    ).toEqual([{ campo: "longitude", codigo: "FORA_DO_INTERVALO" }]);
  });

  it("limita o endereço a 500 pontos de código", () => {
    expect(validarRegistro(payloadValido({ localizacao: { enderecoInformado: "a".repeat(500) } }))).toEqual([]);
    expect(validarRegistro(payloadValido({ localizacao: { enderecoInformado: "a".repeat(501) } }))).toEqual([
      { campo: "enderecoInformado", codigo: "TAMANHO_EXCEDIDO" },
    ]);
    expect(validarRegistro(payloadValido({ localizacao: { enderecoInformado: "😀".repeat(500) } }))).toEqual([]);
  });

  it("rejeita NUL no endereço", () => {
    expect(
      validarRegistro(payloadValido({ localizacao: { enderecoInformado: "Rua\u0000Sintética" } })),
    ).toEqual([{ campo: "enderecoInformado", codigo: "FORMATO_INVALIDO" }]);
  });

  it("acumula erros de campos distintos", () => {
    const erros = validarRegistro({
      descricao: "",
      telefoneContato: "abc",
      localizacao: {},
    });

    expect(erros).toEqual([
      { campo: "descricao", codigo: "OBRIGATORIO" },
      { campo: "telefoneContato", codigo: "FORMATO_INVALIDO" },
      { campo: "localizacao", codigo: "LOCALIZACAO_INSUFICIENTE" },
    ]);
  });
});
