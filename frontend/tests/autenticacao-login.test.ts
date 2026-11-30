import * as client from "openid-client";
import { describe, expect, it, vi } from "vitest";

import { criarProvedorOidc, type ProvedorOidc } from "../src/lib/autenticacao/oidc";
import { CAPACIDADE_TRANSACOES, DURACAO_TRANSACAO_MS } from "../src/lib/autenticacao/sessao";
import {
  CAMINHO_PREPARACAO_LOGIN,
  comPerfil,
  ENDPOINT_AUTORIZACAO,
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  criarAmbiente,
  desafioS256,
  iniciarLogin,
  linhaDoCookie,
  prepararContexto,
  requisicaoGet,
  requisicaoLogin,
  valorDoCookie,
  MARCADOR_PADRAO,
} from "./helpers/ambiente-autenticacao";
import {
  CLIENT_SECRET,
  CONFIGURACAO,
  ENDPOINT_PAR,
  METADADOS,
  PREFIXO_REQUEST_URI,
  URL_CALLBACK,
  type OpcoesProvedorFalso,
} from "./helpers/provedor-oidc-falso";
import { iniciarTransacaoDeTeste } from "./helpers/sessao-de-teste";

const IDENTIFICADOR = /^[A-Za-z0-9_-]{43}$/;

async function corpoJson(resposta: Response): Promise<Record<string, unknown>> {
  return (await resposta.json()) as Record<string, unknown>;
}

describe("GET /api/profissional/auth/csrf", () => {
  it("cria contexto temporário com cookie opaco e devolve somente o token CSRF", async () => {
    const ambiente = criarAmbiente();

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_PREPARACAO_LOGIN));
    const texto = await resposta.text();
    const corpo = JSON.parse(texto) as Record<string, unknown>;
    const identificador = valorDoCookie(resposta, NOME_COOKIE_TRANSACAO) ?? "";

    expect(resposta.status).toBe(200);
    expect(Object.keys(corpo)).toEqual(["csrfToken"]);
    expect(corpo.csrfToken).toMatch(IDENTIFICADOR);
    expect(identificador).toMatch(IDENTIFICADOR);
    expect(identificador).not.toBe(corpo.csrfToken);
    expect(texto).not.toContain(identificador);
  });

  it("emite o cookie temporário com HttpOnly, Secure, SameSite=Lax, Path=/ e sem Domain", async () => {
    const ambiente = criarAmbiente();

    const { resposta, identificador } = await prepararContexto(ambiente);

    const linha = linhaDoCookie(resposta, NOME_COOKIE_TRANSACAO) ?? "";
    expect(linha.startsWith(`${NOME_COOKIE_TRANSACAO}=${identificador};`)).toBe(true);
    const atributos = linha.split(";").map((parte) => parte.trim());
    expect(atributos).toEqual(
      expect.arrayContaining(["HttpOnly", "Secure", "SameSite=Lax", "Path=/", `Max-Age=${DURACAO_TRANSACAO_MS / 1000}`]),
    );
    expect(linha.toLowerCase()).not.toContain("domain");
    expect(linhaDoCookie(resposta, NOME_COOKIE_SESSAO)).toBeUndefined();
  });

  it("desabilita cache e política de referência", async () => {
    const { resposta } = await prepararContexto(criarAmbiente());

    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
    expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
    expect(resposta.headers.get("content-type")).toContain("application/json");
  });

  it("responde 503 quando a capacidade de contextos é esgotada", async () => {
    const ambiente = criarAmbiente();
    for (let i = 0; i < CAPACIDADE_TRANSACOES; i += 1) {
      expect((await prepararContexto(ambiente)).resposta.status).toBe(200);
    }

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_PREPARACAO_LOGIN));

    expect(resposta.status).toBe(503);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "CAPACIDADE_ESGOTADA" });
  });

  it("libera capacidade quando os contextos expiram", async () => {
    const ambiente = criarAmbiente();
    for (let i = 0; i < CAPACIDADE_TRANSACOES; i += 1) {
      await prepararContexto(ambiente);
    }
    ambiente.avancar(DURACAO_TRANSACAO_MS);

    expect((await prepararContexto(ambiente)).resposta.status).toBe(200);
  });

  it("responde 503 sem criar contexto quando a autenticação profissional não está configurada", async () => {
    const ambiente = criarAmbiente(
      {},
      {
        configuracao: () => {
          throw new Error("configuração ausente");
        },
      },
    );

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_PREPARACAO_LOGIN));

    expect(resposta.status).toBe(503);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });
});

