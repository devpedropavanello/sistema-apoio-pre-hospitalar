import { createHash } from "node:crypto";

import { vi } from "vitest";

import type { ConfiguracaoProfissional } from "../../src/lib/autenticacao/configuracao";
import { criarHandlersAutenticacaoProfissional } from "../../src/lib/autenticacao/handlers";
import { criarServicoSessoes } from "../../src/lib/autenticacao/sessao";
import {
  CONFIGURACAO,
  METADADOS,
  ORIGEM_PUBLICA,
  criarProvedorFalso,
  type OpcoesProvedorFalso,
  type ProvedorFalso,
} from "./provedor-oidc-falso";

export const NOME_COOKIE_TRANSACAO = "__Host-aph-transacao";
export const NOME_COOKIE_SESSAO = "__Host-aph-sessao";

export type AmbienteAutenticacao = ReturnType<typeof criarAmbiente>;

export function criarAmbiente(
  opcoesProvedor: OpcoesProvedorFalso = {},
  opcoes: {
    configuracao?: () => ConfiguracaoProfissional;
    obterProvedor?: (provedor: ProvedorFalso) => ReturnType<ProvedorFalso["provedor"]["obterConfiguracao"]>;
  } = {},
) {
  let agora = 10_000_000;
  const servico = criarServicoSessoes({ relogio: () => agora });
  const provedor = criarProvedorFalso({ authTime: () => Math.floor(agora / 1000), ...opcoesProvedor });
  const criarSessao = vi.spyOn(servico, "criarSessao");
  const handlers = criarHandlersAutenticacaoProfissional({
    obterConfiguracao: opcoes.configuracao ?? (() => CONFIGURACAO),
    obterProvedor: () => ({
      obterConfiguracao: () => (opcoes.obterProvedor ? opcoes.obterProvedor(provedor) : provedor.provedor.obterConfiguracao()),
    }),
    servico,
    relogio: () => agora,
  });
  return {
    handlers,
    servico,
    provedor,
    criarSessao,
    relogio: () => agora,
    avancar: (ms: number) => {
      agora += ms;
    },
  };
}

export function valorDoCookie(resposta: Response, nome: string): string | undefined {
  const linha = resposta.headers.getSetCookie().find((cookie) => cookie.startsWith(`${nome}=`));
  return linha?.slice(nome.length + 1).split(";")[0];
}

export function linhaDoCookie(resposta: Response, nome: string): string | undefined {
  return resposta.headers.getSetCookie().find((cookie) => cookie.startsWith(`${nome}=`));
}

export function requisicaoGet(caminho: string, cookie?: string, base = ORIGEM_PUBLICA): Request {
  return new Request(`${base}${caminho}`, { method: "GET", headers: cookie ? { cookie } : {} });
}

export type OpcoesLogin = {
  cookie?: string;
  token?: string;
  origem?: string | null;
  via?: "cabecalho" | "formulario";
  consulta?: string;
};

export function requisicaoLogin(opcoes: OpcoesLogin): Request {
  const headers: Record<string, string> = {};
  const origem = opcoes.origem === undefined ? ORIGEM_PUBLICA : opcoes.origem;
  if (origem !== null) {
    headers.origin = origem;
  }
  if (opcoes.cookie) {
    headers.cookie = opcoes.cookie;
  }
  let corpo: string | undefined;
  if (opcoes.token !== undefined) {
    if ((opcoes.via ?? "cabecalho") === "cabecalho") {
      headers["x-csrf-token"] = opcoes.token;
    } else {
      headers["content-type"] = "application/x-www-form-urlencoded";
      corpo = new URLSearchParams({ csrfToken: opcoes.token }).toString();
    }
  }
  return new Request(`${ORIGEM_PUBLICA}/api/profissional/auth/login${opcoes.consulta ?? ""}`, {
    method: "POST",
    headers,
    body: corpo,
  });
}

