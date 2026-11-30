export const NOME_COOKIE_PERFIL = "__Host-aph-perfil";
export const FORMATO_MARCADOR_PERFIL = /^[A-Za-z0-9_-]{43}$/;

const NOME_LOCK_PERFIL = "aph-perfil-navegador";
const BYTES_MARCADOR = 32;
const ATRIBUTOS_MARCADOR = "Path=/; Secure; SameSite=Lax";

export type ResultadoMarcadorPerfil =
  | { tipo: "preparado" }
  | { tipo: "indisponivel" }
  | { tipo: "invalido" }
  | { tipo: "falha" };

export type GerenciadorLocks = {
  request: <T>(nome: string, opcoes: { mode: "exclusive" }, chamada: () => Promise<T> | T) => Promise<T>;
};

export type AmbienteMarcadorPerfil = {
  locks: GerenciadorLocks | undefined;
  lerCookies: () => string;
  escreverCookie: (linha: string) => void;
  aleatorio: (bytes: Uint8Array<ArrayBuffer>) => Uint8Array<ArrayBuffer>;
  documentoSeguroDePrimeiroNivel: () => boolean;
};

function valoresDoMarcador(cookies: string): string[] {
  const valores: string[] = [];
  for (const par of cookies.split(";")) {
    const separador = par.indexOf("=");
    if (separador >= 0 && par.slice(0, separador).trim() === NOME_COOKIE_PERFIL) {
      valores.push(par.slice(separador + 1).trim());
    }
  }
  return valores;
}

function base64url(bytes: Uint8Array): string {
  let binario = "";
  for (const byte of bytes) {
    binario += String.fromCharCode(byte);
  }
  return btoa(binario).replaceAll("+", "-").replaceAll("/", "_").replace(/=+$/, "");
}

function ambienteDoNavegador(): AmbienteMarcadorPerfil {
  return {
    locks: typeof navigator === "undefined" ? undefined : (navigator.locks as GerenciadorLocks | undefined),
    lerCookies: () => document.cookie,
    escreverCookie: (linha) => {
      document.cookie = linha;
    },
    aleatorio: (bytes) => crypto.getRandomValues(bytes),
    documentoSeguroDePrimeiroNivel: () => window.location.protocol === "https:" && window.top === window.self,
  };
}

function inicializarSobLock(ambiente: AmbienteMarcadorPerfil): ResultadoMarcadorPerfil {
  const existentes = valoresDoMarcador(ambiente.lerCookies());
  if (existentes.length > 1) {
    return { tipo: "invalido" };
  }
  const existente = existentes[0];
  if (existente !== undefined) {
    return FORMATO_MARCADOR_PERFIL.test(existente) ? { tipo: "preparado" } : { tipo: "invalido" };
  }
  const marcador = base64url(ambiente.aleatorio(new Uint8Array(BYTES_MARCADOR)));
  ambiente.escreverCookie(`${NOME_COOKIE_PERFIL}=${marcador}; ${ATRIBUTOS_MARCADOR}`);
  const confirmados = valoresDoMarcador(ambiente.lerCookies());
  return confirmados.length === 1 && confirmados[0] === marcador ? { tipo: "preparado" } : { tipo: "falha" };
}

export async function garantirMarcadorPerfil(
  ambiente: AmbienteMarcadorPerfil = ambienteDoNavegador(),
): Promise<ResultadoMarcadorPerfil> {
  if (!ambiente.documentoSeguroDePrimeiroNivel() || ambiente.locks === undefined) {
    return { tipo: "indisponivel" };
  }
  try {
    return await ambiente.locks.request(NOME_LOCK_PERFIL, { mode: "exclusive" }, () => inicializarSobLock(ambiente));
  } catch {
    return { tipo: "falha" };
  }
}
