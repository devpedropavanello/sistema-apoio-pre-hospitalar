"use client";

import { useEffect, useEffectEvent, useId, useRef, useState, type ReactNode, type RefObject } from "react";

import type { AvaliacaoOcorrenciaConfirmada, ConsultaDetalheOcorrenciaProfissional } from "../../lib/ocorrencias/tipos";
import { IconePublico } from "../ocorrencias/icone-publico";
import estilos from "./area-profissional.module.css";
import { AvaliarOcorrenciaForm, type DesfechoEnvio, type FaseAvaliacao } from "./avaliar-ocorrencia-form";
import {
  avaliarOcorrencia,
  consultarDetalhe,
  consultarSessao,
  type MotivoFalhaConsulta,
  type MotivoNaoEnvio,
  type ResultadoAvaliacao,
} from "./cliente-bff";
import { formatarInstanteBrasilia } from "./formatar-instante";
import type { ArmazemObservacoes } from "./observacoes-ocorrencias";
import { PictogramaAmbulancia } from "./pictograma-ambulancia";
import { StatusOcorrencia } from "./status-ocorrencia";

type ErroDetalhe =
  MotivoFalhaConsulta | "acesso-negado" | "nao-encontrada" | "provedor-sessao-ativa" | "provedor-sessao-indeterminada";

const MENSAGENS_DE_ERRO: Record<ErroDetalhe, string> = {
  "acesso-negado": "Seu perfil não tem permissão para consultar o detalhe desta ocorrência. A sessão continua ativa.",
  "nao-encontrada": "A ocorrência não foi encontrada. Atualize a listagem para ver as ocorrências atuais.",
  interna: "Falha interna ao consultar o detalhe da ocorrência. Tente novamente.",
  comunicacao: "O serviço de ocorrências não respondeu de forma válida. Tente novamente.",
  indisponivel: "O serviço de ocorrências está indisponível no momento. Tente novamente mais tarde.",
  "tempo-esgotado": "A consulta do detalhe excedeu o tempo limite. Tente novamente.",
  rede: "Não foi possível comunicar com o servidor. Verifique a conexão e tente novamente.",
  "resposta-invalida": "A resposta recebida não é compatível com o formato esperado. Tente novamente.",
  interrompida: "A consulta foi interrompida. Tente novamente.",
  "provedor-sessao-ativa":
    "O serviço de identidade está indisponível. A sessão continua ativa; tente novamente em instantes.",
  "provedor-sessao-indeterminada":
    "O serviço de identidade está indisponível e não foi possível confirmar a sessão. Tente novamente em instantes.",
};

type TipoAviso = "sucesso" | "informacao" | "atencao" | "erro";

type Aviso = { tipo: TipoAviso; titulo: string; texto: string };

type Pictograma = "fechar" | "voltar" | "relato" | "telefone" | "local" | "informacao" | "atencao" | "erro";

const TRACOS: Record<Pictograma, ReactNode> = {
  fechar: <path d="M6 6l12 12M18 6L6 18" />,
  voltar: <path d="M19 12H5.5M11 6l-6 6 6 6" />,
  relato: (
    <path
      fill="currentColor"
      stroke="none"
      fillRule="evenodd"
      d="M12 3C7 3 3 6.6 3 11c0 2.2 1 4.2 2.6 5.6L4.8 21l4.6-2.4c.8.2 1.7.3 2.6.3 5 0 9-3.5 9-7.9S17 3 12 3zM11.1 7h1.8v5.6h-1.8zM12 14.3a1.15 1.15 0 1 1 0 2.3 1.15 1.15 0 0 1 0-2.3z"
    />
  ),
  telefone: (
    <path
      fill="currentColor"
      strokeWidth={1.5}
      d="M6.5 3.5h2.8l1.6 4.4-2.2 1.5a11.5 11.5 0 0 0 5.9 5.9l1.5-2.2 4.4 1.6v2.8a2 2 0 0 1-2.2 2A16.5 16.5 0 0 1 4.5 5.7a2 2 0 0 1 2-2.2z"
    />
  ),
  local: (
    <path
      fill="currentColor"
      stroke="none"
      fillRule="evenodd"
      d="M12 2.5a7 7 0 0 0-7 7c0 5.3 7 12 7 12s7-6.7 7-12a7 7 0 0 0-7-7zm0 4.4a2.6 2.6 0 1 1 0 5.2 2.6 2.6 0 0 1 0-5.2z"
    />
  ),
  informacao: (
    <>
      <circle cx="12" cy="12" r="8.5" />
      <path d="M12 11v5M12 7.8v.1" />
    </>
  ),
  atencao: (
    <>
      <path d="M12 3.8 21 19.5H3z" />
      <path d="M12 10v4M12 16.8v.1" />
    </>
  ),
  erro: (
    <>
      <circle cx="12" cy="12" r="8.5" />
      <path d="M9 9l6 6M15 9l-6 6" />
    </>
  ),
};

