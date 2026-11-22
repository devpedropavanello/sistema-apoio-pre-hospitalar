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

export type DetalheOcorrenciaProfissional = {
  id: string;
  status: StatusOcorrenciaProfissional;
  registradaEm: string;
  descricao: string;
  telefoneContato: string;
  localizacao: LocalizacaoOcorrenciaProfissional;
};

export type ConsultaDetalheOcorrenciaProfissional = {
  ocorrencia: DetalheOcorrenciaProfissional;
  podeAvaliar: boolean;
};

export type AvaliacaoOcorrenciaConfirmada = {
  id: string;
  status: "AVALIADA";
  avaliadaEm: string;
};
