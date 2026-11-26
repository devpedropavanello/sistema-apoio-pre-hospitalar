"use client";

import { useEffect, type RefObject } from "react";

const CONSULTA_LAYOUT_RECOLHIDO = "(max-width: 63.99rem)";

function oculto(elemento: Element): boolean {
  return elemento.getClientRects().length === 0;
}

type LayoutQueOculta = "recolhido" | "amplo";

export function useFocoAoRecolher(
  regiao: RefObject<HTMLElement | null>,
  destino: RefObject<HTMLElement | null>,
  layoutQueOculta: LayoutQueOculta = "recolhido",
): void {
  useEffect(() => {
    if (typeof window.matchMedia !== "function") {
      return;
    }
    const consulta = window.matchMedia(CONSULTA_LAYOUT_RECOLHIDO);
    let anterior: HTMLElement | null = null;

    const dentroDaRegiao = (alvo: EventTarget | Element | null): alvo is HTMLElement =>
      alvo instanceof HTMLElement && regiao.current?.contains(alvo) === true;

    const aoFocar = (evento: FocusEvent) => {
      anterior = dentroDaRegiao(evento.target) ? evento.target : null;
    };

    const aoDesfocar = (evento: FocusEvent) => {
      if (evento.target === anterior && anterior !== null && !oculto(anterior)) {
        anterior = null;
      }
    };

    const aoMudarLayout = () => {
      const ativo = document.activeElement;
      if (consulta.matches !== (layoutQueOculta === "recolhido")) {
        if (anterior !== ativo) {
          anterior = null;
        }
        return;
      }
      const candidato = anterior ?? (dentroDaRegiao(ativo) ? ativo : null);
      anterior = null;
      const alvo = destino.current;
      if (
        candidato === null ||
        alvo === null ||
        !oculto(candidato) ||
        oculto(alvo) ||
        (ativo !== null && ativo !== document.body && ativo !== candidato)
      ) {
        return;
      }
      alvo.focus();
    };

    document.addEventListener("focusin", aoFocar);
    document.addEventListener("focusout", aoDesfocar);
    consulta.addEventListener("change", aoMudarLayout);
    return () => {
      document.removeEventListener("focusin", aoFocar);
      document.removeEventListener("focusout", aoDesfocar);
      consulta.removeEventListener("change", aoMudarLayout);
    };
  }, [regiao, destino, layoutQueOculta]);
}
