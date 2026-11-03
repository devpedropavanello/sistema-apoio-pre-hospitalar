import type {
  CodigoErroValidacao,
  ErroValidacao,
  LocalizacaoRegistro,
  RegistroOcorrenciaPayload,
  ResultadoMontagem,
} from "./tipos";

export const TAMANHO_MAXIMO_DESCRICAO = 4000;
export const TAMANHO_MAXIMO_ENDERECO = 500;

// Mesma expressão do backend (Ocorrencia.TELEFONE), aplicada após o strip.
const TELEFONE_E164 = /^\+[1-9][0-9]{1,14}$/;

// Character.isWhitespace do Java (usado por String.strip()): separadores Unicode
// (Zs/Zl/Zp) exceto os não separáveis U+00A0, U+2007 e U+202F, mais \t \n \u000B \f \r \u001C-\u001F.
// String.prototype.trim() do JavaScript difere: remove U+00A0, U+2007, U+202F e U+FEFF
// e não remove \u001C-\u001F.
const ESPACOS_JAVA = "\\t\\n\\u000B\\f\\r\\u001C-\\u001F \\u1680\\u2000-\\u2006\\u2008-\\u200A\\u2028\\u2029\\u205F\\u3000";
const ESPACOS_INICIAIS = new RegExp(`^[${ESPACOS_JAVA}]+`);
const ESPACOS_FINAIS = new RegExp(`[${ESPACOS_JAVA}]+$`);

const CAMPOS_RAIZ = ["descricao", "telefoneContato", "localizacao"] as const;
const CAMPOS_LOCALIZACAO = ["enderecoInformado", "latitude", "longitude"] as const;

export function removerEspacosComoJava(texto: string): string {
  return texto.replace(ESPACOS_INICIAIS, "").replace(ESPACOS_FINAIS, "");
}

/** Equivale a String.codePointCount do Java; um surrogate isolado conta como um ponto de código. */
export function contarPontosDeCodigo(texto: string): number {
  return Array.from(texto).length;
}

