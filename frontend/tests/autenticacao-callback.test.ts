import { describe, expect, it } from "vitest";

import { DURACAO_TRANSACAO_MS } from "../src/lib/autenticacao/sessao";
import {
  CAMINHO_PREPARACAO_LOGIN,
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  comPerfil,
  criarAmbiente,
  desafioS256,
  iniciarLogin,
  linhaDoCookie,
  requisicaoCallback,
  requisicaoGet,
  valorDoCookie,
  MARCADOR_PADRAO,
} from "./helpers/ambiente-autenticacao";
import {
  CLIENT_ID,
  CLIENT_SECRET,
  ISSUER,
  ORIGEM_PUBLICA,
  URL_CALLBACK,
  gerarParRs256,
  type OpcoesProvedorFalso,
} from "./helpers/provedor-oidc-falso";
import { criarSessaoDeTeste } from "./helpers/sessao-de-teste";

const IDENTIFICADOR = /^[A-Za-z0-9_-]{43}$/;

async function falhaDoCallback(opcoes: OpcoesProvedorFalso, esperado: number, codigo?: string) {
  const ambiente = criarAmbiente(opcoes);
  const login = await iniciarLogin(ambiente);

  const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

  expect(resposta.status).toBe(esperado);
  if (codigo) {
    expect(await resposta.json()).toMatchObject({ codigo });
  }
  expect(ambiente.criarSessao).not.toHaveBeenCalled();
  expect(valorDoCookie(resposta, NOME_COOKIE_SESSAO)).toBeUndefined();
  expect(resposta.headers.get("cache-control")).toBe("no-store");
  expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
  return { ambiente, resposta, login };
}

