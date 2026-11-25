"use client";

import Link from "next/link";
import { useEffect, useEffectEvent, useId, useRef, useState, type FormEvent, type ReactNode } from "react";

import estilos from "./area-profissional.module.css";
import { consultarSessao, encerrarSessao, obterCsrf, type ResultadoSessao } from "./cliente-bff";
import type { EstadoEnvio } from "./detalhe-ocorrencia";
import { ListaOcorrencias } from "./lista-ocorrencias";
import { SidebarProfissional } from "./sidebar-profissional";

const ROTA_LOGIN = "/api/profissional/auth/login";

const ID_CONTEUDO = "conteudo-profissional";

type Sessao = "verificando" | "anonima" | "autenticada" | "indeterminada" | "encerrando";

type TipoAviso = "sucesso" | "informacao" | "atencao" | "erro";

type Aviso = { tipo: TipoAviso; texto: string };

type Operacao = "login" | "logout";

type Controle = {
  geracao: number;
  sessao: Sessao;
  verificacao: AbortController | null;
  operacao: { tipo: Operacao; controlador: AbortController } | null;
  envio: EstadoEnvio;
};

const ROTULOS: Record<TipoAviso, string> = {
  sucesso: "Concluído.",
  informacao: "Informação.",
  atencao: "Atenção.",
  erro: "Erro.",
};

