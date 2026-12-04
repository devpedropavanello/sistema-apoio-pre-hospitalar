"use client";

import Image from "next/image";
import Link from "next/link";
import { useEffect, useEffectEvent, useId, useRef, useState, type FormEvent, type ReactNode } from "react";

import estilos from "./area-profissional.module.css";
import entrada from "./entrada-profissional.module.css";
import { consultarSessao, encerrarSessao, prepararLogin, type ResultadoSessao } from "./cliente-bff";
import type { EstadoEnvio } from "./detalhe-ocorrencia";
import { ListaOcorrencias } from "./lista-ocorrencias";
import { garantirMarcadorPerfil } from "./perfil-navegador";
import { SidebarProfissional } from "./sidebar-profissional";

const ROTA_LOGIN = "/api/profissional/auth/login";

const ID_CONTEUDO = "conteudo-profissional";

type Sessao = "verificando" | "anonima" | "autenticada" | "indeterminada" | "encerrando";

type TipoAviso = "sucesso" | "informacao" | "atencao" | "erro";

type Aviso = { tipo: TipoAviso; texto: string };

const SESSAO_SOLICITADA_ENCERRADA = "A sessão que você solicitou encerrar foi encerrada.";
const SESSAO_JA_INATIVA = "A sessão profissional já não estava ativa neste navegador.";
const SESSAO_ATIVA_NO_PERFIL = "Há uma sessão profissional ativa neste perfil.";
const SEM_SESSAO_UTILIZAVEL = "Não há sessão profissional utilizável neste perfil.";
const SESSAO_ATUAL_NAO_VERIFICADA = "Não foi possível verificar a sessão atual.";
const SESSAO_NO_PROVEDOR =
  "A sessão no provedor de identidade pode continuar ativa; em computadores compartilhados, feche o navegador.";

type OrigemRevalidacao = "encerrada" | "ausente";

type Operacao = "login" | "logout";

type Controle = {
  geracao: number;
  sessao: Sessao;
  verificacao: AbortController | null;
  operacao: { tipo: Operacao; controlador: AbortController } | null;
  envio: EstadoEnvio;
  vinculo: string | null;
};

const ROTULOS: Record<TipoAviso, string> = {
  sucesso: "Concluído.",
  informacao: "Informação.",
  atencao: "Atenção.",
  erro: "Erro.",
};

const AVISOS = {
  logoutRecusado: {
    tipo: "erro",
    texto:
      "O encerramento foi recusado pela validação de segurança. A sessão continua ativa; tente sair novamente.",
  },
  logoutNaoConfirmado: {
    tipo: "erro",
    texto: "Não foi possível confirmar o encerramento. A sessão continua ativa; tente sair novamente.",
  },
  logoutSemVinculo: {
    tipo: "atencao",
    texto:
      "A sessão apresentada ainda não estava preparada para o encerramento, que não foi solicitado. A sessão foi verificada novamente; tente sair outra vez.",
  },
  sessaoNaoAtiva: {
    tipo: "atencao",
    texto: "A sessão profissional não está mais ativa neste navegador. Entre novamente para consultar as ocorrências.",
  },
  sessaoNaoAtivaComEnvio: {
    tipo: "atencao",
    texto:
      "A sessão profissional não está mais ativa neste navegador. O resultado de uma avaliação que estava sendo enviada não foi confirmado e ela pode ter sido registrada; entre novamente e consulte a ocorrência antes de tentar de novo.",
  },
  sessaoNaoAtivaComReconciliacao: {
    tipo: "atencao",
    texto:
      "A sessão profissional não está mais ativa neste navegador. O estado de uma ocorrência ainda era verificado após uma tentativa de avaliação e o resultado dessa tentativa não foi esclarecido; entre novamente e consulte a ocorrência antes de tentar de novo.",
  },
  reconciliacaoInterrompida: {
    tipo: "atencao",
    texto:
      "A sessão precisou ser confirmada novamente enquanto o estado de uma ocorrência ainda era verificado após uma tentativa de avaliação. O resultado dessa tentativa não foi esclarecido; consulte a ocorrência sob a sessão atual antes de tentar novamente.",
  },
  envioNaoConfirmado: {
    tipo: "atencao",
    texto:
      "A sessão precisou ser confirmada novamente enquanto uma avaliação era enviada. O resultado desse envio não foi confirmado e a avaliação pode ter sido registrada; consulte a ocorrência antes de tentar novamente.",
  },
  sessaoIndeterminada: {
    tipo: "erro",
    texto: "Não foi possível confirmar o estado da sessão. Verifique a conexão e tente novamente.",
  },
  loginComSessaoAtiva: { tipo: "informacao", texto: "Já existe uma sessão profissional ativa neste navegador." },
  loginEmAndamento: {
    tipo: "erro",
    texto:
      "Já existe um login em andamento neste navegador. Conclua-o ou aguarde alguns minutos antes de tentar novamente.",
  },
  loginNaoPreparado: {
    tipo: "erro",
    texto: "Não foi possível preparar o acesso. Verifique a conexão e tente novamente.",
  },
  loginSessaoIndeterminada: {
    tipo: "erro",
    texto: "Não foi possível confirmar o estado da sessão antes do acesso. Tente novamente.",
  },
  perfilIndisponivel: {
    tipo: "erro",
    texto:
      "Este navegador não oferece os recursos necessários para preparar o acesso com segurança. Abra o portal diretamente em HTTPS, em um navegador atualizado.",
  },
  perfilNaoPreparado: {
    tipo: "erro",
    texto:
      "Não foi possível preparar este navegador para o acesso. Tente novamente; se o problema persistir, limpe os dados deste site no navegador.",
  },
  vinculoNaoPreparado: {
    tipo: "erro",
    texto: `${SESSAO_ATUAL_NAO_VERIFICADA} As ocorrências não serão apresentadas até que a sessão seja verificada novamente.`,
  },
} satisfies Record<string, Aviso>;

