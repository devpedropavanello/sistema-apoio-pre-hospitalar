import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  iniciarSessaoGravacao,
  type ResultadoSessao,
  type SessaoGravacao,
} from "../src/features/ocorrencias/relato-por-audio/sessao-gravacao";
import {
  GravadorFalso,
  criarStreamFalso,
  instalarGravador,
  lerBytes,
  type StreamFalso,
} from "./helpers/midia-falsa";

const WEBM = "audio/webm;codecs=opus";
const LIMITE_BYTES = 2_097_152;

let stream: StreamFalso;
let resultados: ResultadoSessao[];
let segundos: number[];

function iniciar(mimeSolicitado = WEBM): SessaoGravacao {
  const retorno = iniciarSessaoGravacao({
    stream,
    mimeSolicitado,
    aoTempo: (valor) => segundos.push(valor),
    aoConcluir: (resultado) => resultados.push(resultado),
  });
  if (!retorno.ok) throw new Error(`sessão não iniciou: ${retorno.motivo}`);
  return retorno.sessao;
}

function gravador(): GravadorFalso {
  const instancia = GravadorFalso.instancias[0];
  if (instancia === undefined) throw new Error("nenhum gravador criado");
  return instancia;
}

function faixasEncerradas(): boolean {
  return stream.faixas.every((faixa) => faixa.readyState === "ended");
}

beforeEach(() => {
  vi.useFakeTimers();
  instalarGravador(WEBM);
  stream = criarStreamFalso(2);
  resultados = [];
  segundos = [];
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("iniciarSessaoGravacao — início", () => {
  it("cria o gravador com o formato solicitado, intervalo de 1 s e bitrate de voz, sem encerrar o microfone", () => {
    iniciar();

    expect(gravador().opcoes).toEqual({ mimeType: WEBM, audioBitsPerSecond: 64_000 });
    expect(gravador().chamadasDeStart).toEqual([1000]);
    expect(gravador().state).toBe("recording");
    expect(stream.faixas.every((faixa) => faixa.readyState === "live")).toBe(true);
  });

  it("libera todas as faixas e informa falha quando o gravador não pode ser criado", () => {
    GravadorFalso.falharNoConstrutor = new DOMException("sem suporte", "NotSupportedError");

    const retorno = iniciarSessaoGravacao({
      stream,
      mimeSolicitado: WEBM,
      aoTempo: () => undefined,
      aoConcluir: () => undefined,
    });

    expect(retorno).toEqual({ ok: false, motivo: "gravador" });
    expect(faixasEncerradas()).toBe(true);
  });

  it("recusa antes de gravar quando o formato efetivo do gravador é incompatível com o contrato", () => {
    GravadorFalso.mimeTypeEfetivo = "video/webm;codecs=vp8";

    const retorno = iniciarSessaoGravacao({
      stream,
      mimeSolicitado: WEBM,
      aoTempo: () => undefined,
      aoConcluir: () => undefined,
    });

    expect(retorno).toEqual({ ok: false, motivo: "formato" });
    expect(faixasEncerradas()).toBe(true);
    expect(gravador().chamadasDeStart).toEqual([]);
  });
});

describe("iniciarSessaoGravacao — parada normal", () => {
  it("preserva o último bloco entregue depois de stop() e libera todas as faixas", async () => {
    const sessao = iniciar();
    gravador().emitirDados(Uint8Array.of(1, 2));
    gravador().emitirDados(Uint8Array.of(3));

    sessao.parar();
    expect(gravador().chamadasDeStop).toBe(1);
    expect(resultados).toEqual([]);

    gravador().finalizarComDados(Uint8Array.of(4, 5));

    expect(resultados).toHaveLength(1);
    const resultado = resultados[0];
    if (resultado?.tipo !== "audio") throw new Error("esperava áudio");
    expect(Array.from(await lerBytes(resultado.blob))).toEqual([1, 2, 3, 4, 5]);
    expect(resultado.blob.type).toBe(WEBM);
    expect(resultado.mime).toBe(WEBM);
    expect(faixasEncerradas()).toBe(true);
  });

  it("usa o mimeType efetivo do gravador quando ele é compatível", async () => {
    GravadorFalso.mimeTypeEfetivo = "audio/webm";
    const sessao = iniciar();
    gravador().emitirDados(1);

    sessao.parar();
    gravador().emitirParada();

    const resultado = resultados[0];
    if (resultado?.tipo !== "audio") throw new Error("esperava áudio");
    expect(resultado.mime).toBe("audio/webm");
    expect(resultado.blob.type).toBe("audio/webm");
  });

  it("mantém o formato solicitado quando o gravador não informa mimeType", () => {
    GravadorFalso.mimeTypeEfetivo = "";
    const sessao = iniciar("audio/mp4");
    gravador().emitirDados(1);

    sessao.parar();
    gravador().emitirParada();

    const resultado = resultados[0];
    if (resultado?.tipo !== "audio") throw new Error("esperava áudio");
    expect(resultado.mime).toBe("audio/mp4");
  });

  it("rejeita gravação vazia", () => {
    const sessao = iniciar();

    sessao.parar();
    gravador().emitirParada();

    expect(resultados).toEqual([{ tipo: "erro", motivo: "vazio" }]);
    expect(faixasEncerradas()).toBe(true);
  });

  it("ignora blocos de tamanho zero ao decidir se a gravação está vazia", () => {
    const sessao = iniciar();
    gravador().emitirDados(0);

    sessao.parar();
    gravador().emitirParada();

    expect(resultados).toEqual([{ tipo: "erro", motivo: "vazio" }]);
  });

  it("não chama stop() duas vezes nem conclui duas vezes em parar repetido", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);

    sessao.parar();
    sessao.parar();
    gravador().emitirParada();
    gravador().emitirParada();

    expect(gravador().chamadasDeStop).toBe(1);
    expect(resultados).toHaveLength(1);
  });

  it("não promove blocos parciais a áudio quando o gravador já está inativo ao parar", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);
    gravador().state = "inactive";

    expect(() => sessao.parar()).not.toThrow();

    expect(gravador().chamadasDeStop).toBe(0);
    expect(resultados).toEqual([{ tipo: "erro", motivo: "gravador" }]);
    expect(faixasEncerradas()).toBe(true);
    expect(vi.getTimerCount()).toBe(0);
  });

  it("não conclui a gravação com blocos intermediários nem antes do evento stop", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);
    gravador().emitirDados(20);
    vi.advanceTimersByTime(5_000);

    expect(resultados).toEqual([]);

    sessao.parar();
    gravador().emitirDados(30);

    expect(resultados).toEqual([]);
    expect(faixasEncerradas()).toBe(false);

    gravador().emitirParada();

    expect(resultados).toHaveLength(1);
    expect(faixasEncerradas()).toBe(true);
  });

  it("ignora blocos e eventos de parada recebidos depois da conclusão", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);
    sessao.parar();
    gravador().emitirParada();

    gravador().emitirDados(10);
    gravador().emitirParada();
    gravador().emitirErro();

    expect(resultados).toHaveLength(1);
    expect(resultados[0]?.tipo).toBe("audio");
  });
});

