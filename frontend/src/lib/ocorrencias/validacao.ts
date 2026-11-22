import {
  ORIGENS_COORDENADAS,
  ORIGENS_ENDERECO,
  type CodigoErroValidacao,
  type ErroValidacao,
  type LocalizacaoRegistro,
  type RegistroOcorrenciaPayload,
  type ResultadoMontagem,
} from "./tipos";

export const TAMANHO_MAXIMO_DESCRICAO = 4000;
export const TAMANHO_MAXIMO_ENDERECO = 500;

const TELEFONE_E164 = /^\+[1-9][0-9]{1,14}$/;

const ESPACOS_JAVA = "\\t\\n\\u000B\\f\\r\\u001C-\\u001F \\u1680\\u2000-\\u2006\\u2008-\\u200A\\u2028\\u2029\\u205F\\u3000";
const ESPACOS_INICIAIS = new RegExp(`^[${ESPACOS_JAVA}]+`);
const ESPACOS_FINAIS = new RegExp(`[${ESPACOS_JAVA}]+$`);

const CAMPOS_RAIZ = ["descricao", "telefoneContato", "localizacao"] as const;
const CAMPOS_LOCALIZACAO = [
  "enderecoInformado",
  "latitude",
  "longitude",
  "precisaoMetros",
  "origemCoordenadas",
  "origemEndereco",
  "enderecoConfirmado",
  "dispositivoNoLocal",
] as const;

export function removerEspacosComoJava(texto: string): string {
  return texto.replace(ESPACOS_INICIAIS, "").replace(ESPACOS_FINAIS, "");
}

export function contarPontosDeCodigo(texto: string): number {
  return Array.from(texto).length;
}

function ehObjetoSimples(valor: unknown): valor is Record<string, unknown> {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

function ehNumeroFinito(valor: unknown): valor is number {
  return typeof valor === "number" && Number.isFinite(valor);
}

function ehOpcaoDe<T extends string>(opcoes: readonly T[], valor: unknown): valor is T {
  return typeof valor === "string" && opcoes.some((opcao) => opcao === valor);
}

function primeiraChaveDesconhecida(
  objeto: Record<string, unknown>,
  permitidas: readonly string[],
): string | undefined {
  return Object.keys(objeto).find((chave) => !permitidas.includes(chave));
}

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

  const {
    enderecoInformado,
    latitude,
    longitude,
    precisaoMetros,
    origemCoordenadas,
    origemEndereco,
    enderecoConfirmado,
    dispositivoNoLocal,
  } = localizacao;
  const montada: LocalizacaoRegistro = {};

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
  if (precisaoMetros !== undefined && precisaoMetros !== null) {
    if (!ehNumeroFinito(precisaoMetros)) {
      return { ok: false, campo: "localizacao.precisaoMetros" };
    }
    montada.precisaoMetros = precisaoMetros;
  }
  if (origemCoordenadas !== undefined && origemCoordenadas !== null) {
    if (!ehOpcaoDe(ORIGENS_COORDENADAS, origemCoordenadas)) {
      return { ok: false, campo: "localizacao.origemCoordenadas" };
    }
    montada.origemCoordenadas = origemCoordenadas;
  }
  if (origemEndereco !== undefined && origemEndereco !== null) {
    if (!ehOpcaoDe(ORIGENS_ENDERECO, origemEndereco)) {
      return { ok: false, campo: "localizacao.origemEndereco" };
    }
    montada.origemEndereco = origemEndereco;
  }
  if (enderecoConfirmado !== undefined && enderecoConfirmado !== null) {
    if (typeof enderecoConfirmado !== "boolean") {
      return { ok: false, campo: "localizacao.enderecoConfirmado" };
    }
    montada.enderecoConfirmado = enderecoConfirmado;
  }
  if (dispositivoNoLocal !== undefined && dispositivoNoLocal !== null) {
    if (typeof dispositivoNoLocal !== "boolean") {
      return { ok: false, campo: "localizacao.dispositivoNoLocal" };
    }
    montada.dispositivoNoLocal = dispositivoNoLocal;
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