function avisoAposLogout(origem: OrigemRevalidacao, resultado: ResultadoSessao): Aviso {
  const prefixo = origem === "encerrada" ? SESSAO_SOLICITADA_ENCERRADA : SESSAO_JA_INATIVA;
  const provedor = origem === "encerrada" ? ` ${SESSAO_NO_PROVEDOR}` : "";
  const tipo: TipoAviso = origem === "encerrada" ? "sucesso" : "informacao";
  switch (resultado.tipo) {
    case "autenticada":
      return { tipo, texto: `${prefixo} ${SESSAO_ATIVA_NO_PERFIL}${provedor}` };
    case "ausente":
      return { tipo, texto: `${prefixo} ${SEM_SESSAO_UTILIZAVEL}${provedor}` };
    default:
      return { tipo: "atencao", texto: `${prefixo} ${SESSAO_ATUAL_NAO_VERIFICADA}${provedor}` };
  }
}

const ONDAS_FOTOGRAFIA = (
  <svg className={entrada.ondasFotografia} viewBox="0 0 904 130" preserveAspectRatio="none" focusable="false">
    <defs>
      <linearGradient id="entrada-onda-clara" x1="0" y1="0" x2="500" y2="0" gradientUnits="userSpaceOnUse">
        <stop offset="0" className={entrada.ondaClaraInicio} />
        <stop offset="1" className={entrada.ondaClaraFim} />
      </linearGradient>
      <linearGradient id="entrada-onda-escura" x1="0" y1="0" x2="904" y2="0" gradientUnits="userSpaceOnUse">
        <stop offset="0" className={entrada.ondaEscuraInicio} />
        <stop offset="0.55" className={entrada.ondaEscuraMeio} />
        <stop offset="1" className={entrada.ondaEscuraFim} />
      </linearGradient>
    </defs>
    <path
      d="M0 11C16.7 11.5 66.7 9.2 100 14C133.3 18.8 166.7 29.3 200 40C233.3 50.7 266.7 66.2 300 78C333.3 89.8 366.7 102.7 400 111C433.3 119.3 483.3 125.2 500 128V130H0z"
      fill="url(#entrada-onda-clara)"
    />
    <path
      d="M0 62C25 62.3 108.3 61 150 64C191.7 67 216.7 73 250 80C283.3 87 316.7 99.5 350 106C383.3 112.5 415 115.7 450 119C485 122.3 521.7 126.7 560 126C598.3 125.3 640 121.7 680 115C720 108.3 762.7 95.5 800 86C837.3 76.5 886.7 62.7 904 58V130H0z"
      fill="url(#entrada-onda-escura)"
    />
  </svg>
);