describe("iniciarSessaoGravacao — interrupção espontânea", () => {
  it("não entrega áudio quando o gravador dispara stop sem parada solicitada", () => {
    iniciar();
    gravador().emitirDados(10);
    gravador().emitirDados(10);

    gravador().state = "inactive";
    gravador().emitirParada();

    expect(resultados).toEqual([{ tipo: "erro", motivo: "gravador" }]);
    expect(faixasEncerradas()).toBe(true);
    expect(vi.getTimerCount()).toBe(0);
    expect(gravador().ondataavailable).toBeNull();
    expect(gravador().onstop).toBeNull();
  });

  it("não entrega áudio quando o stop espontâneo ocorre com o último bloco já recebido", () => {
    iniciar();

    gravador().finalizarComDados(10);

    expect(resultados).toEqual([{ tipo: "erro", motivo: "gravador" }]);
    expect(faixasEncerradas()).toBe(true);
  });

  it("não entrega áudio e não conclui duas vezes se o stop espontâneo se repete", () => {
    iniciar();
    gravador().emitirDados(10);

    gravador().emitirParada();
    gravador().emitirParada();

    expect(resultados).toEqual([{ tipo: "erro", motivo: "gravador" }]);
  });

  it("o stop espontâneo ocorrido antes do limite de 60 s não deixa o relógio produzir nova conclusão", () => {
    iniciar();
    gravador().emitirDados(10);
    gravador().emitirParada();

    vi.advanceTimersByTime(120_000);

    expect(resultados).toHaveLength(1);
    expect(resultados[0]).toEqual({ tipo: "erro", motivo: "gravador" });
  });
});

