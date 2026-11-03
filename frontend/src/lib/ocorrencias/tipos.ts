/**
 * Tipos do contrato HTTP de POST /api/v1/ocorrencias (backend Spring Boot).
 * Fonte: RegistrarOcorrenciaRequest, LocalizacaoRequest, RegistrarOcorrenciaResponse
 * e OcorrenciaHttpExceptionHandler. O backend continua sendo a autoridade final.
 */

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

/** Resposta de sucesso (HTTP 201). `registradaEm` é um instante serializado em JSON (ISO-8601). */
export type RegistroOcorrenciaConfirmado = {
  id: string;
  status: "RECEBIDA";
  registradaEm: string;
};

/** Códigos de erro de domínio conhecidos do backend (HTTP 422). */
export type CodigoErroValidacao =
  | "OBRIGATORIO"
  | "TAMANHO_EXCEDIDO"
  | "FORMATO_INVALIDO"
  | "FORA_DO_INTERVALO"
  | "COORDENADAS_INCOMPLETAS"
  | "LOCALIZACAO_INSUFICIENTE";

/** Erro de validação relevante: campo e código, sem eco do valor informado. */
export type ErroValidacao = {
  campo: string;
  codigo: string;
};

/** Resultado da checagem estrutural do corpo recebido (sem regras de domínio). */
export type ResultadoMontagem =
  | { ok: true; payload: RegistroOcorrenciaPayload }
  | { ok: false; campo: string };
