import { describe, expect, it } from "vitest";

import { CAPACIDADE_TRANSACOES, DURACAO_TRANSACAO_MS } from "../src/lib/autenticacao/sessao";
import {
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
} from "./helpers/ambiente-autenticacao";
import { CLIENT_SECRET, CONFIGURACAO, URL_CALLBACK } from "./helpers/provedor-oidc-falso";

const IDENTIFICADOR = /^[A-Za-z0-9_-]{43}$/;

async function corpoJson(resposta: Response): Promise<Record<string, unknown>> {
  return (await resposta.json()) as Record<string, unknown>;
}

describe("GET /api/profissional/auth/csrf", () => {
  it("cria contexto temporário com cookie opaco e devolve somente o token CSRF", async () => {
    const ambiente = criarAmbiente();

    const resposta = await ambiente.handlers.csrf(requisicaoGet("/api/profissional/auth/csrf"));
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

    const resposta = await ambiente.handlers.csrf(requisicaoGet("/api/profissional/auth/csrf"));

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

    const resposta = await ambiente.handlers.csrf(requisicaoGet("/api/profissional/auth/csrf"));

    expect(resposta.status).toBe(503);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });
});

describe("POST /api/profissional/auth/login", () => {
  it("redireciona ao Keycloak com Authorization Code, PKCE S256 e parâmetros aprovados", async () => {
    const ambiente = criarAmbiente();

    const { resposta, destino, state, nonce, challenge } = await iniciarLogin(ambiente);

    expect(resposta.status).toBe(303);
    expect(`${destino.origin}${destino.pathname}`).toBe(ENDPOINT_AUTORIZACAO);
    expect([...destino.searchParams.keys()].sort()).toEqual(
      [
        "acr_values",
        "client_id",
        "code_challenge",
        "code_challenge_method",
        "nonce",
        "redirect_uri",
        "response_type",
        "scope",
        "state",
      ].sort(),
    );
    expect(destino.searchParams.get("response_type")).toBe("code");
    expect(destino.searchParams.get("client_id")).toBe(CONFIGURACAO.clientId);
    expect(destino.searchParams.get("redirect_uri")).toBe(URL_CALLBACK);
    expect(destino.searchParams.get("scope")).toBe("openid");
    expect(destino.searchParams.get("acr_values")).toBe("2");
    expect(destino.searchParams.get("code_challenge_method")).toBe("S256");
    expect(state).toMatch(IDENTIFICADOR);
    expect(nonce).toMatch(IDENTIFICADOR);
    expect(challenge).toMatch(IDENTIFICADOR);
    expect(destino.href).not.toContain(CLIENT_SECRET);
  });

  it("gera state, nonce e code_verifier novos, independentes e coerentes com o desafio S256", async () => {
    const ambiente = criarAmbiente();

    const login = await iniciarLogin(ambiente);
    const transacao = ambiente.servico.reivindicarTransacao(login.identificador);

    expect(transacao?.state).toBe(login.state);
    expect(transacao?.nonce).toBe(login.nonce);
    expect(transacao?.codeVerifier).toMatch(/^[A-Za-z0-9_-]{43,128}$/);
    expect(desafioS256(transacao?.codeVerifier ?? "")).toBe(login.challenge);
    expect(new Set([login.state, login.nonce, transacao?.codeVerifier, login.contexto.identificador]).size).toBe(4);
    expect(login.destino.searchParams.get("code_verifier")).toBeNull();

    const outro = await iniciarLogin(ambiente);
    expect(outro.state).not.toBe(login.state);
    expect(outro.nonce).not.toBe(login.nonce);
    expect(outro.challenge).not.toBe(login.challenge);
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
    expect(`${destino.origin}${destino.pathname}`).toBe(ENDPOINT_AUTORIZACAO);
    expect(destino.searchParams.get("redirect_uri")).toBe(URL_CALLBACK);
    expect(destino.href).not.toContain("malicioso");
    expect(destino.href).not.toContain("returnTo");
  });

  it("usa a redirect_uri configurada mesmo quando a requisição chega por outro host", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);
    const requisicao = new Request("https://interno.exemplo.test/api/profissional/auth/login", {
      method: "POST",
      headers: { origin: CONFIGURACAO.origemPublica, cookie: contexto.cookie, "x-csrf-token": contexto.csrfToken },
    });

    const resposta = await ambiente.handlers.login(requisicao);

    expect(new URL(resposta.headers.get("location") ?? "").searchParams.get("redirect_uri")).toBe(URL_CALLBACK);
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

  it("responde 503 quando a capacidade de transações está esgotada", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);
    for (let i = 0; i < CAPACIDADE_TRANSACOES; i += 1) {
      ambiente.servico.iniciarTransacao({ state: "s", nonce: "n", codeVerifier: "v" });
    }

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );

    expect(resposta.status).toBe(503);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "CAPACIDADE_ESGOTADA" });
    expect(resposta.headers.get("location")).toBeNull();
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