const ONDA_MARCA = (
  <svg className={entrada.ondaMarca} viewBox="0 0 266 114" preserveAspectRatio="none" aria-hidden="true" focusable="false">
    <defs>
      <linearGradient id="entrada-onda-marca" x1="10" y1="0" x2="266" y2="0" gradientUnits="userSpaceOnUse">
        <stop offset="0" className={entrada.ondaMarcaClaraInicio} />
        <stop offset="1" className={entrada.ondaMarcaClaraFim} />
      </linearGradient>
    </defs>
    <path
      d="M10 112C21.7 109.2 55 103.3 80 95C105 86.7 136.7 72.8 160 62C183.3 51.2 202.3 38.7 220 30C237.7 21.3 258.3 13.3 266 10V103C258 106 245 110 225 111.5C180 113.5 90 113.5 10 112z"
      fill="url(#entrada-onda-marca)"
    />
    <path
      className={entrada.ondaMarcaEscura}
      d="M70 113C81.7 109.7 118.3 100.5 140 93C161.7 85.5 179 74.7 200 68C221 61.3 255 55.5 266 53V103C258 106 245 110 225 111.5C190 113 130 113.5 70 113z"
    />
  </svg>
);

const PICTOGRAMA_ACESSO = (
  <svg className={entrada.pictograma} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
    <path d="M14 4h4.5A1.5 1.5 0 0 1 20 5.5v13a1.5 1.5 0 0 1-1.5 1.5H14M4 12h11M11 8l4 4-4 4" />
  </svg>
);

const PICTOGRAMA_PROVEDOR = (
  <svg className={entrada.pictogramaExplicacao} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
    <path d="M12 3 5 6v5.5c0 4.3 2.9 7.8 7 9.5 4.1-1.7 7-5.2 7-9.5V6z" />
    <path d="m9 12 2 2 4-4" />
  </svg>
);

const PICTOGRAMA_RETORNO = (
  <svg className={entrada.pictograma} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
    <path d="M3.5 11.5 12 4l8.5 7.5M6 9.8V20h4.5v-5.5h3V20H18V9.8" />
  </svg>
);

type Props = {
  readonly apresentacao?: ReactNode;
};

