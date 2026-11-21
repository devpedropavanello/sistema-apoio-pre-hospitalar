import { afterEach, describe, expect, it } from "vitest";

import { formatarInstanteBrasilia } from "../src/features/profissional/formatar-instante";

const TZ_ORIGINAL = process.env.TZ;

afterEach(() => {
  if (TZ_ORIGINAL === undefined) {
    delete process.env.TZ;
  } else {
    process.env.TZ = TZ_ORIGINAL;
  }
});

describe("formatarInstanteBrasilia", () => {
  it.each([
    ["instante UTC com Z", "2026-11-20T23:00:00Z", "20/11/2026, 20:00:00 (Brasília)"],
    ["instante após meia-noite UTC", "2026-11-21T01:30:00Z", "20/11/2026, 22:30:00 (Brasília)"],
    ["microssegundos", "2026-10-20T15:00:00.123456Z", "20/10/2026, 12:00:00 (Brasília)"],
    ["offset explícito de Brasília", "2026-11-20T20:00:00-03:00", "20/11/2026, 20:00:00 (Brasília)"],
    ["offset positivo equivalente", "2026-11-21T08:00:00+09:00", "20/11/2026, 20:00:00 (Brasília)"],
    ["offset +00:00", "2026-11-20T23:00:00+00:00", "20/11/2026, 20:00:00 (Brasília)"],
    ["virada de dia para o dia anterior", "2026-11-20T02:59:59Z", "19/11/2026, 23:59:59 (Brasília)"],
    ["meia-noite exata em Brasília", "2026-11-20T03:00:00Z", "20/11/2026, 00:00:00 (Brasília)"],
    ["virada de mês para o mês anterior", "2026-12-01T02:00:00Z", "30/11/2026, 23:00:00 (Brasília)"],
    ["virada de ano para o ano anterior", "2027-01-01T01:00:00Z", "31/12/2026, 22:00:00 (Brasília)"],
    ["virada de ano sem retrocesso", "2026-12-31T23:00:00Z", "31/12/2026, 20:00:00 (Brasília)"],
    ["ano bissexto", "2028-03-01T02:00:00Z", "29/02/2028, 23:00:00 (Brasília)"],
  ])("converte %s", (_nome, entrada, esperado) => {
    expect(formatarInstanteBrasilia(entrada)).toBe(esperado);
  });

  it("produz o mesmo resultado para instantes equivalentes com offsets diferentes", () => {
    const resultados = new Set(
      ["2026-11-20T23:00:00Z", "2026-11-20T20:00:00-03:00", "2026-11-21T08:00:00+09:00", "2026-11-20T18:00:00-05:00"].map(
        formatarInstanteBrasilia,
      ),
    );
    expect(resultados.size).toBe(1);
  });

  it.each(["UTC", "Asia/Tokyo", "America/Los_Angeles", "America/Sao_Paulo"])(
    "não depende do fuso do processo (%s)",
    (fuso) => {
      process.env.TZ = fuso;
      expect(formatarInstanteBrasilia("2026-11-20T23:00:00Z")).toBe("20/11/2026, 20:00:00 (Brasília)");
      expect(formatarInstanteBrasilia("2027-01-01T01:00:00Z")).toBe("31/12/2026, 22:00:00 (Brasília)");
    },
  );

  it.each([["vazio", ""], ["texto livre", "ontem"], ["data inexistente", "2026-02-30T10:00:00Z"], ["somente data", "abc-01-01"]])(
    "não exibe valor inválido como data (%s)",
    (_nome, entrada) => {
      const texto = formatarInstanteBrasilia(entrada);
      expect(texto).toBe("Horário inválido");
      expect(texto).not.toMatch(/Invalid Date|NaN|undefined|1970/);
    },
  );
});
