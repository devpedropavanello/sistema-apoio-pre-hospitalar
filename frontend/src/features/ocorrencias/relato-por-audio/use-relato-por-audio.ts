"use client";

import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from "react";

import { transcreverAudio } from "./cliente-transcricao";
import {
  AVISO_TRANSCRICAO_CANCELADA,
  MENSAGENS_INDISPONIVEL,
  mensagemDeGravacao,
  mensagemDePermissao,
  mensagemDeTempoEsgotado,
  mensagemDeTranscricao,
  type MensagemDeErro,
} from "./mensagens";
import {
  iniciarSessaoGravacao,
  liberarFaixas,
  type ResultadoSessao,
  type SessaoGravacao,
} from "./sessao-gravacao";
import {
  avaliarSuporte,
  classificarFalhaDePermissao,
  escolherFormatoDeGravacao,
  type MotivoIndisponivel,
  type SuporteDeAudio,
} from "./suporte-audio";

export const PRAZO_DA_TRANSCRICAO_MS = 35_000;

export type AudioGravado = {
  readonly url: string;
  readonly blob: Blob;
  readonly mime: string;
  readonly duracaoSegundos: number;
  readonly tamanhoBytes: number;
};

export type EstadoRelato =
  | { readonly situacao: "indisponivel"; readonly motivo: MotivoIndisponivel }
  | { readonly situacao: "ocioso" }
  | { readonly situacao: "solicitando-permissao" }
  | { readonly situacao: "gravando"; readonly segundos: number }
  | { readonly situacao: "finalizando" }
  | { readonly situacao: "audio-pronto"; readonly audio: AudioGravado; readonly aviso?: string }
  | { readonly situacao: "transcrevendo"; readonly audio: AudioGravado }
  | { readonly situacao: "transcrito"; readonly audio: AudioGravado; readonly texto: string }
  | { readonly situacao: "erro"; readonly erro: MensagemDeErro; readonly audio?: AudioGravado };

export type RelatoPorAudio = {
  estado: EstadoRelato;
  iniciar: () => Promise<void>;
  parar: () => void;
  descartar: () => void;
  transcrever: () => Promise<void>;
  cancelarTranscricao: () => void;
};

const OCIOSO: EstadoRelato = { situacao: "ocioso" };
const SOLICITANDO: EstadoRelato = { situacao: "solicitando-permissao" };
const FINALIZANDO: EstadoRelato = { situacao: "finalizando" };

type OperacaoDeTranscricao = { readonly encerrar: () => void };

const assinarNada = (): (() => void) => () => undefined;
const suporteNoServidor = (): SuporteDeAudio => "disponivel";

function audioParaTranscrever(estado: EstadoRelato): AudioGravado | undefined {
  if (estado.situacao === "audio-pronto") {
    return estado.audio;
  }
  if (estado.situacao === "erro" && estado.erro.podeTentarNovamente) {
    return estado.audio;
  }
  return undefined;
}

