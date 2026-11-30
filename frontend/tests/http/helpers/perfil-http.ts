import { randomBytes } from "node:crypto";

export const COOKIE_PERFIL = "__Host-aph-perfil";
export const CAMINHO_PREPARACAO_LOGIN = "/api/profissional/auth/csrf?finalidade=login";

export function novoMarcador(): string {
  return randomBytes(32).toString("base64url");
}

export function cookiePerfil(marcador: string): string {
  return `${COOKIE_PERFIL}=${marcador}`;
}

const vinculos = new Map<string, string>();

export function registrarVinculo(cookie: string, vinculo: string): void {
  vinculos.set(cookie, vinculo);
}

export function comVinculo(cookie: string, extras: Record<string, string> = {}): Record<string, string> {
  const vinculo = vinculos.get(cookie);
  return vinculo === undefined ? { cookie, ...extras } : { cookie, "x-csrf-token": vinculo, ...extras };
}
