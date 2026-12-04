const INSTANTE_ISO = /^(\d{4})-(\d{2})-(\d{2})T\d{2}:\d{2}:\d{2}(\.\d{1,9})?(Z|[+-]\d{2}:\d{2})$/;

const METADADOS = ["METADADOS_INCOMPATIVEIS"] as const;
const INTERVALO = ["FORA_DO_INTERVALO"] as const;
const TEXTO_LIVRE = ["TAMANHO_EXCEDIDO", "FORMATO_INVALIDO"] as const;

const ERROS_DE_CAMPO_DO_REGISTRO: ReadonlyMap<string, ReadonlySet<string>> = new Map<string, ReadonlySet<string>>([
  ["descricao", new Set(["OBRIGATORIO", ...TEXTO_LIVRE])],
  ["telefoneContato", new Set(["OBRIGATORIO", "FORMATO_INVALIDO"])],
  ["localizacao", new Set(["OBRIGATORIO", "COORDENADAS_INCOMPLETAS", "LOCALIZACAO_INSUFICIENTE"])],
  ["latitude", new Set(INTERVALO)],
  ["longitude", new Set(INTERVALO)],
  ["enderecoInformado", new Set(TEXTO_LIVRE)],
  ["precisaoMetros", new Set([...INTERVALO, ...METADADOS])],
  ["origemCoordenadas", new Set(METADADOS)],
  ["origemEndereco", new Set(METADADOS)],
  ["enderecoConfirmado", new Set(METADADOS)],
  ["dispositivoNoLocal", new Set(METADADOS)],
]);

export function ehErroDeCampoDoRegistro(campo: string, codigo: string): boolean {
  return ERROS_DE_CAMPO_DO_REGISTRO.get(campo)?.has(codigo) === true;
}

function diasNoMes(ano: number, mes: number): number {
  const bissexto = (ano % 4 === 0 && ano % 100 !== 0) || ano % 400 === 0;
  return mes === 2 ? (bissexto ? 29 : 28) : [4, 6, 9, 11].includes(mes) ? 30 : 31;
}

export function ehInstanteValido(texto: string): boolean {
  const partes = INSTANTE_ISO.exec(texto);
  if (partes === null || Number.isNaN(Date.parse(texto))) {
    return false;
  }
  const [ano, mes, dia] = [Number(partes[1]), Number(partes[2]), Number(partes[3])];
  return dia >= 1 && dia <= diasNoMes(ano, mes);
}