const AVISOS = {
  logoutConcluido: {
    tipo: "sucesso",
    texto:
      "Sessão encerrada neste navegador. A sessão no provedor de identidade pode continuar ativa; em computadores compartilhados, feche o navegador.",
  },
  logoutSemSessao: { tipo: "informacao", texto: "A sessão profissional já não estava ativa neste navegador." },
  logoutRecusado: {
    tipo: "erro",
    texto:
      "O encerramento foi recusado pela validação de segurança. A sessão continua ativa; tente sair novamente.",
  },
  logoutNaoConfirmado: {
    tipo: "erro",
    texto: "Não foi possível confirmar o encerramento. A sessão continua ativa; tente sair novamente.",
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
} satisfies Record<string, Aviso>;

type Props = {
  readonly apresentacao?: ReactNode;
};

export function AreaProfissional({ apresentacao }: Props) {
  const idTitulo = useId();
  const [sessao, setSessao] = useState<Sessao>("verificando");
  const [geracao, setGeracao] = useState(0);
  const [geracaoSuspensa, setGeracaoSuspensa] = useState<number | null>(null);
  const [aviso, setAviso] = useState<Aviso | null>(null);
  const [operacao, setOperacao] = useState<Operacao | "redirecionando" | null>(null);
  const controle = useRef<Controle>({
    geracao: 0,
    sessao: "verificando",
    verificacao: null,
    operacao: null,
    envio: "ocioso",
  });
  const areaRef = useRef<HTMLDivElement>(null);
  const secaoSessaoRef = useRef<HTMLElement>(null);
  const tituloRef = useRef<HTMLHeadingElement>(null);
  const focarTitulo = useRef(false);
  const formularioRef = useRef<HTMLFormElement>(null);
  const campoCsrfRef = useRef<HTMLInputElement>(null);

  function definirSessao(nova: Sessao, mover = false): void {
    controle.current.sessao = nova;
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
    } else {
      avancarGeracao();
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
      const csrf = await obterCsrf(controlador.signal);
      if (!vigente()) {
        return;
      }
      if (csrf.tipo !== "obtido") {
        setAviso(csrf.tipo === "login-em-andamento" ? AVISOS.loginEmAndamento : AVISOS.loginNaoPreparado);
        return;
      }
      const atual = await consultarSessao(controlador.signal);
      if (!vigente()) {
        return;
      }
      if (atual.tipo === "autenticada") {
        setAviso(AVISOS.loginComSessaoAtiva);
        definirSessao("autenticada", true);
        return;
      }
      if (atual.tipo === "indeterminada") {
        setAviso(AVISOS.loginSessaoIndeterminada);
        return;
      }
      const formulario = formularioRef.current;
      const campo = campoCsrfRef.current;
      if (formulario === null || campo === null) {
        return;
      }
      campo.value = csrf.token;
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
      definirSessao("autenticada", true);
    } else if (resultado.tipo === "ausente") {
      setAviso(AVISOS.sessaoNaoAtiva);
      definirSessao("anonima", true);
    } else {
      setAviso(AVISOS.sessaoIndeterminada);
      definirSessao("indeterminada", true);
    }
  }

  async function aoSair(): Promise<void> {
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
      const csrf = await obterCsrf(controlador.signal);
      if (!vigente()) {
        return;
      }
      if (csrf.tipo !== "obtido") {
        await reconciliar(AVISOS.logoutNaoConfirmado);
        return;
      }
      const resultado = await encerrarSessao(csrf.token, controlador.signal);
      if (!vigente()) {
        return;
      }
      switch (resultado.tipo) {
        case "encerrada":
          setAviso(AVISOS.logoutConcluido);
          definirSessao("anonima", true);
          return;
        case "sessao-ausente":
          setAviso(AVISOS.logoutSemSessao);
          definirSessao("anonima", true);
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

  return (
    <div ref={areaRef} className={portal ? estilos.portal : undefined}>
      {portal ? (
        <SidebarProfissional
          ref={secaoSessaoRef}
          idConteudo={ID_CONTEUDO}
          idTituloSessao={idTitulo}
          saindo={saindo}
          aoSair={() => void aoSair()}
        />
      ) : (
        <header className={estilos.cabecalho}>
          <nav aria-label="Área pública">
            <Link href="/" className={estilos.linkRetorno}>
              Voltar ao registro público de ocorrências
            </Link>
          </nav>
        </header>
      )}
      <main id={ID_CONTEUDO} className={portal ? estilos.principal : `pagina ${estilos.pagina}`}>
        {portal ? null : apresentacao}
        <div className={portal ? estilos.conteudoPortal : estilos.area}>
          <div
            role="status"
            aria-live="polite"
            aria-atomic="true"
            className={estilos.regiaoAviso}
            data-testid="aviso-sessao"
          >
            {aviso !== null ? (
              <p className={`${estilos.mensagem} ${estilos[aviso.tipo]}`}>
                <strong>{ROTULOS[aviso.tipo]}</strong> {aviso.texto}
              </p>
            ) : null}
          </div>

          {sessao === "verificando" ? (
            <section className={estilos.secao} aria-labelledby={idTitulo} aria-busy="true">
              <h2 id={idTitulo} ref={tituloRef} tabIndex={-1}>
                Verificando a sessão
              </h2>
              <p>Consultando se há uma sessão profissional ativa neste navegador…</p>
            </section>
          ) : sessao === "anonima" ? (
            <section className={estilos.secao} aria-labelledby={idTitulo}>
              <h2 id={idTitulo} ref={tituloRef} tabIndex={-1}>
                Entrar na área profissional
              </h2>
              <p>
                A autenticação é feita pelo provedor de identidade configurado. Você será redirecionado a ele e retornará
                a esta página.
              </p>
              <form ref={formularioRef} action={ROTA_LOGIN} method="post" onSubmit={aoEntrar} aria-busy={entrando}>
                <input ref={campoCsrfRef} type="hidden" name="csrfToken" defaultValue="" />
                <button type="submit" className={estilos.botao} aria-disabled={entrando}>
                  {operacao === "redirecionando" ? "Redirecionando…" : entrando ? "Preparando o acesso…" : "Entrar"}
                </button>
              </form>
            </section>
          ) : sessao === "indeterminada" ? (
            <section className={estilos.secao} aria-labelledby={idTitulo}>
              <h2 id={idTitulo} ref={tituloRef} tabIndex={-1}>
                Estado da sessão indeterminado
              </h2>
              <p>
                Não foi possível confirmar se há uma sessão profissional ativa. Isso não indica, por si só, que a sessão
                tenha sido encerrada.
              </p>
              <button type="button" className={estilos.botao} onClick={aoVerificarNovamente}>
                Verificar novamente
              </button>
            </section>
          ) : sessao === "encerrando" ? (
            <section className={estilos.secao} aria-labelledby={idTitulo} aria-busy="true">
              <h2 id={idTitulo} ref={tituloRef} tabIndex={-1}>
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
              ) : (
                <ListaOcorrencias
                  key={geracao}
                  geracao={geracao}
                  aoSessaoAusente={aoSessaoAusenteNaLista}
                  aoEstadoDoEnvio={aoEstadoDoEnvioNaLista}
                />
              )}
            </>
          )}
        </div>
      </main>
    </div>
  );
}
