"use client";

import { useEffect, useEffectEvent, useId, useMemo, useRef, useState, type ReactNode } from "react";

import type { PaginaOcorrenciasProfissional } from "../../lib/ocorrencias/tipos";
import estilos from "./area-profissional.module.css";
import {
  PAGINA_MAXIMA,
  consultarOcorrencias,
  consultarSessao,
  obterCsrf,
  type MotivoFalhaConsulta,
} from "./cliente-bff";
import { DetalheOcorrencia, type EstadoEnvio } from "./detalhe-ocorrencia";
import { useFocoAoRecolher } from "./foco-ao-recolher";
import { formatarInstanteBrasilia } from "./formatar-instante";
import { criarArmazemObservacoes, useObservacoes } from "./observacoes-ocorrencias";
import { PictogramaAmbulancia } from "./pictograma-ambulancia";
import { StatusOcorrencia } from "./status-ocorrencia";

type ErroLista =
  | MotivoFalhaConsulta
  | "acesso-negado"
  | "pagina-invalida"
  | "provedor-sessao-ativa"
  | "provedor-sessao-indeterminada";

const MENSAGENS_DE_ERRO: Record<ErroLista, string> = {
  "acesso-negado": "Seu perfil não tem permissão para consultar ocorrências. A sessão continua ativa.",
  "pagina-invalida": "A página solicitada não é válida.",
  interna: "Falha interna ao consultar as ocorrências. Tente atualizar.",
  comunicacao: "O serviço de ocorrências não respondeu de forma válida. Tente atualizar.",
  indisponivel: "O serviço de ocorrências está indisponível no momento. Tente atualizar mais tarde.",
  "tempo-esgotado": "A consulta excedeu o tempo limite. Tente atualizar.",
  rede: "Não foi possível comunicar com o servidor. Verifique a conexão e tente atualizar.",
  "resposta-invalida": "A resposta recebida não é compatível com o formato esperado. Tente atualizar.",
  interrompida: "A consulta foi interrompida. Tente atualizar.",
  "provedor-sessao-ativa":
    "O serviço de identidade está indisponível. A sessão continua ativa; tente atualizar em instantes.",
  "provedor-sessao-indeterminada":
    "O serviço de identidade está indisponível e não foi possível confirmar a sessão. Tente atualizar em instantes.",
};

function quantidadeDeOcorrencias(total: number): string {
  return total === 1 ? "1 ocorrência" : `${total} ocorrências`;
}

function abreviarIdentificador(id: string): string {
  return `${id.slice(0, 8)}…${id.slice(-4)}`;
}

type Pictograma = "atualizar" | "relogio" | "abrir" | "anterior" | "proxima" | "selecionar";

const TRACOS: Record<Pictograma, ReactNode> = {
  atualizar: (
    <>
      <path d="M20 11.5A8 8 0 1 1 17.3 6" />
      <path d="M20 4v5h-5" />
    </>
  ),
  relogio: (
    <>
      <circle cx="12" cy="12" r="8.5" />
      <path d="M12 7.5V12l3 2" />
    </>
  ),
  abrir: <path d="M9.5 6l6 6-6 6" />,
  anterior: <path d="M14.5 6l-6 6 6 6" />,
  proxima: <path d="M9.5 6l6 6-6 6" />,
  selecionar: (
    <>
      <path d="M4 5h16v10H9l-5 4z" />
      <path d="M8.5 9.5h7" />
    </>
  ),
};

