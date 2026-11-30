import { execFileSync } from "node:child_process";
import { createHash, randomBytes } from "node:crypto";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import type { IncomingMessage, ServerResponse } from "node:http";
import { createServer } from "node:https";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";

import { assinarIdToken, gerarParRs256 } from "../../helpers/provedor-oidc-falso";

export const CLIENT_ID = "pre-hospitalar-bff";
export const CLIENT_SECRET = "segredo-ficticio-somente-para-testes-http";
export const ASSUNTO = "profissional-sintetico-http";

const CAMINHO_REALM = "/realms/pre-hospitalar-teste";
const VALIDADE_ACCESS_TOKEN_SEGUNDOS = 20;
const VALIDADE_REFRESH_TOKEN_SEGUNDOS = 1800;

const PREFIXO_REQUEST_URI = "urn:ietf:params:oauth:request_uri:";
const VALIDADE_REQUEST_URI_SEGUNDOS = 60;

type AutorizacaoPendente = { nonce: string; desafio: string; redirectUri: string; authTime: number };

type Retencao = { promessa: Promise<void>; liberar: () => void };

type RetencaoSinalizada = Retencao & { sinalizar: () => void };

export type ProvedorOidcHttps = {
  issuer: string;
  caminhoCertificado: string;
  accessTokensEmitidos: string[];
  refreshTokensEmitidos: string[];
  renovacoesRecebidas: string[];
  reutilizacoesRejeitadas: string[];
  solicitacoesPar: URLSearchParams[];
  parametrosAutorizacao: (autorizacao: URL) => URLSearchParams;
  emitirCodigo: (autorizacao: URL) => string;
  falharPar: (status: number | undefined) => void;
  reterRenovacoes: () => { liberar: () => void };
  reterConcessoesPorCodigo: () => { alcancada: Promise<void>; liberar: () => void };
  definirPapeisAccessToken: (papeis: readonly string[] | undefined) => void;
  aguardarRenovacoes: (quantidade: number) => Promise<void>;
  encerrar: () => Promise<void>;
};

function gerarCertificado(diretorio: string): { chave: string; certificado: string } {
  const chave = join(diretorio, "chave.pem");
  const certificado = join(diretorio, "certificado.pem");
  execFileSync(
    "openssl",
    [
      "req",
      "-x509",
      "-newkey",
      "rsa:2048",
      "-nodes",
      "-days",
      "1",
      "-subj",
      "/CN=127.0.0.1",
      "-addext",
      "subjectAltName=IP:127.0.0.1",
      "-keyout",
      chave,
      "-out",
      certificado,
    ],
    { stdio: "ignore" },
  );
  return { chave, certificado };
}

function lerCorpo(requisicao: IncomingMessage): Promise<string> {
  return new Promise((resolver, rejeitar) => {
    const pedacos: Buffer[] = [];
    requisicao.on("data", (pedaco: Buffer) => pedacos.push(pedaco));
    requisicao.on("end", () => resolver(Buffer.concat(pedacos).toString("utf8")));
    requisicao.on("error", rejeitar);
  });
}

function responderJson(resposta: ServerResponse, status: number, corpo: unknown): void {
  resposta.writeHead(status, { "Content-Type": "application/json", "Cache-Control": "no-store" });
  resposta.end(JSON.stringify(corpo));
}

function decodificarFormulario(valor: string): string {
  return decodeURIComponent(valor.replaceAll("+", " "));
}

function clienteAutenticado(cabecalho: string | undefined): boolean {
  if (cabecalho === undefined || !cabecalho.startsWith("Basic ")) {
    return false;
  }
  const [id, segredo, ...excedente] = Buffer.from(cabecalho.slice("Basic ".length), "base64").toString("utf8").split(":");
  return (
    excedente.length === 0 &&
    id !== undefined &&
    segredo !== undefined &&
    decodificarFormulario(id) === CLIENT_ID &&
    decodificarFormulario(segredo) === CLIENT_SECRET
  );
}

function aleatorio(): string {
  return randomBytes(16).toString("hex");
}