export function useRelatoPorAudio(): RelatoPorAudio {
  const suporte = useSyncExternalStore(assinarNada, avaliarSuporte, suporteNoServidor);
  const [estadoInterno, definirEstado] = useState<EstadoRelato>(OCIOSO);
  const estadoAtual = useRef<EstadoRelato>(OCIOSO);
  const geracao = useRef(0);
  const montado = useRef(false);
  const sessao = useRef<SessaoGravacao | undefined>(undefined);
  const transcricao = useRef<OperacaoDeTranscricao | undefined>(undefined);
  const urlAtual = useRef<string | undefined>(undefined);

  const mudar = useCallback((novo: EstadoRelato) => {
    if (!montado.current) {
      return;
    }
    estadoAtual.current = novo;
    definirEstado(novo);
  }, []);

  const vigente = useCallback((operacao: number) => montado.current && geracao.current === operacao, []);

  const encerrarOperacoes = useCallback(() => {
    geracao.current += 1;
    sessao.current?.cancelar();
    sessao.current = undefined;
    transcricao.current?.encerrar();
    transcricao.current = undefined;
  }, []);

  const revogarUrl = useCallback(() => {
    if (urlAtual.current !== undefined) {
      URL.revokeObjectURL(urlAtual.current);
      urlAtual.current = undefined;
    }
  }, []);

  useEffect(() => {
    montado.current = true;
    return () => {
      montado.current = false;
      encerrarOperacoes();
      revogarUrl();
    };
  }, [encerrarOperacoes, revogarUrl]);

  const executarTranscricao = useCallback(
    async (audio: AudioGravado) => {
      encerrarOperacoes();
      const operacao = geracao.current;
      const controlador = new AbortController();
      const prazo = { esgotado: false };
      const temporizador = setTimeout(() => {
        prazo.esgotado = true;
        controlador.abort();
      }, PRAZO_DA_TRANSCRICAO_MS);
      transcricao.current = {
        encerrar: () => {
          clearTimeout(temporizador);
          controlador.abort();
        },
      };
      mudar({ situacao: "transcrevendo", audio });

      const resultado = await transcreverAudio({ blob: audio.blob, mime: audio.mime, signal: controlador.signal });
      clearTimeout(temporizador);
      if (!vigente(operacao)) {
        return;
      }
      transcricao.current = undefined;

      if (resultado.tipo === "texto") {
        mudar({ situacao: "transcrito", audio, texto: resultado.texto });
      } else if (resultado.tipo === "abortada" && prazo.esgotado) {
        mudar({ situacao: "erro", erro: mensagemDeTempoEsgotado(), audio });
      } else {
        mudar({ situacao: "erro", erro: mensagemDeTranscricao(resultado), audio });
      }
    },
    [encerrarOperacoes, mudar, vigente],
  );

  const concluirGravacao = useCallback(
    (operacao: number, resultado: ResultadoSessao) => {
      if (!vigente(operacao)) {
        return;
      }
      sessao.current = undefined;
      if (resultado.tipo === "erro") {
        mudar({ situacao: "erro", erro: mensagemDeGravacao(resultado.motivo) });
        return;
      }
      const url = URL.createObjectURL(resultado.blob);
      urlAtual.current = url;
      void executarTranscricao({
        url,
        blob: resultado.blob,
        mime: resultado.mime,
        duracaoSegundos: Math.round(resultado.duracaoMs / 1_000),
        tamanhoBytes: resultado.blob.size,
      });
    },
    [executarTranscricao, mudar, vigente],
  );

  const iniciar = useCallback(async () => {
    const { situacao } = estadoAtual.current;
    if (situacao !== "ocioso" && situacao !== "audio-pronto" && situacao !== "transcrito" && situacao !== "erro") {
      return;
    }
    const suporteAtual = avaliarSuporte();
    const formato = escolherFormatoDeGravacao();
    if (suporteAtual !== "disponivel" || formato === undefined) {
      const motivo = suporteAtual === "disponivel" ? "formato-incompativel" : suporteAtual;
      mudar({ situacao: "erro", erro: { mensagem: MENSAGENS_INDISPONIVEL[motivo], podeTentarNovamente: false } });
      return;
    }

    encerrarOperacoes();
    revogarUrl();
    const operacao = geracao.current;
    mudar(SOLICITANDO);

    let stream: MediaStream;
    try {
      stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    } catch (falha) {
      if (vigente(operacao)) {
        mudar({ situacao: "erro", erro: mensagemDePermissao(classificarFalhaDePermissao(falha)) });
      }
      return;
    }
    if (!vigente(operacao)) {
      liberarFaixas(stream);
      return;
    }

    const inicio = iniciarSessaoGravacao({
      stream,
      mimeSolicitado: formato,
      aoTempo: (segundos) => {
        if (vigente(operacao) && estadoAtual.current.situacao === "gravando") {
          mudar({ situacao: "gravando", segundos });
        }
      },
      aoFinalizar: () => {
        if (vigente(operacao) && estadoAtual.current.situacao === "gravando") {
          mudar(FINALIZANDO);
        }
      },
      aoConcluir: (resultado) => concluirGravacao(operacao, resultado),
    });
    if (!inicio.ok) {
      mudar({ situacao: "erro", erro: mensagemDeGravacao(inicio.motivo) });
      return;
    }
    sessao.current = inicio.sessao;
    mudar({ situacao: "gravando", segundos: 0 });
  }, [concluirGravacao, encerrarOperacoes, mudar, revogarUrl, vigente]);

  const parar = useCallback(() => {
    if (estadoAtual.current.situacao !== "gravando") {
      return;
    }
    sessao.current?.parar();
  }, []);

  const descartar = useCallback(() => {
    encerrarOperacoes();
    revogarUrl();
    mudar(OCIOSO);
  }, [encerrarOperacoes, mudar, revogarUrl]);

  const transcrever = useCallback(async () => {
    const audio = audioParaTranscrever(estadoAtual.current);
    if (audio === undefined) {
      return;
    }
    await executarTranscricao(audio);
  }, [executarTranscricao]);

  const cancelarTranscricao = useCallback(() => {
    const atual = estadoAtual.current;
    if (atual.situacao !== "transcrevendo") {
      return;
    }
    encerrarOperacoes();
    mudar({ situacao: "audio-pronto", audio: atual.audio, aviso: AVISO_TRANSCRICAO_CANCELADA });
  }, [encerrarOperacoes, mudar]);

  const estado: EstadoRelato =
    estadoInterno.situacao === "ocioso" && suporte !== "disponivel"
      ? { situacao: "indisponivel", motivo: suporte }
      : estadoInterno;

  return { estado, iniciar, parar, descartar, transcrever, cancelarTranscricao };
}
