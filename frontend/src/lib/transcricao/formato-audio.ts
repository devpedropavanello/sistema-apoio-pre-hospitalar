const TIPOS_ACEITOS: ReadonlySet<string> = new Set(["audio/webm", "audio/mp4", "audio/ogg"]);
const TOKEN = /^[!#$%&'*+.^_`|~0-9A-Za-z-]+$/;
const CODECS_VALIDOS = /^[A-Za-z0-9.,+_ -]{1,64}$/;

function dividirParametros(valor: string): string[] | undefined {
  const partes: string[] = [];
  let atual = "";
  let entreAspas = false;
  for (const caractere of valor) {
    if (caractere === '"') {
      entreAspas = !entreAspas;
    }
    if (caractere === ";" && !entreAspas) {
      partes.push(atual);
      atual = "";
    } else {
      atual += caractere;
    }
  }
  if (entreAspas) {
    return undefined;
  }
  partes.push(atual);
  return partes;
}

function semAspas(valor: string): string {
  return valor.length >= 2 && valor.startsWith('"') && valor.endsWith('"') ? valor.slice(1, -1) : valor;
}

export function validarFormatoDeAudio(contentType: string | null | undefined): string | undefined {
  if (contentType === null || contentType === undefined || contentType.trim() === "") {
    return undefined;
  }
  const partes = dividirParametros(contentType.trim());
  if (partes === undefined) {
    return undefined;
  }
  const [midia = "", ...parametros] = partes.map((parte) => parte.trim());
  const [tipo, subtipo, ...excedente] = midia.split("/");
  if (!tipo || !subtipo || excedente.length > 0 || !TOKEN.test(tipo) || !TOKEN.test(subtipo)) {
    return undefined;
  }
  if (!TIPOS_ACEITOS.has(`${tipo}/${subtipo}`.toLowerCase())) {
    return undefined;
  }
  for (const parametro of parametros) {
    const separador = parametro.indexOf("=");
    if (separador < 0) {
      return undefined;
    }
    const nome = parametro.slice(0, separador).trim().toLowerCase();
    const valor = parametro.slice(separador + 1).trim();
    if (nome !== "codecs" || !CODECS_VALIDOS.test(semAspas(valor))) {
      return undefined;
    }
  }
  return contentType.trim();
}