export async function iniciarProvedorOidcHttps(): Promise<ProvedorOidcHttps> {
  const diretorio = mkdtempSync(join(tmpdir(), "aph-oidc-http-"));
  const arquivos = gerarCertificado(diretorio);
  const chaves = gerarParRs256("chave-sintetica-http");
  const autorizacoes = new Map<string, AutorizacaoPendente>();
  const solicitacoesEnviadas = new Map<string, URLSearchParams>();
  const solicitacoesPar: URLSearchParams[] = [];
  let statusFalhaPar: number | undefined;
  const refreshTokensValidos = new Set<string>();
  const accessTokensEmitidos: string[] = [];
  const refreshTokensEmitidos: string[] = [];
  const renovacoesRecebidas: string[] = [];
  const reutilizacoesRejeitadas: string[] = [];
  const aguardando: { quantidade: number; resolver: () => void }[] = [];
  let retencao: Retencao | undefined;
  let retencaoCodigo: RetencaoSinalizada | undefined;
  let papeisAccessToken: readonly string[] | undefined;
  let issuer = "";

  function emitirParDeTokens(): { access_token: string; refresh_token: string } {
    const sequencia = accessTokensEmitidos.length + 1;
    const accessToken =
      papeisAccessToken === undefined
        ? `access-token-sintetico-http-${sequencia}-${aleatorio()}`
        : assinarIdToken(chaves, {
            iss: issuer,
            sub: ASSUNTO,
            azp: CLIENT_ID,
            typ: "Bearer",
            jti: `${sequencia}-${aleatorio()}`,
            resource_access: { "pre-hospitalar-api": { roles: [...papeisAccessToken] } },
          });
    const refreshToken = `refresh-token-sintetico-http-${sequencia}-${aleatorio()}`;
    accessTokensEmitidos.push(accessToken);
    refreshTokensEmitidos.push(refreshToken);
    refreshTokensValidos.add(refreshToken);
    return { access_token: accessToken, refresh_token: refreshToken };
  }

  function parametrosEnviados(autorizacao: URL): URLSearchParams {
    const requestUri = autorizacao.searchParams.get("request_uri") ?? "";
    const parametros = solicitacoesEnviadas.get(requestUri);
    if (
      `${autorizacao.origin}${autorizacao.pathname}` !== `${issuer}/protocol/openid-connect/auth` ||
      autorizacao.searchParams.get("client_id") !== CLIENT_ID ||
      parametros === undefined ||
      parametros.get("client_id") !== CLIENT_ID
    ) {
      throw new Error("Requisição de autorização sem PAR válido.");
    }
    return parametros;
  }

  function notificarRenovacoes(): void {
    for (const espera of aguardando.splice(0)) {
      if (renovacoesRecebidas.length >= espera.quantidade) {
        espera.resolver();
      } else {
        aguardando.push(espera);
      }
    }
  }

  async function concederPorCodigo(parametros: URLSearchParams, resposta: ServerResponse): Promise<void> {
    const autorizacao = autorizacoes.get(parametros.get("code") ?? "");
    autorizacoes.delete(parametros.get("code") ?? "");
    const retida = retencaoCodigo;
    if (retida !== undefined) {
      retida.sinalizar();
      await retida.promessa;
    }
    const verificador = parametros.get("code_verifier") ?? "";
    const desafio = createHash("sha256").update(verificador, "ascii").digest("base64url");
    if (autorizacao === undefined || autorizacao.desafio !== desafio || autorizacao.redirectUri !== parametros.get("redirect_uri")) {
      responderJson(resposta, 400, { error: "invalid_grant" });
      return;
    }
    const agora = Math.floor(Date.now() / 1000);
    responderJson(resposta, 200, {
      ...emitirParDeTokens(),
      token_type: "Bearer",
      expires_in: VALIDADE_ACCESS_TOKEN_SEGUNDOS,
      refresh_expires_in: VALIDADE_REFRESH_TOKEN_SEGUNDOS,
      id_token: assinarIdToken(chaves, {
        iss: issuer,
        aud: CLIENT_ID,
        azp: CLIENT_ID,
        sub: ASSUNTO,
        iat: agora,
        exp: agora + 300,
        nonce: autorizacao.nonce,
        acr: "2",
        auth_time: autorizacao.authTime,
      }),
    });
  }

  async function renovar(parametros: URLSearchParams, resposta: ServerResponse): Promise<void> {
    const refreshToken = parametros.get("refresh_token") ?? "";
    renovacoesRecebidas.push(refreshToken);
    notificarRenovacoes();
    const valido = refreshTokensValidos.delete(refreshToken);
    await retencao?.promessa;
    if (!valido) {
      reutilizacoesRejeitadas.push(refreshToken);
      responderJson(resposta, 400, { error: "invalid_grant" });
      return;
    }
    responderJson(resposta, 200, {
      ...emitirParDeTokens(),
      token_type: "Bearer",
      expires_in: VALIDADE_ACCESS_TOKEN_SEGUNDOS,
      refresh_expires_in: VALIDADE_REFRESH_TOKEN_SEGUNDOS,
    });
  }

  async function atender(requisicao: IncomingMessage, resposta: ServerResponse): Promise<void> {
    const caminho = new URL(requisicao.url ?? "/", issuer).pathname;
    if (requisicao.method === "GET" && caminho === `${CAMINHO_REALM}/.well-known/openid-configuration`) {
      responderJson(resposta, 200, {
        issuer,
        authorization_endpoint: `${issuer}/protocol/openid-connect/auth`,
        token_endpoint: `${issuer}/protocol/openid-connect/token`,
        jwks_uri: `${issuer}/protocol/openid-connect/certs`,
        pushed_authorization_request_endpoint: `${issuer}/protocol/openid-connect/ext/par/request`,
        response_types_supported: ["code"],
        code_challenge_methods_supported: ["S256"],
        id_token_signing_alg_values_supported: ["RS256"],
        token_endpoint_auth_methods_supported: ["client_secret_basic"],
      });
      return;
    }
    if (requisicao.method === "GET" && caminho === `${CAMINHO_REALM}/protocol/openid-connect/certs`) {
      responderJson(resposta, 200, { keys: [chaves.jwk] });
      return;
    }
    if (requisicao.method === "POST" && caminho === `${CAMINHO_REALM}/protocol/openid-connect/ext/par/request`) {
      const parametros = new URLSearchParams(await lerCorpo(requisicao));
      solicitacoesPar.push(parametros);
      if (!clienteAutenticado(requisicao.headers.authorization)) {
        responderJson(resposta, 401, { error: "invalid_client" });
        return;
      }
      if (statusFalhaPar !== undefined) {
        responderJson(resposta, statusFalhaPar, { error: "server_error" });
        return;
      }
      const requestUri = `${PREFIXO_REQUEST_URI}${aleatorio()}`;
      solicitacoesEnviadas.set(requestUri, parametros);
      responderJson(resposta, 201, { request_uri: requestUri, expires_in: VALIDADE_REQUEST_URI_SEGUNDOS });
      return;
    }
    if (requisicao.method === "POST" && caminho === `${CAMINHO_REALM}/protocol/openid-connect/token`) {
      const parametros = new URLSearchParams(await lerCorpo(requisicao));
      if (!clienteAutenticado(requisicao.headers.authorization)) {
        responderJson(resposta, 401, { error: "invalid_client" });
        return;
      }
      if (parametros.get("grant_type") === "authorization_code") {
        await concederPorCodigo(parametros, resposta);
        return;
      }
      if (parametros.get("grant_type") === "refresh_token") {
        await renovar(parametros, resposta);
        return;
      }
      responderJson(resposta, 400, { error: "unsupported_grant_type" });
      return;
    }
    resposta.writeHead(404);
    resposta.end();
  }

  const servidor = createServer(
    { key: readFileSync(arquivos.chave), cert: readFileSync(arquivos.certificado) },
    (requisicao, resposta) => {
      atender(requisicao, resposta).catch(() => {
        resposta.writeHead(500);
        resposta.end();
      });
    },
  );
  await new Promise<void>((resolver) => servidor.listen(0, "127.0.0.1", resolver));
  issuer = `https://127.0.0.1:${(servidor.address() as AddressInfo).port}${CAMINHO_REALM}`;

  return {
    issuer,
    caminhoCertificado: arquivos.certificado,
    accessTokensEmitidos,
    refreshTokensEmitidos,
    renovacoesRecebidas,
    reutilizacoesRejeitadas,
    solicitacoesPar,
    parametrosAutorizacao: parametrosEnviados,
    emitirCodigo(autorizacao) {
      const parametros = parametrosEnviados(autorizacao);
      solicitacoesEnviadas.delete(autorizacao.searchParams.get("request_uri") ?? "");
      if (
        parametros.get("response_type") !== "code" ||
        parametros.get("code_challenge_method") !== "S256" ||
        parametros.get("acr_values") !== "2" ||
        parametros.get("prompt") !== "login" ||
        parametros.get("max_age") !== "0"
      ) {
        throw new Error("Requisição de autorização fora do contrato esperado.");
      }
      const codigo = aleatorio();
      autorizacoes.set(codigo, {
        nonce: parametros.get("nonce") ?? "",
        desafio: parametros.get("code_challenge") ?? "",
        redirectUri: parametros.get("redirect_uri") ?? "",
        authTime: Math.floor(Date.now() / 1000),
      });
      return codigo;
    },
    falharPar(status) {
      statusFalhaPar = status;
    },
    reterRenovacoes() {
      let liberar!: () => void;
      const promessa = new Promise<void>((resolver) => {
        liberar = resolver;
      });
      const atual: Retencao = { promessa, liberar };
      retencao = atual;
      return {
        liberar: () => {
          if (retencao === atual) {
            retencao = undefined;
          }
          atual.liberar();
        },
      };
    },
    reterConcessoesPorCodigo() {
      let liberar!: () => void;
      let sinalizar!: () => void;
      const promessa = new Promise<void>((resolver) => {
        liberar = resolver;
      });
      const alcancada = new Promise<void>((resolver) => {
        sinalizar = resolver;
      });
      const atual: RetencaoSinalizada = { promessa, liberar, sinalizar };
      retencaoCodigo = atual;
      return {
        alcancada,
        liberar: () => {
          if (retencaoCodigo === atual) {
            retencaoCodigo = undefined;
          }
          atual.liberar();
        },
      };
    },
    definirPapeisAccessToken(papeis) {
      papeisAccessToken = papeis;
    },
    aguardarRenovacoes(quantidade) {
      return new Promise<void>((resolver) => {
        aguardando.push({ quantidade, resolver });
        notificarRenovacoes();
      });
    },
    encerrar: () =>
      new Promise<void>((resolver) => {
        retencao?.liberar();
        retencaoCodigo?.liberar();
        servidor.closeAllConnections();
        servidor.close(() => {
          rmSync(diretorio, { recursive: true, force: true });
          resolver();
        });
      }),
  };
}
