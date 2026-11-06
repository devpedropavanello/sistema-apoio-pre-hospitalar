import "server-only";

import { createHash, randomBytes, timingSafeEqual } from "node:crypto";

const BYTES_TOKEN = 32;

export type MotivoFalhaCsrf = "ORIGEM_AUSENTE" | "ORIGEM_DIVERGENTE" | "TOKEN_AUSENTE" | "TOKEN_INVALIDO";

export type ResultadoValidacaoCsrf = { valido: true } | { valido: false; motivo: MotivoFalhaCsrf };

export type EntradaValidacaoCsrf = {
  origemEsperada: string;
  tokenEsperado: string | null | undefined;
  tokenRecebido: string | null | undefined;
};

export function gerarTokenCsrf(): string {
  return randomBytes(BYTES_TOKEN).toString("base64url");
}

function digerir(texto: string): Buffer {
  return createHash("sha256").update(texto, "utf8").digest();
}

export function compararTokensCsrf(
  esperado: string | null | undefined,
  recebido: string | null | undefined,
): boolean {
  if (!esperado || !recebido) {
    return false;
  }
  return timingSafeEqual(digerir(esperado), digerir(recebido));
}

export function validarOrigem(request: Request, origemEsperada: string): ResultadoValidacaoCsrf {
  const origem = request.headers.get("origin");
  if (!origem) {
    return { valido: false, motivo: "ORIGEM_AUSENTE" };
  }
  if (!origemEsperada || origem !== origemEsperada) {
    return { valido: false, motivo: "ORIGEM_DIVERGENTE" };
  }
  return { valido: true };
}

export function validarRequisicaoCsrf(request: Request, entrada: EntradaValidacaoCsrf): ResultadoValidacaoCsrf {
  const origem = validarOrigem(request, entrada.origemEsperada);
  if (!origem.valido) {
    return origem;
  }
  if (!entrada.tokenRecebido) {
    return { valido: false, motivo: "TOKEN_AUSENTE" };
  }
  if (!compararTokensCsrf(entrada.tokenEsperado, entrada.tokenRecebido)) {
    return { valido: false, motivo: "TOKEN_INVALIDO" };
  }
  return { valido: true };
}
