import { generateKeyPairSync, sign, type KeyObject } from "node:crypto";

import * as client from "openid-client";
import { afterEach, describe, expect, it, vi } from "vitest";

import type { ConfiguracaoProfissional } from "../src/lib/autenticacao/configuracao";
import {
  ALGORITMO_ID_TOKEN,
  ProvedorOidcIndisponivelError,
  criarProvedorOidc,
  type DescobrirProvedor,
} from "../src/lib/autenticacao/oidc";

const SEGREDO = "segredo-ficticio-para-testes";
const ISSUER = "https://identidade.exemplo.test/realms/pre-hospitalar";

const CONFIGURACAO: ConfiguracaoProfissional = {
  issuer: ISSUER,
  origemPublica: "https://painel.exemplo.test",
  urlCallback: "https://painel.exemplo.test/api/profissional/auth/callback",
  clientId: "pre-hospitalar-bff",
  clientSecret: SEGREDO,
  acrMinimo: 2,
};

const METADADOS_VALIDOS: client.ServerMetadata = {
  issuer: ISSUER,
  authorization_endpoint: `${ISSUER}/protocol/openid-connect/auth`,
  token_endpoint: `${ISSUER}/protocol/openid-connect/token`,
  jwks_uri: `${ISSUER}/protocol/openid-connect/certs`,
  pushed_authorization_request_endpoint: `${ISSUER}/protocol/openid-connect/ext/par/request`,
  response_types_supported: ["code", "none", "id_token"],
  code_challenge_methods_supported: ["plain", "S256"],
  id_token_signing_alg_values_supported: ["PS256", "RS256", "ES256"],
};

function descobridorFalso(metadados: client.ServerMetadata = METADADOS_VALIDOS) {
  const chamadas: Parameters<DescobrirProvedor>[] = [];
  const descobrir: DescobrirProvedor = async (servidor, clientId, metadata, autenticacao, opcoes) => {
    chamadas.push([servidor, clientId, metadata, autenticacao, opcoes]);
    return new client.Configuration(
      metadados,
      clientId,
      typeof metadata === "object" ? metadata : undefined,
      autenticacao,
    );
  };
  return { descobrir, chamadas };
}