describe("POST /api/profissional/auth/login", () => {
  it("redireciona ao Keycloak somente com client_id e o request_uri emitido pelo PAR", async () => {
    const ambiente = criarAmbiente();

    const { resposta, destino, parametros } = await iniciarLogin(ambiente);

    expect(resposta.status).toBe(303);
    expect(`${destino.origin}${destino.pathname}`).toBe(ENDPOINT_AUTORIZACAO);
    expect([...destino.searchParams.keys()].sort()).toEqual(["client_id", "request_uri"]);
    expect(destino.searchParams.get("client_id")).toBe(CONFIGURACAO.clientId);
    expect(destino.searchParams.get("request_uri")).toMatch(new RegExp(`^${PREFIXO_REQUEST_URI}`));
    expect(ambiente.provedor.requisicoesPar).toHaveLength(1);
    expect(parametros.get("state")).toMatch(IDENTIFICADOR);
    expect(destino.href).not.toContain(CLIENT_SECRET);
  });

  it("envia ao endpoint PAR o Authorization Code com PKCE S256 e os parâmetros aprovados", async () => {
    const ambiente = criarAmbiente();

    const { parametros, state, nonce, challenge } = await iniciarLogin(ambiente);

    expect([...parametros.keys()].sort()).toEqual(
      [
        "acr_values",
        "client_id",
        "code_challenge",
        "code_challenge_method",
        "max_age",
        "nonce",
        "prompt",
        "redirect_uri",
        "response_type",
        "scope",
        "state",
      ].sort(),
    );
    expect(parametros.get("response_type")).toBe("code");
    expect(parametros.get("client_id")).toBe(CONFIGURACAO.clientId);
    expect(parametros.get("redirect_uri")).toBe(URL_CALLBACK);
    expect(parametros.get("scope")).toBe("openid");
    expect(parametros.get("code_challenge_method")).toBe("S256");
    expect(state).toMatch(IDENTIFICADOR);
    expect(nonce).toMatch(IDENTIFICADOR);
    expect(challenge).toMatch(IDENTIFICADOR);
  });

  it("exige autenticação recente com prompt=login, max_age=0 e o ACR mínimo configurado", async () => {
    const ambiente = criarAmbiente();

    const { parametros } = await iniciarLogin(ambiente);

    expect(parametros.getAll("prompt")).toEqual(["login"]);
    expect(parametros.getAll("max_age")).toEqual(["0"]);
    expect(parametros.getAll("acr_values")).toEqual(["2"]);
  });

  it("autentica o client confidencial no PAR sem transmitir o segredo no corpo", async () => {
    const ambiente = criarAmbiente();

    await iniciarLogin(ambiente);

    const [requisicao] = ambiente.provedor.requisicoesPar;
    const autorizacao = requisicao?.autorizacao ?? "";
    expect(autorizacao.startsWith("Basic ")).toBe(true);
    const credenciais = Buffer.from(autorizacao.slice("Basic ".length), "base64").toString("utf8").split(":");
    expect(credenciais.map((parte) => decodeURIComponent(parte))).toEqual([CONFIGURACAO.clientId, CLIENT_SECRET]);
    expect(requisicao?.corpo.toString()).not.toContain(CLIENT_SECRET);
    expect(requisicao?.corpo.get("client_secret")).toBeNull();
  });

  it("gera state, nonce e code_verifier novos, independentes e coerentes com o desafio S256", async () => {
    const ambiente = criarAmbiente();

    const login = await iniciarLogin(ambiente);
    const transacao = ambiente.servico.reivindicarTransacao(login.identificador, MARCADOR_PADRAO);

    expect(transacao?.state).toBe(login.state);
    expect(transacao?.nonce).toBe(login.nonce);
    expect(transacao?.codeVerifier).toMatch(/^[A-Za-z0-9_-]{43,128}$/);
    expect(desafioS256(transacao?.codeVerifier ?? "")).toBe(login.challenge);
    expect(new Set([login.state, login.nonce, transacao?.codeVerifier, login.contexto.identificador]).size).toBe(4);
    expect(login.parametros.get("code_verifier")).toBeNull();
    expect(login.destino.searchParams.get("code_verifier")).toBeNull();

    const outro = await iniciarLogin(ambiente);
    expect(outro.state).not.toBe(login.state);
    expect(outro.nonce).not.toBe(login.nonce);
    expect(outro.challenge).not.toBe(login.challenge);
  });

  it("associa à transação o instante de início da autorização", async () => {
    const ambiente = criarAmbiente();
    ambiente.avancar(1234);
    const inicio = ambiente.relogio();

    const login = await iniciarLogin(ambiente);

    expect(ambiente.servico.reivindicarTransacao(login.identificador, MARCADOR_PADRAO)?.iniciadaEm).toBe(inicio);
  });

  it("vincula a transação a um novo cookie, diferente do contexto, com atributos seguros", async () => {
    const ambiente = criarAmbiente();

    const login = await iniciarLogin(ambiente);

    expect(login.identificador).toMatch(IDENTIFICADOR);
    expect(login.identificador).not.toBe(login.contexto.identificador);
    const linha = linhaDoCookie(login.resposta, NOME_COOKIE_TRANSACAO) ?? "";
    expect(linha.split(";").map((parte) => parte.trim())).toEqual(
      expect.arrayContaining(["HttpOnly", "Secure", "SameSite=Lax", "Path=/"]),
    );
    expect(linha.toLowerCase()).not.toContain("domain");
    expect(linhaDoCookie(login.resposta, NOME_COOKIE_SESSAO)).toBeUndefined();
    expect(login.resposta.headers.get("cache-control")).toBe("no-store");
    expect(login.resposta.headers.get("referrer-policy")).toBe("no-referrer");
  });

  it("aceita o token CSRF por campo de formulário", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken, via: "formulario" }),
    );

    expect(resposta.status).toBe(303);
  });

  it("impede reutilização do mesmo contexto", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);
    const requisicao = () => requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken });

    const primeira = await ambiente.handlers.login(requisicao());
    const segunda = await ambiente.handlers.login(requisicao());

    expect(primeira.status).toBe(303);
    expect(segunda.status).toBe(400);
    expect(await corpoJson(segunda)).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
  });

  it("permite somente um login quando o mesmo contexto é usado em requisições concorrentes", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const respostas = await Promise.all([
      ambiente.handlers.login(requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken })),
      ambiente.handlers.login(requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken })),
    ]);

    expect(respostas.map((resposta) => resposta.status).sort()).toEqual([303, 400]);
  });

  it.each([
    ["Origin ausente", null],
    ["Origin divergente", "https://malicioso.exemplo.test"],
    ["Origin com porta diferente", "https://painel.exemplo.test:8443"],
    ["Origin com esquema diferente", "http://painel.exemplo.test"],
    ["Origin nula", "null"],
  ])("rejeita com 403 e preserva o contexto: %s", async (_nome, origem) => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken, origem }),
    );

    expect(resposta.status).toBe(403);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "CSRF_INVALIDO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    const valido = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );
    expect(valido.status).toBe(303);
  });

  it.each([
    ["token ausente", undefined],
    ["token incorreto", "token-incorreto"],
    ["token vazio", ""],
  ])("rejeita com 403 quando o CSRF é inválido: %s", async (_nome, token) => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(requisicaoLogin({ cookie: contexto.cookie, token }));

    expect(resposta.status).toBe(403);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "CSRF_INVALIDO" });
    expect(resposta.headers.get("location")).toBeNull();
  });

  it("rejeita com 403 token CSRF de outro contexto", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);
    const outro = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: outro.csrfToken }),
    );

    expect(resposta.status).toBe(403);
  });

  it.each([
    ["cookie ausente", undefined],
    ["cookie desconhecido", `${NOME_COOKIE_TRANSACAO}=${"a".repeat(43)}`],
    ["cookie malformado", `${NOME_COOKIE_TRANSACAO}=invalido`],
    ["cookie duplicado", undefined],
  ])("rejeita com 400 contexto ausente ou inválido: %s", async (nome, cookie) => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);
    const cookieEfetivo =
      nome === "cookie duplicado" ? `${contexto.cookie}; ${NOME_COOKIE_TRANSACAO}=${"b".repeat(43)}` : cookie;

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: cookieEfetivo, token: contexto.csrfToken }),
    );

    expect(resposta.status).toBe(400);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(resposta.headers.get("location")).toBeNull();
  });

  it("rejeita com 400 contexto expirado", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);
    ambiente.avancar(DURACAO_TRANSACAO_MS);

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );

    expect(resposta.status).toBe(400);
  });

  it("não aceita o cookie de uma transação OIDC já iniciada como contexto de login", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: login.cookie, token: login.contexto.csrfToken }),
    );

    expect(resposta.status).toBe(400);
  });

  it("ignora returnTo e redirect_uri fornecidos pelo navegador e não gera open redirect", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({
        cookie: contexto.cookie,
        token: contexto.csrfToken,
        consulta: "?returnTo=https://malicioso.exemplo.test&redirect_uri=https://malicioso.exemplo.test/cb&next=//evil",
      }),
    );

    const destino = new URL(resposta.headers.get("location") ?? "");
    const enviados = ambiente.provedor.parametrosAutorizacao(destino);
    expect(`${destino.origin}${destino.pathname}`).toBe(ENDPOINT_AUTORIZACAO);
    expect(enviados?.get("redirect_uri")).toBe(URL_CALLBACK);
    expect(destino.href).not.toContain("malicioso");
    expect(destino.href).not.toContain("returnTo");
    expect(enviados?.toString()).not.toContain("malicioso");
    expect(enviados?.has("returnTo")).toBe(false);
  });

  it("usa a redirect_uri configurada mesmo quando a requisição chega por outro host", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);
    const requisicao = new Request("https://interno.exemplo.test/api/profissional/auth/login", {
      method: "POST",
      headers: { origin: CONFIGURACAO.origemPublica, cookie: comPerfil(contexto.cookie) ?? "", "x-csrf-token": contexto.csrfToken },
    });

    const resposta = await ambiente.handlers.login(requisicao);

    const enviados = ambiente.provedor.parametrosAutorizacao(new URL(resposta.headers.get("location") ?? ""));
    expect(enviados?.get("redirect_uri")).toBe(URL_CALLBACK);
  });

  it("responde 503 e preserva o contexto quando o provedor está indisponível", async () => {
    let disponivel = false;
    const ambiente = criarAmbiente(
      {},
      {
        obterProvedor: (provedor) =>
          disponivel ? provedor.provedor.obterConfiguracao() : Promise.reject(new Error("indisponível")),
      },
    );
    const contexto = await prepararContexto(ambiente);

    const falha = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );
    disponivel = true;
    const nova = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );

    expect(falha.status).toBe(503);
    expect(await corpoJson(falha)).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expect(falha.headers.get("location")).toBeNull();
    expect(nova.status).toBe(303);
  });

  it("responde 503 antes do PAR quando a capacidade de perfis com transação pendente está esgotada", async () => {
    const ambiente = criarAmbiente();
    for (let i = 0; i < CAPACIDADE_TRANSACOES; i += 1) {
      iniciarTransacaoDeTeste(ambiente.servico);
    }

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_PREPARACAO_LOGIN));

    expect(resposta.status).toBe(503);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "CAPACIDADE_ESGOTADA" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.provedor.requisicoesPar).toHaveLength(0);
  });

  it("aceita o login de perfil já admitido mesmo com as demais vagas ocupadas por transações pendentes", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);
    for (let i = 1; i < CAPACIDADE_TRANSACOES; i += 1) {
      iniciarTransacaoDeTeste(ambiente.servico);
    }

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );

    expect(resposta.status).toBe(303);
  });

  it("responde 503 quando a autenticação profissional não está configurada", async () => {
    const ambiente = criarAmbiente(
      {},
      {
        configuracao: () => {
          throw new Error("configuração ausente");
        },
      },
    );

    const resposta = await ambiente.handlers.login(requisicaoLogin({}));

    expect(resposta.status).toBe(503);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
  });
});