export async function prepararContexto(ambiente: AmbienteAutenticacao) {
  const resposta = await ambiente.handlers.csrf(requisicaoGet("/api/profissional/auth/csrf"));
  const corpo = (await resposta.json()) as { csrfToken: string };
  const identificador = valorDoCookie(resposta, NOME_COOKIE_TRANSACAO) ?? "";
  return { resposta, csrfToken: corpo.csrfToken, identificador, cookie: `${NOME_COOKIE_TRANSACAO}=${identificador}` };
}

export async function iniciarLogin(ambiente: AmbienteAutenticacao) {
  const contexto = await prepararContexto(ambiente);
  const resposta = await ambiente.handlers.login(
    requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
  );
  const destino = new URL(resposta.headers.get("location") ?? "about:blank");
  const identificador = valorDoCookie(resposta, NOME_COOKIE_TRANSACAO) ?? "";
  const parametros = ambiente.provedor.parametrosAutorizacao(destino) ?? new URLSearchParams();
  const nonce = parametros.get("nonce") ?? "";
  ambiente.provedor.nonceDaUltimaAutorizacao.valor = nonce;
  return {
    contexto,
    resposta,
    destino,
    parametros,
    state: parametros.get("state") ?? "",
    nonce,
    challenge: parametros.get("code_challenge") ?? "",
    cookie: `${NOME_COOKIE_TRANSACAO}=${identificador}`,
    identificador,
  };
}

export function requisicaoCallback(opcoes: {
  cookie?: string;
  state?: string | null;
  code?: string | null;
  extras?: Record<string, string>;
  base?: string;
}): Request {
  const parametros = new URLSearchParams();
  if (opcoes.code !== null) {
    parametros.set("code", opcoes.code ?? "codigo-ficticio");
  }
  if (opcoes.state !== null && opcoes.state !== undefined) {
    parametros.set("state", opcoes.state);
  }
  for (const [chave, valor] of Object.entries(opcoes.extras ?? {})) {
    parametros.set(chave, valor);
  }
  return new Request(`${opcoes.base ?? ORIGEM_PUBLICA}/api/profissional/auth/callback?${parametros.toString()}`, {
    method: "GET",
    headers: opcoes.cookie ? { cookie: opcoes.cookie } : {},
  });
}

export type OpcoesLogout = {
  cookie?: string;
  token?: string | null;
  origem?: string | null;
  cabecalhos?: Record<string, string>;
  corpo?: string;
  consulta?: string;
};

export function requisicaoLogout(opcoes: OpcoesLogout = {}): Request {
  const headers: Record<string, string> = { ...opcoes.cabecalhos };
  const origem = opcoes.origem === undefined ? ORIGEM_PUBLICA : opcoes.origem;
  if (origem !== null) {
    headers.origin = origem;
  }
  if (opcoes.cookie) {
    headers.cookie = opcoes.cookie;
  }
  if (opcoes.token !== undefined && opcoes.token !== null) {
    headers["x-csrf-token"] = opcoes.token;
  }
  return new Request(`${ORIGEM_PUBLICA}/api/profissional/auth/logout${opcoes.consulta ?? ""}`, {
    method: "POST",
    headers,
    body: opcoes.corpo,
  });
}

export async function autenticar(ambiente: AmbienteAutenticacao) {
  const login = await iniciarLogin(ambiente);
  const callback = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
  const identificador = valorDoCookie(callback, NOME_COOKIE_SESSAO) ?? "";
  const cookie = `${NOME_COOKIE_SESSAO}=${identificador}`;
  const csrf = await ambiente.handlers.csrf(requisicaoGet("/api/profissional/auth/csrf", cookie));
  const { csrfToken } = (await csrf.json()) as { csrfToken: string };
  return { identificador, cookie, csrfToken, callback, transacao: login.cookie };
}

export function desafioS256(verificador: string): string {
  return createHash("sha256").update(verificador, "ascii").digest("base64url");
}

export const ENDPOINT_AUTORIZACAO = METADADOS.authorization_endpoint as string;