describe("GET /api/profissional/auth/callback — sucesso", () => {
  it("troca o código no servidor com o code_verifier original, a redirect_uri exata e client_secret_basic", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      requisicaoCallback({ cookie: login.cookie, state: login.state, code: "codigo-de-autorizacao" }),
    );

    expect(resposta.status).toBe(303);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    const { corpo, autorizacao } = ambiente.provedor.requisicoesToken[0] ?? { corpo: new URLSearchParams(), autorizacao: null };
    expect(corpo.get("grant_type")).toBe("authorization_code");
    expect(corpo.get("code")).toBe("codigo-de-autorizacao");
    expect(corpo.get("redirect_uri")).toBe(URL_CALLBACK);
    expect(desafioS256(corpo.get("code_verifier") ?? "")).toBe(login.challenge);
    expect(corpo.toString()).not.toContain(CLIENT_SECRET);
    expect(autorizacao).toMatch(/^Basic /);
    expect(ambiente.provedor.urlsConsultadas).toContain(`${ISSUER}/protocol/openid-connect/certs`);
  });

  it("cria sessão opaca nova, com cookie seguro, e descarta a transação e o ID token", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    const identificadorSessao = valorDoCookie(resposta, NOME_COOKIE_SESSAO) ?? "";
    expect(identificadorSessao).toMatch(IDENTIFICADOR);
    expect(identificadorSessao).not.toBe(login.identificador);
    expect(identificadorSessao).not.toBe(login.contexto.identificador);
    const linha = linhaDoCookie(resposta, NOME_COOKIE_SESSAO) ?? "";
    expect(linha.split(";").map((parte) => parte.trim())).toEqual(
      expect.arrayContaining(["HttpOnly", "Secure", "SameSite=Lax", "Path=/", "Max-Age=3600"]),
    );
    expect(linha.toLowerCase()).not.toContain("domain");

    expect(linhaDoCookie(resposta, NOME_COOKIE_TRANSACAO)).toBeUndefined();
    expect(resposta.headers.getSetCookie()).toHaveLength(1);
    expect(ambiente.servico.reivindicarTransacao(login.identificador, MARCADOR_PADRAO)).toBeUndefined();

    const sessao = ambiente.servico.obterSessao(identificadorSessao);
    expect(sessao).toMatchObject({
      assunto: "profissional-ficticio",
      nivelAutenticacao: 2,
      accessToken: "access-token-ficticio-confidencial",
      refreshToken: "refresh-token-ficticio-confidencial",
    });
    expect(sessao?.idToken).toBeUndefined();
  });

  it("aceita resposta sem refresh token, sem criar valor artificial", async () => {
    const ambiente = criarAmbiente({ semRefreshToken: true });
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    const sessao = ambiente.servico.obterSessao(valorDoCookie(resposta, NOME_COOKIE_SESSAO) ?? "");
    expect(resposta.status).toBe(303);
    expect(sessao?.refreshToken).toBeUndefined();
  });

  it("registra os prazos de expiração informados pelo provedor a partir do relógio do servidor", async () => {
    const ambiente = criarAmbiente({ camposToken: { expires_in: 300, refresh_expires_in: 1800 } });
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    const sessao = ambiente.servico.obterSessao(valorDoCookie(resposta, NOME_COOKIE_SESSAO) ?? "");
    expect(sessao?.accessTokenExpiraEm).toBe(10_300_000);
    expect(sessao?.refreshTokenExpiraEm).toBe(11_800_000);
  });

  it.each([
    ["expires_in ausente", { expires_in: undefined }],
    ["expires_in ausente e refresh_expires_in zerado", { expires_in: undefined, refresh_expires_in: 0 }],
    ["expires_in ausente e refresh_expires_in negativo", { expires_in: undefined, refresh_expires_in: -5 }],
    ["expires_in ausente e refresh_expires_in textual", { expires_in: undefined, refresh_expires_in: "1800" }],
  ])("não inventa prazos quando há %s", async (_descricao, camposToken) => {
    const ambiente = criarAmbiente({ camposToken });
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    const sessao = ambiente.servico.obterSessao(valorDoCookie(resposta, NOME_COOKIE_SESSAO) ?? "");
    expect(resposta.status).toBe(303);
    expect(sessao).toBeDefined();
    expect(sessao).not.toHaveProperty("accessTokenExpiraEm");
    expect(sessao).not.toHaveProperty("refreshTokenExpiraEm");
  });

  it("redireciona para a área profissional da origem pública sem expor parâmetros OIDC, tokens ou cache", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      requisicaoCallback({ cookie: login.cookie, state: login.state, code: "codigo-secreto-de-autorizacao" }),
    );

    expect(resposta.status).toBe(303);
    expect(resposta.headers.get("location")).toBe(`${ORIGEM_PUBLICA}/profissional`);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
    const texto = await resposta.text();
    const cabecalhos = JSON.stringify([...resposta.headers.entries()]);
    for (const sensivel of ["codigo-secreto-de-autorizacao", "access-token-ficticio", "refresh-token-ficticio", login.state]) {
      expect(texto).not.toContain(sensivel);
      expect(cabecalhos.replace(/set-cookie[^\]]*\]/gi, "")).not.toContain(sensivel);
    }
  });

  it("usa a redirect_uri configurada mesmo quando a requisição chega por outro host", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      requisicaoCallback({ cookie: login.cookie, state: login.state, base: "https://interno.exemplo.test" }),
    );

    expect(resposta.status).toBe(303);
    expect(ambiente.provedor.requisicoesToken[0]?.corpo.get("redirect_uri")).toBe(URL_CALLBACK);
  });

  it("redireciona sempre ao destino fixo, ignorando Host, X-Forwarded-Host e parâmetros de retorno", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    const original = requisicaoCallback({
      cookie: login.cookie,
      state: login.state,
      base: "https://atacante.exemplo.test",
      extras: { returnTo: "https://atacante.exemplo.test/", next: "//atacante.exemplo.test", redirect_uri: "https://atacante.exemplo.test/" },
    });
    const requisicao = new Request(original, {
      headers: { cookie: comPerfil(login.cookie) ?? "", host: "atacante.exemplo.test", "x-forwarded-host": "atacante.exemplo.test" },
    });

    const resposta = await ambiente.handlers.callback(requisicao);

    expect(resposta.status).toBe(303);
    expect(resposta.headers.get("location")).toBe(`${ORIGEM_PUBLICA}/profissional`);
  });
});

