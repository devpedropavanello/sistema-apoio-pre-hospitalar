import type { Viewport } from "next";
import Image from "next/image";

import { InstalarAplicativo } from "../features/ocorrencias/instalar-aplicativo";
import { RegistrarOcorrenciaForm } from "../features/ocorrencias/registrar-ocorrencia-form";

export const viewport: Viewport = {
  themeColor: "#B91C1C",
};

export default function PaginaInicial() {
  return (
    <div className="publico">
      <header className="publicoCabecalho">
        <div className="publicoCabecalhoConteudo">
          <svg className="publicoSimbolo" viewBox="0 0 48 48" aria-hidden="true" focusable="false">
            <path
              d="M13 3h22a10 10 0 0 1 10 10v22a10 10 0 0 1-10 10H13A10 10 0 0 1 3 35V13A10 10 0 0 1 13 3z"
              fill="currentColor"
              stroke="currentColor"
              strokeWidth="1.5"
              strokeLinejoin="round"
            />
            <path
              d="M8.5 25.5h8l2.5-5 3.5 11 3.5-18 3.5 14.5 2-2.5h8.5"
              fill="none"
              stroke="#ffffff"
              strokeWidth="1.8"
              strokeLinecap="round"
              strokeLinejoin="round"
            />
          </svg>
          <div className="publicoIdentidade">
            <p className="publicoMarca">
              Apoio <span className="publicoMarcaDestaque">Pré-Hospitalar</span>
            </p>
            <p className="publicoSubtitulo">Protótipo acadêmico</p>
          </div>
          <InstalarAplicativo />
        </div>
      </header>
      <main className="pagina publicoPagina">
        <div className="publicoBanner">
          <div className="publicoBannerTexto">
            <h1>Registro de ocorrências</h1>
            <p className="publicoBannerApoio">Descreva a situação, informe um telefone e o local.</p>
          </div>
          <div className="publicoBannerCena" aria-hidden="true">
            <svg
              className="publicoBannerArte"
              viewBox="0 0 620 160"
              preserveAspectRatio="xMidYMax meet"
              aria-hidden="true"
              focusable="false"
            >
              <defs>
                <linearGradient id="publico-skyline" x1="0" y1="15" x2="0" y2="140" gradientUnits="userSpaceOnUse">
                  <stop offset="0" stopColor="#dcdde2" />
                  <stop offset="0.65" stopColor="#e8e9ed" />
                  <stop offset="1" stopColor="#f4f4f6" stopOpacity="0" />
                </linearGradient>
                <linearGradient id="publico-curva" x1="0" y1="0" x2="620" y2="0" gradientUnits="userSpaceOnUse">
                  <stop offset="0" stopColor="#c00715" stopOpacity="0" />
                  <stop offset="0.3" stopColor="#c00715" stopOpacity="0.55" />
                  <stop offset="0.46" stopColor="#c00715" />
                  <stop offset="1" stopColor="#b00513" />
                </linearGradient>
                <radialGradient id="publico-brilho" cx="0.5" cy="0.5" r="0.5">
                  <stop offset="0" stopColor="#ff3b3b" stopOpacity="0.45" />
                  <stop offset="1" stopColor="#ff3b3b" stopOpacity="0" />
                </radialGradient>
              </defs>
              <g fill="url(#publico-skyline)">
                <rect x="229" y="66" width="12" height="74" />
                <rect x="244" y="88" width="14" height="52" />
                <rect x="259" y="80" width="9" height="60" />
                <rect x="270" y="96" width="12" height="44" />
                <rect x="286" y="58" width="16" height="82" />
                <rect x="304" y="74" width="10" height="66" />
                <rect x="316" y="50" width="15" height="90" />
                <rect x="337" y="50" width="13" height="90" />
                <rect x="352" y="84" width="10" height="56" />
                <rect x="364" y="18" width="21" height="122" />
                <rect x="388" y="66" width="15" height="74" />
                <rect x="406" y="42" width="16" height="98" />
                <rect x="424" y="74" width="14" height="66" />
              </g>
              <ellipse cx="494" cy="24" rx="58" ry="20" fill="url(#publico-brilho)" />
              <path
                d="M0 153c110-1 200-2 262-5 50-4 100-24 155-58 63-39 123-77 203-96v159c-30-7-60-12-100-13-50-1-100 1-150 6-50 5-108 10-370 10.5z"
                fill="url(#publico-curva)"
              />
              <path d="M417 90c63-39 123-77 203-96v12c-74 18-132 54-190 90z" fill="#e42630" opacity="0.4" />
              <path
                d="M620 153c-30-7-60-12-100-13-50-1-100 1-150 6-50 5-108 10-370 10.5V160h620z"
                fill="#ffffff"
              />
            </svg>
            <Image
              className="publicoAmbulancia"
              src="/ambulancia-banner.webp"
              alt=""
              width={396}
              height={250}
              loading="eager"
              unoptimized
            />
          </div>
        </div>
        <p className="aviso publicoAviso" role="note">
          Este sistema é um protótipo acadêmico e não possui integração operacional com o SAMU. Não o utilize
          em emergências reais: em caso de urgência, ligue 192.
        </p>
        <RegistrarOcorrenciaForm />
      </main>
    </div>
  );
}