async function falhaDe(promessa: Promise<unknown>): Promise<Error> {
  try {
    await promessa;
  } catch (erro) {
    return erro as Error;
  }
  throw new Error("A operação deveria ter falhado.");
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe("integração inicial OIDC", () => {
  it("não realiza nenhuma requisição durante a importação dos módulos nem ao criar o provedor", async () => {
    vi.resetModules();
    const fetchEspiao = vi.spyOn(globalThis, "fetch");

    const configuracaoImportada = await import("../src/lib/autenticacao/configuracao");
    const oidcImportado = await import("../src/lib/autenticacao/oidc");

    expect(fetchEspiao).not.toHaveBeenCalled();

    const { descobrir, chamadas } = descobridorFalso();
    oidcImportado.criarProvedorOidc(CONFIGURACAO, { descobrir });

    expect(configuracaoImportada.CAMINHO_CALLBACK).toBe("/api/profissional/auth/callback");
    expect(chamadas).toHaveLength(0);
    expect(fetchEspiao).not.toHaveBeenCalled();
  });

  it("executa a descoberta somente quando a configuração é solicitada, com o issuer e o client configurados", async () => {
    const { descobrir, chamadas } = descobridorFalso();
    const provedor = criarProvedorOidc(CONFIGURACAO, { descobrir });

    const configuracao = await provedor.obterConfiguracao();

    expect(chamadas).toHaveLength(1);
    expect(chamadas[0]?.[0]).toEqual(new URL(ISSUER));
    expect(chamadas[0]?.[1]).toBe("pre-hospitalar-bff");
    expect(configuracao.serverMetadata().issuer).toBe(ISSUER);
  });

  it("restringe o algoritmo do ID token a RS256", async () => {
    const { descobrir, chamadas } = descobridorFalso();
    const provedor = criarProvedorOidc(CONFIGURACAO, { descobrir });

    const configuracao = await provedor.obterConfiguracao();

    expect(ALGORITMO_ID_TOKEN).toBe("RS256");
    expect(chamadas[0]?.[2]).toMatchObject({ id_token_signed_response_alg: "RS256" });
    expect(configuracao.clientMetadata().id_token_signed_response_alg).toBe("RS256");
  });

  it("autentica o client com client_secret_basic sem expor o segredo no corpo", async () => {
    const { descobrir, chamadas } = descobridorFalso();
    await criarProvedorOidc(CONFIGURACAO, { descobrir }).obterConfiguracao();

    const headers = new Headers();
    const corpo = new URLSearchParams();
    chamadas[0]?.[3]?.(METADADOS_VALIDOS, { client_id: "pre-hospitalar-bff" }, corpo, headers);

    const autorizacao = headers.get("authorization") ?? "";
    expect(autorizacao).toMatch(/^Basic /);
    const [usuario, senha] = Buffer.from(autorizacao.slice("Basic ".length), "base64")
      .toString("utf8")
      .split(":")
      .map(decodeURIComponent);
    expect(usuario).toBe("pre-hospitalar-bff");
    expect(senha).toBe(SEGREDO);
    expect(corpo.toString()).not.toContain(SEGREDO);
  });

  it("reutiliza a configuração descoberta, inclusive em chamadas concorrentes", async () => {
    const { descobrir, chamadas } = descobridorFalso();
    const provedor = criarProvedorOidc(CONFIGURACAO, { descobrir });

    const [a, b, c] = await Promise.all([
      provedor.obterConfiguracao(),
      provedor.obterConfiguracao(),
      provedor.obterConfiguracao(),
    ]);
    const d = await provedor.obterConfiguracao();

    expect(chamadas).toHaveLength(1);
    expect(new Set([a, b, c, d]).size).toBe(1);
  });

  it("falha com mensagem sanitizada e tenta novamente na chamada seguinte", async () => {
    let tentativas = 0;
    const { descobrir: bemSucedido } = descobridorFalso();
    const descobrir: DescobrirProvedor = (...argumentos) => {
      tentativas += 1;
      if (tentativas === 1) {
        return Promise.reject(new Error(`falha de rede com ${SEGREDO} em ${ISSUER}`));
      }
      return bemSucedido(...argumentos);
    };
    const provedor = criarProvedorOidc(CONFIGURACAO, { descobrir });

    const erro = await falhaDe(provedor.obterConfiguracao());

    expect(erro).toBeInstanceOf(ProvedorOidcIndisponivelError);
    expect(erro.message).toBe("O provedor de identidade está indisponível ou é incompatível com a configuração.");
    expect(`${erro.message}${erro.stack}`).not.toContain(SEGREDO);
    expect(`${erro.message}${erro.stack}`).not.toContain("exemplo.test");
    expect(erro.cause).toBeUndefined();

    await expect(provedor.obterConfiguracao()).resolves.toBeDefined();
    expect(tentativas).toBe(2);
  });

  it.each([
    ["sem PKCE S256", { code_challenge_methods_supported: ["plain"] }],
    ["sem anúncio de PKCE", { code_challenge_methods_supported: undefined }],
    ["sem RS256", { id_token_signing_alg_values_supported: ["PS256", "ES256"] }],
    ["sem anúncio de algoritmos", { id_token_signing_alg_values_supported: undefined }],
    ["sem response_type code", { response_types_supported: ["id_token"] }],
    ["sem jwks_uri", { jwks_uri: undefined }],
    ["com endpoint de autorização em HTTP", { authorization_endpoint: "http://identidade.exemplo.test/auth" }],
    ["com endpoint de token em HTTP", { token_endpoint: "http://identidade.exemplo.test/token" }],
    ["com jwks_uri em HTTP", { jwks_uri: "http://identidade.exemplo.test/certs" }],
    ["sem endpoint PAR", { pushed_authorization_request_endpoint: undefined }],
    ["com endpoint PAR vazio", { pushed_authorization_request_endpoint: "" }],
    ["com endpoint PAR malformado", { pushed_authorization_request_endpoint: "nao e uma url" }],
    [
      "com endpoint PAR em HTTP",
      { pushed_authorization_request_endpoint: "http://identidade.exemplo.test/realms/pre-hospitalar/protocol/openid-connect/ext/par/request" },
    ],
    [
      "com endpoint PAR em outro host",
      { pushed_authorization_request_endpoint: "https://outro.exemplo.test/realms/pre-hospitalar/protocol/openid-connect/ext/par/request" },
    ],
    [
      "com endpoint PAR em outro realm",
      { pushed_authorization_request_endpoint: "https://identidade.exemplo.test/realms/outro/protocol/openid-connect/ext/par/request" },
    ],
    [
      "com endpoint PAR em realm de prefixo semelhante",
      { pushed_authorization_request_endpoint: `${ISSUER}-falso/protocol/openid-connect/ext/par/request` },
    ],
    [
      "com endpoint PAR que sai do issuer por segmentos relativos",
      { pushed_authorization_request_endpoint: `${ISSUER}/../outro/protocol/openid-connect/ext/par/request` },
    ],
    [
      "com endpoint PAR com credenciais embutidas",
      { pushed_authorization_request_endpoint: `https://usuario@identidade.exemplo.test/realms/pre-hospitalar/par` },
    ],
  ])("rejeita provedor %s", async (_descricao, alteracoes) => {
    const { descobrir } = descobridorFalso({ ...METADADOS_VALIDOS, ...alteracoes } as client.ServerMetadata);
    const provedor = criarProvedorOidc(CONFIGURACAO, { descobrir });

    const erro = await falhaDe(provedor.obterConfiguracao());

    expect(erro).toBeInstanceOf(ProvedorOidcIndisponivelError);
  });

  it.each([
    ["em outra rota sob o issuer", `${ISSUER}/protocol/openid-connect/token`],
    ["em rota mais curta sob o issuer", `${ISSUER}/protocol/openid-connect/ext/par`],
    ["em rota mais longa sob o issuer", `${ISSUER}/protocol/openid-connect/ext/par/request/extra`],
    ["com barra final", `${ISSUER}/protocol/openid-connect/ext/par/request/`],
    ["com rota em maiúsculas", `${ISSUER}/PROTOCOL/openid-connect/ext/par/request`],
    ["com query", `${ISSUER}/protocol/openid-connect/ext/par/request?destino=outro`],
    ["com query vazia", `${ISSUER}/protocol/openid-connect/ext/par/request?`],
    ["com fragmento", `${ISSUER}/protocol/openid-connect/ext/par/request#fragmento`],
    ["com separador codificado", `${ISSUER}/protocol%2Fopenid-connect/ext/par/request`],
    ["com segmento relativo normalizável", `${ISSUER}/protocol/./openid-connect/ext/par/request`],
    ["com segmento relativo que retorna ao issuer", `${ISSUER}/outro/../protocol/openid-connect/ext/par/request`],
    [
      "com credenciais embutidas na rota canônica",
      "https://usuario:senha@identidade.exemplo.test/realms/pre-hospitalar/protocol/openid-connect/ext/par/request",
    ],
    [
      "em porta divergente",
      "https://identidade.exemplo.test:8443/realms/pre-hospitalar/protocol/openid-connect/ext/par/request",
    ],
    [
      "em HTTP na rota canônica",
      "http://identidade.exemplo.test/realms/pre-hospitalar/protocol/openid-connect/ext/par/request",
    ],
  ])("rejeita endpoint PAR %s", async (_descricao, endpoint) => {
    const { descobrir } = descobridorFalso({ ...METADADOS_VALIDOS, pushed_authorization_request_endpoint: endpoint });
    const provedor = criarProvedorOidc(CONFIGURACAO, { descobrir });

    const erro = await falhaDe(provedor.obterConfiguracao());

    expect(erro).toBeInstanceOf(ProvedorOidcIndisponivelError);
  });

  it.each([
    ["na porta padrão", "https://identidade.exemplo.test/realms/pre-hospitalar"],
    ["em porta explícita", "https://identidade.exemplo.test:8443/realms/pre-hospitalar"],
    ["com caminho-base", "https://idp.exemplo.test/auth/realms/pre-hospitalar"],
    ["em outra origem com porta e caminho-base", "https://kc.exemplo.test:28743/base/realms/pre-hospitalar"],
  ])("aceita endpoint PAR canônico de issuer %s", async (_descricao, issuer) => {
    const { descobrir } = descobridorFalso({
      ...METADADOS_VALIDOS,
      issuer,
      authorization_endpoint: `${issuer}/protocol/openid-connect/auth`,
      token_endpoint: `${issuer}/protocol/openid-connect/token`,
      jwks_uri: `${issuer}/protocol/openid-connect/certs`,
      pushed_authorization_request_endpoint: `${issuer}/protocol/openid-connect/ext/par/request`,
    });
    const provedor = criarProvedorOidc({ ...CONFIGURACAO, issuer }, { descobrir });

    const configuracao = await provedor.obterConfiguracao();

    expect(configuracao.serverMetadata().pushed_authorization_request_endpoint).toBe(
      `${issuer}/protocol/openid-connect/ext/par/request`,
    );
  });

  it.each([
    ["com metadados incompatíveis", { code_challenge_methods_supported: ["plain"] }],
    ["com issuer divergente", { issuer: "https://outro-emissor.exemplo.test/realms/pre-hospitalar" }],
  ])("não reutiliza uma configuração rejeitada %s", async (_descricao, alteracoes) => {
    const { descobrir, chamadas } = descobridorFalso({ ...METADADOS_VALIDOS, ...alteracoes });
    const provedor = criarProvedorOidc(CONFIGURACAO, { descobrir });

    await falhaDe(provedor.obterConfiguracao());
    await falhaDe(provedor.obterConfiguracao());

    expect(chamadas).toHaveLength(2);
  });
});

describe("resposta do endpoint PAR obtida pelo fetch padrão", () => {
  const ENDPOINT_PAR = `${ISSUER}/protocol/openid-connect/ext/par/request`;
  const PARAMETROS = {
    redirect_uri: CONFIGURACAO.urlCallback,
    scope: "openid",
    code_challenge: "a".repeat(43),
    code_challenge_method: "S256",
  };

  function respostaPar(corpo: unknown): Response {
    return new Response(JSON.stringify(corpo), { status: 201, headers: { "content-type": "application/json" } });
  }

  it("aceita validade inteira positiva e usa redirecionamento manual", async () => {
    const fetchEspiao = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValue(respostaPar({ request_uri: "urn:ietf:params:oauth:request_uri:valido", expires_in: 60 }));
    const { descobrir } = descobridorFalso();
    const configuracao = await criarProvedorOidc(CONFIGURACAO, { descobrir }).obterConfiguracao();

    const destino = await client.buildAuthorizationUrlWithPAR(configuracao, PARAMETROS);

    expect(destino.searchParams.get("request_uri")).toBe("urn:ietf:params:oauth:request_uri:valido");
    expect(fetchEspiao).toHaveBeenCalledTimes(1);
    expect(fetchEspiao.mock.calls[0]?.[0]).toBe(ENDPOINT_PAR);
    expect(fetchEspiao.mock.calls[0]?.[1]).toMatchObject({ redirect: "manual", method: "POST" });
  });

  it.each([
    ["zero", 0],
    ["texto numérico", "60"],
    ["fracionário", 0.5],
  ])("rejeita validade %s sem expor a resposta", async (_descricao, validade) => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      respostaPar({ request_uri: "urn:ietf:params:oauth:request_uri:sem-validade", expires_in: validade }),
    );
    const { descobrir } = descobridorFalso();
    const configuracao = await criarProvedorOidc(CONFIGURACAO, { descobrir }).obterConfiguracao();

    const erro = await falhaDe(client.buildAuthorizationUrlWithPAR(configuracao, PARAMETROS));

    expect(`${erro.message}${erro.stack}`).not.toContain("sem-validade");
  });
});

