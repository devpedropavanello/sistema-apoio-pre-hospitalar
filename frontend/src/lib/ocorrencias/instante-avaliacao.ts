const INSTANTE_UTC = /^(\d{4})-(\d{2})-(\d{2})T\d{2}:\d{2}:\d{2}(?:\.\d{1,6})?Z$/;

function diasNoMes(ano: number, mes: number): number {
  const bissexto = (ano % 4 === 0 && ano % 100 !== 0) || ano % 400 === 0;
  return mes === 2 ? (bissexto ? 29 : 28) : [4, 6, 9, 11].includes(mes) ? 30 : 31;
}

export function ehInstanteAvaliacaoValido(valor: unknown): valor is string {
  if (typeof valor !== "string") {
    return false;
  }
  const partes = INSTANTE_UTC.exec(valor);
  if (partes === null || Number.isNaN(Date.parse(valor))) {
    return false;
  }
  const [ano, mes, dia] = [Number(partes[1]), Number(partes[2]), Number(partes[3])];
  return dia >= 1 && dia <= diasNoMes(ano, mes);
}
