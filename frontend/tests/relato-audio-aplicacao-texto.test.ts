import { describe, expect, it } from "vitest";

import { combinarDescricao } from "../src/features/ocorrencias/relato-por-audio/aplicacao-da-transcricao";
import { TAMANHO_MAXIMO_DESCRICAO } from "../src/lib/ocorrencias/validacao";

describe("combinarDescricao — texto revisado", () => {
  it.each(["", "   ", "\n\t \n", "　"])("recusa texto vazio ou apenas espaços (%j)", (texto) => {
    expect(combinarDescricao("Relato manual.", texto, "acrescentar")).toEqual({ ok: false, motivo: "texto-vazio" });
    expect(combinarDescricao("", texto, "substituir")).toEqual({ ok: false, motivo: "texto-vazio" });
  });

  it("recusa caractere nulo, como a validação da descrição", () => {
    expect(combinarDescricao("", "texto\u0000 inválido", "substituir")).toEqual({
      ok: false,
      motivo: "caractere-invalido",
    });
  });

  it("ao acrescentar, recusa caractere nulo já presente na descrição manual, como a validação do registro", () => {
    expect(combinarDescricao("antes\u0000depois", "Texto novo.", "acrescentar")).toEqual({
      ok: false,
      motivo: "caractere-invalido",
    });
    expect(combinarDescricao("\u0000", "Texto novo.", "acrescentar")).toEqual({
      ok: false,
      motivo: "caractere-invalido",
    });
  });

  it("ao substituir, o caractere nulo da descrição manual é descartado junto com ela", () => {
    expect(combinarDescricao("antes\u0000depois", "Texto novo.", "substituir")).toEqual({
      ok: true,
      descricao: "Texto novo.",
    });
  });

  it("remove espaços das extremidades do texto revisado e preserva quebras internas", () => {
    expect(combinarDescricao("", "  linha 1\nlinha 2  \n", "substituir")).toEqual({
      ok: true,
      descricao: "linha 1\nlinha 2",
    });
  });
});

describe("combinarDescricao — substituir", () => {
  it("troca todo o conteúdo atual pelo texto revisado", () => {
    expect(combinarDescricao("Relato manual antigo.", "Texto novo.", "substituir")).toEqual({
      ok: true,
      descricao: "Texto novo.",
    });
  });
});

describe("combinarDescricao — acrescentar", () => {
  it("usa somente o texto revisado quando a descrição está vazia ou só tem espaços", () => {
    expect(combinarDescricao("", "Texto novo.", "acrescentar")).toEqual({ ok: true, descricao: "Texto novo." });
    expect(combinarDescricao("  \n ", "Texto novo.", "acrescentar")).toEqual({ ok: true, descricao: "Texto novo." });
  });

  it("preserva o relato manual e separa o texto acrescentado por uma linha em branco", () => {
    expect(combinarDescricao("Relato manual.", "Texto novo.", "acrescentar")).toEqual({
      ok: true,
      descricao: "Relato manual.\n\nTexto novo.",
    });
  });

  it("não duplica espaços nem quebras de linha entre as partes", () => {
    expect(combinarDescricao("Relato manual.  \n\n", "  Texto novo.", "acrescentar")).toEqual({
      ok: true,
      descricao: "Relato manual.\n\nTexto novo.",
    });
  });

  it("preserva o início do relato manual exatamente como digitado", () => {
    expect(combinarDescricao("  Relato com recuo.", "Texto novo.", "acrescentar")).toEqual({
      ok: true,
      descricao: "  Relato com recuo.\n\nTexto novo.",
    });
  });
});

describe("combinarDescricao — limite da descrição", () => {
  it("aceita exatamente o tamanho máximo ao substituir e recusa um ponto de código a mais", () => {
    const limite = "a".repeat(TAMANHO_MAXIMO_DESCRICAO);

    expect(combinarDescricao("", limite, "substituir")).toEqual({ ok: true, descricao: limite });
    expect(combinarDescricao("", `${limite}a`, "substituir")).toEqual({ ok: false, motivo: "excede-limite" });
  });

  it("conta pontos de código, não unidades UTF-16", () => {
    const limite = "😀".repeat(TAMANHO_MAXIMO_DESCRICAO);

    expect(combinarDescricao("", limite, "substituir")).toEqual({ ok: true, descricao: limite });
    expect(combinarDescricao("", `${limite}😀`, "substituir")).toEqual({ ok: false, motivo: "excede-limite" });
  });

  it("ao acrescentar considera o texto já presente e o separador", () => {
    const manual = "a".repeat(TAMANHO_MAXIMO_DESCRICAO - 5);

    expect(combinarDescricao(manual, "abc", "acrescentar")).toEqual({ ok: true, descricao: `${manual}\n\nabc` });
    expect(combinarDescricao(manual, "abcd", "acrescentar")).toEqual({ ok: false, motivo: "excede-limite" });
  });

  it("substituir não considera o conteúdo atual no limite", () => {
    const manual = "a".repeat(TAMANHO_MAXIMO_DESCRICAO);

    expect(combinarDescricao(manual, "Texto novo.", "substituir")).toEqual({ ok: true, descricao: "Texto novo." });
  });
});
