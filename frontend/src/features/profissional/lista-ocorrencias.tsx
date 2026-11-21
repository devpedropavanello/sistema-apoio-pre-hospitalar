"use client";

import { useEffect, useEffectEvent, useId, useMemo, useRef, useState } from "react";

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
import { formatarInstanteBrasilia } from "./formatar-instante";
import { criarArmazemObservacoes, useObservacoes } from "./observacoes-ocorrencias";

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
  const idLegenda = useId();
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
      <section
        className={estilos.secao}
        aria-labelledby={idTitulo}
        aria-busy={carregando}
        data-testid="lista-ocorrencias"
      >
        <h2 id={idTitulo} ref={tituloRef} tabIndex={-1}>
          Ocorrências registradas
        </h2>

        <div role="status" aria-live="polite" aria-atomic="true" className={estilos.resumo}>
          {vinculo.tipo === "pendente" ? (
            <p>Preparando a sessão para consultar as ocorrências…</p>
          ) : carregando ? (
            <p>Carregando ocorrências…</p>
          ) : pagina !== null ? (
            <p>
              {quantidadeDeOcorrencias(pagina.totalElementos)} no total · página {numeroExibido} de {totalExibido}
            </p>
          ) : null}
        </div>

        {vinculo.tipo === "falha" ? (
          <div role="alert" className={`${estilos.mensagem} ${estilos.erro}`}>
            <p>
              <strong>Erro.</strong> Não foi possível preparar a sessão para consultar e avaliar as ocorrências. Nenhuma
              ocorrência foi consultada; tente novamente.
            </p>
            <button type="button" className={estilos.botaoSecundario} onClick={tentarVincularNovamente} disabled={carregando}>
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
          <div className={estilos.rolagemTabela} role="region" aria-labelledby={idLegenda} tabIndex={0}>
            <table className={estilos.tabela}>
              <caption id={idLegenda}>
                Ocorrências da página {numeroExibido} de {totalExibido}
              </caption>
              <thead>
                <tr>
                  <th scope="col">Identificador</th>
                  <th scope="col">Status</th>
                  <th scope="col">Registrada em (horário de Brasília)</th>
                  <th scope="col">Detalhe</th>
                </tr>
              </thead>
              <tbody>
                {pagina.itens.map((item) => (
                  <tr key={item.id} className={item.id === selecionadaId ? estilos.linhaSelecionada : undefined}>
                    <td className={estilos.identificador}>
                      <code translate="no">{item.id}</code>
                    </td>
                    <td>
                      <code translate="no">{item.status}</code>
                    </td>
                    <td>
                      <time dateTime={item.registradaEm}>{formatarInstanteBrasilia(item.registradaEm)}</time>
                    </td>
                    <td>
                      <button
                        type="button"
                        className={estilos.botaoSecundario}
                        ref={(elemento) => {
                          if (elemento === null) {
                            botoes.current.delete(item.id);
                          } else {
                            botoes.current.set(item.id, elemento);
                          }
                        }}
                        aria-current={item.id === selecionadaId ? "true" : undefined}
                        aria-label={`${item.id === selecionadaId ? "Detalhe aberto" : "Ver detalhe"} da ocorrência ${item.id}`}
                        disabled={enviandoAvaliacao}
                        onClick={() => selecionar(item.id)}
                      >
                        {item.id === selecionadaId ? "Detalhe aberto" : "Ver detalhe"}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : null}

        <nav aria-label="Paginação das ocorrências" className={estilos.paginacao}>
          <button
            type="button"
            className={estilos.botaoSecundario}
            onClick={() => irPara(paginaSolicitada - 1)}
            disabled={!podeVoltar}
          >
            Anterior
          </button>
          <button
            type="button"
            className={estilos.botaoSecundario}
            onClick={() => irPara(paginaSolicitada + 1)}
            disabled={!podeAvancar}
          >
            Próxima
          </button>
          <button
            type="button"
            className={estilos.botaoSecundario}
            onClick={() => irPara(paginaSolicitada)}
            disabled={carregando || vinculo.tipo !== "estabelecido"}
          >
            Atualizar
          </button>
        </nav>
      </section>
      {selecionadaId !== null && vinculo.tipo === "estabelecido" ? (
        <DetalheOcorrencia
          key={selecionadaId}
          id={selecionadaId}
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
      ) : null}
    </>
  );
}
