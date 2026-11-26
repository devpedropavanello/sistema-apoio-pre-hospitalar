"use client";

import Image from "next/image";
import Link from "next/link";
import { useId, useRef, useState, type KeyboardEvent, type ReactNode, type Ref } from "react";

import estilos from "./area-profissional.module.css";
import { useFocoAoRecolher } from "./foco-ao-recolher";
import { PictogramaAmbulancia } from "./pictograma-ambulancia";

type Pictograma = "menu" | "inicio" | "sair";

const TRACOS: Record<Pictograma, ReactNode> = {
  menu: <path d="M4 6.5h16M4 12h16M4 17.5h16" />,
  inicio: <path d="M3.5 11.5 12 4l8.5 7.5M6 9.8V20h4.5v-5.5h3V20H18V9.8" />,
  sair: <path d="M12 3.5v8M7.2 6.6a7.5 7.5 0 1 0 9.6 0" />,
};

function PictogramaLateral({ nome }: { readonly nome: Pictograma }) {
  return (
    <svg
      className={estilos.pictograma}
      viewBox="0 0 24 24"
      width="24"
      height="24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
    >
      {TRACOS[nome]}
    </svg>
  );
}

type Props = {
  readonly ref?: Ref<HTMLElement>;
  readonly idConteudo: string;
  readonly idTituloSessao: string;
  readonly saindo: boolean;
  readonly aoSair: () => void;
};

export function SidebarProfissional({ ref, idConteudo, idTituloSessao, saindo, aoSair }: Props) {
  const idMenu = useId();
  const [menuAberto, setMenuAberto] = useState(false);
  const alternadorRef = useRef<HTMLButtonElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);
  const ocorrenciasRef = useRef<HTMLAnchorElement>(null);
  useFocoAoRecolher(menuRef, alternadorRef);
  useFocoAoRecolher(alternadorRef, ocorrenciasRef, "amplo");

  function aoTeclar(evento: KeyboardEvent<HTMLElement>): void {
    if (evento.key === "Escape" && menuAberto) {
      setMenuAberto(false);
      alternadorRef.current?.focus();
    }
  }

  return (
    <header
      ref={ref}
      className={estilos.lateral}
      data-menu-aberto={menuAberto ? "true" : "false"}
      onKeyDown={aoTeclar}
    >
      <div className={estilos.marcaPortal}>
        <Image className={estilos.marcaIcone} src="/icons/icon-192.png" alt="" width={192} height={192} />
        <p className={estilos.marcaTexto}>
          <span className={estilos.marcaNome}>
            Apoio <span className={estilos.marcaDestaque}>Pré-Hospitalar</span>
          </span>
          <span className={estilos.marcaSubtitulo}>Portal da Central</span>
        </p>
        <button
          ref={alternadorRef}
          type="button"
          className={estilos.alternarMenu}
          aria-expanded={menuAberto}
          aria-controls={idMenu}
          onClick={() => setMenuAberto((aberto) => !aberto)}
        >
          <PictogramaLateral nome="menu" />
          <span className={estilos.somenteLeitor}>Menu profissional</span>
        </button>
      </div>

      <div id={idMenu} ref={menuRef} className={estilos.menuPortal}>
        <nav aria-label="Navegação profissional">
          <ul className={estilos.itensMenu}>
            <li>
              <a
                ref={ocorrenciasRef}
                href={`#${idConteudo}`}
                className={`${estilos.itemMenu} ${estilos.itemMenuAtual}`}
                aria-current="page"
                onClick={() => setMenuAberto(false)}
              >
                <PictogramaAmbulancia className={estilos.pictogramaMenu} />
                Ocorrências
              </a>
            </li>
            <li>
              <Link href="/" className={estilos.itemMenu}>
                <PictogramaLateral nome="inicio" />
                Área pública
              </Link>
            </li>
          </ul>
        </nav>

        <svg className={estilos.onda} viewBox="0 0 340 120" preserveAspectRatio="none" aria-hidden="true" focusable="false">
          <defs>
            <linearGradient id="portal-onda-fundo" x1="0" y1="0" x2="340" y2="0" gradientUnits="userSpaceOnUse">
              <stop offset="0" stopColor="currentColor" stopOpacity="0.12" />
              <stop offset="1" stopColor="currentColor" stopOpacity="0.45" />
            </linearGradient>
            <linearGradient id="portal-onda" x1="0" y1="0" x2="340" y2="0" gradientUnits="userSpaceOnUse">
              <stop offset="0" stopColor="currentColor" stopOpacity="0.45" />
              <stop offset="0.55" stopColor="currentColor" stopOpacity="0.88" />
              <stop offset="1" stopColor="currentColor" />
            </linearGradient>
          </defs>
          <path d="M0 74C92 72 172 52 236 26 270 12 305 3 340 0v120H0z" fill="url(#portal-onda-fundo)" />
          <path d="M0 86C98 84 184 64 250 36 283 22 313 12 340 8v112H0z" fill="url(#portal-onda)" />
        </svg>

        <section className={estilos.sessaoPortal} aria-labelledby={idTituloSessao}>
          <h2 id={idTituloSessao} className={estilos.sessaoTitulo}>
            <span className={estilos.sessaoIndicador} aria-hidden="true" />
            Sessão profissional ativa
          </h2>
          <p className={estilos.sessaoNota}>O encerramento vale somente para este navegador.</p>
          <button type="button" className={estilos.botaoEncerrar} onClick={aoSair} aria-disabled={saindo}>
            <PictogramaLateral nome="sair" />
            {saindo ? "Encerrando…" : "Encerrar sessão"}
          </button>
        </section>
      </div>
    </header>
  );
}
