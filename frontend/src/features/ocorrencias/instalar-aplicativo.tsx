"use client";

import { useEffect, useId, useRef, useState, useSyncExternalStore } from "react";

import { IconePublico } from "./icone-publico";

type EscolhaDeInstalacao = {
  readonly outcome: "accepted" | "dismissed";
  readonly platform: string;
};

interface EventoAntesDaInstalacao extends Event {
  readonly platforms: readonly string[];
  readonly userChoice: Promise<EscolhaDeInstalacao>;
  prompt(): Promise<unknown>;
}

const CONSULTA_STANDALONE = "(display-mode: standalone)";
const NAVEGADORES_IOS_NAO_SAFARI = /CriOS|FxiOS|EdgiOS|OPiOS|OPT\/|GSA\/|YaBrowser|DuckDuckGo|Brave/;

const MENSAGEM_INSTALADO = "Aplicativo instalado.";
const MENSAGEM_DISPENSA = "Instalação cancelada. O registro de ocorrências continua disponível no navegador.";
const MENSAGEM_FALHA =
  "Não foi possível abrir a instalação agora. O registro de ocorrências continua disponível no navegador.";

function consultaStandalone(): MediaQueryList | undefined {
  return typeof window.matchMedia === "function" ? window.matchMedia(CONSULTA_STANDALONE) : undefined;
}

function emModoAplicativo(): boolean {
  const navegador = window.navigator as Navigator & { readonly standalone?: boolean };
  return navegador.standalone === true || consultaStandalone()?.matches === true;
}

function acompanharModoDeExibicao(aoMudar: () => void): () => void {
  const consulta = consultaStandalone();
  consulta?.addEventListener("change", aoMudar);
  return () => consulta?.removeEventListener("change", aoMudar);
}

function semAcompanhamento(): () => void {
  return () => undefined;
}

function safariNoIos(): boolean {
  const { userAgent, maxTouchPoints } = window.navigator;
  const dispositivoIos = /iPhone|iPad|iPod/.test(userAgent) || (/Macintosh/.test(userAgent) && maxTouchPoints > 1);
  return dispositivoIos && /Version\/[\d.]+.*Safari\//.test(userAgent) && !NAVEGADORES_IOS_NAO_SAFARI.test(userAgent);
}

function nuncaNoServidor(): boolean {
  return false;
}

function eventoDeInstalacao(evento: Event): evento is EventoAntesDaInstalacao {
  const candidato = evento as Partial<EventoAntesDaInstalacao>;
  return typeof candidato.prompt === "function" && candidato.userChoice instanceof Promise;
}

export function InstalarAplicativo() {
  const [eventoPendente, setEventoPendente] = useState<EventoAntesDaInstalacao | null>(null);
  const [instalado, setInstalado] = useState(false);
  const [mensagem, setMensagem] = useState("");
  const [orientacaoAberta, setOrientacaoAberta] = useState(false);
  const solicitacaoEmAndamento = useRef(false);
  const instalacaoConfirmada = useRef(false);
  const idDaOrientacao = useId();

  const modoAplicativo = useSyncExternalStore(acompanharModoDeExibicao, emModoAplicativo, nuncaNoServidor);
  const orientacaoManualDisponivel = useSyncExternalStore(semAcompanhamento, safariNoIos, nuncaNoServidor);

  useEffect(() => {
    function aoDisponibilizarInstalacao(evento: Event) {
      if (!eventoDeInstalacao(evento) || emModoAplicativo()) {
        return;
      }
      evento.preventDefault();
      setEventoPendente(evento);
      setMensagem("");
    }

    function aoInstalar() {
      instalacaoConfirmada.current = true;
      setEventoPendente(null);
      setInstalado(true);
      setMensagem(MENSAGEM_INSTALADO);
    }

    window.addEventListener("beforeinstallprompt", aoDisponibilizarInstalacao);
    window.addEventListener("appinstalled", aoInstalar);
    return () => {
      window.removeEventListener("beforeinstallprompt", aoDisponibilizarInstalacao);
      window.removeEventListener("appinstalled", aoInstalar);
    };
  }, []);

  async function solicitarInstalacao() {
    const evento = eventoPendente;
    if (evento === null || solicitacaoEmAndamento.current) {
      return;
    }
    solicitacaoEmAndamento.current = true;
    setEventoPendente(null);
    setMensagem("");
    try {
      await evento.prompt();
      const escolha = await evento.userChoice;
      if (escolha.outcome === "dismissed" && !instalacaoConfirmada.current) {
        setMensagem(MENSAGEM_DISPENSA);
      }
    } catch {
      if (!instalacaoConfirmada.current) {
        setMensagem(MENSAGEM_FALHA);
      }
    } finally {
      solicitacaoEmAndamento.current = false;
    }
  }

  if (modoAplicativo) {
    return null;
  }

  const exibirInstalacaoNativa = eventoPendente !== null && !instalado;
  const exibirOrientacaoManual = !exibirInstalacaoNativa && !instalado && orientacaoManualDisponivel;

  return (
    <div className="publicoInstalacao">
      {exibirInstalacaoNativa ? (
        <button type="button" className="publicoInstalacaoBotao" onClick={solicitarInstalacao}>
          <IconePublico nome="ambulancia" className="publicoInstalacaoIcone" />
          Instalar aplicativo
        </button>
      ) : null}
      {exibirOrientacaoManual ? (
        <>
          <button
            type="button"
            className="publicoInstalacaoBotao"
            aria-expanded={orientacaoAberta}
            aria-controls={idDaOrientacao}
            onClick={() => setOrientacaoAberta((aberta) => !aberta)}
          >
            <IconePublico nome="ambulancia" className="publicoInstalacaoIcone" />
            Como instalar
          </button>
          <div id={idDaOrientacao} className="publicoInstalacaoOrientacao" hidden={!orientacaoAberta}>
            <p>No Safari do iPhone ou do iPad, a instalação é opcional e feita por você:</p>
            <ol>
              <li>
                Toque em <strong>Compartilhar</strong>, na barra do Safari ou no menu <strong>…</strong>, conforme a
                versão do iOS.
              </li>
              <li>
                Escolha <strong>Adicionar à Tela de Início</strong>.
              </li>
              <li>
                Confirme em <strong>Adicionar</strong>.
              </li>
            </ol>
          </div>
        </>
      ) : null}
      <p role="status" className="publicoInstalacaoStatus">
        {mensagem}
      </p>
    </div>
  );
}
