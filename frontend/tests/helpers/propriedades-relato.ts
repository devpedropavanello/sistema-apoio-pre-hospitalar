import type { AplicadorDeTranscricao } from "../../src/features/ocorrencias/relato-por-audio/aplicacao-da-transcricao";

const nuncaAplica: AplicadorDeTranscricao = () => ({ ok: false, motivo: "texto-vazio" });

export const PROPRIEDADES_DO_RELATO = {
  descricaoAtual: "",
  aoAplicar: nuncaAplica,
  aplicacaoBloqueada: false,
} as const;