export function AreaProfissional({ apresentacao }: Props) {
  const idTitulo = useId();
  const [sessao, setSessao] = useState<Sessao>("verificando");
  const [geracao, setGeracao] = useState(0);
  const [geracaoSuspensa, setGeracaoSuspensa] = useState<number | null>(null);
  const [aviso, setAviso] = useState<Aviso | null>(null);
  const [vinculo, setVinculo] = useState<string | null>(null);
  const [operacao, setOperacao] = useState<Operacao | "redirecionando" | null>(null);
  const controle = useRef<Controle>({
    geracao: 0,
    sessao: "verificando",
    verificacao: null,
    operacao: null,
    envio: "ocioso",
    vinculo: null,
  });
  const areaRef = useRef<HTMLDivElement>(null);
  const secaoSessaoRef = useRef<HTMLElement>(null);
  const tituloRef = useRef<HTMLHeadingElement>(null);
  const focarTitulo = useRef(false);
  const formularioRef = useRef<HTMLFormElement>(null);
  const campoCsrfRef = useRef<HTMLInputElement>(null);

  function definirVinculo(novo: string | null): void {
    controle.current.vinculo = novo;
    setVinculo(novo);
  }

  function definirSessao(nova: Sessao, mover = false): void {
    controle.current.sessao = nova;
    if (nova === "anonima" || nova === "indeterminada") {
      definirVinculo(null);
    }
    focarTitulo.current = focarTitulo.current || mover;
    setSessao(nova);
  }

  function avancarGeracao(): void {
    const atual = controle.current;
    atual.geracao += 1;
    atual.verificacao?.abort();
    atual.verificacao = null;
    atual.envio = "ocioso";
    setGeracao(atual.geracao);
  }

  function suspenderConteudoProfissional(): EstadoEnvio {
    const atual = controle.current;
    const envioInterrompido = atual.envio;
    const ativo = document.activeElement;
    const focoNoConteudo =
      ativo !== null && areaRef.current?.contains(ativo) === true && secaoSessaoRef.current?.contains(ativo) !== true;
    focarTitulo.current = focarTitulo.current || focoNoConteudo;
    avancarGeracao();
    setGeracaoSuspensa(atual.geracao);
    if (envioInterrompido === "post-pendente") {
      setAviso(AVISOS.envioNaoConfirmado);
    } else if (envioInterrompido === "reconciliacao") {
      setAviso(AVISOS.reconciliacaoInterrompida);
    }
    return envioInterrompido;
  }

  function encerrarSessaoApresentada(novoAviso: Aviso): void {
    avancarGeracao();
    setAviso(novoAviso);
    definirSessao("anonima", true);
  }

  function aplicarSessao(resultado: ResultadoSessao, revalidacao: boolean): void {
    const anterior = controle.current.sessao;
    if (resultado.tipo === "autenticada") {
      definirVinculo(resultado.csrfToken);
      if (anterior !== "autenticada") {
        definirSessao("autenticada");
      }
    } else if (resultado.tipo === "ausente") {
      if (anterior === "autenticada") {
        encerrarSessaoApresentada(AVISOS.sessaoNaoAtiva);
      } else {
        definirSessao("anonima");
      }
    } else if (!revalidacao) {
      definirSessao("indeterminada");
    }
  }

  function aplicarRetomada(resultado: ResultadoSessao, envioInterrompido: EstadoEnvio): void {
    if (resultado.tipo === "ausente") {
      encerrarSessaoApresentada(
        envioInterrompido === "post-pendente"
          ? AVISOS.sessaoNaoAtivaComEnvio
          : envioInterrompido === "reconciliacao"
            ? AVISOS.sessaoNaoAtivaComReconciliacao
            : AVISOS.sessaoNaoAtiva,
      );
    } else if (resultado.tipo === "autenticada") {
      avancarGeracao();
      definirVinculo(resultado.csrfToken);
    } else {
      avancarGeracao();
      definirVinculo(null);
      if (envioInterrompido === "ocioso") {
        setAviso(AVISOS.vinculoNaoPreparado);
      }
    }
  }

  async function verificarSessao(revalidacao: boolean): Promise<void> {
    const atual = controle.current;
    if (atual.verificacao !== null || atual.operacao !== null) {
      return;
    }
    const retomada = revalidacao && atual.sessao === "autenticada";
    const envioInterrompido: EstadoEnvio = retomada ? suspenderConteudoProfissional() : "ocioso";
    const geracaoInicial = atual.geracao;
    const controlador = new AbortController();
    atual.verificacao = controlador;
    try {
      const resultado = await consultarSessao(controlador.signal);
      if (atual.geracao === geracaoInicial && !controlador.signal.aborted) {
        if (retomada) {
          aplicarRetomada(resultado, envioInterrompido);
        } else {
          aplicarSessao(resultado, revalidacao);
        }
      }
    } finally {
      if (atual.verificacao === controlador) {
        atual.verificacao = null;
      }
    }
  }

  function iniciarOperacao(tipo: Operacao): AbortController | undefined {
    const atual = controle.current;
    if (atual.operacao !== null) {
      return undefined;
    }
    atual.verificacao?.abort();
    atual.verificacao = null;
    const controlador = new AbortController();
    atual.operacao = { tipo, controlador };
    setOperacao(tipo);
    return controlador;
  }

  function concluirOperacao(controlador: AbortController): void {
    const atual = controle.current;
    if (atual.operacao?.controlador === controlador) {
      atual.operacao = null;
      setOperacao(null);
    }
  }

  async function aoEntrar(evento: FormEvent<HTMLFormElement>): Promise<void> {
    evento.preventDefault();
    const controlador = iniciarOperacao("login");
    if (controlador === undefined) {
      return;
    }
    const geracaoInicial = controle.current.geracao;
    const vigente = () => controle.current.geracao === geracaoInicial && !controlador.signal.aborted;
    let redirecionando = false;
    setAviso(null);
    try {
      const marcador = await garantirMarcadorPerfil();
      if (!vigente()) {
        return;
      }
      if (marcador.tipo !== "preparado") {
        setAviso(marcador.tipo === "indisponivel" ? AVISOS.perfilIndisponivel : AVISOS.perfilNaoPreparado);
        return;
      }
      const preparo = await prepararLogin(controlador.signal);
      if (!vigente()) {
        return;
      }
      if (preparo.tipo === "sessao-ja-autenticada") {
        const atual = await consultarSessao(controlador.signal);
        if (!vigente()) {
          return;
        }
        if (atual.tipo === "autenticada") {
          setAviso(AVISOS.loginComSessaoAtiva);
          definirVinculo(atual.csrfToken);
          definirSessao("autenticada", true);
        } else {
          setAviso(AVISOS.loginSessaoIndeterminada);
        }
        return;
      }
      if (preparo.tipo !== "obtido") {
        setAviso(
          preparo.tipo === "login-em-andamento"
            ? AVISOS.loginEmAndamento
            : preparo.tipo === "perfil-nao-preparado"
              ? AVISOS.perfilNaoPreparado
              : AVISOS.loginNaoPreparado,
        );
        return;
      }
      const formulario = formularioRef.current;
      const campo = campoCsrfRef.current;
      if (formulario === null || campo === null) {
        return;
      }
      campo.value = preparo.token;
      redirecionando = true;
      formulario.submit();
      setOperacao("redirecionando");
    } finally {
      if (!redirecionando) {
        concluirOperacao(controlador);
      }
    }
  }

  async function reconciliar(seAtiva: Aviso): Promise<void> {
    const controlador = controle.current.operacao?.controlador;
    if (controlador === undefined) {
      return;
    }
    const geracaoInicial = controle.current.geracao;
    const resultado = await consultarSessao(controlador.signal);
    if (controle.current.geracao !== geracaoInicial || controlador.signal.aborted) {
      return;
    }
    if (resultado.tipo === "autenticada") {
      setAviso(seAtiva);
      definirVinculo(resultado.csrfToken);
      definirSessao("autenticada", true);
    } else if (resultado.tipo === "ausente") {
      setAviso(AVISOS.sessaoNaoAtiva);
      definirSessao("anonima", true);
    } else {
      setAviso(AVISOS.sessaoIndeterminada);
      definirSessao("indeterminada", true);
    }
  }

  async function revalidarAposLogout(controlador: AbortController, origem: OrigemRevalidacao): Promise<void> {
    const geracaoInicial = controle.current.geracao;
    const resultado = await consultarSessao(controlador.signal);
    if (controle.current.geracao !== geracaoInicial || controlador.signal.aborted) {
      return;
    }
    setAviso(avisoAposLogout(origem, resultado));
    if (resultado.tipo === "autenticada") {
      definirVinculo(resultado.csrfToken);
      definirSessao("autenticada", true);
    } else {
      definirSessao(resultado.tipo === "ausente" ? "anonima" : "indeterminada", true);
    }
  }

  async function aoSair(): Promise<void> {
    const vinculo = controle.current.vinculo;
    const controlador = iniciarOperacao("logout");
    if (controlador === undefined) {
      return;
    }
    avancarGeracao();
    setAviso(null);
    definirSessao("encerrando");
    const geracaoInicial = controle.current.geracao;
    const vigente = () => controle.current.geracao === geracaoInicial && !controlador.signal.aborted;
    try {
      if (vinculo === null) {
        await reconciliar(AVISOS.logoutSemVinculo);
        return;
      }
      const resultado = await encerrarSessao(vinculo, controlador.signal);
      if (!vigente()) {
        return;
      }
      switch (resultado.tipo) {
        case "encerrada":
          await revalidarAposLogout(controlador, "encerrada");
          return;
        case "sessao-ausente":
          await revalidarAposLogout(controlador, "ausente");
          return;
        case "csrf-recusado":
          await reconciliar(AVISOS.logoutRecusado);
          return;
        case "indeterminado":
          await reconciliar(AVISOS.logoutNaoConfirmado);
      }
    } finally {
      concluirOperacao(controlador);
    }
  }

  function aoSessaoAusenteNaLista(geracaoDaLista: number): void {
    if (geracaoDaLista === controle.current.geracao && controle.current.sessao === "autenticada") {
      encerrarSessaoApresentada(AVISOS.sessaoNaoAtiva);
    }
  }

  function aoVinculoInvalidoNaLista(geracaoDaLista: number): void {
    if (geracaoDaLista === controle.current.geracao && controle.current.sessao === "autenticada") {
      void verificarSessao(true);
    }
  }

  function aoPrepararVinculoNovamente(): void {
    if (controle.current.verificacao !== null || controle.current.operacao !== null) {
      return;
    }
    setAviso(null);
    void verificarSessao(true);
  }

  function aoEstadoDoEnvioNaLista(geracaoDaLista: number, estado: EstadoEnvio): void {
    if (geracaoDaLista === controle.current.geracao) {
      controle.current.envio = estado;
    }
  }

  function aoVerificarNovamente(): void {
    if (controle.current.verificacao !== null || controle.current.operacao !== null) {
      return;
    }
    setAviso(null);
    definirSessao("verificando");
    void verificarSessao(false);
  }

  const verificarNaEntrada = useEffectEvent(() => {
    void verificarSessao(false);
  });

  const revalidar = useEffectEvent(() => {
    if (document.visibilityState === "visible") {
      void verificarSessao(true);
    }
  });

  const aoRestaurarPagina = useEffectEvent((evento: PageTransitionEvent) => {
    if (!evento.persisted) {
      return;
    }
    const atual = controle.current;
    if (atual.operacao?.tipo === "login") {
      atual.operacao.controlador.abort();
      atual.operacao = null;
      setOperacao(null);
    }
    void verificarSessao(true);
  });

  useEffect(() => {
    const atual = controle.current;
    verificarNaEntrada();
    const aoRetornar = () => revalidar();
    const aoMostrar = (evento: PageTransitionEvent) => aoRestaurarPagina(evento);
    window.addEventListener("focus", aoRetornar);
    document.addEventListener("visibilitychange", aoRetornar);
    window.addEventListener("pageshow", aoMostrar);
    return () => {
      window.removeEventListener("focus", aoRetornar);
      document.removeEventListener("visibilitychange", aoRetornar);
      window.removeEventListener("pageshow", aoMostrar);
      atual.geracao += 1;
      setGeracao(atual.geracao);
      atual.verificacao?.abort();
      atual.verificacao = null;
      atual.operacao?.controlador.abort();
      atual.operacao = null;
    };
  }, []);

  useEffect(() => {
    if (focarTitulo.current) {
      focarTitulo.current = false;
      tituloRef.current?.focus();
    }
  }, [sessao, geracaoSuspensa]);

  const entrando = operacao === "login" || operacao === "redirecionando";
  const saindo = operacao === "logout";

  const portal = sessao === "autenticada";

  const fotografiaVisivel = sessao === "anonima" || sessao === "indeterminada";

  return (
    <div ref={areaRef} className={portal ? estilos.portal : entrada.entrada}>
      {portal ? (
        <SidebarProfissional
          ref={secaoSessaoRef}
          idConteudo={ID_CONTEUDO}
          idTituloSessao={idTitulo}
          saindo={saindo}
          aoSair={() => void aoSair()}
        />
      ) : (
        <>
          <div className={entrada.fotografia} aria-hidden="true">
            {fotografiaVisivel ? (
              <div className={entrada.quadroFotografia}>
                <Image
                  className={entrada.imagem}
                  src="/ambulancia-entrada-profissional.webp"
                  alt=""
                  fill
                  sizes="(max-width: 899px) 100vw, 58vw"
                  unoptimized
                  loading="eager"
                />
              </div>
            ) : null}
            {ONDAS_FOTOGRAFIA}
          </div>
          <header className={entrada.cabecalho}>
            <div className={entrada.marca}>
              <Image className={entrada.marcaIcone} src="/icons/icon-192.png" alt="" width={192} height={192} />
              <p className={entrada.marcaTexto}>
                <span className={entrada.marcaNome}>
                  Apoio <span className={entrada.marcaDestaque}>Pré-Hospitalar</span>
                </span>
                <span className={entrada.marcaSubtitulo}>Portal da Central</span>
              </p>
            </div>
            {ONDA_MARCA}
          </header>
        </>
      )}
      <main id={ID_CONTEUDO} className={portal ? estilos.principal : entrada.principal}>
        {portal ? null : (
          <div className={entrada.titulo}>
            <h1 ref={sessao === "anonima" ? tituloRef : undefined} tabIndex={-1}>
              Acesso profissional
            </h1>
            <p className={entrada.orientacao}>Acesse o portal da central de regulação.</p>
          </div>
        )}
        <div className={portal ? estilos.conteudoPortal : entrada.cartao}>
          <div
            role="status"
            aria-live="polite"
            aria-atomic="true"
            className={portal ? estilos.regiaoAviso : `${estilos.regiaoAviso} ${entrada.avisos}`}
            data-testid="aviso-sessao"
          >
            {aviso !== null ? (
              <p className={`${estilos.mensagem} ${estilos[aviso.tipo]}`}>
                <strong>{ROTULOS[aviso.tipo]}</strong> {aviso.texto}
              </p>
            ) : null}
          </div>

          {sessao === "verificando" ? (
            <section className={entrada.estado} aria-labelledby={idTitulo} aria-busy="true">
              <h2 id={idTitulo} ref={tituloRef} tabIndex={-1}>
                <span className={entrada.indicador} aria-hidden="true" />
                Verificando a sessão
              </h2>
              <p>Consultando se há uma sessão profissional ativa neste navegador…</p>
            </section>
          ) : sessao === "anonima" ? (
            <div className={entrada.acesso}>
              <p className={entrada.explicacao}>
                {PICTOGRAMA_PROVEDOR}
                Você será redirecionado ao provedor de identidade para autenticação.
              </p>
              <form ref={formularioRef} action={ROTA_LOGIN} method="post" onSubmit={aoEntrar} aria-busy={entrando}>
                <input ref={campoCsrfRef} type="hidden" name="csrfToken" defaultValue="" />
                <button type="submit" className={entrada.botaoPrimario} aria-disabled={entrando}>
                  {PICTOGRAMA_ACESSO}
                  {operacao === "redirecionando" ? "Redirecionando…" : entrando ? "Preparando o acesso…" : "Acessar o sistema"}
                </button>
              </form>
            </div>
          ) : sessao === "indeterminada" ? (
            <section className={entrada.estado} aria-labelledby={idTitulo}>
              <h2 id={idTitulo} ref={tituloRef} tabIndex={-1}>
                Estado da sessão indeterminado
              </h2>
              <p>
                Não foi possível confirmar se há uma sessão profissional ativa. Isso não indica, por si só, que a sessão
                tenha sido encerrada.
              </p>
              <button type="button" className={entrada.botaoPrimario} onClick={aoVerificarNovamente}>
                Verificar novamente
              </button>
            </section>
          ) : sessao === "encerrando" ? (
            <section className={entrada.estado} aria-labelledby={idTitulo} aria-busy="true">
              <h2 id={idTitulo} ref={tituloRef} tabIndex={-1}>
                <span className={entrada.indicador} aria-hidden="true" />
                Encerrando a sessão
              </h2>
              <p>Aguardando a confirmação do servidor…</p>
            </section>
          ) : (
            <>
              <div className={estilos.tituloCentral}>
                <h1 ref={tituloRef} tabIndex={-1}>
                  Central de Regulação
                </h1>
                <p className={estilos.notaAcademica}>
                  Protótipo acadêmico · somente dados sintéticos · sem uso em atendimento real
                </p>
              </div>
              {geracaoSuspensa === geracao ? (
                <p className={`${estilos.mensagem} ${estilos.confirmandoSessao}`} role="status" aria-busy="true">
                  Confirmando a sessão antes de apresentar as ocorrências…
                </p>
              ) : vinculo === null ? (
                <section className={estilos.mensagem} aria-labelledby={`${idTitulo}-vinculo`}>
                  <h2 id={`${idTitulo}-vinculo`}>Sessão não verificada</h2>
                  <p>
                    {SESSAO_ATUAL_NAO_VERIFICADA} Nenhuma ocorrência será consultada até que a sessão seja verificada
                    novamente.
                  </p>
                  <button type="button" className={estilos.botaoSecundario} onClick={aoPrepararVinculoNovamente}>
                    Verificar novamente
                  </button>
                </section>
              ) : (
                <ListaOcorrencias
                  key={geracao}
                  geracao={geracao}
                  csrfToken={vinculo}
                  aoSessaoAusente={aoSessaoAusenteNaLista}
                  aoVinculoInvalido={aoVinculoInvalidoNaLista}
                  aoEstadoDoEnvio={aoEstadoDoEnvioNaLista}
                />
              )}
            </>
          )}
          {portal ? null : (
            <nav aria-label="Área pública" className={entrada.retorno}>
              <Link href="/" className={entrada.botaoRetorno}>
                {PICTOGRAMA_RETORNO}
                Voltar à área pública
              </Link>
            </nav>
          )}
        </div>
        {portal ? null : apresentacao}
      </main>
    </div>
  );
}
