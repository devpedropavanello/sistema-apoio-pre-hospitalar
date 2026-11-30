import { createHash, randomBytes } from "node:crypto";

import { vi } from "vitest";

import type { ConfiguracaoProfissional } from "../../src/lib/autenticacao/configuracao";
import { criarHandlersAutenticacaoProfissional } from "../../src/lib/autenticacao/handlers";
import { criarServicoSessoes, type DadosSessaoProfissional } from "../../src/lib/autenticacao/sessao";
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
export const NOME_COOKIE_PERFIL = "__Host-aph-perfil";
export const CAMINHO_PREPARACAO_LOGIN = "/api/profissional/auth/csrf?finalidade=login";

export function novoMarcador(): string {
  return randomBytes(32).toString("base64url");
}

export const MARCADOR_PADRAO = novoMarcador();

export function cookieDoPerfil(marcador: string = MARCADOR_PADRAO): string {
  return `${NOME_COOKIE_PERFIL}=${marcador}`;
}

export function comPerfil(cookie: string | undefined, marcador: string | null = MARCADOR_PADRAO): string | undefined {
  if (marcador === null || cookie?.includes(`${NOME_COOKIE_PERFIL}=`)) {
    return cookie;
  }
  return cookie ? `${cookieDoPerfil(marcador)}; ${cookie}` : cookieDoPerfil(marcador);
}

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
  const criarSessao = vi.fn<(dados: DadosSessaoProfissional) => void>();
  const instalarSessao = servico.instalarSessao;
  servico.instalarSessao = (identificador, transacao, dados) => {
    const resultado = instalarSessao(identificador, transacao, dados);
    if (resultado.tipo === "instalada") {
      criarSessao(dados);
    }
    return resultado;
  };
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

export function requisicaoGet(
  caminho: string,
  cookie?: string,
  base = ORIGEM_PUBLICA,
  opcoes: { marcador?: string | null; vinculo?: string } = {},
): Request {
  const headers: Record<string, string> = {};
  const cookieEnviado = comPerfil(cookie, opcoes.marcador);
  if (cookieEnviado) {
    headers.cookie = cookieEnviado;
  }
  if (opcoes.vinculo !== undefined) {
    headers["x-csrf-token"] = opcoes.vinculo;
  }
  return new Request(`${base}${caminho}`, { method: "GET", headers });
}

export type OpcoesLogin = {
  cookie?: string;
  token?: string;
  origem?: string | null;
  via?: "cabecalho" | "formulario";
  consulta?: string;
  marcador?: string | null;
};

export function requisicaoLogin(opcoes: OpcoesLogin): Request {
  const headers: Record<string, string> = {};
  const origem = opcoes.origem === undefined ? ORIGEM_PUBLICA : opcoes.origem;
  if (origem !== null) {
    headers.origin = origem;
  }
  const cookieLogin = comPerfil(opcoes.cookie, opcoes.marcador);
  if (cookieLogin) {
    headers.cookie = cookieLogin;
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

export async function prepararContexto(ambiente: AmbienteAutenticacao, marcador: string = MARCADOR_PADRAO) {
  const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_PREPARACAO_LOGIN, undefined, ORIGEM_PUBLICA, { marcador }));
  const corpo = (await resposta.json()) as { csrfToken: string };
  const identificador = valorDoCookie(resposta, NOME_COOKIE_TRANSACAO) ?? "";
  return { resposta, csrfToken: corpo.csrfToken, identificador, cookie: `${NOME_COOKIE_TRANSACAO}=${identificador}` };
}

export async function iniciarLogin(ambiente: AmbienteAutenticacao, marcador: string = MARCADOR_PADRAO) {
  const contexto = await prepararContexto(ambiente, marcador);
  const resposta = await ambiente.handlers.login(
    requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken, marcador }),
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
  marcador?: string | null;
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
  const cookie = comPerfil(opcoes.cookie, opcoes.marcador);
  return new Request(`${opcoes.base ?? ORIGEM_PUBLICA}/api/profissional/auth/callback?${parametros.toString()}`, {
    method: "GET",
    headers: cookie ? { cookie } : {},
  });
}

export type OpcoesLogout = {
  cookie?: string;
  token?: string | null;
  origem?: string | null;
  cabecalhos?: Record<string, string>;
  corpo?: string;
  consulta?: string;
  marcador?: string | null;
};

export function requisicaoLogout(opcoes: OpcoesLogout = {}): Request {
  const headers: Record<string, string> = { ...opcoes.cabecalhos };
  const origem = opcoes.origem === undefined ? ORIGEM_PUBLICA : opcoes.origem;
  if (origem !== null) {
    headers.origin = origem;
  }
  const cookieLogout = comPerfil(opcoes.cookie, opcoes.marcador);
  if (cookieLogout) {
    headers.cookie = cookieLogout;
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

export async function autenticar(ambiente: AmbienteAutenticacao, marcador: string = MARCADOR_PADRAO) {
  const login = await iniciarLogin(ambiente, marcador);
  const callback = await ambiente.handlers.callback(
    requisicaoCallback({ cookie: login.cookie, state: login.state, marcador }),
  );
  const identificador = valorDoCookie(callback, NOME_COOKIE_SESSAO) ?? "";
  const cookie = `${NOME_COOKIE_SESSAO}=${identificador}`;
  const sessao = await ambiente.handlers.sessao(
    requisicaoGet("/api/profissional/auth/sessao", cookie, ORIGEM_PUBLICA, { marcador }),
  );
  const { csrfToken } = (await sessao.json()) as { csrfToken: string };
  return { identificador, cookie, csrfToken, callback, transacao: login.cookie, marcador };
}

export function desafioS256(verificador: string): string {
  return createHash("sha256").update(verificador, "ascii").digest("base64url");
}

export const ENDPOINT_AUTORIZACAO = METADADOS.authorization_endpoint as string;

export async function superarTransacao(ambiente: AmbienteAutenticacao, marcador: string = MARCADOR_PADRAO) {
  const nonce = ambiente.provedor.nonceDaUltimaAutorizacao.valor;
  const posterior = await iniciarLogin(ambiente, marcador);
  ambiente.provedor.nonceDaUltimaAutorizacao.valor = nonce;
  return posterior;
}
