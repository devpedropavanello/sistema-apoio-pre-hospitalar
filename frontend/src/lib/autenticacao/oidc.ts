import "server-only";

import * as client from "openid-client";

import type { ConfiguracaoProfissional } from "./configuracao";

export const ALGORITMO_ID_TOKEN = "RS256";

const METODO_PKCE = "S256";
const TIMEOUT_DESCOBERTA_SEGUNDOS = 5;
const CAMINHO_ENDPOINT_PAR = "/protocol/openid-connect/ext/par/request";

export type DescobrirProvedor = typeof client.discovery;

export type OpcoesProvedorOidc = {
  descobrir?: DescobrirProvedor;
};

export type ProvedorOidc = {
  obterConfiguracao: () => Promise<client.Configuration>;
};

export class ProvedorOidcIndisponivelError extends Error {
  constructor() {
    super("O provedor de identidade está indisponível ou é incompatível com a configuração.");
    this.name = "ProvedorOidcIndisponivelError";
  }
}

function ehUrlHttps(valor: string | undefined): boolean {
  if (!valor) {
    return false;
  }
  try {
    return new URL(valor).protocol === "https:";
  } catch {
    return false;
  }
}

function endpointParCanonico(valor: string | undefined, issuer: string): boolean {
  if (!valor || valor !== `${issuer.replace(/\/$/, "")}${CAMINHO_ENDPOINT_PAR}`) {
    return false;
  }
  try {
    const url = new URL(valor);
    return (
      url.protocol === "https:" &&
      url.username === "" &&
      url.password === "" &&
      url.search === "" &&
      url.hash === ""
    );
  } catch {
    return false;
  }
}

function validadeParUtil(corpo: unknown): boolean {
  if (typeof corpo !== "object" || corpo === null) {
    return false;
  }
  const validade = (corpo as { expires_in?: unknown }).expires_in;
  return typeof validade === "number" && Number.isSafeInteger(validade) && validade > 0;
}

function exigirValidadeUtilNoPar(configuracao: client.Configuration, endpointPar: string): void {
  const alvo = new URL(endpointPar).href;
  const requisitar: client.CustomFetch =
    configuracao[client.customFetch] ?? ((url, opcoes) => fetch(url, opcoes as RequestInit));
  configuracao[client.customFetch] = async (url, opcoes) => {
    const resposta = await requisitar(url, opcoes);
    if (resposta.status !== 201 || new URL(url).href !== alvo) {
      return resposta;
    }
    const corpo: unknown = await resposta
      .clone()
      .json()
      .catch(() => undefined);
    if (!validadeParUtil(corpo)) {
      throw new ProvedorOidcIndisponivelError();
    }
    return resposta;
  };
}

function provedorCompativel(metadados: client.ServerMetadata): boolean {
  return (
    ehUrlHttps(metadados.authorization_endpoint) &&
    ehUrlHttps(metadados.token_endpoint) &&
    ehUrlHttps(metadados.jwks_uri) &&
    endpointParCanonico(metadados.pushed_authorization_request_endpoint, metadados.issuer) &&
    metadados.response_types_supported?.includes("code") === true &&
    metadados.code_challenge_methods_supported?.includes(METODO_PKCE) === true &&
    metadados.id_token_signing_alg_values_supported?.includes(ALGORITMO_ID_TOKEN) === true
  );
}

export function criarProvedorOidc(
  configuracao: ConfiguracaoProfissional,
  opcoes: OpcoesProvedorOidc = {},
): ProvedorOidc {
  const descobrir = opcoes.descobrir ?? client.discovery;
  let descoberta: Promise<client.Configuration> | undefined;

  async function descobrirProvedor(): Promise<client.Configuration> {
    try {
      const resultado = await descobrir(
        new URL(configuracao.issuer),
        configuracao.clientId,
        { id_token_signed_response_alg: ALGORITMO_ID_TOKEN },
        client.ClientSecretBasic(configuracao.clientSecret),
        { timeout: TIMEOUT_DESCOBERTA_SEGUNDOS },
      );
      const metadados = resultado.serverMetadata();
      if (metadados.issuer !== configuracao.issuer || !provedorCompativel(metadados)) {
        throw new ProvedorOidcIndisponivelError();
      }
      client.enableNonRepudiationChecks(resultado);
      exigirValidadeUtilNoPar(resultado, metadados.pushed_authorization_request_endpoint as string);
      return resultado;
    } catch {
      throw new ProvedorOidcIndisponivelError();
    }
  }

  return {
    obterConfiguracao() {
      if (descoberta === undefined) {
        const tentativa = descobrirProvedor();
        descoberta = tentativa;
        tentativa.catch(() => {
          if (descoberta === tentativa) {
            descoberta = undefined;
          }
        });
      }
      return descoberta;
    },
  };
}