function PictogramaDetalhe({ nome, className }: { readonly nome: Pictograma; readonly className?: string }) {
  return (
    <svg
      className={className ?? estilos.pictograma}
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

const AVISOS = {
  csrfRecusado: {
    tipo: "erro",
    titulo: "Avaliação não registrada",
    texto:
      "A requisição foi recusada pela validação de segurança e a avaliação não foi registrada. A sessão deste navegador pode ter sido alterada; recarregue a página para confirmar a sessão antes de tentar novamente.",
  },
  acessoNegado: {
    tipo: "erro",
    titulo: "Acesso negado",
    texto: "Seu perfil não tem permissão para avaliar ocorrências. A avaliação não foi registrada.",
  },
  naoEncontrada: {
    tipo: "erro",
    titulo: "Ocorrência não encontrada",
    texto: "A ocorrência não foi encontrada. A avaliação não foi registrada.",
  },
  requisicaoInvalida: {
    tipo: "erro",
    titulo: "Avaliação não registrada",
    texto: "A requisição de avaliação foi considerada inválida. A avaliação não foi registrada.",
  },
  consultando: { tipo: "informacao", titulo: "Verificando a ocorrência", texto: "Consultando o estado atual da ocorrência…" },
  conflitoAvaliada: {
    tipo: "informacao",
    titulo: "Ocorrência já avaliada",
    texto:
      "A ocorrência já havia sido avaliada; o serviço recusou esta tentativa e nenhuma avaliação foi sobrescrita. A consulta atual mostra a ocorrência como AVALIADA.",
  },
  conflitoRecebida: {
    tipo: "atencao",
    titulo: "Conflito de avaliação",
    texto:
      "O serviço informou que a ocorrência já foi avaliada, mas a consulta atual ainda a apresenta como RECEBIDA. Consulte novamente antes de continuar.",
  },
  conflitoSemConsulta: {
    tipo: "erro",
    titulo: "Conflito de avaliação",
    texto:
      "O serviço informou que a ocorrência já foi avaliada, mas não foi possível atualizar a consulta. Consulte novamente.",
  },
  incertaAvaliada: {
    tipo: "informacao",
    titulo: "Resultado incerto",
    texto:
      "O resultado do envio não pôde ser confirmado. A consulta atual mostra a ocorrência como AVALIADA; não é possível afirmar que as observações desta tentativa são as registradas.",
  },
  incertaRecebida: {
    tipo: "atencao",
    titulo: "Resultado incerto",
    texto:
      "O resultado do envio anterior não pôde ser confirmado. A consulta atual ainda mostra a ocorrência como RECEBIDA, o que não garante que aquele envio não tenha sido processado. Uma nova tentativa exige nova revisão e confirmação.",
  },
  incertaSemConsulta: {
    tipo: "erro",
    titulo: "Resultado incerto",
    texto:
      "O resultado do envio não pôde ser confirmado e a consulta de verificação também falhou. A avaliação pode ter sido registrada; consulte novamente antes de tentar de novo.",
  },
} satisfies Record<string, Aviso>;

const AVISOS_NAO_ENVIO: Record<MotivoNaoEnvio, Aviso> = {
  interna: {
    tipo: "erro",
    titulo: "Avaliação não enviada",
    texto: "Ocorreu uma falha interna antes do envio da avaliação. A avaliação não foi registrada; tente novamente.",
  },
  "nao-configurada": {
    tipo: "erro",
    titulo: "Avaliação não enviada",
    texto: "A avaliação não está configurada no servidor. A avaliação não foi registrada.",
  },
  "provedor-indisponivel": {
    tipo: "erro",
    titulo: "Avaliação não enviada",
    texto: "O serviço de identidade está indisponível. A avaliação não foi enviada; tente novamente.",
  },
};

const NOTA_AVALIADA = "Avaliação manual registrada. Este estado não indica prioridade clínica nem despacho.";

type DesfechoLeitura =
  | { tipo: "consulta"; consulta: ConsultaDetalheOcorrenciaProfissional }
  | { tipo: "sessao-ausente" }
  | { tipo: "vinculo-invalido" }
  | { tipo: "erro"; erro: ErroDetalhe };

type Reconciliacao = {
  origem: "conflito" | "incerta";
  fase: "consultando" | "nao-resolvida" | "ainda-recebida";
};

export type EstadoEnvio = "ocioso" | "post-pendente" | "reconciliacao";

type Controle = {
  requisicao: number;
  controlador: AbortController | null;
  envio: AbortController | null;
  trava: boolean;
  postPendente: boolean;
  reconciliacaoPendente: boolean;
  estadoEmitido: EstadoEnvio;
};

const PERMANECER: DesfechoEnvio = { tipo: "permanecer" };

async function obterDesfecho(id: string, vinculo: string, sinal: AbortSignal): Promise<DesfechoLeitura> {
  const resultado = await consultarDetalhe(id, vinculo, sinal);
  switch (resultado.tipo) {
    case "detalhe":
      return { tipo: "consulta", consulta: resultado.consulta };
    case "sessao-ausente":
    case "vinculo-invalido":
      return resultado;
    case "provedor-indisponivel": {
      if (sinal.aborted) {
        return { tipo: "erro", erro: "interrompida" };
      }
      const sessao = await consultarSessao(sinal, vinculo);
      if (sessao.tipo === "ausente" || sessao.tipo === "vinculo-invalido") {
        return { tipo: sessao.tipo === "ausente" ? "sessao-ausente" : "vinculo-invalido" };
      }
      return {
        tipo: "erro",
        erro: sessao.tipo === "autenticada" ? "provedor-sessao-ativa" : "provedor-sessao-indeterminada",
      };
    }
    case "falha":
      return { tipo: "erro", erro: resultado.motivo };
    default:
      return { tipo: "erro", erro: resultado.tipo };
  }
}

function prevalecerAvaliada(
  consulta: ConsultaDetalheOcorrenciaProfissional,
  avaliadaObservada: boolean,
): ConsultaDetalheOcorrenciaProfissional {
  return avaliadaObservada && consulta.ocorrencia.status !== "AVALIADA"
    ? { ocorrencia: { ...consulta.ocorrencia, status: "AVALIADA" }, podeAvaliar: false }
    : consulta;
}

function coordenada(valor: number | null): string {
  return valor === null ? "Não informada" : String(valor);
}

type Props = {
  id: string;
  tituloRef: RefObject<HTMLHeadingElement | null>;
  geracao: number;
  csrfToken: string;
  aoSessaoAusente: (geracao: number) => void;
  aoVinculoInvalido: (geracao: number) => void;
  armazem: ArmazemObservacoes;
  avaliadaObservada: boolean;
  acessoNegado: boolean;
  aoEstadoDoEnvio: (estado: EstadoEnvio) => void;
  aoAtualizarLista: () => void;
  aoFechar: () => void;
};

export function DetalheOcorrencia({
  id,
  tituloRef,
  geracao,
  csrfToken,
  aoSessaoAusente,
  aoVinculoInvalido,
  armazem,
  avaliadaObservada,
  acessoNegado,
  aoEstadoDoEnvio,
  aoAtualizarLista,
  aoFechar,
}: Props) {
  const idTitulo = useId();
  const idTituloAvaliacao = useId();
  const [consulta, setConsulta] = useState<ConsultaDetalheOcorrenciaProfissional | null>(null);
  const [carregando, setCarregando] = useState(true);
  const [erro, setErro] = useState<ErroDetalhe | null>(null);
  const [aviso, setAviso] = useState<Aviso | null>(null);
  const [fase, setFase] = useState<FaseAvaliacao>("livre");
  const [reconciliacao, setReconciliacao] = useState<Reconciliacao | null>(null);
  const [releituraFalhou, setReleituraFalhou] = useState(false);
  const controle = useRef<Controle>({
    requisicao: 0,
    controlador: null,
    envio: null,
    trava: false,
    postPendente: false,
    reconciliacaoPendente: false,
    estadoEmitido: "ocioso",
  });
  const focarAviso = useRef(false);
  const avisoRef = useRef<HTMLParagraphElement>(null);

  function emitirEstadoDoEnvio(): void {
    const atual = controle.current;
    const estado: EstadoEnvio = atual.postPendente
      ? "post-pendente"
      : atual.reconciliacaoPendente
        ? "reconciliacao"
        : "ocioso";
    if (estado !== atual.estadoEmitido) {
      atual.estadoEmitido = estado;
      aoEstadoDoEnvio(estado);
    }
  }

  function definirReconciliacao(valor: Reconciliacao | null): void {
    controle.current.reconciliacaoPendente = valor !== null;
    setReconciliacao(valor);
    emitirEstadoDoEnvio();
  }

  function notificar(novo: Aviso | null, mover = false): void {
    focarAviso.current = mover && novo !== null;
    setAviso(novo);
  }

  function aplicarConsulta(nova: ConsultaDetalheOcorrenciaProfissional): ConsultaDetalheOcorrenciaProfissional {
    if (nova.ocorrencia.status === "AVALIADA") {
      armazem.registrarAvaliada(id);
    }
    const efetiva = prevalecerAvaliada(nova, armazem.obter().avaliadas.has(id));
    setConsulta(efetiva);
    setErro(null);
    return efetiva;
  }

  function ler(): Promise<DesfechoLeitura | null> {
    const atual = controle.current;
    atual.controlador?.abort();
    const controlador = new AbortController();
    const requisicao = atual.requisicao + 1;
    atual.requisicao = requisicao;
    atual.controlador = controlador;

    return obterDesfecho(id, csrfToken, controlador.signal)
      .catch((): DesfechoLeitura => ({ tipo: "erro", erro: "interna" }))
      .then((desfecho) => {
        if (atual.requisicao !== requisicao || controlador.signal.aborted) {
          return null;
        }
        atual.controlador = null;
        if (desfecho.tipo === "consulta") {
          return { tipo: "consulta", consulta: aplicarConsulta(desfecho.consulta) };
        }
        if (desfecho.tipo === "sessao-ausente") {
          aoSessaoAusente(geracao);
        } else if (desfecho.tipo === "vinculo-invalido") {
          aoVinculoInvalido(geracao);
        }
        return desfecho;
      });
  }

  function concluirCarga(desfecho: DesfechoLeitura): void {
    if (desfecho.tipo === "erro") {
      setErro(desfecho.erro);
    }
    setCarregando(false);
  }

  function carregar(): Promise<void> {
    return ler().then((desfecho) => {
      if (desfecho !== null) {
        concluirCarga(desfecho);
      }
    });
  }

  function tentarNovamente(): void {
    setCarregando(true);
    setErro(null);
    void carregar();
  }

  async function reconciliar(origem: Reconciliacao["origem"]): Promise<void> {
    definirReconciliacao({ origem, fase: "consultando" });
    notificar(AVISOS.consultando);
    const desfecho = await ler();
    if (desfecho === null || desfecho.tipo === "sessao-ausente" || desfecho.tipo === "vinculo-invalido") {
      return;
    }
    if (desfecho.tipo === "erro") {
      definirReconciliacao({ origem, fase: "nao-resolvida" });
      notificar(origem === "conflito" ? AVISOS.conflitoSemConsulta : AVISOS.incertaSemConsulta, true);
    } else if (desfecho.consulta.ocorrencia.status === "AVALIADA") {
      definirReconciliacao(null);
      notificar(origem === "conflito" ? AVISOS.conflitoAvaliada : AVISOS.incertaAvaliada, true);
    } else {
      definirReconciliacao({ origem, fase: "ainda-recebida" });
      notificar(origem === "conflito" ? AVISOS.conflitoRecebida : AVISOS.incertaRecebida, true);
    }
  }

  async function registrarConfirmacao(confirmacao: AvaliacaoOcorrenciaConfirmada): Promise<void> {
    armazem.registrarAvaliada(id);
    definirReconciliacao(null);
    notificar(
      {
        tipo: "sucesso",
        titulo: "Avaliação registrada",
        texto: `A avaliação foi registrada em ${formatarInstanteBrasilia(confirmacao.avaliadaEm)}. A ocorrência está AVALIADA e a avaliação não pode ser sobrescrita.`,
      },
      true,
    );
    aoAtualizarLista();
    const desfecho = await ler();
    if (desfecho !== null && desfecho.tipo === "erro") {
      setReleituraFalhou(true);
    }
  }

  async function tratar(resultado: ResultadoAvaliacao, sinal: AbortSignal): Promise<DesfechoEnvio> {
    switch (resultado.tipo) {
      case "confirmada":
        await registrarConfirmacao(resultado.confirmacao);
        return PERMANECER;
      case "observacoes-invalidas":
        return { tipo: "campo", codigo: resultado.codigo };
      case "sessao-ausente":
        aoSessaoAusente(geracao);
        return PERMANECER;
      case "credencial-rejeitada": {
        const sessao = await consultarSessao(sinal, csrfToken);
        if (sinal.aborted) {
          return PERMANECER;
        }
        if (sessao.tipo === "ausente") {
          aoSessaoAusente(geracao);
        } else if (sessao.tipo === "vinculo-invalido") {
          aoVinculoInvalido(geracao);
        } else {
          notificar(
            {
              tipo: "erro",
              titulo: "Avaliação não registrada",
              texto: `O serviço de ocorrências rejeitou a credencial da sessão e a avaliação não foi registrada. ${
                sessao.tipo === "autenticada"
                  ? "A sessão ainda aparece ativa; tente novamente."
                  : "Não foi possível confirmar o estado da sessão; verifique a conexão."
              }`,
            },
            true,
          );
        }
        return PERMANECER;
      }
      case "csrf-recusado":
        notificar(AVISOS.csrfRecusado, true);
        return PERMANECER;
      case "acesso-negado":
        armazem.registrarAcessoNegado(id);
        notificar(AVISOS.acessoNegado, true);
        await ler();
        return PERMANECER;
      case "nao-encontrada":
        notificar(AVISOS.naoEncontrada, true);
        return PERMANECER;
      case "requisicao-invalida":
        notificar(AVISOS.requisicaoInvalida, true);
        return PERMANECER;
      case "nao-enviada": {
        notificar(AVISOS_NAO_ENVIO[resultado.motivo], true);
        if (resultado.motivo === "provedor-indisponivel") {
          const sessao = await consultarSessao(sinal, csrfToken);
          if (!sinal.aborted && sessao.tipo === "ausente") {
            aoSessaoAusente(geracao);
          } else if (!sinal.aborted && sessao.tipo === "vinculo-invalido") {
            aoVinculoInvalido(geracao);
          }
        }
        return PERMANECER;
      }
      case "ja-avaliada":
        await reconciliar("conflito");
        return { tipo: "voltar-edicao" };
      case "incerto":
        await reconciliar("incerta");
        return { tipo: "voltar-edicao" };
      case "sessao-alterada":
        aoVinculoInvalido(geracao);
        return PERMANECER;
    }
  }

  function iniciarPost(): void {
    controle.current.postPendente = true;
    emitirEstadoDoEnvio();
  }

  async function executarAvaliacao(observacoes: string, sinal: AbortSignal): Promise<DesfechoEnvio> {
    const resultado = await avaliarOcorrencia(id, observacoes, csrfToken, sinal, iniciarPost);
    if (sinal.aborted) {
      return PERMANECER;
    }
    if (resultado.tipo === "sessao-alterada") {
      aoVinculoInvalido(geracao);
      return PERMANECER;
    }
    const atual = controle.current;
    atual.postPendente = false;
    atual.reconciliacaoPendente = atual.reconciliacaoPendente || resultado.tipo === "ja-avaliada" || resultado.tipo === "incerto";
    emitirEstadoDoEnvio();
    setFase("ocupada");
    return tratar(resultado, sinal);
  }

  function podeAvaliarAgora(): boolean {
    const atuais = armazem.obter();
    return consulta?.podeAvaliar === true && !atuais.acessoNegado.has(id) && !atuais.avaliadas.has(id);
  }

  async function avaliar(observacoes: string): Promise<DesfechoEnvio> {
    const atual = controle.current;
    if (atual.trava || !podeAvaliarAgora()) {
      return PERMANECER;
    }
    atual.trava = true;
    const controlador = new AbortController();
    atual.envio = controlador;
    setFase("enviando");
    notificar(null);
    setReleituraFalhou(false);
    try {
      return await executarAvaliacao(observacoes, controlador.signal);
    } finally {
      if (atual.envio === controlador) {
        atual.envio = null;
      }
      atual.trava = false;
      atual.postPendente = false;
      emitirEstadoDoEnvio();
      if (!controlador.signal.aborted) {
        setFase("livre");
      }
    }
  }

  const carregarNaEntrada = useEffectEvent(() => {
    void carregar();
  });

  const encerrarEstadoDoEnvio = useEffectEvent(() => {
    const atual = controle.current;
    atual.postPendente = false;
    atual.reconciliacaoPendente = false;
    emitirEstadoDoEnvio();
  });

  useEffect(() => {
    const atual = controle.current;
    carregarNaEntrada();
    return () => {
      encerrarEstadoDoEnvio();
      atual.requisicao += 1;
      atual.controlador?.abort();
      atual.controlador = null;
      atual.envio?.abort();
      atual.envio = null;
    };
  }, []);

  useEffect(() => {
    tituloRef.current?.focus();
  }, [tituloRef]);

  useEffect(() => {
    if (focarAviso.current) {
      focarAviso.current = false;
      avisoRef.current?.focus();
    }
  }, [aviso]);

  const apresentada =
    consulta === null ? null : prevalecerAvaliada(consulta, avaliadaObservada);
  const podeAvaliar =
    apresentada?.podeAvaliar === true && !acessoNegado && !avaliadaObservada;
  const bloqueada = reconciliacao !== null && reconciliacao.fase !== "ainda-recebida";
  const ocorrencia = apresentada?.ocorrencia;

  return (
    <section
      className={estilos.detalhe}
      aria-labelledby={idTitulo}
      aria-busy={carregando}
      data-testid="detalhe-ocorrencia"
    >
      <div className={estilos.cabecalhoDetalhe}>
        <svg
          className={estilos.ondaDetalhe}
          viewBox="0 0 300 60"
          preserveAspectRatio="none"
          aria-hidden="true"
          focusable="false"
        >
          <path d="M0 60C90 58 170 44 230 24 258 15 282 6 300 0v60z" fill="currentColor" />
        </svg>
        <PictogramaAmbulancia className={estilos.detalheIcone} />
        <div className={estilos.detalheTitulo}>
          <h3 id={idTitulo} ref={tituloRef} tabIndex={-1}>
            Detalhe da ocorrência
          </h3>
          {ocorrencia !== undefined ? (
            <dl className={estilos.metadados}>
              <div>
                <dt className={estilos.somenteLeitor}>Status</dt>
                <dd>
                  <StatusOcorrencia status={ocorrencia.status} />
                </dd>
              </div>
              <div>
                <dt>Registrada em</dt>
                <dd>
                  <time dateTime={ocorrencia.registradaEm}>{formatarInstanteBrasilia(ocorrencia.registradaEm)}</time>
                </dd>
              </div>
              <div className={estilos.metadadoIdentificador}>
                <dt>Identificador</dt>
                <dd className={estilos.identificador}>
                  <code translate="no">{ocorrencia.id}</code>
                </dd>
              </div>
            </dl>
          ) : null}
        </div>
        <button
          type="button"
          className={estilos.botaoFechar}
          onClick={aoFechar}
          disabled={fase === "enviando"}
        >
          <PictogramaDetalhe nome="fechar" className={estilos.iconeFechar} />
          <PictogramaDetalhe nome="voltar" className={estilos.iconeVoltar} />
          <span className={estilos.rotuloFechar}>Fechar detalhe</span>
        </button>
      </div>

      {ocorrencia?.status === "AVALIADA" && ocorrencia.avaliacao !== undefined ? (
        <section className={estilos.avaliacaoRegistrada} aria-labelledby={idTituloAvaliacao}>
          <h4 id={idTituloAvaliacao} className={estilos.avaliacaoRegistradaTitulo}>
            Avaliação do médico regulador
          </h4>
          <dl className={estilos.avaliacaoRegistradaCampos}>
            <div>
              <dt>Observações registradas</dt>
              <dd className={estilos.textoLivre}>{ocorrencia.avaliacao.observacoes}</dd>
            </div>
            <div>
              <dt>Avaliada em</dt>
              <dd>
                <time dateTime={ocorrencia.avaliacao.avaliadaEm}>
                  {formatarInstanteBrasilia(ocorrencia.avaliacao.avaliadaEm)}
                </time>
              </dd>
            </div>
          </dl>
        </section>
      ) : null}

      {ocorrencia?.status === "AVALIADA" ? <p className={estilos.notaStatus}>{NOTA_AVALIADA}</p> : null}

      {erro !== null ? (
        <div role="alert" className={`${estilos.mensagem} ${estilos.erro}`}>
          <p>
            <strong>Erro.</strong> {MENSAGENS_DE_ERRO[erro]}
          </p>
          <button type="button" className={estilos.botaoSecundario} onClick={tentarNovamente} disabled={carregando}>
            Tentar novamente
          </button>
        </div>
      ) : null}

      {ocorrencia !== undefined ? (
        <dl className={estilos.cartoesDetalhe}>
          <div className={`${estilos.cartaoDetalhe} ${estilos.cartaoRelato}`}>
            <dt>
              <PictogramaDetalhe nome="relato" className={estilos.cartaoDetalheIcone} />
              Relato do cidadão
            </dt>
            <dd className={estilos.textoLivre}>{ocorrencia.descricao}</dd>
          </div>
          <div className={estilos.cartaoDetalhe}>
            <dt>
              <PictogramaDetalhe nome="telefone" className={estilos.cartaoDetalheIcone} />
              Contato
            </dt>
            <dd>{ocorrencia.telefoneContato}</dd>
          </div>
          <div className={estilos.cartaoDetalhe}>
            <dt>
              <PictogramaDetalhe nome="local" className={estilos.cartaoDetalheIcone} />
              Local da ocorrência
            </dt>
            <dd>
              <dl className={estilos.subcampos}>
                <div className={estilos.subcampoEndereco}>
                  <dt className={estilos.somenteLeitor}>Endereço informado</dt>
                  <dd className={estilos.textoLivre}>{ocorrencia.localizacao.enderecoInformado ?? "Não informado"}</dd>
                </div>
                <div>
                  <dt>Latitude</dt>
                  <dd>{coordenada(ocorrencia.localizacao.latitude)}</dd>
                </div>
                <div>
                  <dt>Longitude</dt>
                  <dd>{coordenada(ocorrencia.localizacao.longitude)}</dd>
                </div>
              </dl>
            </dd>
          </div>
        </dl>
      ) : null}

      <div
        role="status"
        aria-live="polite"
        aria-atomic="true"
        data-testid="aviso-detalhe"
        className={estilos.regiaoAviso}
      >
        {carregando ? <p className={estilos.carregando}>Carregando o detalhe da ocorrência…</p> : null}
        {aviso !== null ? (
          <div className={`${estilos.feedback} ${estilos[aviso.tipo]}`}>
            {aviso.tipo === "sucesso" ? (
              <IconePublico nome="confirmacao" className={estilos.feedbackIcone} />
            ) : (
              <PictogramaDetalhe nome={aviso.tipo} className={estilos.feedbackIcone} />
            )}
            <p ref={avisoRef} tabIndex={-1} className={`${estilos.feedbackTexto} ${estilos.focavel}`}>
              <strong className={estilos.feedbackTitulo}>{aviso.titulo}</strong> {aviso.texto}
            </p>
            {aviso.tipo === "sucesso" ? (
              <button type="button" className={`${estilos.botao} ${estilos.feedbackAcao}`} onClick={aoFechar}>
                <PictogramaDetalhe nome="voltar" />
                Voltar às ocorrências
              </button>
            ) : null}
          </div>
        ) : null}
        {releituraFalhou ? (
          <div className={`${estilos.feedback} ${estilos.atencao}`}>
            <PictogramaDetalhe nome="atencao" className={estilos.feedbackIcone} />
            <p className={estilos.feedbackTexto}>
              <strong className={estilos.feedbackTitulo}>Atualização não concluída</strong> A atualização do detalhe
              não foi concluída. A confirmação recebida foi preservada; atualize a listagem para consultar novamente.
            </p>
          </div>
        ) : null}
      </div>

      {reconciliacao !== null && reconciliacao.fase !== "consultando" ? (
        <button
          type="button"
          className={`${estilos.botaoSecundario} ${estilos.consultarNovamente}`}
          onClick={() => void reconciliar(reconciliacao.origem)}
        >
          Consultar novamente
        </button>
      ) : null}

      {podeAvaliar ? (
        <AvaliarOcorrenciaForm
          idOcorrencia={id}
          fase={fase}
          bloqueada={bloqueada}
          incertezaAnterior={reconciliacao?.origem === "incerta"}
          aoConfirmar={avaliar}
        />
      ) : null}
    </section>
  );
}