describe("GET /api/profissional/auth/callback — transação e state", () => {
  it.each([
    ["cookie ausente", () => undefined],
    ["cookie de outro navegador", () => `${NOME_COOKIE_TRANSACAO}=${"c".repeat(43)}`],
    ["cookie malformado", () => `${NOME_COOKIE_TRANSACAO}=invalido`],
  ])("rejeita com 400: %s", async (_nome, cookie) => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: cookie(), state: login.state }));

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });

  it("rejeita o cookie do contexto de CSRF pré-login", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      requisicaoCallback({ cookie: login.contexto.cookie, state: login.state }),
    );

    expect(resposta.status).toBe(400);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
  });

  it.each([
    ["state divergente", "state-divergente"],
    ["state vazio", ""],
    ["state ausente", null],
  ])("rejeita com 400 e consome a transação: %s", async (_nome, state) => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state }));
    const repeticao = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(resposta.status).toBe(400);
    expect(repeticao.status).toBe(400);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });

  it("rejeita state repetido na consulta", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    const requisicao = new Request(
      `${ORIGEM_PUBLICA}/api/profissional/auth/callback?code=x&state=${login.state}&state=${login.state}`,
      { headers: { cookie: login.cookie } },
    );

    const resposta = await ambiente.handlers.callback(requisicao);

    expect(resposta.status).toBe(400);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
  });

  it("rejeita com 400 quando o authorization code está ausente ou vazio", async () => {
    for (const code of [null, ""]) {
      const ambiente = criarAmbiente();
      const login = await iniciarLogin(ambiente);

      const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state, code }));

      expect(resposta.status).toBe(400);
      expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
      expect(ambiente.criarSessao).not.toHaveBeenCalled();
    }
  });

  it("rejeita com 400 transação expirada", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    ambiente.avancar(DURACAO_TRANSACAO_MS);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(resposta.status).toBe(400);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });

  it("rejeita o replay do mesmo callback sem criar segunda sessão nem repetir a troca", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    const requisicao = () => requisicaoCallback({ cookie: login.cookie, state: login.state });

    const primeira = await ambiente.handlers.callback(requisicao());
    const segunda = await ambiente.handlers.callback(requisicao());

    expect(primeira.status).toBe(303);
    expect(segunda.status).toBe(400);
    expect(ambiente.criarSessao).toHaveBeenCalledTimes(1);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("processa apenas um callback quando a mesma transação chega em requisições concorrentes", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const respostas = await Promise.all([
      ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state })),
      ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state })),
      ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state })),
    ]);

    expect(respostas.map((resposta) => resposta.status).sort()).toEqual([303, 400, 400]);
    expect(ambiente.criarSessao).toHaveBeenCalledTimes(1);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("rejeita erro devolvido pelo provedor sem criar sessão e sem trocar código", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      requisicaoCallback({
        cookie: login.cookie,
        state: login.state,
        code: null,
        extras: { error: "access_denied", error_description: "usuario-negou" },
      }),
    );

    expect(resposta.status).toBe(401);
    const texto = await resposta.text();
    expect(JSON.parse(texto)).toMatchObject({ codigo: "AUTENTICACAO_REJEITADA" });
    expect(texto).not.toContain("usuario-negou");
    expect(texto).not.toContain("access_denied");
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });
});

