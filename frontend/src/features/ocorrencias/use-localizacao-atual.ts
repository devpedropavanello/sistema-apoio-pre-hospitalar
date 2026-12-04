"use client";

import { useCallback, useEffect, useRef, useState } from "react";

import { precisaoValida } from "./localizacao-registro";

export type Coordenadas = {
  readonly latitude: number;
  readonly longitude: number;
};

export type MotivoDaFalha =
  | "indisponivel"
  | "contexto-inseguro"
  | "permissao-negada"
  | "posicao-indisponivel"
  | "tempo-esgotado"
  | "coordenadas-invalidas";

export type EstadoLocalizacao =
  | { readonly situacao: "inativa" }
  | { readonly situacao: "capturando" }
  | {
      readonly situacao: "obtida";
      readonly captura: number;
      readonly coordenadas: Coordenadas;
      readonly precisaoMetros?: number;
    }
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

type Leitura = { readonly coordenadas: Coordenadas; readonly precisaoMetros?: number };

function extrairLeitura(posicao: unknown): Leitura | undefined {
  const coords = (
    posicao as { coords?: { latitude?: unknown; longitude?: unknown; accuracy?: unknown } } | null | undefined
  )?.coords;
  const latitude = coords?.latitude;
  const longitude = coords?.longitude;
  if (!coordenadaValida(latitude, LIMITE_LATITUDE) || !coordenadaValida(longitude, LIMITE_LONGITUDE)) {
    return undefined;
  }
  const precisao = coords?.accuracy;
  return precisaoValida(precisao)
    ? { coordenadas: { latitude, longitude }, precisaoMetros: precisao }
    : { coordenadas: { latitude, longitude } };
}

function contextoInseguro(): boolean {
  return typeof window !== "undefined" && window.isSecureContext === false;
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
  cancelarCapturaPendente: (estadoSerializado: EstadoLocalizacao) => void;
};

export function useLocalizacaoAtual(): LocalizacaoAtual {
  const [estado, setEstado] = useState<EstadoLocalizacao>(INATIVA);
  const solicitacaoAtual = useRef(0);
  const capturaPendente = useRef(false);
  const estadoPublicado = useRef<EstadoLocalizacao>(INATIVA);

  const publicar = useCallback((proximo: EstadoLocalizacao) => {
    estadoPublicado.current = proximo;
    setEstado(proximo);
  }, []);

  useEffect(() => {
    const solicitacao = solicitacaoAtual;
    return () => {
      solicitacao.current += 1;
    };
  }, []);

  const descartar = useCallback(() => {
    solicitacaoAtual.current += 1;
    capturaPendente.current = false;
    publicar(INATIVA);
  }, [publicar]);

  const cancelarCapturaPendente = useCallback(
    (estadoSerializado: EstadoLocalizacao) => {
      if (capturaPendente.current || estadoSerializado !== estadoPublicado.current) {
        descartar();
      }
    },
    [descartar],
  );

  const capturar = useCallback(() => {
    if (capturaPendente.current) {
      return;
    }
    if (contextoInseguro()) {
      publicar(falha("contexto-inseguro"));
      return;
    }
    const geolocalizacao = typeof navigator === "undefined" ? undefined : navigator.geolocation;
    if (!geolocalizacao) {
      publicar(falha("indisponivel"));
      return;
    }

    solicitacaoAtual.current += 1;
    const solicitacao = solicitacaoAtual.current;
    capturaPendente.current = true;
    publicar(CAPTURANDO);

    const concluir = (resultado: EstadoLocalizacao): void => {
      if (solicitacao !== solicitacaoAtual.current) {
        return;
      }
      capturaPendente.current = false;
      publicar(resultado);
    };

    try {
      geolocalizacao.getCurrentPosition(
        (posicao) => {
          const leitura = extrairLeitura(posicao);
          concluir(
            leitura === undefined
              ? falha("coordenadas-invalidas")
              : { situacao: "obtida", captura: solicitacao, ...leitura },
          );
        },
        (erro) => concluir(falha(motivoDoErro(erro))),
        OPCOES_DE_CAPTURA,
      );
    } catch {
      concluir(falha("indisponivel"));
    }
  }, [publicar]);

  return { estado, capturar, descartar, cancelarCapturaPendente };
}
