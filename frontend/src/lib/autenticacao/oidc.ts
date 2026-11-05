import "server-only";

import * as client from "openid-client";

import type { ConfiguracaoProfissional } from "./configuracao";

export const ALGORITMO_ID_TOKEN = "RS256";

const METODO_PKCE = "S256";
const TIMEOUT_DESCOBERTA_SEGUNDOS = 5;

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

function provedorCompativel(metadados: client.ServerMetadata): boolean {
  return (
    ehUrlHttps(metadados.authorization_endpoint) &&
    ehUrlHttps(metadados.token_endpoint) &&
    ehUrlHttps(metadados.jwks_uri) &&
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