describe("GET /api/profissional/auth/callback — validação do ID token", () => {
  const agora = () => Math.floor(Date.now() / 1000);

  it("rejeita nonce incorreto", async () => {
    await falhaDoCallback({ nonceEmitido: () => "nonce-de-outra-transacao" }, 401, "AUTENTICACAO_REJEITADA");
  });

  it("rejeita ID token sem nonce", async () => {
    await falhaDoCallback({ claimsAdicionais: { nonce: undefined } }, 401, "AUTENTICACAO_REJEITADA");
  });

  it("rejeita issuer incorreto", async () => {
    await falhaDoCallback({ claimsAdicionais: { iss: "https://outro-emissor.exemplo.test/realms/x" } }, 401);
  });

  it("rejeita audience incorreta", async () => {
    await falhaDoCallback({ claimsAdicionais: { aud: "outro-client", azp: "outro-client" } }, 401);
  });

  it("rejeita audience que não contém o client, mesmo com azp correto", async () => {
    await falhaDoCallback({ claimsAdicionais: { aud: ["pre-hospitalar-api"], azp: CLIENT_ID } }, 401);
  });

  it("rejeita ID token expirado", async () => {
    await falhaDoCallback({ claimsAdicionais: { iat: agora() - 7200, exp: agora() - 3600 } }, 401);
  });

  it("rejeita ID token sem sujeito", async () => {
    await falhaDoCallback({ claimsAdicionais: { sub: undefined } }, 401);
  });

  it("rejeita ID token com sujeito vazio", async () => {
    await falhaDoCallback({ claimsAdicionais: { sub: "" } }, 401);
  });

  it("rejeita assinatura adulterada", async () => {
    await falhaDoCallback({ adulterarAssinatura: true }, 401);
  });

  it("rejeita ID token assinado por chave não confiável do issuer", async () => {
    await falhaDoCallback({ chavesAssinatura: gerarParRs256("kid-comum"), chavesPublicadas: gerarParRs256("kid-comum") }, 401);
  });

  it.each(["HS256", "none", "PS256"])("rejeita algoritmo %s no cabeçalho do ID token", async (alg) => {
    await falhaDoCallback({ cabecalhoIdToken: { alg } }, 401);
  });

  it.each([
    ["token malformado", "isto-nao-e-um-jwt"],
    ["token com partes vazias", ".."],
    ["token com apenas duas partes", "aaa.bbb"],
  ])("rejeita %s", async (_nome, idTokenFixo) => {
    await falhaDoCallback({ idTokenFixo }, 401);
  });

  it("rejeita resposta sem ID token", async () => {
    await falhaDoCallback({ semIdToken: true }, 401);
  });

  it.each([
    ["acr ausente", { acr: undefined }],
    ["acr insuficiente", { acr: "1" }],
    ["acr zero", { acr: "0" }],
    ["acr negativo", { acr: "-2" }],
    ["acr decimal", { acr: "2.0" }],
    ["acr com sufixo", { acr: "2abc" }],
    ["acr com espaço", { acr: " 2" }],
    ["acr vazio", { acr: "" }],
    ["acr numérico JSON", { acr: 2 }],
    ["acr como lista", { acr: ["2"] }],
    ["acr excessivamente longo", { acr: "9999999999" }],
    ["acr nulo", { acr: null }],
  ])("rejeita nível de autenticação inválido: %s", async (_nome, claims) => {
    await falhaDoCallback({ claimsAdicionais: claims }, 401, "AUTENTICACAO_REJEITADA");
  });

  it("aceita acr numérico maior que o mínimo", async () => {
    const ambiente = criarAmbiente({ claimsAdicionais: { acr: "3" } });
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(resposta.status).toBe(303);
    expect(ambiente.servico.obterSessao(valorDoCookie(resposta, NOME_COOKIE_SESSAO) ?? "")?.nivelAutenticacao).toBe(3);
  });

  it("não vaza tokens, código ou detalhes da validação nas respostas de erro", async () => {
    const { resposta } = await falhaDoCallback({ claimsAdicionais: { acr: "1" } }, 401);
    const texto = await resposta.clone().text();
    const cabecalhos = JSON.stringify([...resposta.headers.entries()]);

    for (const sensivel of ["access-token-ficticio", "refresh-token-ficticio", "codigo-ficticio", CLIENT_SECRET, ISSUER, "acr"]) {
      expect(texto).not.toContain(sensivel);
      expect(cabecalhos).not.toContain(sensivel);
    }
  });
});

