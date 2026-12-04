import { ehInstanteAvaliacaoValido } from "./instante-avaliacao";

export const ORIGENS_COORDENADAS = ["DISPOSITIVO"] as const;
export const ORIGENS_ENDERECO = ["MANUAL", "SUGESTAO", "SUGESTAO_CORRIGIDA"] as const;

export type OrigemCoordenadas = (typeof ORIGENS_COORDENADAS)[number];
export type OrigemEndereco = (typeof ORIGENS_ENDERECO)[number];

export type LocalizacaoRegistro = {
  enderecoInformado?: string;
  latitude?: number;
  longitude?: number;
  precisaoMetros?: number;
  origemCoordenadas?: OrigemCoordenadas;
  origemEndereco?: OrigemEndereco;
  enderecoConfirmado?: boolean;
  dispositivoNoLocal?: boolean;
};

export type RegistroOcorrenciaPayload = {
  descricao: string;
  telefoneContato: string;
  localizacao: LocalizacaoRegistro;
};

export type RegistroOcorrenciaConfirmado = {
  id: string;
  status: "RECEBIDA";
  registradaEm: string;
};

export type CodigoErroValidacao =
  | "OBRIGATORIO"
  | "TAMANHO_EXCEDIDO"
  | "FORMATO_INVALIDO"
  | "FORA_DO_INTERVALO"
  | "COORDENADAS_INCOMPLETAS"
  | "LOCALIZACAO_INSUFICIENTE"
  | "METADADOS_INCOMPATIVEIS";

export type ErroValidacao = {
  campo: string;
  codigo: string;
};

export type ResultadoMontagem =
  | { ok: true; payload: RegistroOcorrenciaPayload }
  | { ok: false; campo: string };

export const STATUS_OCORRENCIA_PROFISSIONAL = ["RECEBIDA", "AVALIADA"] as const;

export type StatusOcorrenciaProfissional = (typeof STATUS_OCORRENCIA_PROFISSIONAL)[number];

export function ehStatusOcorrenciaProfissional(valor: unknown): valor is StatusOcorrenciaProfissional {
  return STATUS_OCORRENCIA_PROFISSIONAL.some((status) => status === valor);
}

export type ResumoOcorrenciaProfissional = {
  id: string;
  status: StatusOcorrenciaProfissional;
  registradaEm: string;
};

export type PaginaOcorrenciasProfissional = {
  itens: ResumoOcorrenciaProfissional[];
  page: number;
  size: number;
  totalElementos: number;
  totalPaginas: number;
};

export type LocalizacaoOcorrenciaProfissional = {
  latitude: number | null;
  longitude: number | null;
  enderecoInformado: string | null;
};

export const CABECALHO_INCLUIR_AVALIACAO = "X-Incluir-Avaliacao";
export const VALOR_INCLUIR_AVALIACAO = "true";
export const TAMANHO_MAXIMO_OBSERVACOES_AVALIACAO = 4000;

export type AvaliacaoRegistradaProfissional = {
  observacoes: string;
  avaliadaEm: string;
};

export type DetalheOcorrenciaProfissional = {
  id: string;
  status: StatusOcorrenciaProfissional;
  registradaEm: string;
  descricao: string;
  telefoneContato: string;
  localizacao: LocalizacaoOcorrenciaProfissional;
  avaliacao?: AvaliacaoRegistradaProfissional;
};

function observacoesRegistradasValidas(valor: unknown): valor is string {
  return (
    typeof valor === "string" &&
    valor !== "" &&
    !valor.includes("\u0000") &&
    valor.isWellFormed() &&
    [...valor].length <= TAMANHO_MAXIMO_OBSERVACOES_AVALIACAO
  );
}

export type ResultadoAvaliacaoRegistrada =
  | { valida: true; avaliacao: AvaliacaoRegistradaProfissional | undefined }
  | { valida: false };

export function avaliacaoRegistradaDe(
  ocorrencia: Record<string, unknown>,
  status: StatusOcorrenciaProfissional,
): ResultadoAvaliacaoRegistrada {
  if (!Object.hasOwn(ocorrencia, "avaliacao")) {
    return { valida: true, avaliacao: undefined };
  }
  const valor = ocorrencia.avaliacao;
  if (status !== "AVALIADA" || typeof valor !== "object" || valor === null || Array.isArray(valor)) {
    return { valida: false };
  }
  const { observacoes, avaliadaEm } = valor as Record<string, unknown>;
  if (!observacoesRegistradasValidas(observacoes) || !ehInstanteAvaliacaoValido(avaliadaEm)) {
    return { valida: false };
  }
  return { valida: true, avaliacao: { observacoes, avaliadaEm } };
}

export type ConsultaDetalheOcorrenciaProfissional = {
  ocorrencia: DetalheOcorrenciaProfissional;
  podeAvaliar: boolean;
};

export type AvaliacaoOcorrenciaConfirmada = {
  id: string;
  status: "AVALIADA";
  avaliadaEm: string;
};
