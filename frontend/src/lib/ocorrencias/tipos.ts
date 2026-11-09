export type LocalizacaoRegistro = {
  enderecoInformado?: string;
  latitude?: number;
  longitude?: number;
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
  | "LOCALIZACAO_INSUFICIENTE";

export type ErroValidacao = {
  campo: string;
  codigo: string;
};

export type ResultadoMontagem =
  | { ok: true; payload: RegistroOcorrenciaPayload }
  | { ok: false; campo: string };

export type ResumoOcorrenciaProfissional = {
  id: string;
  status: "RECEBIDA";
  registradaEm: string;
};

export type PaginaOcorrenciasProfissional = {
  itens: ResumoOcorrenciaProfissional[];
  page: number;
  size: number;
  totalElementos: number;
  totalPaginas: number;
};
