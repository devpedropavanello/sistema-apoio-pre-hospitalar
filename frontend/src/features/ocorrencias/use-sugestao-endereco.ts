"use client";

import { useCallback, useEffect, useRef, useState } from "react";

import type { Coordenadas } from "./use-localizacao-atual";

const ROTA_SUGESTAO = "/api/v1/localizacoes/sugestao-endereco";
const TEMPO_LIMITE_CLIENTE_MS = 5_000;
const LIMITE_ENDERECO_SUGERIDO_PONTOS_DE_CODIGO = 500;

export type MotivoDaFalhaDaSugestao = "indisponivel" | "tempo-esgotado" | "limite-excedido";

export type EstadoSugestao =
  | { readonly situacao: "ociosa" }
  | { readonly situacao: "consultando"; readonly captura: number }
  | { readonly situacao: "disponivel"; readonly captura: number; readonly endereco: string }
  | { readonly situacao: "sem-cobertura"; readonly captura: number }
  | { readonly situacao: "falha"; readonly captura: number; readonly motivo: MotivoDaFalhaDaSugestao };

const OCIOSA: EstadoSugestao = { situacao: "ociosa" };

function ehObjeto(valor: unknown): valor is Record<string, unknown> {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

function caractereProibido(ponto: number): boolean {
  return ponto <= 0x1f || (ponto >= 0x7f && ponto <= 0x9f) || ponto === 0x2028 || ponto === 0x2029;
}

function enderecoSugeridoValido(valor: unknown): valor is string {
  if (typeof valor !== "string" || valor.trim() === "") {
    return false;
  }
  let pontosDeCodigo = 0;
  for (const caractere of valor) {
    pontosDeCodigo++;
    if (pontosDeCodigo > LIMITE_ENDERECO_SUGERIDO_PONTOS_DE_CODIGO || caractereProibido(caractere.codePointAt(0) ?? 0)) {
      return false;
    }
  }
  return true;
}

async function interpretarResposta(resposta: Response, captura: number): Promise<EstadoSugestao> {
  if (resposta.status === 429) {
    return { situacao: "falha", captura, motivo: "limite-excedido" };
  }
  if (resposta.status !== 200) {
    return { situacao: "falha", captura, motivo: "indisponivel" };
  }
  let corpo: unknown;
  try {
    corpo = (await resposta.json()) as unknown;
  } catch {
    return { situacao: "falha", captura, motivo: "indisponivel" };
  }
  if (ehObjeto(corpo)) {
    const chaves = Object.keys(corpo);
    if (corpo.situacao === "SEM_COBERTURA" && chaves.length === 1) {
      return { situacao: "sem-cobertura", captura };
    }
    if (corpo.situacao === "DISPONIVEL" && chaves.length === 2 && enderecoSugeridoValido(corpo.enderecoSugerido)) {
      return { situacao: "disponivel", captura, endereco: corpo.enderecoSugerido };
    }
  }
  return { situacao: "falha", captura, motivo: "indisponivel" };
}

export type SugestaoEndereco = {
  estado: EstadoSugestao;
  consultar: (captura: number, coordenadas: Coordenadas) => void;
  invalidar: () => void;
  descartar: () => void;
};

export function useSugestaoEndereco(): SugestaoEndereco {
  const [estado, setEstado] = useState<EstadoSugestao>(OCIOSA);
  const geracao = useRef(0);
  const controlador = useRef<AbortController | null>(null);
  const temporizador = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const capturaConsultada = useRef<number | undefined>(undefined);

  const encerrarConsulta = useCallback(() => {
    geracao.current += 1;
    clearTimeout(temporizador.current);
    temporizador.current = undefined;
    const vigente = controlador.current;
    controlador.current = null;
    vigente?.abort();
  }, []);

  useEffect(() => encerrarConsulta, [encerrarConsulta]);

  const invalidar = useCallback(() => {
    encerrarConsulta();
    setEstado((atual) => (atual.situacao === "consultando" ? OCIOSA : atual));
  }, [encerrarConsulta]);

  const descartar = useCallback(() => {
    encerrarConsulta();
    setEstado(OCIOSA);
  }, [encerrarConsulta]);

  const consultar = useCallback(
    (captura: number, { latitude, longitude }: Coordenadas) => {
      if (capturaConsultada.current === captura) {
        return;
      }
      capturaConsultada.current = captura;
      encerrarConsulta();
      const minhaGeracao = geracao.current;
      const vigente = () => minhaGeracao === geracao.current;
      const abortador = new AbortController();
      controlador.current = abortador;
      temporizador.current = setTimeout(() => {
        if (!vigente()) return;
        encerrarConsulta();
        setEstado({ situacao: "falha", captura, motivo: "tempo-esgotado" });
      }, TEMPO_LIMITE_CLIENTE_MS);
      setEstado({ situacao: "consultando", captura });

      void (async () => {
        let resultado: EstadoSugestao;
        try {
          const resposta = await fetch(ROTA_SUGESTAO, {
            method: "POST",
            headers: { "Content-Type": "application/json", Accept: "application/json" },
            body: JSON.stringify({ latitude, longitude }),
            credentials: "same-origin",
            cache: "no-store",
            redirect: "error",
            signal: abortador.signal,
          });
          if (!vigente()) return;
          resultado = await interpretarResposta(resposta, captura);
        } catch {
          resultado = { situacao: "falha", captura, motivo: "indisponivel" };
        }
        if (!vigente()) return;
        clearTimeout(temporizador.current);
        temporizador.current = undefined;
        controlador.current = null;
        setEstado(resultado);
      })();
    },
    [encerrarConsulta],
  );

  return { estado, consultar, invalidar, descartar };
}
