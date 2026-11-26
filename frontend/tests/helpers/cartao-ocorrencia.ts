export function abreviacaoVisivel(id: string): string {
  return `${id.slice(0, 8)}…${id.slice(-4)}`;
}

export function nomeDoCartao(id: string, aberto = false): string {
  return `${abreviacaoVisivel(id)} ${aberto ? "detalhe aberto" : "ver detalhe"} da ocorrência ${id}`;
}

export function padraoDoCartao(id: string): RegExp {
  return new RegExp(`^${abreviacaoVisivel(id)} (ver detalhe|detalhe aberto) da ocorrência ${id}$`);
}