function ehObjetoSimples(valor: unknown): valor is Record<string, unknown> {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

function ehNumeroFinito(valor: unknown): valor is number {
  return typeof valor === "number" && Number.isFinite(valor);
}

function primeiraChaveDesconhecida(
  objeto: Record<string, unknown>,
  permitidas: readonly string[],
): string | undefined {
  return Object.keys(objeto).find((chave) => !permitidas.includes(chave));
}

/**
 * Valida somente a estrutura do corpo (objeto, tipos, números finitos, propriedades
 * permitidas) e monta um payload apenas com as propriedades do contrato. Não aplica
 * trim, máscara nem outra normalização: os valores seguem exatamente como recebidos.
 * Regras de domínio ficam com o backend (e com `validarRegistro`, para uso em formulários).
 */
export function montarPayloadRegistro(entrada: unknown): ResultadoMontagem {
  if (!ehObjetoSimples(entrada)) {
    return { ok: false, campo: "corpo" };
  }

  const chaveExtra = primeiraChaveDesconhecida(entrada, CAMPOS_RAIZ);
  if (chaveExtra !== undefined) {
    return { ok: false, campo: chaveExtra };
  }

  const { descricao, telefoneContato, localizacao } = entrada;
  if (typeof descricao !== "string") {
    return { ok: false, campo: "descricao" };
  }
  if (typeof telefoneContato !== "string") {
    return { ok: false, campo: "telefoneContato" };
  }
  if (!ehObjetoSimples(localizacao)) {
    return { ok: false, campo: "localizacao" };
  }

  const chaveExtraLocalizacao = primeiraChaveDesconhecida(localizacao, CAMPOS_LOCALIZACAO);
  if (chaveExtraLocalizacao !== undefined) {
    return { ok: false, campo: `localizacao.${chaveExtraLocalizacao}` };
  }

  const { enderecoInformado, latitude, longitude } = localizacao;
  const montada: LocalizacaoRegistro = {};

  // No backend, enderecoInformado, latitude e longitude são opcionais: ausente e null são
  // equivalentes (DTO com Double/String anuláveis). O null é omitido do payload encaminhado.
  if (enderecoInformado !== undefined && enderecoInformado !== null) {
    if (typeof enderecoInformado !== "string") {
      return { ok: false, campo: "localizacao.enderecoInformado" };
    }
    montada.enderecoInformado = enderecoInformado;
  }
  if (latitude !== undefined && latitude !== null) {
    if (!ehNumeroFinito(latitude)) {
      return { ok: false, campo: "localizacao.latitude" };
    }
    montada.latitude = latitude;
  }
  if (longitude !== undefined && longitude !== null) {
    if (!ehNumeroFinito(longitude)) {
      return { ok: false, campo: "localizacao.longitude" };
    }
    montada.longitude = longitude;
  }

  return { ok: true, payload: { descricao, telefoneContato, localizacao: montada } };
}

function erro(campo: string, codigo: CodigoErroValidacao): ErroValidacao {
  return { campo, codigo };
}

function validarTextoLimitado(
  campo: string,
  valor: string,
  limite: number,
): ErroValidacao | undefined {
  const texto = removerEspacosComoJava(valor);
  if (contarPontosDeCodigo(texto) > limite) {
    return erro(campo, "TAMANHO_EXCEDIDO");
  }
  if (texto.includes("\u0000")) {
    return erro(campo, "FORMATO_INVALIDO");
  }
  return undefined;
}

function validarIntervalo(campo: string, valor: number, limite: number): ErroValidacao | undefined {
  return !Number.isFinite(valor) || valor < -limite || valor > limite
    ? erro(campo, "FORA_DO_INTERVALO")
    : undefined;
}

/**
 * Espelha as regras de domínio do backend para feedback antecipado (por exemplo, em um
 * formulário). Não substitui a validação do servidor, que continua sendo a autoridade final.
 */
export function validarRegistro(payload: RegistroOcorrenciaPayload): ErroValidacao[] {
  const erros: ErroValidacao[] = [];

  const descricao = removerEspacosComoJava(payload.descricao);
  if (descricao === "") {
    erros.push(erro("descricao", "OBRIGATORIO"));
  } else {
    const problema = validarTextoLimitado("descricao", descricao, TAMANHO_MAXIMO_DESCRICAO);
    if (problema) erros.push(problema);
  }

  const telefone = removerEspacosComoJava(payload.telefoneContato);
  if (telefone === "") {
    erros.push(erro("telefoneContato", "OBRIGATORIO"));
  } else if (!TELEFONE_E164.test(telefone)) {
    erros.push(erro("telefoneContato", "FORMATO_INVALIDO"));
  }

  const { latitude, longitude, enderecoInformado } = payload.localizacao;
  const temLatitude = latitude !== undefined;
  const temLongitude = longitude !== undefined;
  const endereco = enderecoInformado === undefined ? "" : removerEspacosComoJava(enderecoInformado);

  if (temLatitude !== temLongitude) {
    erros.push(erro("localizacao", "COORDENADAS_INCOMPLETAS"));
  } else if (temLatitude && temLongitude) {
    const latitudeInvalida = validarIntervalo("latitude", latitude, 90);
    if (latitudeInvalida) erros.push(latitudeInvalida);
    const longitudeInvalida = validarIntervalo("longitude", longitude, 180);
    if (longitudeInvalida) erros.push(longitudeInvalida);
  }

  if (endereco !== "") {
    const problema = validarTextoLimitado("enderecoInformado", endereco, TAMANHO_MAXIMO_ENDERECO);
    if (problema) erros.push(problema);
  }

  if (!temLatitude && !temLongitude && endereco === "") {
    erros.push(erro("localizacao", "LOCALIZACAO_INSUFICIENTE"));
  }

  return erros;
}
