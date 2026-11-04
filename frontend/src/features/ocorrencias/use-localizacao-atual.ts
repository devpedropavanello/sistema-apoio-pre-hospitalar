"use client";

import { useCallback, useEffect, useRef, useState } from "react";

export type Coordenadas = {
  readonly latitude: number;
  readonly longitude: number;
};

export type MotivoDaFalha =
  | "indisponivel"
  | "permissao-negada"
  | "posicao-indisponivel"
  | "tempo-esgotado"
  | "coordenadas-invalidas";

export type EstadoLocalizacao =
  | { readonly situacao: "inativa" }
  | { readonly situacao: "capturando" }
  | { readonly situacao: "obtida"; readonly coordenadas: Coordenadas }
  | { readonly situacao: "falha"; readonly motivo: MotivoDaFalha };

const OPCOES_DE_CAPTURA: PositionOptions = {
  enableHighAccuracy: true,
  timeout: 15_000,
  maximumAge: 0,
};

const PERMISSAO_NEGADA = 1;
const TEMPO_ESGOTADO = 3;

const LIMITE_LATITUDE = 90;
const LIMITE_LONGITUDE = 180;

const INATIVA: EstadoLocalizacao = { situacao: "inativa" };
const CAPTURANDO: EstadoLocalizacao = { situacao: "capturando" };

function falha(motivo: MotivoDaFalha): EstadoLocalizacao {
  return { situacao: "falha", motivo };
}

function coordenadaValida(valor: unknown, limite: number): valor is number {
  return typeof valor === "number" && Number.isFinite(valor) && valor >= -limite && valor <= limite;
}

function extrairCoordenadas(posicao: unknown): Coordenadas | undefined {
  const coords = (posicao as { coords?: { latitude?: unknown; longitude?: unknown } } | null | undefined)?.coords;
  const latitude = coords?.latitude;
  const longitude = coords?.longitude;
  if (coordenadaValida(latitude, LIMITE_LATITUDE) && coordenadaValida(longitude, LIMITE_LONGITUDE)) {
    return { latitude, longitude };
  }
  return undefined;
}

function motivoDoErro(erro: unknown): MotivoDaFalha {
  const codigo = (erro as { code?: unknown } | null | undefined)?.code;
  if (codigo === PERMISSAO_NEGADA) return "permissao-negada";
  if (codigo === TEMPO_ESGOTADO) return "tempo-esgotado";
  return "posicao-indisponivel";
}

export type LocalizacaoAtual = {
  estado: EstadoLocalizacao;
  capturar: () => void;
  descartar: () => void;
  cancelarCapturaPendente: () => void;
};

export function useLocalizacaoAtual(): LocalizacaoAtual {
  const [estado, setEstado] = useState<EstadoLocalizacao>(INATIVA);
  const solicitacaoAtual = useRef(0);
  const capturaPendente = useRef(false);

  useEffect(() => {
    const solicitacao = solicitacaoAtual;
    return () => {
      solicitacao.current += 1;
    };
  }, []);

  const descartar = useCallback(() => {
    solicitacaoAtual.current += 1;
    capturaPendente.current = false;
    setEstado(INATIVA);
  }, []);

  const cancelarCapturaPendente = useCallback(() => {
    if (capturaPendente.current) {
      descartar();
    }
  }, [descartar]);

  const capturar = useCallback(() => {
    if (capturaPendente.current) {
      return;
    }
    const geolocalizacao = typeof navigator === "undefined" ? undefined : navigator.geolocation;
    if (!geolocalizacao) {
      setEstado(falha("indisponivel"));
      return;
    }

    solicitacaoAtual.current += 1;
    const solicitacao = solicitacaoAtual.current;
    capturaPendente.current = true;
    setEstado(CAPTURANDO);

    const concluir = (resultado: EstadoLocalizacao): void => {
      if (solicitacao !== solicitacaoAtual.current) {
        return;
      }
      capturaPendente.current = false;
      setEstado(resultado);
    };

    try {
      geolocalizacao.getCurrentPosition(
        (posicao) => {
          const coordenadas = extrairCoordenadas(posicao);
          concluir(
            coordenadas === undefined
              ? falha("coordenadas-invalidas")
              : { situacao: "obtida", coordenadas },
          );
        },
        (erro) => concluir(falha(motivoDoErro(erro))),
        OPCOES_DE_CAPTURA,
      );
    } catch {
      concluir(falha("indisponivel"));
    }
  }, []);

  return { estado, capturar, descartar, cancelarCapturaPendente };
}