function descobridorReal(metadados: Record<string, unknown>) {
  const urlsConsultadas: string[] = [];
  const descobrir: DescobrirProvedor = (servidor, clientId, metadata, autenticacao, opcoes) =>
    client.discovery(servidor, clientId, metadata, autenticacao, {
      ...opcoes,
      [client.customFetch]: async (url) => {
        urlsConsultadas.push(url);
        return Response.json(metadados);
      },
    });
  return { descobrir, urlsConsultadas };
}

describe("validação estrita do issuer após a descoberta", () => {
  const URL_WELL_KNOWN = `${ISSUER}/.well-known/openid-configuration`;

  it("aceita metadados cujo issuer é exatamente o configurado", async () => {
    const { descobrir } = descobridorFalso();

    const configuracao = await criarProvedorOidc(CONFIGURACAO, { descobrir }).obterConfiguracao();

    expect(configuracao.serverMetadata().issuer).toBe(ISSUER);
  });

  it.each([
    ["outro host", "https://outro-emissor.exemplo.test/realms/pre-hospitalar"],
    ["outro realm", "https://identidade.exemplo.test/realms/outro"],
    ["barra final adicional", `${ISSUER}/`],
    ["caixa diferente", ISSUER.toUpperCase()],
  ])("rejeita issuer divergente em discovery normal: %s", async (_descricao, issuerDivergente) => {
    const { descobrir } = descobridorFalso({ ...METADADOS_VALIDOS, issuer: issuerDivergente });

    const erro = await falhaDe(criarProvedorOidc(CONFIGURACAO, { descobrir }).obterConfiguracao());

    expect(erro).toBeInstanceOf(ProvedorOidcIndisponivelError);
    expect(erro.message).toBe("O provedor de identidade está indisponível ou é incompatível com a configuração.");
    expect(erro.cause).toBeUndefined();
  });

  it("rejeita metadados sem issuer", async () => {
    const { descobrir } = descobridorFalso({ ...METADADOS_VALIDOS, issuer: undefined } as unknown as client.ServerMetadata);

    const erro = await falhaDe(criarProvedorOidc(CONFIGURACAO, { descobrir }).obterConfiguracao());

    expect(erro).toBeInstanceOf(ProvedorOidcIndisponivelError);
  });

  it("aceita a descoberta real quando o issuer retornado é o configurado", async () => {
    const { descobrir, urlsConsultadas } = descobridorReal(METADADOS_VALIDOS);

    const configuracao = await criarProvedorOidc(CONFIGURACAO, { descobrir }).obterConfiguracao();

    expect(urlsConsultadas).toEqual([`${ISSUER}/.well-known/openid-configuration`]);
    expect(configuracao.serverMetadata().issuer).toBe(ISSUER);
  });

  it("rejeita issuer divergente quando a descoberta real recebe uma URL /.well-known/ direta", async () => {
    const { descobrir, urlsConsultadas } = descobridorReal(METADADOS_VALIDOS);
    const configuracaoWellKnown: ConfiguracaoProfissional = { ...CONFIGURACAO, issuer: URL_WELL_KNOWN };

    const erro = await falhaDe(criarProvedorOidc(configuracaoWellKnown, { descobrir }).obterConfiguracao());

    expect(urlsConsultadas).toEqual([URL_WELL_KNOWN]);
    expect(erro).toBeInstanceOf(ProvedorOidcIndisponivelError);
    expect(erro.cause).toBeUndefined();
  });

  it("não reutiliza o resultado rejeitado da variante /.well-known/", async () => {
    const { descobrir, urlsConsultadas } = descobridorReal(METADADOS_VALIDOS);
    const provedor = criarProvedorOidc({ ...CONFIGURACAO, issuer: URL_WELL_KNOWN }, { descobrir });

    await falhaDe(provedor.obterConfiguracao());
    await falhaDe(provedor.obterConfiguracao());

    expect(urlsConsultadas).toHaveLength(2);
  });
});

