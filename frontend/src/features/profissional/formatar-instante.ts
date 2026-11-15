const FORMATO_UTC = new Intl.DateTimeFormat("pt-BR", {
  timeZone: "UTC",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});

export function formatarInstanteUtc(iso: string): string {
  const instante = new Date(iso);
  return Number.isNaN(instante.getTime()) ? iso : `${FORMATO_UTC.format(instante)} UTC`;
}
