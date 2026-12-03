import "server-only";

import { createHash, timingSafeEqual } from "node:crypto";

export const CABECALHO_MARCADOR_REMOTO = "x-bff-ingresso-remoto";
export const CABECALHO_PROVA = "x-bff-proxy-proof";
export const VALOR_MARCADOR_REMOTO = "1";
export const PREFIXO_PROVA_REMOTA = "remoto:";
export const PREFIXO_PROVA_LOCAL = "local:";

const SEGREDO_VALIDO = /^[A-Za-z0-9._~+/=-]{32,256}$/;
const ORIGEM_HTTPS = /^https:\/\/([^/]+)$/;
const HOST_E_PORTA = /^(?:\[[0-9a-f:.]+\]|[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?)(?::\d{1,5})?$/;
const TIPO_JSON_UTF8 = /^application\/json(?:[ \t]*;[ \t]*charset=(?:utf-8|"utf-8"))?$/i;
const CHAVE_IDEMPOTENCIA = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

export type AmbienteIngressoCidadao = {
  habilitado?: string | undefined;
  origem?: string | undefined;
  prova?: string | undefined;
};

export type Ingresso = "LOCAL" | "REMOTO";

export type RecusaDeIngresso = "SERVICO_NAO_CONFIGURADO" | "INGRESSO_NAO_AUTORIZADO" | "ORIGEM_NAO_PERMITIDA";

export type DecisaoDeIngresso = { ok: true; ingresso: Ingresso } | { ok: false; recusa: RecusaDeIngresso };

export function lerAmbienteIngressoCidadao(): AmbienteIngressoCidadao {
  return {
    habilitado: process.env.BFF_CIDADAO_REMOTE_ENABLED,
    origem: process.env.BFF_CIDADAO_REMOTE_ORIGIN,
    prova: process.env.BFF_CIDADAO_PROXY_PROOF,
  };
}

function origemHttpsCanonica(texto: string | undefined): string | undefined {
  if (texto === undefined) {
    return undefined;
  }
  const hostEPorta = ORIGEM_HTTPS.exec(texto)?.[1];
  if (hostEPorta === undefined || !HOST_E_PORTA.test(hostEPorta)) {
    return undefined;
  }
  try {
    const url = new URL(texto);
    return url.origin === texto && url.username === "" && url.password === "" ? url.origin : undefined;
  } catch {
    return undefined;
  }
}

function digerir(texto: string): Buffer {
  return createHash("sha256").update(texto, "utf8").digest();
}

function provaConfere(recebida: string | null, prefixo: string, segredo: string): boolean {
  if (recebida === null) {
    return false;
  }
  return timingSafeEqual(digerir(recebida), digerir(`${prefixo}${segredo}`));
}

export function avaliarIngressoCidadao(request: Request, ambiente: AmbienteIngressoCidadao): DecisaoDeIngresso {
  const marcador = request.headers.get(CABECALHO_MARCADOR_REMOTO);
  const prova = request.headers.get(CABECALHO_PROVA);

  if (ambiente.habilitado !== "true") {
    return marcador !== null || prova !== null
      ? { ok: false, recusa: "INGRESSO_NAO_AUTORIZADO" }
      : { ok: true, ingresso: "LOCAL" };
  }

  const origemRemota = origemHttpsCanonica(ambiente.origem);
  const segredo = ambiente.prova;
  if (origemRemota === undefined || segredo === undefined || !SEGREDO_VALIDO.test(segredo)) {
    return { ok: false, recusa: "SERVICO_NAO_CONFIGURADO" };
  }

  const origem = request.headers.get("origin");
  if (marcador === VALOR_MARCADOR_REMOTO && provaConfere(prova, PREFIXO_PROVA_REMOTA, segredo)) {
    return origem === origemRemota
      ? { ok: true, ingresso: "REMOTO" }
      : { ok: false, recusa: "ORIGEM_NAO_PERMITIDA" };
  }
  if (marcador === null && provaConfere(prova, PREFIXO_PROVA_LOCAL, segredo)) {
    return origem === origemRemota
      ? { ok: false, recusa: "ORIGEM_NAO_PERMITIDA" }
      : { ok: true, ingresso: "LOCAL" };
  }
  return { ok: false, recusa: "INGRESSO_NAO_AUTORIZADO" };
}

export function ehJsonUtf8(valor: string | null): boolean {
  return valor !== null && TIPO_JSON_UTF8.test(valor);
}

export function codificacaoDeConteudoAceita(valor: string | null): boolean {
  return valor === null || valor.trim().toLowerCase() === "identity";
}

export type ChaveDeIdempotencia =
  | { situacao: "AUSENTE" }
  | { situacao: "INVALIDA" }
  | { situacao: "VALIDA"; chave: string };

export function lerChaveDeIdempotencia(request: Request): ChaveDeIdempotencia {
  const valor = request.headers.get("idempotency-key");
  if (valor === null) {
    return { situacao: "AUSENTE" };
  }
  return CHAVE_IDEMPOTENCIA.test(valor) ? { situacao: "VALIDA", chave: valor } : { situacao: "INVALIDA" };
}
