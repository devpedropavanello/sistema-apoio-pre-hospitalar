import { generateKeyPairSync, randomBytes, sign, type KeyObject } from "node:crypto";

import * as client from "openid-client";

import type { ConfiguracaoProfissional } from "../../src/lib/autenticacao/configuracao";
import type { ProvedorOidc } from "../../src/lib/autenticacao/oidc";

export const ISSUER = "https://identidade.exemplo.test/realms/pre-hospitalar";
export const ORIGEM_PUBLICA = "https://painel.exemplo.test";
export const CLIENT_ID = "pre-hospitalar-bff";
export const CLIENT_SECRET = "segredo-ficticio-para-testes";
export const URL_CALLBACK = `${ORIGEM_PUBLICA}/api/profissional/auth/callback`;
export const ENDPOINT_PAR = `${ISSUER}/protocol/openid-connect/ext/par/request`;
export const PREFIXO_REQUEST_URI = "urn:ietf:params:oauth:request_uri:";

export const CONFIGURACAO: ConfiguracaoProfissional = {
  issuer: ISSUER,
  origemPublica: ORIGEM_PUBLICA,
  urlCallback: URL_CALLBACK,
  clientId: CLIENT_ID,
  clientSecret: CLIENT_SECRET,
  acrMinimo: 2,
};

export const METADADOS: client.ServerMetadata = {
  issuer: ISSUER,
  authorization_endpoint: `${ISSUER}/protocol/openid-connect/auth`,
  token_endpoint: `${ISSUER}/protocol/openid-connect/token`,
  jwks_uri: `${ISSUER}/protocol/openid-connect/certs`,
  pushed_authorization_request_endpoint: ENDPOINT_PAR,
  response_types_supported: ["code"],
  code_challenge_methods_supported: ["S256"],
  id_token_signing_alg_values_supported: ["RS256"],
};

export type ParDeChaves = { privada: KeyObject; jwk: JsonWebKey & { kid: string } };

