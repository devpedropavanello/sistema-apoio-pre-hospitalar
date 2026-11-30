import "server-only";

export const COOKIE_PERFIL = "__Host-aph-perfil";
export const COOKIE_TRANSACAO = "__Host-aph-transacao";
export const COOKIE_SESSAO = "__Host-aph-sessao";

const ATRIBUTOS_FIXOS = "Path=/; HttpOnly; Secure; SameSite=Lax";
const FORMATO_MARCADOR_PERFIL = /^[A-Za-z0-9_-]{43}$/;

export function serializarCookie(nome: string, valor: string, maxAgeSegundos: number): string {
  return `${nome}=${valor}; Max-Age=${maxAgeSegundos}; ${ATRIBUTOS_FIXOS}`;
}

export function lerCookie(request: Request, nome: string): string | undefined {
  const cabecalho = request.headers.get("cookie");
  if (!cabecalho) {
    return undefined;
  }
  let valor: string | undefined;
  let ocorrencias = 0;
  for (const par of cabecalho.split(";")) {
    const separador = par.indexOf("=");
    if (separador < 0 || par.slice(0, separador).trim() !== nome) {
      continue;
    }
    ocorrencias += 1;
    valor = par.slice(separador + 1).trim();
  }
  return ocorrencias === 1 && valor ? valor : undefined;
}

export function lerMarcadorPerfil(request: Request): string | undefined {
  const marcador = lerCookie(request, COOKIE_PERFIL);
  return marcador !== undefined && FORMATO_MARCADOR_PERFIL.test(marcador) ? marcador : undefined;
}
