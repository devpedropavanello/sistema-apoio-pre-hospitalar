import { describe, expect, it } from "vitest";

import { criarAdmissaoTranscricao } from "../src/lib/transcricao/admissao";
import { validarFormatoDeAudio } from "../src/lib/transcricao/formato-audio";

describe("validarFormatoDeAudio", () => {
  it.each([
    ["audio/webm", "audio/webm"],
    ["audio/mp4", "audio/mp4"],
    ["audio/ogg", "audio/ogg"],
    ["AUDIO/WebM", "AUDIO/WebM"],
    ["audio/webm;codecs=opus", "audio/webm;codecs=opus"],
    ["audio/webm; codecs=opus", "audio/webm; codecs=opus"],
    ['audio/mp4;codecs="mp4a.40.2"', 'audio/mp4;codecs="mp4a.40.2"'],
    ["audio/ogg;codecs=opus", "audio/ogg;codecs=opus"],
    ['audio/webm;codecs="vp8, opus"', 'audio/webm;codecs="vp8, opus"'],
  ])("aceita %s", (entrada, esperado) => {
    expect(validarFormatoDeAudio(entrada)).toBe(esperado);
  });

  it.each([
    null,
    "",
    "   ",
    "audio/wav",
    "audio/mpeg",
    "video/webm",
    "application/octet-stream",
    "application/json",
    "audio/webm;charset=utf-8",
    "audio/webm;codecs=opus;rate=48000",
    "audio/webm;codecs=",
    `audio/webm;codecs=${"a".repeat(65)}`,
    "audio/webm;codecs=op/us",
    'audio/webm;codecs="opus',
    "audio/webm;codecs=opus\r\nX-Injetado: 1",
    "audio/webm,audio/mp4",
    "audio/*",
    "audio/webm/extra",
  ])("rejeita %j", (entrada) => {
    expect(validarFormatoDeAudio(entrada)).toBeUndefined();
  });
});

function relogio(inicio = 0) {
  let agora = inicio;
  return {
    agora: () => agora,
    avancar: (ms: number) => {
      agora += ms;
    },
  };
}

describe("criarAdmissaoTranscricao", () => {
  it("rejeita a terceira admissão simultânea sem fila e sem consumir quota", () => {
    const r = relogio();
    const admissao = criarAdmissaoTranscricao({ maxConcorrentes: 2, maxPorMinuto: 6, maxPorDia: 100, agora: r.agora });

    const a = admissao.admitir();
    const b = admissao.admitir();
    const c = admissao.admitir();

    expect(a.admitida && b.admitida).toBe(true);
    expect(c).toEqual({ admitida: false, motivo: "CONCORRENCIA_EXCEDIDA" });
    if (a.admitida) a.liberar();
    expect(admissao.admitir().admitida).toBe(true);
    expect(admissao.admitir()).toEqual({ admitida: false, motivo: "CONCORRENCIA_EXCEDIDA" });
  });

  it("libera a vaga de forma idempotente", () => {
    const admissao = criarAdmissaoTranscricao({ maxConcorrentes: 1, maxPorMinuto: 6, maxPorDia: 100, agora: () => 0 });
    const a = admissao.admitir();
    if (!a.admitida) throw new Error("esperava admissão");
    a.liberar();
    a.liberar();

    const b = admissao.admitir();
    const c = admissao.admitir();

    expect(b.admitida).toBe(true);
    expect(c.admitida).toBe(false);
  });

  it("aplica a quota por minuto com Retry-After arredondado para cima e a reabre após a janela", () => {
    const r = relogio();
    const admissao = criarAdmissaoTranscricao({ maxConcorrentes: 10, maxPorMinuto: 6, maxPorDia: 100, agora: r.agora });
    for (let i = 0; i < 6; i++) {
      const adm = admissao.admitir();
      if (adm.admitida) adm.liberar();
      r.avancar(1000);
    }

    const excedida = admissao.admitir();

    expect(excedida).toEqual({ admitida: false, motivo: "QUOTA_EXCEDIDA", retryAfterSegundos: 54 });

    r.avancar(53_000);
    expect(admissao.admitir().admitida).toBe(false);
    r.avancar(1000);
    expect(admissao.admitir().admitida).toBe(true);
  });

  it("aplica a quota diária e usa o maior Retry-After", () => {
    const r = relogio();
    const admissao = criarAdmissaoTranscricao({ maxConcorrentes: 10, maxPorMinuto: 600, maxPorDia: 3, agora: r.agora });
    for (let i = 0; i < 3; i++) {
      const adm = admissao.admitir();
      if (adm.admitida) adm.liberar();
    }

    expect(admissao.admitir()).toEqual({ admitida: false, motivo: "QUOTA_EXCEDIDA", retryAfterSegundos: 86_400 });
    r.avancar(86_400_000);
    expect(admissao.admitir().admitida).toBe(true);
  });

  it("não consome quota quando rejeita por concorrência nem retém vaga quando rejeita por quota", () => {
    const admissao = criarAdmissaoTranscricao({ maxConcorrentes: 1, maxPorMinuto: 2, maxPorDia: 100, agora: () => 0 });
    const a = admissao.admitir();
    for (let i = 0; i < 5; i++) {
      expect(admissao.admitir()).toEqual({ admitida: false, motivo: "CONCORRENCIA_EXCEDIDA" });
    }
    if (a.admitida) a.liberar();
    const b = admissao.admitir();
    if (b.admitida) b.liberar();

    expect(admissao.admitir()).toMatchObject({ admitida: false, motivo: "QUOTA_EXCEDIDA" });
    expect(admissao.admitir()).toMatchObject({ admitida: false, motivo: "QUOTA_EXCEDIDA" });
  });

  it("mantém memória limitada: o número de instantes guardados não passa dos tetos", () => {
    const r = relogio();
    const admissao = criarAdmissaoTranscricao({ maxConcorrentes: 1, maxPorMinuto: 4, maxPorDia: 5, agora: r.agora });
    for (let i = 0; i < 1000; i++) {
      const adm = admissao.admitir();
      if (adm.admitida) adm.liberar();
      r.avancar(20_000);
    }

    expect(admissao.instantesRetidos()).toEqual({ minuto: expect.any(Number), dia: expect.any(Number) });
    expect(admissao.instantesRetidos().minuto).toBeLessThanOrEqual(4);
    expect(admissao.instantesRetidos().dia).toBeLessThanOrEqual(5);
  });
});