type ParDeChaves = { privada: KeyObject; jwk: JsonWebKey & { kid: string } };

function gerarParRs256(): ParDeChaves {
  const { privateKey, publicKey } = generateKeyPairSync("rsa", { modulusLength: 2048 });
  return { privada: privateKey, jwk: { ...publicKey.export({ format: "jwk" }), kid: "chave-ficticia", alg: "RS256", use: "sig" } };
}

function base64url(valor: object | Buffer): string {
  const bytes = Buffer.isBuffer(valor) ? valor : Buffer.from(JSON.stringify(valor));
  return bytes.toString("base64url");
}

function idTokenAssinado(privada: KeyObject, claims: Record<string, unknown>) {
  const cabecalho = base64url({ alg: "RS256", typ: "JWT", kid: "chave-ficticia" });
  const corpo = base64url(claims);
  const assinatura = base64url(sign("sha256", Buffer.from(`${cabecalho}.${corpo}`), privada));
  return { cabecalho, corpo, assinatura };
}

describe("verificação criptográfica da assinatura do ID token", () => {
  const STATE = "state-ficticio";
  const NONCE = "nonce-ficticio";
  const VERIFICADOR = "verificador-ficticio-com-entropia-suficiente-para-o-teste";
  const CALLBACK_RECEBIDO = new URL(`${CONFIGURACAO.urlCallback}?code=codigo-ficticio&state=${STATE}`);

  function claimsValidas() {
    const agora = Math.floor(Date.now() / 1000);
    return { iss: ISSUER, sub: "usuario-ficticio", aud: CONFIGURACAO.clientId, exp: agora + 300, iat: agora, nonce: NONCE };
  }

  async function trocarCodigo(idToken: string, jwk: ParDeChaves["jwk"]) {
    const { descobrir } = descobridorFalso();
    const configuracao = await criarProvedorOidc(CONFIGURACAO, { descobrir }).obterConfiguracao();
    const urlsConsultadas: string[] = [];
    configuracao[client.customFetch] = async (url) => {
      urlsConsultadas.push(url);
      if (url === METADADOS_VALIDOS.token_endpoint) {
        return Response.json({ access_token: "access-token-ficticio", token_type: "Bearer", expires_in: 300, id_token: idToken });
      }
      if (url === METADADOS_VALIDOS.jwks_uri) {
        return Response.json({ keys: [jwk] });
      }
      return new Response(null, { status: 404 });
    };
    const resultado = await client.authorizationCodeGrant(configuracao, CALLBACK_RECEBIDO, {
      pkceCodeVerifier: VERIFICADOR,
      expectedState: STATE,
      expectedNonce: NONCE,
      idTokenExpected: true,
    });
    return { resultado, urlsConsultadas };
  }

  it("aceita ID token RS256 com assinatura válida, consultando o jwks_uri do issuer", async () => {
    const { privada, jwk } = gerarParRs256();
    const { cabecalho, corpo, assinatura } = idTokenAssinado(privada, claimsValidas());

    const { resultado, urlsConsultadas } = await trocarCodigo(`${cabecalho}.${corpo}.${assinatura}`, jwk);

    expect(resultado.claims()?.sub).toBe("usuario-ficticio");
    expect(urlsConsultadas).toContain(METADADOS_VALIDOS.jwks_uri);
  });

  it("rejeita ID token cujo conteúdo foi adulterado após a assinatura", async () => {
    const { privada, jwk } = gerarParRs256();
    const original = idTokenAssinado(privada, claimsValidas());
    const corpoAdulterado = base64url({ ...claimsValidas(), sub: "usuario-adulterado" });

    await expect(trocarCodigo(`${original.cabecalho}.${corpoAdulterado}.${original.assinatura}`, jwk)).rejects.toBeInstanceOf(
      client.ClientError,
    );
  });

  it("rejeita ID token assinado por uma chave que não pertence ao issuer", async () => {
    const legitima = gerarParRs256();
    const intrusa = gerarParRs256();
    const { cabecalho, corpo, assinatura } = idTokenAssinado(intrusa.privada, claimsValidas());

    await expect(trocarCodigo(`${cabecalho}.${corpo}.${assinatura}`, legitima.jwk)).rejects.toBeInstanceOf(client.ClientError);
  });
});
