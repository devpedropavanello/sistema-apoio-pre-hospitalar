const FORMATO_BRASILIA = new Intl.DateTimeFormat("pt-BR", {
  timeZone: "America/Sao_Paulo",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});

const INSTANTE_ISO = /^(\d{4})-(\d{2})-(\d{2})T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|[+-]\d{2}:\d{2})$/;
const TEXTO_INSTANTE_INVALIDO = "Horário inválido";

function interpretarInstante(iso: string): Date | null {
  const partes = INSTANTE_ISO.exec(iso);
  if (partes === null) {
    return null;
  }
  const [ano, mes, dia] = [Number(partes[1]), Number(partes[2]), Number(partes[3])];
  const calendario = new Date(Date.UTC(ano, mes - 1, dia));
  if (calendario.getUTCMonth() !== mes - 1 || calendario.getUTCDate() !== dia) {
    return null;
  }
  const instante = new Date(iso);
  return Number.isNaN(instante.getTime()) ? null : instante;
}

export function formatarInstanteBrasilia(iso: string): string {
  const instante = interpretarInstante(iso);
  return instante === null ? TEXTO_INSTANTE_INVALIDO : `${FORMATO_BRASILIA.format(instante)} (Brasília)`;
}