export function gerarParRs256(kid = "chave-ficticia"): ParDeChaves {
  const { privateKey, publicKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
  return {
    privada: privateKey,
    jwk: { ...publicKey.export({ format: "jwk" }), kid, alg: "RS256", use: "sig" },
  };
}

function base64url(valor: object | Buffer): string {
  const bytes = Buffer.isBuffer(valor) ? valor : Buffer.from(JSON.stringify(valor));
  return bytes.toString("base64url");
}

export function assinarIdToken(
  chaves: ParDeChaves,
  claims: Record<string, unknown>,
  cabecalho: Record<string, unknown> = {},
): string {
  const cabecalhoCodificado = base64url({ alg: "RS256", typ: "JWT", kid: chaves.jwk.kid, ...cabecalho });
  const corpo = base64url(claims);
  const assinatura = base64url(sign("sha256", Buffer.from(`${cabecalhoCodificado}.${corpo}`), chaves.privada));
  return `${cabecalhoCodificado}.${corpo}.${assinatura}`;
}

export type RequisicaoToken = {
  corpo: URLSearchParams;
  autorizacao: string | null;
  redirecionamento?: string;
};

export type OpcoesProvedorFalso = {
  chavesAssinatura?: ParDeChaves;
  chavesPublicadas?: ParDeChaves;
  cabecalhoIdToken?: Record<string, unknown>;
  claimsAdicionais?: Record<string, unknown> | ((nonce: string) => Record<string, unknown>);
  respostaToken?: (corpo: URLSearchParams, sinal: AbortSignal | undefined) => Response | Promise<Response>;
  retencaoToken?: () => Promise<void>;
  timeoutSegundos?: number;
  adulterarAssinatura?: boolean;
  idTokenFixo?: string;
  nonceEmitido?: (nonceEsperado: string) => string;
  semIdToken?: boolean;
  semRefreshToken?: boolean;
  camposToken?: Record<string, unknown>;
  respostaJwks?: () => Response | Promise<Response>;
  respostaPar?: (corpo: URLSearchParams, sinal: AbortSignal | undefined) => Response | Promise<Response>;
  parIndisponivel?: { valor: boolean };
  retencaoPar?: () => Promise<void>;
  authTime?: () => unknown;
};

export type ProvedorFalso = {
  provedor: ProvedorOidc;
  requisicoesToken: RequisicaoToken[];
  requisicoesPar: RequisicaoToken[];
  parametrosAutorizacao: (destino: URL) => URLSearchParams | undefined;
  urlsConsultadas: string[];
  nonceDaUltimaAutorizacao: { valor: string };
};

export function criarProvedorFalso(opcoes: OpcoesProvedorFalso = {}): ProvedorFalso {
  const chavesAssinatura = opcoes.chavesAssinatura ?? gerarParRs256();
  const chavesPublicadas = opcoes.chavesPublicadas ?? chavesAssinatura;
  const requisicoesToken: RequisicaoToken[] = [];
  const requisicoesPar: RequisicaoToken[] = [];
  const solicitacoesEnviadas = new Map<string, URLSearchParams>();
  const urlsConsultadas: string[] = [];
  const nonceDaUltimaAutorizacao = { valor: "" };

  const configuracao = new client.Configuration(
    METADADOS,
    CLIENT_ID,
    { id_token_signed_response_alg: "RS256" },
    client.ClientSecretBasic(CLIENT_SECRET),
  );
  client.enableNonRepudiationChecks(configuracao);
  if (opcoes.timeoutSegundos !== undefined) {
    configuracao.timeout = opcoes.timeoutSegundos;
  }

  configuracao[client.customFetch] = async (url, init) => {
    urlsConsultadas.push(url);
    if (url === METADADOS.jwks_uri) {
      if (opcoes.respostaJwks) {
        return opcoes.respostaJwks();
      }
      return new Response(JSON.stringify({ keys: [chavesPublicadas.jwk] }), {
        status: 200,
        headers: { "content-type": "application/json" },
      });
    }
    if (url === ENDPOINT_PAR) {
      const corpo = new URLSearchParams(String(init.body));
      requisicoesPar.push({
        corpo,
        autorizacao: new Headers(init.headers).get("authorization"),
        redirecionamento: init.redirect,
      });
      await opcoes.retencaoPar?.();
      if (opcoes.respostaPar) {
        return opcoes.respostaPar(corpo, init.signal ?? undefined);
      }
      if (opcoes.parIndisponivel?.valor) {
        return new Response(JSON.stringify({ error: "temporarily_unavailable" }), {
          status: 503,
          headers: { "content-type": "application/json" },
        });
      }
      const requestUri = `${PREFIXO_REQUEST_URI}${randomBytes(16).toString("hex")}`;
      solicitacoesEnviadas.set(requestUri, corpo);
      return new Response(JSON.stringify({ request_uri: requestUri, expires_in: 60 }), {
        status: 201,
        headers: { "content-type": "application/json", "cache-control": "no-store" },
      });
    }
    if (url === METADADOS.token_endpoint) {
      const corpo = new URLSearchParams(String(init.body));
      requisicoesToken.push({ corpo, autorizacao: new Headers(init.headers).get("authorization") });
      await opcoes.retencaoToken?.();
      if (opcoes.respostaToken) {
        return opcoes.respostaToken(corpo, init.signal ?? undefined);
      }
      const agora = Math.floor(Date.now() / 1000);
      const nonce = opcoes.nonceEmitido
        ? opcoes.nonceEmitido(nonceDaUltimaAutorizacao.valor)
        : nonceDaUltimaAutorizacao.valor;
      const adicionais =
        typeof opcoes.claimsAdicionais === "function" ? opcoes.claimsAdicionais(nonce) : (opcoes.claimsAdicionais ?? {});
      const authTime = opcoes.authTime?.();
      let idToken =
        opcoes.idTokenFixo ??
        assinarIdToken(chavesAssinatura, {
          iss: ISSUER,
          aud: CLIENT_ID,
          azp: CLIENT_ID,
          sub: "profissional-ficticio",
          iat: agora,
          exp: agora + 300,
          nonce,
          acr: "2",
          ...(authTime === undefined ? {} : { auth_time: authTime }),
          ...adicionais,
        }, opcoes.cabecalhoIdToken);
      if (opcoes.adulterarAssinatura) {
        const [cabecalho, corpoJwt, assinatura] = idToken.split(".");
        const invertida = Buffer.from(assinatura ?? "", "base64url");
        invertida[0] = (invertida[0] ?? 0) ^ 0xff;
        idToken = `${cabecalho}.${corpoJwt}.${invertida.toString("base64url")}`;
      }
      const resposta: Record<string, unknown> = {
        access_token: "access-token-ficticio-confidencial",
        token_type: "Bearer",
        expires_in: 300,
      };
      if (!opcoes.semRefreshToken) {
        resposta.refresh_token = "refresh-token-ficticio-confidencial";
      }
      if (!opcoes.semIdToken) {
        resposta.id_token = idToken;
      }
      Object.assign(resposta, opcoes.camposToken);
      return new Response(JSON.stringify(resposta), {
        status: 200,
        headers: { "content-type": "application/json", "cache-control": "no-store" },
      });
    }
    return new Response("not found", { status: 404 });
  };

  return {
    provedor: {
      obterConfiguracao: async () => configuracao,
    },
    requisicoesToken,
    requisicoesPar,
    parametrosAutorizacao: (destino) => {
      const requestUri = destino.searchParams.get("request_uri");
      return requestUri === null ? undefined : solicitacoesEnviadas.get(requestUri);
    },
    urlsConsultadas,
    nonceDaUltimaAutorizacao,
  };
}