describe("POST /api/profissional/auth/login — falhas do PAR", () => {
  function respostaJsonPar(corpo: unknown, status: number): Response {
    return new Response(JSON.stringify(corpo), { status, headers: { "content-type": "application/json" } });
  }

  async function loginComPar(respostaPar: () => Response | Promise<Response>) {
    const ambiente = criarAmbiente({ respostaPar });
    const contexto = await prepararContexto(ambiente);
    const iniciarTransacao = vi.spyOn(ambiente.servico, "aceitarLogin");
    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );
    return { ambiente, contexto, resposta, iniciarTransacao };
  }

  it.each([
    ["rejeitada pelo provedor", () => respostaJsonPar({ error: "invalid_request" }, 400)],
    ["sem autenticação do client aceita", () => respostaJsonPar({ error: "invalid_client" }, 401)],
    ["com erro interno do provedor", () => respostaJsonPar({ error: "server_error" }, 500)],
    ["sem request_uri", () => respostaJsonPar({ expires_in: 60 }, 201)],
    ["com request_uri vazio", () => respostaJsonPar({ request_uri: "", expires_in: 60 }, 201)],
    ["sem expires_in", () => respostaJsonPar({ request_uri: `${PREFIXO_REQUEST_URI}x` }, 201)],
    ["com status 200 em vez de 201", () => respostaJsonPar({ request_uri: `${PREFIXO_REQUEST_URI}x`, expires_in: 60 }, 200)],
    ["com corpo não JSON", () => new Response("indisponivel", { status: 201, headers: { "content-type": "text/plain" } })],
    [
      "com falha de rede",
      () => {
        throw new TypeError("fetch failed");
      },
    ],
  ])("responde 503 sem fallback quando a solicitação PAR é %s", async (_descricao, respostaPar) => {
    const { ambiente, resposta, iniciarTransacao } = await loginComPar(respostaPar);

    expect(resposta.status).toBe(503);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expect(resposta.headers.get("location")).toBeNull();
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(iniciarTransacao).not.toHaveBeenCalled();
    expect(ambiente.provedor.requisicoesPar).toHaveLength(1);
    expect(ambiente.provedor.urlsConsultadas).not.toContain(ENDPOINT_AUTORIZACAO);
  });

  it("não expõe detalhes do provedor na falha do PAR", async () => {
    const { resposta } = await loginComPar(() =>
      respostaJsonPar({ error: "invalid_request", error_description: "detalhe-interno-do-provedor" }, 400),
    );

    const texto = await resposta.text();
    expect(texto).not.toContain("detalhe-interno-do-provedor");
    expect(texto).not.toContain("invalid_request");
  });

  it("preserva o contexto pré-login para nova tentativa após falha do PAR", async () => {
    let falhar = true;
    const ambiente = criarAmbiente({
      respostaPar: () => {
        if (falhar) {
          falhar = false;
          return respostaJsonPar({ error: "server_error" }, 503);
        }
        return respostaJsonPar({ request_uri: `${PREFIXO_REQUEST_URI}recuperado`, expires_in: 60 }, 201);
      },
    });
    const contexto = await prepararContexto(ambiente);
    const requisicao = () => requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken });

    const falha = await ambiente.handlers.login(requisicao());
    const recuperada = await ambiente.handlers.login(requisicao());

    expect(falha.status).toBe(503);
    expect(recuperada.status).toBe(303);
    expect(new URL(recuperada.headers.get("location") ?? "about:blank").searchParams.get("request_uri")).toBe(
      `${PREFIXO_REQUEST_URI}recuperado`,
    );
  });

  it("responde 503 sem fallback quando o provedor não anuncia endpoint PAR", async () => {
    const urlsConsultadas: string[] = [];
    const ambiente = criarAmbiente(
      {},
      {
        obterProvedor: async () => {
          const configuracao = new client.Configuration(
            { ...METADADOS, pushed_authorization_request_endpoint: undefined },
            CONFIGURACAO.clientId,
            { id_token_signed_response_alg: "RS256" },
            client.ClientSecretBasic(CLIENT_SECRET),
          );
          configuracao[client.customFetch] = async (url) => {
            urlsConsultadas.push(url);
            return new Response("not found", { status: 404 });
          };
          return configuracao;
        },
      },
    );
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );

    expect(resposta.status).toBe(503);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expect(resposta.headers.get("location")).toBeNull();
    expect(urlsConsultadas).toEqual([]);
  });
});