function PictogramaLista({ nome, className }: { readonly nome: Pictograma; readonly className?: string }) {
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

type ControleConsulta = { requisicao: number; controlador: AbortController | null };

type VinculoSessao = { tipo: "pendente" } | { tipo: "estabelecido"; csrfToken: string } | { tipo: "falha" };

function sobreporAvaliadas(pagina: PaginaOcorrenciasProfissional, avaliadas: ReadonlySet<string>): PaginaOcorrenciasProfissional {
  if (avaliadas.size === 0) {
    return pagina;
  }
  return {
    ...pagina,
    itens: pagina.itens.map((item) =>
      avaliadas.has(item.id) && item.status !== "AVALIADA" ? { ...item, status: "AVALIADA" } : item,
    ),
  };
}

type Desfecho =
  | { tipo: "pagina"; pagina: PaginaOcorrenciasProfissional }
  | { tipo: "sessao-ausente" }
  | { tipo: "erro"; erro: ErroLista };

async function obterDesfecho(numero: number, sinal: AbortSignal): Promise<Desfecho> {
  const resultado = await consultarOcorrencias(numero, sinal);
  switch (resultado.tipo) {
    case "pagina":
    case "sessao-ausente":
      return resultado;
    case "provedor-indisponivel": {
      if (sinal.aborted) {
        return { tipo: "erro", erro: "interrompida" };
      }
      const sessao = await consultarSessao(sinal);
      if (sessao.tipo === "ausente") {
        return { tipo: "sessao-ausente" };
      }
      return { tipo: "erro", erro: sessao.tipo === "autenticada" ? "provedor-sessao-ativa" : "provedor-sessao-indeterminada" };
    }
    case "falha":
      return { tipo: "erro", erro: resultado.motivo };
    default:
      return { tipo: "erro", erro: resultado.tipo };
  }
}

type Props = {
  geracao: number;
  aoSessaoAusente: (geracao: number) => void;
  aoEstadoDoEnvio: (geracao: number, estado: EstadoEnvio) => void;
};

export function ListaOcorrencias({ geracao, aoSessaoAusente, aoEstadoDoEnvio }: Props) {
  const idTitulo = useId();
  const [paginaSolicitada, setPaginaSolicitada] = useState(0);
  const [carregando, setCarregando] = useState(true);
  const [paginaRecebida, setPagina] = useState<PaginaOcorrenciasProfissional | null>(null);
  const [erro, setErro] = useState<ErroLista | null>(null);
  const [selecionadaId, setSelecionadaId] = useState<string | null>(null);
  const [enviandoAvaliacao, setEnviandoAvaliacao] = useState(false);
  const [vinculo, setVinculo] = useState<VinculoSessao>({ tipo: "pendente" });
  const [armazem] = useState(criarArmazemObservacoes);
  const observacoes = useObservacoes(armazem);
  const controle = useRef<ControleConsulta>({ requisicao: 0, controlador: null });
  const paginaAtual = useRef(0);
  const botoes = useRef(new Map<string, HTMLButtonElement>());
  const devolverFoco = useRef<{ origemId: string | null } | null>(null);
  const tituloRef = useRef<HTMLHeadingElement>(null);
  const painelListaRef = useRef<HTMLElement>(null);
  const tituloDetalheRef = useRef<HTMLHeadingElement>(null);
  useFocoAoRecolher(painelListaRef, tituloDetalheRef);

  function aplicarDesfecho(desfecho: Desfecho): void {
    if (desfecho.tipo === "sessao-ausente") {
      aoSessaoAusente(geracao);
      return;
    }
    if (desfecho.tipo === "pagina") {
      desfecho.pagina.itens.forEach((item) => {
        if (item.status === "AVALIADA") {
          armazem.registrarAvaliada(item.id);
        }
      });
    }
    setPagina(desfecho.tipo === "pagina" ? desfecho.pagina : null);
    setErro(desfecho.tipo === "erro" ? desfecho.erro : null);
    setCarregando(false);
  }

  function iniciarRequisicao(): { controlador: AbortController; vigente: () => boolean } {
    const atual = controle.current;
    atual.controlador?.abort();
    const controlador = new AbortController();
    const requisicao = atual.requisicao + 1;
    atual.requisicao = requisicao;
    atual.controlador = controlador;
    return { controlador, vigente: () => atual.requisicao === requisicao && !controlador.signal.aborted };
  }

  async function executarConsulta(numero: number): Promise<void> {
    const atual = controle.current;
    const { controlador, vigente } = iniciarRequisicao();

    let desfecho: Desfecho;
    try {
      desfecho = await obterDesfecho(numero, controlador.signal);
    } catch {
      desfecho = { tipo: "erro", erro: "interna" };
    }
    if (!vigente()) {
      return;
    }
    atual.controlador = null;
    aplicarDesfecho(desfecho);
  }

  function vincularEConsultar(): Promise<void> {
    const { controlador, vigente } = iniciarRequisicao();
    return obterCsrf(controlador.signal).then((csrf) => {
      if (!vigente()) {
        return;
      }
      controle.current.controlador = null;
      if (csrf.tipo !== "obtido") {
        setVinculo({ tipo: "falha" });
        setCarregando(false);
        return;
      }
      setVinculo({ tipo: "estabelecido", csrfToken: csrf.token });
      return executarConsulta(0);
    });
  }

  function tentarVincularNovamente(): void {
    if (carregando || vinculo.tipo !== "falha") {
      return;
    }
    setVinculo({ tipo: "pendente" });
    setCarregando(true);
    void vincularEConsultar();
  }

  function irPara(numero: number): void {
    if (carregando || vinculo.tipo !== "estabelecido") {
      return;
    }
    paginaAtual.current = numero;
    setPaginaSolicitada(numero);
    setCarregando(true);
    setErro(null);
    void executarConsulta(numero);
  }

  function recarregarPaginaAtual(): void {
    setCarregando(true);
    setErro(null);
    void executarConsulta(paginaAtual.current);
  }

  function selecionar(id: string): void {
    if (!enviandoAvaliacao && id !== selecionadaId) {
      setSelecionadaId(id);
    }
  }

  function registrarEstadoDoEnvio(estado: EstadoEnvio): void {
    setEnviandoAvaliacao(estado === "post-pendente");
    aoEstadoDoEnvio(geracao, estado);
  }

  function fecharDetalhe(): void {
    devolverFoco.current = { origemId: carregando ? null : selecionadaId };
    setSelecionadaId(null);
  }

  const vincularNaEntrada = useEffectEvent(() => {
    void vincularEConsultar();
  });

  useEffect(() => {
    const atual = controle.current;
    vincularNaEntrada();
    return () => {
      atual.requisicao += 1;
      atual.controlador?.abort();
      atual.controlador = null;
    };
  }, []);

  useEffect(() => {
    if (selecionadaId === null && devolverFoco.current !== null) {
      const { origemId } = devolverFoco.current;
      const origem = origemId === null ? undefined : botoes.current.get(origemId);
      devolverFoco.current = null;
      if (origem !== undefined && origem.isConnected && !origem.disabled) {
        origem.focus();
      } else {
        tituloRef.current?.focus();
      }
    }
  }, [selecionadaId]);

  const pagina = useMemo(
    () => (paginaRecebida === null ? null : sobreporAvaliadas(paginaRecebida, observacoes.avaliadas)),
    [paginaRecebida, observacoes.avaliadas],
  );
  const numeroExibido = (pagina?.page ?? paginaSolicitada) + 1;
  const totalPaginas = pagina?.totalPaginas ?? 0;
  const totalExibido = Math.max(totalPaginas, 1);
  const podeVoltar = !carregando && paginaSolicitada > 0;
  const podeAvancar = !carregando && pagina !== null && paginaSolicitada + 1 < totalPaginas && paginaSolicitada < PAGINA_MAXIMA;

  return (
    <>
      {pagina !== null ? (
        <p className={estilos.totalCentral}>{quantidadeDeOcorrencias(pagina.totalElementos)}</p>
      ) : null}
      <button
        type="button"
        className={`${estilos.botaoSecundario} ${estilos.atualizarLista}`}
        onClick={() => irPara(paginaSolicitada)}
        disabled={carregando || vinculo.tipo !== "estabelecido"}
      >
        <PictogramaLista nome="atualizar" />
        Atualizar lista
      </button>

      <div className={estilos.paineis} data-selecionada={selecionadaId !== null ? "true" : "false"}>
        <section
          ref={painelListaRef}
          className={estilos.painelLista}
          aria-labelledby={idTitulo}
          aria-busy={carregando}
          data-testid="lista-ocorrencias"
        >
          <h2 id={idTitulo} ref={tituloRef} tabIndex={-1}>
            Ocorrências
          </h2>

          <div role="status" aria-live="polite" aria-atomic="true" className={estilos.resumo}>
            {vinculo.tipo === "pendente" ? (
              <p className={estilos.carregando}>Preparando a sessão para consultar as ocorrências…</p>
            ) : carregando ? (
              <p className={estilos.carregando}>Carregando ocorrências…</p>
            ) : pagina !== null ? (
              <p className={estilos.somenteLeitor}>
                {quantidadeDeOcorrencias(pagina.totalElementos)} no total · página {numeroExibido} de {totalExibido}
              </p>
            ) : null}
          </div>

          {vinculo.tipo === "falha" ? (
            <div role="alert" className={`${estilos.mensagem} ${estilos.erro}`}>
              <p>
                <strong>Erro.</strong> Não foi possível preparar a sessão para consultar e avaliar as ocorrências.
                Nenhuma ocorrência foi consultada; tente novamente.
              </p>
              <button
                type="button"
                className={estilos.botaoSecundario}
                onClick={tentarVincularNovamente}
                disabled={carregando}
              >
                Tentar novamente
              </button>
            </div>
          ) : null}

          {erro !== null ? (
            <div role="alert" className={`${estilos.mensagem} ${estilos.erro}`}>
              <p>
                <strong>Erro.</strong> {MENSAGENS_DE_ERRO[erro]}
              </p>
              {erro === "pagina-invalida" ? (
                <button type="button" className={estilos.botaoSecundario} onClick={() => irPara(0)} disabled={carregando}>
                  Voltar à primeira página
                </button>
              ) : null}
            </div>
          ) : null}

          {pagina !== null && pagina.totalElementos === 0 ? (
            <p className={estilos.mensagem}>Nenhuma ocorrência registrada.</p>
          ) : pagina !== null && pagina.itens.length === 0 ? (
            <div className={estilos.mensagem}>
              <p>
                A página {numeroExibido} não contém ocorrências. Há {quantidadeDeOcorrencias(pagina.totalElementos)} em{" "}
                {totalPaginas === 1 ? "1 página" : `${totalPaginas} páginas`}.
              </p>
              <button
                type="button"
                className={estilos.botaoSecundario}
                onClick={() => irPara(totalPaginas - 1)}
                disabled={carregando}
              >
                Ir para a última página
              </button>
            </div>
          ) : pagina !== null ? (
            <ul className={estilos.cartoesOcorrencias} aria-label={`Ocorrências da página ${numeroExibido} de ${totalExibido}`}>
              {pagina.itens.map((item) => {
                const selecionada = item.id === selecionadaId;
                return (
                  <li
                    key={item.id}
                    className={`${estilos.cartaoOcorrencia} ${selecionada ? estilos.cartaoSelecionado : ""}`}
                  >
                    <PictogramaAmbulancia className={estilos.cartaoIcone} />
                    <div className={estilos.cartaoCorpo}>
                      <button
                        type="button"
                        className={estilos.cartaoBotao}
                        ref={(elemento) => {
                          if (elemento === null) {
                            botoes.current.delete(item.id);
                          } else {
                            botoes.current.set(item.id, elemento);
                          }
                        }}
                        aria-current={selecionada ? "true" : undefined}
                        disabled={enviandoAvaliacao}
                        onClick={() => selecionar(item.id)}
                      >
                        <span className={estilos.cartaoIdentificador} translate="no">
                          {abreviarIdentificador(item.id)}
                        </span>{" "}
                        <span className={estilos.somenteLeitor}>
                          {selecionada ? "detalhe aberto" : "ver detalhe"} da ocorrência <span translate="no">{item.id}</span>
                        </span>
                      </button>
                      <span className={estilos.cartaoHorario}>
                        <PictogramaLista nome="relogio" className={estilos.pictogramaPequeno} />
                        <time dateTime={item.registradaEm}>{formatarInstanteBrasilia(item.registradaEm)}</time>
                      </span>
                    </div>
                    <StatusOcorrencia status={item.status} />
                    <PictogramaLista nome="abrir" className={estilos.cartaoSeta} />
                  </li>
                );
              })}
            </ul>
          ) : null}

          <nav aria-label="Paginação das ocorrências" className={estilos.paginacao}>
            {pagina !== null ? (
              <p className={estilos.paginaAtual}>
                Página {numeroExibido} de {totalExibido}
              </p>
            ) : null}
            <div className={estilos.paginacaoAcoes}>
              <button
                type="button"
                className={estilos.botaoPagina}
                onClick={() => irPara(paginaSolicitada - 1)}
                disabled={!podeVoltar}
              >
                <PictogramaLista nome="anterior" className={estilos.pictogramaPequeno} />
                Anterior
              </button>
              <button
                type="button"
                className={estilos.botaoPagina}
                onClick={() => irPara(paginaSolicitada + 1)}
                disabled={!podeAvancar}
              >
                Próxima
                <PictogramaLista nome="proxima" className={estilos.pictogramaPequeno} />
              </button>
            </div>
          </nav>
        </section>
        {selecionadaId !== null && vinculo.tipo === "estabelecido" ? (
          <DetalheOcorrencia
            key={selecionadaId}
            id={selecionadaId}
            tituloRef={tituloDetalheRef}
            geracao={geracao}
            csrfToken={vinculo.csrfToken}
            aoSessaoAusente={aoSessaoAusente}
            armazem={armazem}
            avaliadaObservada={observacoes.avaliadas.has(selecionadaId)}
            acessoNegado={observacoes.acessoNegado.has(selecionadaId)}
            aoEstadoDoEnvio={registrarEstadoDoEnvio}
            aoAtualizarLista={recarregarPaginaAtual}
            aoFechar={fecharDetalhe}
          />
        ) : pagina !== null && pagina.itens.length > 0 ? (
          <div className={estilos.painelVazio}>
            <PictogramaLista nome="selecionar" className={estilos.painelVazioIcone} />
            <p>Selecione uma ocorrência.</p>
          </div>
        ) : null}
      </div>
    </>
  );
}