function encerrarFontesDeAudio(): void {
  for (const faixa of stream.faixas) faixa.readyState = "ended";
}

describe("iniciarSessaoGravacao — fonte de áudio encerrada com o gravador ainda ativo", () => {
  it("parada manual com todas as faixas encerradas não entrega áudio, interrompe o gravador e libera os recursos", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);
    gravador().emitirDados(10);
    encerrarFontesDeAudio();
    expect(gravador().state).toBe("recording");

    sessao.parar();
    gravador().finalizarComDados(10);

    expect(resultados).toEqual([{ tipo: "erro", motivo: "gravador" }]);
    expect(gravador().chamadasDeStop).toBe(1);
    expect(faixasEncerradas()).toBe(true);
    expect(vi.getTimerCount()).toBe(0);
    expect(gravador().ondataavailable).toBeNull();
    expect(gravador().onstop).toBeNull();
    expect(gravador().onerror).toBeNull();
  });

  it("limite de 60 s com todas as faixas encerradas não entrega áudio", () => {
    iniciar();
    gravador().emitirDados(10);
    encerrarFontesDeAudio();

    vi.advanceTimersByTime(60_000);
    gravador().finalizarComDados(10);
    vi.advanceTimersByTime(120_000);

    expect(resultados).toEqual([{ tipo: "erro", motivo: "gravador" }]);
    expect(faixasEncerradas()).toBe(true);
    expect(vi.getTimerCount()).toBe(0);
  });

  it("faixa encerrada entre o pedido de parada e o evento stop não entrega áudio", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);
    sessao.parar();

    encerrarFontesDeAudio();
    gravador().finalizarComDados(10);

    expect(resultados).toEqual([{ tipo: "erro", motivo: "gravador" }]);
    expect(faixasEncerradas()).toBe(true);
  });

  it("não rejeita a parada quando ainda resta uma faixa de áudio ativa", async () => {
    const sessao = iniciar();
    gravador().emitirDados(Uint8Array.of(1));
    const primeira = stream.faixas[0];
    if (primeira === undefined) throw new Error("faixa ausente");
    primeira.readyState = "ended";

    sessao.parar();
    gravador().finalizarComDados(Uint8Array.of(2));

    const resultado = resultados[0];
    if (resultado?.tipo !== "audio") throw new Error("esperava áudio");
    expect(Array.from(await lerBytes(resultado.blob))).toEqual([1, 2]);
  });

  it("a limpeza das faixas feita pela própria sessão depois da conclusão válida não gera segunda conclusão", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);
    sessao.parar();
    gravador().emitirParada();
    expect(faixasEncerradas()).toBe(true);

    gravador().emitirParada();
    sessao.parar();
    vi.advanceTimersByTime(120_000);

    expect(resultados).toHaveLength(1);
    expect(resultados[0]?.tipo).toBe("audio");
  });

  it("cancelar com todas as faixas encerradas não entrega resultado", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);
    encerrarFontesDeAudio();

    sessao.cancelar();
    gravador().finalizarComDados(10);

    expect(resultados).toEqual([]);
    expect(gravador().chamadasDeStop).toBe(1);
  });

  it("erro do gravador com as faixas encerradas conclui uma única vez", () => {
    iniciar();
    gravador().emitirDados(10);
    encerrarFontesDeAudio();

    gravador().emitirErro();
    gravador().emitirErro();
    gravador().emitirParada();

    expect(resultados).toEqual([{ tipo: "erro", motivo: "gravador" }]);
  });
});

describe("iniciarSessaoGravacao — limite de tamanho", () => {
  it("aceita áudio exatamente no limite de 2 MiB", () => {
    const sessao = iniciar();
    gravador().emitirDados(LIMITE_BYTES - 1);
    gravador().emitirDados(1);

    sessao.parar();
    gravador().emitirParada();

    const resultado = resultados[0];
    if (resultado?.tipo !== "audio") throw new Error("esperava áudio");
    expect(resultado.blob.size).toBe(LIMITE_BYTES);
    expect(gravador().chamadasDeStop).toBe(1);
  });

  it("interrompe a gravação ao ultrapassar o limite, descarta o áudio e libera as faixas", () => {
    iniciar();
    gravador().emitirDados(LIMITE_BYTES);

    gravador().emitirDados(1);

    expect(gravador().chamadasDeStop).toBe(1);
    gravador().emitirDados(500);
    gravador().emitirParada();
    expect(resultados).toEqual([{ tipo: "erro", motivo: "tamanho-excedido" }]);
    expect(faixasEncerradas()).toBe(true);
  });
});

