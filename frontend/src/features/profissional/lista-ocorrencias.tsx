"use client";

import { useEffect, useEffectEvent, useId, useRef, useState } from "react";

import type { PaginaOcorrenciasProfissional } from "../../lib/ocorrencias/tipos";
import estilos from "./area-profissional.module.css";
import {
  PAGINA_MAXIMA,
  consultarOcorrencias,
  consultarSessao,
  type MotivoFalhaConsulta,
} from "./cliente-bff";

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

const FORMATO_UTC = new Intl.DateTimeFormat("pt-BR", {
  timeZone: "UTC",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});

function formatarInstanteUtc(iso: string): string {
  const instante = new Date(iso);
  return Number.isNaN(instante.getTime()) ? iso : `${FORMATO_UTC.format(instante)} UTC`;
}

function quantidadeDeOcorrencias(total: number): string {
  return total === 1 ? "1 ocorrência" : `${total} ocorrências`;
}

type ControleConsulta = { requisicao: number; controlador: AbortController | null };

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
};

export function ListaOcorrencias({ geracao, aoSessaoAusente }: Props) {
  const idTitulo = useId();
  const idLegenda = useId();
  const [paginaSolicitada, setPaginaSolicitada] = useState(0);
  const [carregando, setCarregando] = useState(true);
  const [pagina, setPagina] = useState<PaginaOcorrenciasProfissional | null>(null);
  const [erro, setErro] = useState<ErroLista | null>(null);
  const controle = useRef<ControleConsulta>({ requisicao: 0, controlador: null });

  function aplicarDesfecho(desfecho: Desfecho): void {
    if (desfecho.tipo === "sessao-ausente") {
      aoSessaoAusente(geracao);
      return;
    }
    setPagina(desfecho.tipo === "pagina" ? desfecho.pagina : null);
    setErro(desfecho.tipo === "erro" ? desfecho.erro : null);
    setCarregando(false);
  }

  async function executarConsulta(numero: number): Promise<void> {
    const atual = controle.current;
    atual.controlador?.abort();
    const controlador = new AbortController();
    const requisicao = atual.requisicao + 1;
    atual.requisicao = requisicao;
    atual.controlador = controlador;
    const vigente = () => atual.requisicao === requisicao && !controlador.signal.aborted;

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

  function irPara(numero: number): void {
    if (carregando) {
      return;
    }
    setPaginaSolicitada(numero);
    setCarregando(true);
    setErro(null);
    void executarConsulta(numero);
  }

  const consultarPrimeiraPagina = useEffectEvent(() => {
    void executarConsulta(0);
  });

  useEffect(() => {
    const atual = controle.current;
    consultarPrimeiraPagina();
    return () => {
      atual.requisicao += 1;
      atual.controlador?.abort();
      atual.controlador = null;
    };
  }, []);

  const numeroExibido = (pagina?.page ?? paginaSolicitada) + 1;
  const totalPaginas = pagina?.totalPaginas ?? 0;
  const totalExibido = Math.max(totalPaginas, 1);
  const podeVoltar = !carregando && paginaSolicitada > 0;
  const podeAvancar = !carregando && pagina !== null && paginaSolicitada + 1 < totalPaginas && paginaSolicitada < PAGINA_MAXIMA;

  return (
    <section
      className={estilos.secao}
      aria-labelledby={idTitulo}
      aria-busy={carregando}
      data-testid="lista-ocorrencias"
    >
      <h2 id={idTitulo}>Ocorrências registradas</h2>

      <div role="status" aria-live="polite" aria-atomic="true" className={estilos.resumo}>
        {carregando ? (
          <p>Carregando ocorrências…</p>
        ) : pagina !== null ? (
          <p>
            {quantidadeDeOcorrencias(pagina.totalElementos)} no total · página {numeroExibido} de {totalExibido}
          </p>
        ) : null}
      </div>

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
                <th scope="col">Registrada em (UTC)</th>
              </tr>
            </thead>
            <tbody>
              {pagina.itens.map((item) => (
                <tr key={item.id}>
                  <td className={estilos.identificador}>
                    <code translate="no">{item.id}</code>
                  </td>
                  <td>
                    <code translate="no">{item.status}</code>
                  </td>
                  <td>
                    <time dateTime={item.registradaEm}>{formatarInstanteUtc(item.registradaEm)}</time>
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
          disabled={carregando}
        >
          Atualizar
        </button>
      </nav>
    </section>
  );
}