describe("POST /api/profissional/auth/login — resposta PAR validada pelo provedor de produção", () => {
  function respostaJsonPar(corpo: unknown, status = 201): Response {
    return new Response(JSON.stringify(corpo), { status, headers: { "content-type": "application/json" } });
  }

  function ambienteComProvedorDeProducao(opcoesProvedor: OpcoesProvedorFalso = {}) {
    let provedorOidc: ProvedorOidc | undefined;
    return criarAmbiente(opcoesProvedor, {
      obterProvedor: (falso) => {
        provedorOidc ??= criarProvedorOidc(CONFIGURACAO, {
          descobrir: () => falso.provedor.obterConfiguracao(),
        });
        return provedorOidc.obterConfiguracao();
      },
    });
  }

  it("aceita a resposta PAR válida e redireciona com o request_uri emitido", async () => {
    const ambiente = ambienteComProvedorDeProducao();

    const { resposta, destino } = await iniciarLogin(ambiente);

    expect(resposta.status).toBe(303);
    expect(destino.searchParams.get("request_uri")).toMatch(new RegExp(`^${PREFIXO_REQUEST_URI}`));
    expect(ambiente.provedor.requisicoesPar).toHaveLength(1);
  });

  it.each([
    ["expires_in igual a zero", { expires_in: 0 }],
    ["expires_in negativo", { expires_in: -1 }],
    ["expires_in fracionário", { expires_in: 1.5 }],
    ["expires_in numérico em texto", { expires_in: "60" }],
    ["expires_in em texto com sufixo", { expires_in: "60s" }],
    ["expires_in nulo", { expires_in: null }],
    ["expires_in booleano", { expires_in: true }],
    ["expires_in acima do maior inteiro seguro", { expires_in: Number.MAX_SAFE_INTEGER + 2 }],
  ])("responde 503 sanitizado, sem transação e sem fallback, para %s", async (_descricao, campos) => {
    const ambiente = ambienteComProvedorDeProducao({
      respostaPar: () => respostaJsonPar({ request_uri: `${PREFIXO_REQUEST_URI}sem-validade-util`, ...campos }),
    });
    const contexto = await prepararContexto(ambiente);
    const iniciarTransacao = vi.spyOn(ambiente.servico, "aceitarLogin");

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );

    expect(resposta.status).toBe(503);
    const texto = await resposta.text();
    expect(JSON.parse(texto)).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expect(texto).not.toContain("sem-validade-util");
    expect(texto).not.toContain("expires_in");
    expect(resposta.headers.get("location")).toBeNull();
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(iniciarTransacao).not.toHaveBeenCalled();
    expect(ambiente.provedor.requisicoesPar).toHaveLength(1);
    expect(ambiente.provedor.urlsConsultadas).not.toContain(ENDPOINT_AUTORIZACAO);
    expect(ambiente.servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)?.csrfToken).toBe(contexto.csrfToken);
  });

  it("permite nova tentativa com o mesmo contexto depois de uma resposta PAR sem validade útil", async () => {
    let respostas = 0;
    const ambiente = ambienteComProvedorDeProducao({
      respostaPar: () => {
        respostas += 1;
        return respostaJsonPar({ request_uri: `${PREFIXO_REQUEST_URI}tentativa-${respostas}`, expires_in: respostas - 1 });
      },
    });
    const contexto = await prepararContexto(ambiente);
    const requisicao = () => requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken });

    const falha = await ambiente.handlers.login(requisicao());
    const recuperada = await ambiente.handlers.login(requisicao());

    expect(falha.status).toBe(503);
    expect(recuperada.status).toBe(303);
    expect(new URL(recuperada.headers.get("location") ?? "about:blank").searchParams.get("request_uri")).toBe(
      `${PREFIXO_REQUEST_URI}tentativa-2`,
    );
  });

  it.each([301, 302, 303, 307, 308])(
    "não segue redirecionamento %i do endpoint PAR nem retransmite as credenciais",
    async (status) => {
      const ambiente = ambienteComProvedorDeProducao({
        respostaPar: () =>
          new Response(null, {
            status,
            headers: { location: "https://coletor.exemplo.invalid/par?request_uri=urn%3Aataque" },
          }),
      });
      const contexto = await prepararContexto(ambiente);

      const resposta = await ambiente.handlers.login(
        requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
      );

      expect(resposta.status).toBe(503);
      expect(resposta.headers.get("location")).toBeNull();
      expect(await resposta.text()).not.toContain("coletor");
      expect(ambiente.provedor.requisicoesPar).toHaveLength(1);
      expect(ambiente.provedor.requisicoesPar[0]?.redirecionamento).toBe("manual");
      expect(ambiente.provedor.urlsConsultadas.filter((url) => !url.startsWith(ENDPOINT_PAR))).toEqual([]);
    },
  );
});