describe("iniciarSessaoGravacao — limite de duração", () => {
  it("encerra normalmente aos 60 s e preserva o áudio gravado até então", async () => {
    iniciar();
    gravador().emitirDados(Uint8Array.of(9));

    vi.advanceTimersByTime(59_500);
    expect(gravador().chamadasDeStop).toBe(0);

    vi.advanceTimersByTime(500);
    expect(gravador().chamadasDeStop).toBe(1);

    gravador().finalizarComDados(Uint8Array.of(8));
    const resultado = resultados[0];
    if (resultado?.tipo !== "audio") throw new Error("esperava áudio");
    expect(Array.from(await lerBytes(resultado.blob))).toEqual([9, 8]);
    expect(resultado.duracaoMs).toBeGreaterThanOrEqual(60_000);
    expect(faixasEncerradas()).toBe(true);
  });

  it("informa a duração em segundos inteiros, sem repetir o mesmo valor", () => {
    iniciar();

    vi.advanceTimersByTime(3_100);

    expect(segundos).toEqual([1, 2, 3]);
  });

  it("para de medir o tempo depois da parada", () => {
    const sessao = iniciar();
    gravador().emitirDados(1);
    sessao.parar();
    gravador().emitirParada();
    segundos.length = 0;

    vi.advanceTimersByTime(10_000);

    expect(segundos).toEqual([]);
    expect(vi.getTimerCount()).toBe(0);
  });
});

describe("iniciarSessaoGravacao — cancelamento e falhas", () => {
  it("cancelar encerra o gravador, libera todas as faixas e ignora eventos tardios", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);

    sessao.cancelar();
    gravador().finalizarComDados(10);
    gravador().emitirErro();
    vi.advanceTimersByTime(120_000);

    expect(gravador().chamadasDeStop).toBe(1);
    expect(faixasEncerradas()).toBe(true);
    expect(resultados).toEqual([]);
    expect(gravador().ondataavailable).toBeNull();
    expect(gravador().onstop).toBeNull();
    expect(gravador().onerror).toBeNull();
    expect(vi.getTimerCount()).toBe(0);
  });

  it("cancelar não chama stop() quando o gravador já está inativo", () => {
    const sessao = iniciar();
    gravador().state = "inactive";

    expect(() => sessao.cancelar()).not.toThrow();

    expect(gravador().chamadasDeStop).toBe(0);
    expect(faixasEncerradas()).toBe(true);
  });

  it("cancelar durante a finalização descarta o áudio e não entrega resultado", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);
    sessao.parar();

    sessao.cancelar();
    gravador().finalizarComDados(10);

    expect(resultados).toEqual([]);
    expect(faixasEncerradas()).toBe(true);
    expect(vi.getTimerCount()).toBe(0);
  });

  it("cancelar depois da conclusão não altera o resultado entregue", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);
    sessao.parar();
    gravador().emitirParada();

    sessao.cancelar();

    expect(resultados).toHaveLength(1);
    expect(resultados[0]?.tipo).toBe("audio");
  });

  it("erro do MediaRecorder conclui com falha, libera as faixas e descarta o áudio parcial", () => {
    iniciar();
    gravador().emitirDados(10);
    gravador().state = "inactive";

    gravador().emitirErro();
    gravador().emitirParada();

    expect(resultados).toEqual([{ tipo: "erro", motivo: "gravador" }]);
    expect(gravador().chamadasDeStop).toBe(0);
    expect(faixasEncerradas()).toBe(true);
    expect(vi.getTimerCount()).toBe(0);
  });

  it("erro do MediaRecorder com gravador ainda ativo o interrompe uma única vez", () => {
    iniciar();

    gravador().emitirErro();

    expect(gravador().chamadasDeStop).toBe(1);
    expect(resultados).toEqual([{ tipo: "erro", motivo: "gravador" }]);
  });

  it("falha de stop() conclui com erro e libera as faixas", () => {
    const sessao = iniciar();
    gravador().emitirDados(10);
    gravador().stop = () => {
      throw new DOMException("estado inválido", "InvalidStateError");
    };

    sessao.parar();

    expect(resultados).toEqual([{ tipo: "erro", motivo: "gravador" }]);
    expect(faixasEncerradas()).toBe(true);
  });
});
