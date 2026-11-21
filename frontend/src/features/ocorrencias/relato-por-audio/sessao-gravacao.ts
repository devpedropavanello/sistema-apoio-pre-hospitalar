import { validarFormatoDeAudio } from "../../../lib/transcricao/formato-audio";
import { LIMITE_DURACAO_MS, LIMITE_TAMANHO_BYTES } from "./suporte-audio";

const INTERVALO_DE_BLOCOS_MS = 1_000;
const INTERVALO_DO_RELOGIO_MS = 250;
const BITS_POR_SEGUNDO = 64_000;

export type MotivoDeFalhaDaSessao = "gravador" | "formato" | "vazio" | "tamanho-excedido";

export type ResultadoSessao =
  | { readonly tipo: "audio"; readonly blob: Blob; readonly mime: string; readonly duracaoMs: number }
  | { readonly tipo: "erro"; readonly motivo: MotivoDeFalhaDaSessao };

export type SessaoGravacao = {
  parar: () => void;
  cancelar: () => void;
};

export type OpcoesDaSessao = {
  stream: MediaStream;
  mimeSolicitado: string;
  aoTempo: (segundos: number) => void;
  aoFinalizar?: () => void;
  aoConcluir: (resultado: ResultadoSessao) => void;
};

export type InicioDaSessao =
  | { readonly ok: true; readonly sessao: SessaoGravacao }
  | { readonly ok: false; readonly motivo: "gravador" | "formato" };

export function liberarFaixas(stream: MediaStream): void {
  for (const faixa of stream.getTracks()) {
    try {
      faixa.stop();
    } catch {
      continue;
    }
  }
}

function formatoEfetivo(informado: string, solicitado: string): string | undefined {
  return validarFormatoDeAudio(informado.trim() === "" ? solicitado : informado);
}

export function iniciarSessaoGravacao({
  stream,
  mimeSolicitado,
  aoTempo,
  aoFinalizar,
  aoConcluir,
}: OpcoesDaSessao): InicioDaSessao {
  let gravador: MediaRecorder;
  try {
    gravador = new MediaRecorder(stream, { mimeType: mimeSolicitado, audioBitsPerSecond: BITS_POR_SEGUNDO });
  } catch {
    liberarFaixas(stream);
    return { ok: false, motivo: "gravador" };
  }

  const formato = formatoEfetivo(gravador.mimeType, mimeSolicitado);
  if (formato === undefined) {
    liberarFaixas(stream);
    return { ok: false, motivo: "formato" };
  }
  const mime: string = formato;

  const blocos: Blob[] = [];
  let bytesAcumulados = 0;
  let encerrada = false;
  let parando = false;
  let falha: MotivoDeFalhaDaSessao | undefined;
  let ultimoSegundo = 0;
  const inicio = performance.now();

  function encerrarRecursos(): void {
    encerrada = true;
    clearInterval(relogio);
    gravador.ondataavailable = null;
    gravador.onstop = null;
    gravador.onerror = null;
    liberarFaixas(stream);
  }

  function interromperGravador(): boolean {
    if (gravador.state === "inactive") {
      return true;
    }
    try {
      gravador.stop();
      return true;
    } catch {
      return false;
    }
  }

  function fontesDeAudioEncerradas(): boolean {
    const faixas = stream.getAudioTracks();
    return faixas.length > 0 && faixas.every((faixa) => faixa.readyState === "ended");
  }

  function concluir(resultado: ResultadoSessao): void {
    if (encerrada) {
      return;
    }
    encerrarRecursos();
    blocos.length = 0;
    aoConcluir(resultado);
  }

  function concluirComFalha(motivo: MotivoDeFalhaDaSessao): void {
    concluir({ tipo: "erro", motivo });
  }

  function montarResultado(): ResultadoSessao {
    if (falha !== undefined) {
      return { tipo: "erro", motivo: falha };
    }
    if (fontesDeAudioEncerradas()) {
      return { tipo: "erro", motivo: "gravador" };
    }
    if (bytesAcumulados === 0) {
      return { tipo: "erro", motivo: "vazio" };
    }
    const blob = new Blob(blocos, { type: mime });
    return { tipo: "audio", blob, mime, duracaoMs: performance.now() - inicio };
  }

  function iniciarParada(): void {
    parando = true;
    clearInterval(relogio);
    aoFinalizar?.();
  }

  function parar(): void {
    if (encerrada || parando) {
      return;
    }
    iniciarParada();
    if (gravador.state === "inactive") {
      concluirComFalha("gravador");
      return;
    }
    if (fontesDeAudioEncerradas()) {
      interromperGravador();
      concluirComFalha("gravador");
      return;
    }
    if (!interromperGravador()) {
      concluirComFalha("gravador");
    }
  }

  function cancelar(): void {
    if (encerrada) {
      return;
    }
    encerrarRecursos();
    interromperGravador();
    blocos.length = 0;
  }

  const relogio = setInterval(() => {
    const decorrido = performance.now() - inicio;
    const segundo = Math.floor(decorrido / 1_000);
    if (segundo !== ultimoSegundo) {
      ultimoSegundo = segundo;
      aoTempo(segundo);
    }
    if (decorrido >= LIMITE_DURACAO_MS) {
      parar();
    }
  }, INTERVALO_DO_RELOGIO_MS);

  gravador.ondataavailable = (evento) => {
    if (falha !== undefined || evento.data.size === 0) {
      return;
    }
    bytesAcumulados += evento.data.size;
    if (bytesAcumulados > LIMITE_TAMANHO_BYTES) {
      falha = "tamanho-excedido";
      blocos.length = 0;
      if (!parando) {
        iniciarParada();
      }
      if (!interromperGravador()) {
        concluirComFalha("tamanho-excedido");
      }
      return;
    }
    blocos.push(evento.data);
  };
  gravador.onstop = () => concluir(parando ? montarResultado() : { tipo: "erro", motivo: "gravador" });
  gravador.onerror = () => {
    interromperGravador();
    concluirComFalha("gravador");
  };

  try {
    gravador.start(INTERVALO_DE_BLOCOS_MS);
  } catch {
    encerrarRecursos();
    return { ok: false, motivo: "gravador" };
  }

  return { ok: true, sessao: { parar, cancelar } };
}