describe("GET /api/profissional/auth/callback — falhas do provedor", () => {
  it("responde 503 e não repete a troca quando o endpoint de token falha com 5xx", async () => {
    const { ambiente } = await falhaDoCallback(
      { respostaToken: () => new Response("erro interno", { status: 500 }) },
      503,
      "PROVEDOR_INDISPONIVEL",
    );

    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("responde 503 quando a rede falha na troca do código", async () => {
    const { ambiente } = await falhaDoCallback(
      {
        respostaToken: () => {
          throw new TypeError("fetch failed");
        },
      },
      503,
      "PROVEDOR_INDISPONIVEL",
    );

    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("responde 503 quando a troca do código excede o timeout", async () => {
    const { ambiente } = await falhaDoCallback(
      {
        timeoutSegundos: 0.05,
        respostaToken: (_corpo, sinal) =>
          new Promise<Response>((_resolver, rejeitar) => {
            sinal?.addEventListener("abort", () => rejeitar(sinal.reason), { once: true });
          }),
      },
      503,
      "PROVEDOR_INDISPONIVEL",
    );

    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("rejeita com 401 quando o provedor recusa o código (invalid_grant)", async () => {
    await falhaDoCallback(
      {
        respostaToken: () =>
          new Response(JSON.stringify({ error: "invalid_grant", error_description: "Code not valid" }), {
            status: 400,
            headers: { "content-type": "application/json" },
          }),
      },
      401,
      "AUTENTICACAO_REJEITADA",
    );
  });

  it.each([
    ["expires_in=0 com refresh token", { expires_in: 0 }, {}],
    ["expires_in=0 sem refresh token", { expires_in: 0 }, { semRefreshToken: true }],
    ["expires_in=\"0\" textual", { expires_in: "0" }, {}],
    ["expires_in negativo", { expires_in: -1 }, {}],
    ["expires_in não numérico", { expires_in: "abc" }, {}],
    ["expires_in cujo instante calculado não é finito", { expires_in: 1e308 }, {}],
  ])("rejeita com 401 e não cria sessão quando o access token tem %s", async (_caso, camposToken, opcoes) => {
    await falhaDoCallback({ camposToken, ...opcoes }, 401, "AUTENTICACAO_REJEITADA");
  });

  it.each([
    ["token_type DPoP", { token_type: "DPoP" }],
    ["token_type dpop", { token_type: "dpop" }],
    ["token_type desconhecido", { token_type: "mac" }],
    ["token_type ausente", { token_type: undefined }],
    ["token_type vazio", { token_type: "" }],
    ["token_type não textual", { token_type: 1 }],
  ])("rejeita com 401 e não cria sessão quando o callback recebe %s", async (_caso, camposToken) => {
    await falhaDoCallback({ camposToken }, 401, "AUTENTICACAO_REJEITADA");
  });

  it.each([
    ["Bearer", "Bearer"],
    ["bearer", "bearer"],
    ["BEARER", "BEARER"],
  ])("aceita token_type %s e registra o prazo positivo informado", async (_caso, tokenType) => {
    const ambiente = criarAmbiente({ camposToken: { token_type: tokenType, expires_in: 1 } });
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    const sessao = ambiente.servico.obterSessao(valorDoCookie(resposta, NOME_COOKIE_SESSAO) ?? "");
    expect(resposta.status).toBe(303);
    expect(sessao?.accessTokenExpiraEm).toBe(10_001_000);
  });

  it("rejeita com 401 resposta de token que não é JSON", async () => {
    await falhaDoCallback(
      { respostaToken: () => new Response("<html>", { status: 200, headers: { "content-type": "text/html" } }) },
      401,
    );
  });

  it("rejeita resposta de token sem access_token", async () => {
    await falhaDoCallback(
      {
        respostaToken: () =>
          new Response(JSON.stringify({ token_type: "Bearer", expires_in: 300 }), {
            status: 200,
            headers: { "content-type": "application/json" },
          }),
      },
      401,
    );
  });

  it("responde 503 no callback quando o provedor deixa de estar disponível após o login", async () => {
    let disponivel = true;
    const ambiente = criarAmbiente(
      {},
      {
        obterProvedor: (provedor) =>
          disponivel ? provedor.provedor.obterConfiguracao() : Promise.reject(new Error("indisponível")),
      },
    );
    const login = await iniciarLogin(ambiente);
    disponivel = false;

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });

  it("responde 503 antes do PAR e não deixa sessão parcial quando a capacidade de perfis com sessão está esgotada", async () => {
    const ambiente = criarAmbiente();
    for (let i = 0; i < 100; i += 1) {
      criarSessaoDeTeste(ambiente.servico, { assunto: "s", nivelAutenticacao: 2, accessToken: "a" });
    }
    ambiente.criarSessao.mockClear();

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_PREPARACAO_LOGIN));

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "CAPACIDADE_ESGOTADA" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.provedor.requisicoesPar).toHaveLength(0);
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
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

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ state: "x" }));

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
  });
});
