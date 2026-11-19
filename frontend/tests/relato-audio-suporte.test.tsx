import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  avaliarSuporte,
  classificarFalhaDePermissao,
  escolherFormatoDeGravacao,
} from "../src/features/ocorrencias/relato-por-audio/suporte-audio";
import {
  definirContextoSeguro,
  instalarGravador,
  instalarMicrofone,
  instalarUrlsDeObjeto,
  removerMicrofone,
} from "./helpers/midia-falsa";

const WEBM = "audio/webm;codecs=opus";
const MP4_AAC = "audio/mp4;codecs=mp4a.40.2";
const MP4 = "audio/mp4";
const OGG = "audio/ogg;codecs=opus";

beforeEach(() => {
  definirContextoSeguro(true);
  instalarMicrofone();
  instalarUrlsDeObjeto();
});

afterEach(() => {
  vi.unstubAllGlobals();
  definirContextoSeguro(undefined);
  removerMicrofone();
});

describe("escolherFormatoDeGravacao", () => {
  it.each([
    ["somente WebM", [WEBM], WEBM],
    ["somente MP4 com codec (Safari)", [MP4_AAC, MP4], MP4_AAC],
    ["somente MP4 sem codec declarado", [MP4], MP4],
    ["somente Ogg (Firefox)", [OGG], OGG],
    ["WebM e Ogg: prefere WebM", [OGG, WEBM], WEBM],
    ["MP4 e Ogg: prefere MP4", [OGG, MP4], MP4],
  ])("escolhe o formato real do navegador: %s", (_nome, suportados, esperado) => {
    instalarGravador(...suportados);

    expect(escolherFormatoDeGravacao()).toBe(esperado);
  });

  it("não escolhe formato que o navegador não declara suportar, mesmo que o contrato o aceitasse", () => {
    instalarGravador("audio/x-wav", "audio/webm;codecs=vp8");

    expect(escolherFormatoDeGravacao()).toBeUndefined();
  });

  it("retorna indefinido sem MediaRecorder", () => {
    expect(escolherFormatoDeGravacao()).toBeUndefined();
  });
});

describe("avaliarSuporte", () => {
  it("indica disponibilidade quando contexto, APIs e formato existem", () => {
    instalarGravador(WEBM);

    expect(avaliarSuporte()).toBe("disponivel");
  });

  it("reconhece contexto inseguro mesmo com as APIs presentes", () => {
    instalarGravador(WEBM);
    definirContextoSeguro(false);

    expect(avaliarSuporte()).toBe("contexto-inseguro");
  });

  it("reconhece ausência de MediaRecorder", () => {
    expect(avaliarSuporte()).toBe("api-indisponivel");
  });

  it("reconhece MediaRecorder sem isTypeSupported", () => {
    vi.stubGlobal("MediaRecorder", class {});

    expect(avaliarSuporte()).toBe("api-indisponivel");
  });

  it("reconhece ausência de mediaDevices", () => {
    instalarGravador(WEBM);
    removerMicrofone();

    expect(avaliarSuporte()).toBe("api-indisponivel");
  });

  it("reconhece mediaDevices sem getUserMedia", () => {
    instalarGravador(WEBM);
    Object.defineProperty(navigator, "mediaDevices", { value: {}, configurable: true });

    expect(avaliarSuporte()).toBe("api-indisponivel");
  });

  it("reconhece ausência de URL.createObjectURL", () => {
    instalarGravador(WEBM);
    Object.defineProperty(URL, "createObjectURL", { value: undefined, configurable: true, writable: true });

    expect(avaliarSuporte()).toBe("api-indisponivel");
  });

  it("indica formato incompatível quando nenhum candidato é suportado", () => {
    instalarGravador("audio/x-wav");

    expect(avaliarSuporte()).toBe("formato-incompativel");
  });
});

describe("classificarFalhaDePermissao", () => {
  it.each([
    ["NotAllowedError", "permissao-negada"],
    ["SecurityError", "permissao-negada"],
    ["NotFoundError", "microfone-inexistente"],
    ["OverconstrainedError", "microfone-inexistente"],
    ["NotReadableError", "dispositivo-ocupado"],
    ["AbortError", "dispositivo-ocupado"],
    ["TypeError", "desconhecida"],
    ["Qualquer", "desconhecida"],
  ])("classifica %s como %s", (nome, esperado) => {
    expect(classificarFalhaDePermissao(new DOMException("detalhe técnico", nome))).toBe(esperado);
  });

  it("classifica valores que não são exceções como desconhecida", () => {
    expect(classificarFalhaDePermissao(undefined)).toBe("desconhecida");
    expect(classificarFalhaDePermissao("texto")).toBe("desconhecida");
  });
});
