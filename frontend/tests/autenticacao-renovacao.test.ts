import * as client from "openid-client";
import { afterEach, describe, expect, it, vi } from "vitest";

import type { ConfiguracaoProfissional } from "../src/lib/autenticacao/configuracao";
import { ANTECEDENCIA_RENOVACAO_MS, criarRenovadorTokens } from "../src/lib/autenticacao/renovacao";
import {
  DURACAO_ABSOLUTA_SESSAO_MS,
  INATIVIDADE_SESSAO_MS,
  criarServicoSessoes,
  type DadosSessaoProfissional,
} from "../src/lib/autenticacao/sessao";
import {
  CLIENT_ID,
  CONFIGURACAO,
  ISSUER,
  assinarIdToken,
  criarProvedorFalso,
  gerarParRs256,
  type OpcoesProvedorFalso,
} from "./helpers/provedor-oidc-falso";
import { criarSessaoDeTeste } from "./helpers/sessao-de-teste";

const INICIO = 10_000_000;
const CINCO_MINUTOS = 300_000;

type Adiado = { promessa: Promise<Response>; resolver: (resposta: Response) => void; rejeitar: (erro: unknown) => void };

function adiar(): Adiado {
  let resolver!: (resposta: Response) => void;
  let rejeitar!: (erro: unknown) => void;
  const promessa = new Promise<Response>((aceitar, recusar) => {
    resolver = aceitar;
    rejeitar = recusar;
  });
  return { promessa, resolver, rejeitar };
}

function respostaJson(corpo: unknown, status = 200): Response {
  return new Response(JSON.stringify(corpo), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });
}

function erroInvalidGrantComStatus(status: number): client.ResponseBodyError {
  return new client.ResponseBodyError("server responded with an error in the response body", {
    cause: { error: "invalid_grant", error_description: "Token is not active" },
    response: new Response(null, { status }),
  });
}

function tokensRenovados(adicionais: Record<string, unknown> = {}): Response {
  return respostaJson({
    access_token: "access-token-renovado-confidencial",
    token_type: "Bearer",
    expires_in: 300,
    refresh_token: "refresh-token-rotacionado-confidencial",
    refresh_expires_in: 1800,
    ...adicionais,
  });
}

function cenario(
  opcoesProvedor: OpcoesProvedorFalso = {},
  opcoes: {
    obterConfiguracao?: () => ConfiguracaoProfissional;
    obterProvedorConfiguracao?: () => ReturnType<ReturnType<typeof criarProvedorFalso>["provedor"]["obterConfiguracao"]>;
  } = {},
) {
  let agora = INICIO;
  const relogio = () => agora;
  const servico = criarServicoSessoes({ relogio });
  const provedor = criarProvedorFalso({ respostaToken: () => tokensRenovados(), ...opcoesProvedor });
  const renovador = criarRenovadorTokens({
    servico,
    obterConfiguracao: opcoes.obterConfiguracao ?? (() => CONFIGURACAO),
    obterProvedor: () => ({
      obterConfiguracao: opcoes.obterProvedorConfiguracao ?? (() => provedor.provedor.obterConfiguracao()),
    }),
    relogio,
  });

  function criarSessao(dados: Partial<DadosSessaoProfissional> = {}): string {
    return criarSessaoDeTeste(servico, {
      assunto: "profissional-ficticio",
      nivelAutenticacao: 2,
      accessToken: "access-token-atual-confidencial",
      accessTokenExpiraEm: agora + CINCO_MINUTOS,
      refreshToken: "refresh-token-atual-confidencial",
      refreshTokenExpiraEm: agora + 30 * 60_000,
      ...dados,
    }).identificador;
  }

  return {
    servico,
    provedor,
    renovador,
    criarSessao,
    avancar: (ms: number) => {
      agora += ms;
    },
  };
}

function sessaoPrestesAExpirar(ambiente: ReturnType<typeof cenario>, dados: Partial<DadosSessaoProfissional> = {}) {
  const identificador = ambiente.criarSessao(dados);
  ambiente.avancar(CINCO_MINUTOS - ANTECEDENCIA_RENOVACAO_MS);
  return identificador;
}

async function aguardarRequisicoesToken(ambiente: ReturnType<typeof cenario>, quantidade: number) {
  await vi.waitFor(() => expect(ambiente.provedor.requisicoesToken).toHaveLength(quantidade));
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe("renovação sob demanda do access token", () => {
  it("usa o access token vigente sem consultar o provedor quando faltam mais de 30 segundos", async () => {
    const ambiente = cenario();
    const identificador = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS - ANTECEDENCIA_RENOVACAO_MS - 1);

    const resultado = await ambiente.renovador.obterAccessToken(identificador);

    expect(resultado).toEqual({ situacao: "AUTORIZADO", accessToken: "access-token-atual-confidencial" });
    expect(ambiente.provedor.urlsConsultadas).toEqual([]);
  });

  it("renova quando faltam exatamente 30 segundos para a expiração", async () => {
    const ambiente = cenario();
    const identificador = sessaoPrestesAExpirar(ambiente);

    const resultado = await ambiente.renovador.obterAccessToken(identificador);

    expect(resultado).toEqual({ situacao: "AUTORIZADO", accessToken: "access-token-renovado-confidencial" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("renova access token já expirado", async () => {
    const ambiente = cenario();
    const identificador = ambiente.criarSessao();
    ambiente.avancar(CINCO_MINUTOS + 1);

    const resultado = await ambiente.renovador.obterAccessToken(identificador);

    expect(resultado).toEqual({ situacao: "AUTORIZADO", accessToken: "access-token-renovado-confidencial" });
  });

  it("não inventa prazo: sem expiração conhecida usa o token atual sem renovar", async () => {
    const ambiente = cenario();
    const identificador = ambiente.criarSessao({ accessTokenExpiraEm: undefined });
    ambiente.avancar(14 * 60_000);

    const resultado = await ambiente.renovador.obterAccessToken(identificador);

    expect(resultado).toEqual({ situacao: "AUTORIZADO", accessToken: "access-token-atual-confidencial" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
  });

  it("envia a requisição de refresh ao endpoint de token com client_secret_basic", async () => {
    const ambiente = cenario();
    const identificador = sessaoPrestesAExpirar(ambiente);

    await ambiente.renovador.obterAccessToken(identificador);

    const requisicao = ambiente.provedor.requisicoesToken[0];
    expect(requisicao?.corpo.get("grant_type")).toBe("refresh_token");
    expect(requisicao?.corpo.get("refresh_token")).toBe("refresh-token-atual-confidencial");
    expect(requisicao?.autorizacao).toMatch(/^Basic /);
    expect(requisicao?.corpo.toString()).not.toContain(CONFIGURACAO.clientSecret);
  });

  it("responde sessão encerrada para identificador ausente, forjado ou malformado sem consultar o provedor", async () => {
    const ambiente = cenario();
    ambiente.criarSessao();

    for (const identificador of ["d".repeat(43), "malformado", ""]) {
      expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
    }
    expect(ambiente.provedor.urlsConsultadas).toEqual([]);
  });

  it("responde sessão encerrada para sessão expirada sem consultar o provedor", async () => {
    const ambiente = cenario();
    const identificador = ambiente.criarSessao();
    ambiente.avancar(INATIVIDADE_SESSAO_MS);

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.provedor.urlsConsultadas).toEqual([]);
  });
});

describe("rotação e atualização atômica das credenciais", () => {
  it("substitui access token, refresh token e prazos quando o provedor rotaciona o refresh token", async () => {
    const ambiente = cenario();
    const identificador = sessaoPrestesAExpirar(ambiente);
    const csrfAntes = ambiente.servico.obterSessao(identificador)?.csrfToken;

    await ambiente.renovador.obterAccessToken(identificador);

    const agora = INICIO + CINCO_MINUTOS - ANTECEDENCIA_RENOVACAO_MS;
    expect(ambiente.servico.obterSessao(identificador)).toEqual({
      assunto: "profissional-ficticio",
      nivelAutenticacao: 2,
      csrfToken: csrfAntes,
      accessToken: "access-token-renovado-confidencial",
      accessTokenExpiraEm: agora + CINCO_MINUTOS,
      refreshToken: "refresh-token-rotacionado-confidencial",
      refreshTokenExpiraEm: agora + 1_800_000,
      perfil: expect.any(String),
      geracao: expect.any(Number),
    });
  });

  it("preserva o refresh token e seu prazo quando a resposta não traz rotação", async () => {
    const ambiente = cenario({
      respostaToken: () => tokensRenovados({ refresh_token: undefined, refresh_expires_in: 99_999 }),
    });
    const identificador = sessaoPrestesAExpirar(ambiente);

    await ambiente.renovador.obterAccessToken(identificador);

    const sessao = ambiente.servico.obterSessao(identificador);
    expect(sessao?.accessToken).toBe("access-token-renovado-confidencial");
    expect(sessao?.refreshToken).toBe("refresh-token-atual-confidencial");
    expect(sessao?.refreshTokenExpiraEm).toBe(INICIO + 30 * 60_000);
  });

  it("não inventa prazos ausentes na resposta de renovação", async () => {
    const ambiente = cenario({
      respostaToken: () => tokensRenovados({ expires_in: undefined, refresh_expires_in: undefined }),
    });
    const identificador = sessaoPrestesAExpirar(ambiente);

    await ambiente.renovador.obterAccessToken(identificador);

    const sessao = ambiente.servico.obterSessao(identificador);
    expect(sessao?.accessToken).toBe("access-token-renovado-confidencial");
    expect(sessao).not.toHaveProperty("accessTokenExpiraEm");
    expect(sessao).not.toHaveProperty("refreshTokenExpiraEm");
  });

  it("usa o refresh token rotacionado na renovação seguinte", async () => {
    const ambiente = cenario();
    const identificador = sessaoPrestesAExpirar(ambiente);
    await ambiente.renovador.obterAccessToken(identificador);
    ambiente.avancar(CINCO_MINUTOS - ANTECEDENCIA_RENOVACAO_MS);

    await ambiente.renovador.obterAccessToken(identificador);

    expect(ambiente.provedor.requisicoesToken.map((requisicao) => requisicao.corpo.get("refresh_token"))).toEqual([
      "refresh-token-atual-confidencial",
      "refresh-token-rotacionado-confidencial",
    ]);
  });

  it("requisição posterior à renovação usa as novas credenciais sem renovar novamente", async () => {
    const ambiente = cenario();
    const identificador = sessaoPrestesAExpirar(ambiente);
    await ambiente.renovador.obterAccessToken(identificador);

    const resultado = await ambiente.renovador.obterAccessToken(identificador);

    expect(resultado).toEqual({ situacao: "AUTORIZADO", accessToken: "access-token-renovado-confidencial" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("aceita ID token renovado do mesmo sujeito", async () => {
    const chaves = gerarParRs256();
    const agora = Math.floor(Date.now() / 1000);
    const ambiente = cenario({
      chavesAssinatura: chaves,
      respostaToken: () =>
        tokensRenovados({
          id_token: assinarIdToken(chaves, {
            iss: ISSUER,
            aud: CLIENT_ID,
            azp: CLIENT_ID,
            sub: "profissional-ficticio",
            iat: agora,
            exp: agora + 300,
          }),
        }),
    });
    const identificador = sessaoPrestesAExpirar(ambiente);

    const resultado = await ambiente.renovador.obterAccessToken(identificador);

    expect(resultado).toEqual({ situacao: "AUTORIZADO", accessToken: "access-token-renovado-confidencial" });
  });
});

describe("sessão sem refresh token utilizável", () => {
  it("encerra a sessão sem consultar o provedor quando não há refresh token e o access token expirou", async () => {
    const ambiente = cenario();
    const identificador = ambiente.criarSessao({ refreshToken: undefined, refreshTokenExpiraEm: undefined });
    ambiente.avancar(CINCO_MINUTOS);

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.provedor.urlsConsultadas).toEqual([]);
  });

  it("encerra a sessão sem consultar o provedor quando o refresh token expirou e o access token também", async () => {
    const ambiente = cenario();
    const identificador = ambiente.criarSessao({ refreshTokenExpiraEm: INICIO + CINCO_MINUTOS });
    ambiente.avancar(CINCO_MINUTOS);

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.provedor.urlsConsultadas).toEqual([]);
  });

  it("continua usando o access token ainda válido quando não há como renová-lo", async () => {
    const ambiente = cenario();
    const identificador = sessaoPrestesAExpirar(ambiente, { refreshToken: undefined, refreshTokenExpiraEm: undefined });

    const resultado = await ambiente.renovador.obterAccessToken(identificador);

    expect(resultado).toEqual({ situacao: "AUTORIZADO", accessToken: "access-token-atual-confidencial" });
    expect(ambiente.provedor.urlsConsultadas).toEqual([]);
  });
});

describe("falhas de renovação", () => {
  it.each([
    ["HTTP 400", 400],
    ["HTTP 401", 401],
  ])("invalid_grant (%s) encerra a sessão como credencial rejeitada, sem repetir", async (_caso, status) => {
    const ambiente = cenario({
      respostaToken: () => respostaJson({ error: "invalid_grant", error_description: "Token is not active" }, status),
    });
    const identificador = sessaoPrestesAExpirar(ambiente);

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("HTTP 429 com invalid_grant prevalece como indisponibilidade, invalida a sessão e não repete", async () => {
    const ambiente = cenario({
      respostaToken: () => respostaJson({ error: "invalid_grant", error_description: "Token is not active" }, 429),
    });
    const identificador = sessaoPrestesAExpirar(ambiente);

    const resultado = await ambiente.renovador.obterAccessToken(identificador);

    expect(resultado).toEqual({ situacao: "PROVEDOR_INDISPONIVEL", sessaoEncerrada: true });
    expect(JSON.stringify(resultado)).not.toMatch(/confidencial|invalid_grant|Token is not active/);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.renovador.renovacoesEmAndamento()).toBe(0);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.provedor.requisicoesToken[0]?.corpo.get("refresh_token")).toBe("refresh-token-atual-confidencial");
  });

  it.each([
    ["HTTP 500 com corpo OAuth2", () => respostaJson({ error: "invalid_grant", error_description: "Token is not active" }, 500)],
    ["HTTP 503 com corpo OAuth2", () => respostaJson({ error: "invalid_grant", error_description: "Token is not active" }, 503)],
    ["erro OAuth2 classificado com HTTP 500", () => Promise.reject(erroInvalidGrantComStatus(500))],
    ["erro OAuth2 classificado com HTTP 503", () => Promise.reject(erroInvalidGrantComStatus(503))],
  ])(
    "invalid_grant em %s prevalece como indisponibilidade, invalida a sessão e não repete",
    async (_caso, resposta) => {
      const ambiente = cenario({ respostaToken: resposta });
      const identificador = sessaoPrestesAExpirar(ambiente);

      const resultado = await ambiente.renovador.obterAccessToken(identificador);

      expect(resultado).toEqual({ situacao: "PROVEDOR_INDISPONIVEL", sessaoEncerrada: true });
      expect(JSON.stringify(resultado)).not.toMatch(/confidencial|invalid_grant|Token is not active/);
      expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
      ambiente.avancar(1_000);
      expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
      expect(ambiente.renovador.renovacoesEmAndamento()).toBe(0);
      expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
      expect(ambiente.provedor.requisicoesToken[0]?.corpo.get("refresh_token")).toBe("refresh-token-atual-confidencial");
    },
  );

  it.each([
    ["invalid_client", () => respostaJson({ error: "invalid_client" }, 401)],
    ["unauthorized_client", () => respostaJson({ error: "unauthorized_client" }, 400)],
    ["temporarily_unavailable com HTTP 400", () => respostaJson({ error: "temporarily_unavailable" }, 400)],
    ["temporarily_unavailable com HTTP 503", () => respostaJson({ error: "temporarily_unavailable" }, 503)],
    ["HTTP 429 com corpo OAuth2", () => respostaJson({ error: "temporarily_unavailable" }, 429)],
    ["HTTP 429 sem corpo OAuth2", () => new Response(null, { status: 429, headers: { "retry-after": "1" } })],
    [
      "challenge HTTP",
      () =>
        new Response(JSON.stringify({ error: "invalid_client" }), {
          status: 401,
          headers: { "content-type": "application/json", "www-authenticate": 'Basic realm="pre-hospitalar"' },
        }),
    ],
    ["HTTP 500", () => new Response("falha", { status: 500 })],
    ["HTTP 503", () => new Response("indisponível", { status: 503 })],
    ["falha de rede", () => Promise.reject(new TypeError("fetch failed"))],
    ["resposta não JSON", () => new Response("<html></html>", { status: 200, headers: { "content-type": "text/html" } })],
    ["resposta incompleta", () => respostaJson({ token_type: "Bearer", expires_in: 300 })],
  ])(
    "%s após o envio do refresh token responde indisponibilidade, invalida a sessão de forma conservadora e não repete",
    async (_caso, resposta) => {
      const ambiente = cenario({ respostaToken: resposta });
      const identificador = sessaoPrestesAExpirar(ambiente);

      expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({
        situacao: "PROVEDOR_INDISPONIVEL",
        sessaoEncerrada: true,
      });
      expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
      expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
      expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    },
  );

  it("falha do JWKS ao validar o ID token renovado responde indisponibilidade e invalida a sessão sem repetir", async () => {
    const chaves = gerarParRs256("chave-rotacionada");
    const agora = Math.floor(Date.now() / 1000);
    const ambiente = cenario({
      chavesAssinatura: chaves,
      respostaJwks: () => new Response("indisponível", { status: 503 }),
      respostaToken: () =>
        tokensRenovados({
          id_token: assinarIdToken(chaves, {
            iss: ISSUER,
            aud: CLIENT_ID,
            azp: CLIENT_ID,
            sub: "profissional-ficticio",
            iat: agora,
            exp: agora + 300,
          }),
        }),
    });
    const identificador = sessaoPrestesAExpirar(ambiente);

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({
      situacao: "PROVEDOR_INDISPONIVEL",
      sessaoEncerrada: true,
    });
    expect(ambiente.provedor.urlsConsultadas.filter((url) => url.endsWith("/certs")).length).toBeGreaterThan(0);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("timeout da renovação invalida a sessão sem repetir", async () => {
    const ambiente = cenario({
      timeoutSegundos: 0.05,
      respostaToken: (_corpo, sinal) =>
        new Promise<Response>((_resolver, rejeitar) => {
          sinal?.addEventListener("abort", () => rejeitar(sinal.reason), { once: true });
        }),
    });
    const identificador = sessaoPrestesAExpirar(ambiente);

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({
      situacao: "PROVEDOR_INDISPONIVEL",
      sessaoEncerrada: true,
    });
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it.each([
    ["sem access_token", { access_token: undefined }],
    ["access_token vazio", { access_token: "" }],
    ["token_type DPoP", { token_type: "DPoP" }],
    ["token_type desconhecido", { token_type: "mac" }],
    ["expires_in zerado", { expires_in: 0 }],
    ["expires_in negativo", { expires_in: -10 }],
    ["expires_in com instante não finito", { expires_in: 1e308 }],
    ["refresh_token vazio", { refresh_token: "" }],
    ["refresh_token não textual", { refresh_token: 123 }],
  ])("resposta malformada (%s) é rejeitada sem atualização parcial", async (_caso, adicionais) => {
    const ambiente = cenario({ respostaToken: () => tokensRenovados(adicionais) });
    const identificador = sessaoPrestesAExpirar(ambiente);
    const espiao = vi.spyOn(ambiente.servico, "atualizarCredenciais");

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({
      situacao: "PROVEDOR_INDISPONIVEL",
      sessaoEncerrada: true,
    });
    expect(espiao).not.toHaveBeenCalled();
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
  });

  it("rejeita ID token renovado de outro sujeito", async () => {
    const chaves = gerarParRs256();
    const agora = Math.floor(Date.now() / 1000);
    const ambiente = cenario({
      chavesAssinatura: chaves,
      respostaToken: () =>
        tokensRenovados({
          id_token: assinarIdToken(chaves, {
            iss: ISSUER,
            aud: CLIENT_ID,
            azp: CLIENT_ID,
            sub: "outro-profissional",
            iat: agora,
            exp: agora + 300,
          }),
        }),
    });
    const identificador = sessaoPrestesAExpirar(ambiente);

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({
      situacao: "PROVEDOR_INDISPONIVEL",
      sessaoEncerrada: true,
    });
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
  });

  it("rejeita ID token renovado com assinatura de chave não confiável", async () => {
    const agora = Math.floor(Date.now() / 1000);
    const ambiente = cenario({
      respostaToken: () =>
        tokensRenovados({
          id_token: assinarIdToken(gerarParRs256(), {
            iss: ISSUER,
            aud: CLIENT_ID,
            sub: "profissional-ficticio",
            iat: agora,
            exp: agora + 300,
          }),
        }),
    });
    const identificador = sessaoPrestesAExpirar(ambiente);

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({
      situacao: "PROVEDOR_INDISPONIVEL",
      sessaoEncerrada: true,
    });
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
  });

  it("indisponibilidade da descoberta falha fechada sem enviar o refresh token nem encerrar a sessão", async () => {
    const ambiente = cenario({}, { obterProvedorConfiguracao: () => Promise.reject(new Error("descoberta indisponível")) });
    const identificador = sessaoPrestesAExpirar(ambiente);

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({
      situacao: "PROVEDOR_INDISPONIVEL",
      sessaoEncerrada: false,
    });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
    expect(ambiente.servico.obterSessao(identificador)?.accessToken).toBe("access-token-atual-confidencial");
  });

  it("configuração ausente falha fechada sem consultar o provedor nem encerrar a sessão", async () => {
    const ambiente = cenario(
      {},
      {
        obterConfiguracao: () => {
          throw new Error("configuração ausente");
        },
      },
    );
    const identificador = sessaoPrestesAExpirar(ambiente);

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SERVICO_NAO_CONFIGURADO" });
    expect(ambiente.provedor.urlsConsultadas).toEqual([]);
    expect(ambiente.servico.obterSessao(identificador)).toBeDefined();
  });

  it("não registra credenciais nem respostas no console", async () => {
    const espioes = (["log", "info", "warn", "error", "debug"] as const).map((metodo) =>
      vi.spyOn(console, metodo).mockImplementation(() => undefined),
    );
    const ambiente = cenario({ respostaToken: () => respostaJson({ error: "invalid_grant" }, 400) });

    await ambiente.renovador.obterAccessToken(sessaoPrestesAExpirar(ambiente));

    for (const espiao of espioes) {
      expect(espiao).not.toHaveBeenCalled();
    }
  });
});

describe("concorrência e single-flight", () => {
  it("requisições simultâneas da mesma sessão compartilham uma única renovação", async () => {
    const pendente = adiar();
    const ambiente = cenario({ respostaToken: () => pendente.promessa });
    const identificador = sessaoPrestesAExpirar(ambiente);

    const resultados = Promise.all(Array.from({ length: 5 }, () => ambiente.renovador.obterAccessToken(identificador)));
    await aguardarRequisicoesToken(ambiente, 1);
    pendente.resolver(tokensRenovados());

    for (const resultado of await resultados) {
      expect(resultado).toEqual({ situacao: "AUTORIZADO", accessToken: "access-token-renovado-confidencial" });
    }
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("sessões diferentes renovam de forma independente e simultânea", async () => {
    const pendentes = new Map<string, Adiado>();
    const ambiente = cenario({
      respostaToken: (corpo) => {
        const pendente = adiar();
        pendentes.set(corpo.get("refresh_token") ?? "", pendente);
        return pendente.promessa;
      },
    });
    const primeira = ambiente.criarSessao({ refreshToken: "refresh-primeira" });
    const segunda = ambiente.criarSessao({ refreshToken: "refresh-segunda" });
    ambiente.avancar(CINCO_MINUTOS);

    const resultadoPrimeira = ambiente.renovador.obterAccessToken(primeira);
    const resultadoSegunda = ambiente.renovador.obterAccessToken(segunda);
    await aguardarRequisicoesToken(ambiente, 2);
    pendentes.get("refresh-segunda")?.resolver(tokensRenovados({ access_token: "access-segunda" }));
    expect(await resultadoSegunda).toEqual({ situacao: "AUTORIZADO", accessToken: "access-segunda" });
    pendentes.get("refresh-primeira")?.resolver(tokensRenovados({ access_token: "access-primeira" }));

    expect(await resultadoPrimeira).toEqual({ situacao: "AUTORIZADO", accessToken: "access-primeira" });
    expect(ambiente.servico.obterSessao(primeira)?.accessToken).toBe("access-primeira");
    expect(ambiente.servico.obterSessao(segunda)?.accessToken).toBe("access-segunda");
  });

  it("rejeição definitiva é compartilhada com as requisições concorrentes", async () => {
    const pendente = adiar();
    const ambiente = cenario({ respostaToken: () => pendente.promessa });
    const identificador = sessaoPrestesAExpirar(ambiente);

    const resultados = Promise.all([
      ambiente.renovador.obterAccessToken(identificador),
      ambiente.renovador.obterAccessToken(identificador),
    ]);
    await aguardarRequisicoesToken(ambiente, 1);
    pendente.resolver(respostaJson({ error: "invalid_grant" }, 400));

    expect(await resultados).toEqual([{ situacao: "SESSAO_ENCERRADA" }, { situacao: "SESSAO_ENCERRADA" }]);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it.each([
    ["invalidação explícita", (ambiente: ReturnType<typeof cenario>, identificador: string) => {
      ambiente.servico.invalidarSessao(identificador);
    }],
    ["expiração por inatividade", (ambiente: ReturnType<typeof cenario>) => {
      ambiente.avancar(INATIVIDADE_SESSAO_MS);
    }],
    ["expiração absoluta", (ambiente: ReturnType<typeof cenario>) => {
      ambiente.avancar(DURACAO_ABSOLUTA_SESSAO_MS);
    }],
  ])("renovação concluída após %s não restaura a sessão", async (_caso, encerrar) => {
    const pendente = adiar();
    const ambiente = cenario({ respostaToken: () => pendente.promessa });
    const identificador = sessaoPrestesAExpirar(ambiente);

    const resultado = ambiente.renovador.obterAccessToken(identificador);
    await aguardarRequisicoesToken(ambiente, 1);
    encerrar(ambiente, identificador);
    pendente.resolver(tokensRenovados());

    expect(await resultado).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("falha de rede após invalidação não restaura a sessão", async () => {
    const pendente = adiar();
    const ambiente = cenario({ respostaToken: () => pendente.promessa });
    const identificador = sessaoPrestesAExpirar(ambiente);

    const resultado = ambiente.renovador.obterAccessToken(identificador);
    await aguardarRequisicoesToken(ambiente, 1);
    ambiente.servico.invalidarSessao(identificador);
    pendente.rejeitar(new TypeError("fetch failed"));

    expect((await resultado).situacao).not.toBe("AUTORIZADO");
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
  });

  it("não envia o refresh token quando a sessão é invalidada durante a descoberta do provedor", async () => {
    let liberarDescoberta!: () => void;
    const descoberta = new Promise<void>((resolver) => {
      liberarDescoberta = resolver;
    });
    const provedorReal = criarProvedorFalso({ respostaToken: () => tokensRenovados() });
    const ambiente = cenario(
      {},
      { obterProvedorConfiguracao: () => descoberta.then(() => provedorReal.provedor.obterConfiguracao()) },
    );
    const identificador = sessaoPrestesAExpirar(ambiente);

    const resultado = ambiente.renovador.obterAccessToken(identificador);
    ambiente.servico.invalidarSessao(identificador);
    liberarDescoberta();

    expect(await resultado).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(provedorReal.requisicoesToken).toHaveLength(0);
  });

  it("resposta tardia de sessão removida não afeta outra sessão do mesmo usuário", async () => {
    const pendente = adiar();
    const ambiente = cenario({ respostaToken: () => pendente.promessa });
    const antiga = sessaoPrestesAExpirar(ambiente);

    const resultado = ambiente.renovador.obterAccessToken(antiga);
    await aguardarRequisicoesToken(ambiente, 1);
    ambiente.servico.invalidarSessao(antiga);
    const nova = ambiente.criarSessao({ accessToken: "access-token-da-nova-sessao", refreshToken: "refresh-token-da-nova-sessao" });
    pendente.resolver(tokensRenovados());

    expect(await resultado).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.servico.obterSessao(nova)?.accessToken).toBe("access-token-da-nova-sessao");
    expect(ambiente.servico.obterSessao(nova)?.refreshToken).toBe("refresh-token-da-nova-sessao");
    expect(ambiente.servico.obterSessao(antiga)).toBeUndefined();
    expect(await ambiente.renovador.obterAccessToken(nova)).toEqual({
      situacao: "AUTORIZADO",
      accessToken: "access-token-da-nova-sessao",
    });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("libera o controle após sucesso e após falha, permitindo nova renovação quando necessária", async () => {
    let tentativa = 0;
    const ambiente = cenario(
      {},
      {
        obterProvedorConfiguracao: () => {
          tentativa += 1;
          return tentativa === 1
            ? Promise.reject(new Error("descoberta indisponível"))
            : criarProvedorFalso({ respostaToken: () => tokensRenovados() }).provedor.obterConfiguracao();
        },
      },
    );
    const identificador = sessaoPrestesAExpirar(ambiente);

    expect((await ambiente.renovador.obterAccessToken(identificador)).situacao).toBe("PROVEDOR_INDISPONIVEL");
    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({
      situacao: "AUTORIZADO",
      accessToken: "access-token-renovado-confidencial",
    });
    ambiente.avancar(CINCO_MINUTOS - ANTECEDENCIA_RENOVACAO_MS);
    expect((await ambiente.renovador.obterAccessToken(identificador)).situacao).toBe("AUTORIZADO");
    expect(tentativa).toBe(3);
  });

  it("não acumula estruturas de controle após muitas renovações concluídas", async () => {
    const ambiente = cenario();
    const identificadores = Array.from({ length: 50 }, () => ambiente.criarSessao());
    ambiente.avancar(CINCO_MINUTOS);

    await Promise.all(identificadores.map((identificador) => ambiente.renovador.obterAccessToken(identificador)));
    for (const identificador of identificadores) {
      ambiente.servico.invalidarSessao(identificador);
    }

    expect(ambiente.renovador.renovacoesEmAndamento()).toBe(0);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(50);
  });

  it("não envia o refresh token quando a sessão expira por inatividade durante a descoberta do provedor", async () => {
    let liberarDescoberta!: () => void;
    const descoberta = new Promise<void>((resolver) => {
      liberarDescoberta = resolver;
    });
    const provedorReal = criarProvedorFalso({ respostaToken: () => tokensRenovados() });
    const ambiente = cenario(
      {},
      { obterProvedorConfiguracao: () => descoberta.then(() => provedorReal.provedor.obterConfiguracao()) },
    );
    const identificador = sessaoPrestesAExpirar(ambiente);

    const resultado = ambiente.renovador.obterAccessToken(identificador);
    ambiente.avancar(INATIVIDADE_SESSAO_MS);
    liberarDescoberta();

    expect(await resultado).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(provedorReal.requisicoesToken).toHaveLength(0);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.renovador.renovacoesEmAndamento()).toBe(0);
  });

  it("expiração absoluta durante a renovação encerra a sessão mesmo com a inatividade ainda válida", async () => {
    const pendente = adiar();
    const ambiente = cenario({ respostaToken: () => pendente.promessa });
    const identificador = ambiente.criarSessao({ refreshTokenExpiraEm: undefined });
    for (let minuto = 10; minuto <= 50; minuto += 10) {
      ambiente.avancar(10 * 60_000);
      expect(ambiente.servico.obterSessao(identificador)).toBeDefined();
    }
    ambiente.avancar(9 * 60_000);

    const resultado = ambiente.renovador.obterAccessToken(identificador);
    await aguardarRequisicoesToken(ambiente, 1);
    ambiente.avancar(DURACAO_ABSOLUTA_SESSAO_MS - 59 * 60_000 - 1);
    expect(ambiente.servico.sessaoVigente(identificador, ambiente.servico.obterSessao(identificador)!)).toBe(true);
    ambiente.avancar(1);
    pendente.resolver(tokensRenovados());

    expect(await resultado).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("descarta as credenciais obtidas quando o compare-and-swap falha após refresh remoto bem-sucedido", async () => {
    const ambiente = cenario();
    const identificador = sessaoPrestesAExpirar(ambiente);
    const atualizar = vi.spyOn(ambiente.servico, "atualizarCredenciais").mockReturnValueOnce(undefined);

    const resultado = await ambiente.renovador.obterAccessToken(identificador);

    expect(resultado).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(atualizar).toHaveBeenCalledTimes(1);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.renovador.renovacoesEmAndamento()).toBe(0);
  });

  it("operação antiga não publica credenciais sobre sessão alterada por outra publicação", async () => {
    const pendente = adiar();
    const ambiente = cenario({ respostaToken: () => pendente.promessa });
    const identificador = sessaoPrestesAExpirar(ambiente);
    const atualizar = vi.spyOn(ambiente.servico, "atualizarCredenciais");

    const resultado = ambiente.renovador.obterAccessToken(identificador);
    await aguardarRequisicoesToken(ambiente, 1);
    const vigente = ambiente.servico.obterSessao(identificador);
    const publicada = ambiente.servico.atualizarCredenciais(identificador, vigente!, {
      accessToken: "access-token-publicado-por-outra-operacao",
    });
    expect(publicada?.accessToken).toBe("access-token-publicado-por-outra-operacao");
    pendente.resolver(tokensRenovados());

    expect(await resultado).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(atualizar).toHaveBeenCalledTimes(1);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("rotação remota seguida de perda da resposta invalida a sessão e nunca reutiliza o refresh token anterior", async () => {
    const rotacionados: string[] = [];
    const ambiente = cenario({
      respostaToken: (corpo) => {
        rotacionados.push(corpo.get("refresh_token") ?? "");
        return Promise.reject(new TypeError("fetch failed", { cause: new Error("ECONNRESET") }));
      },
    });
    const identificador = sessaoPrestesAExpirar(ambiente);

    const resultados = await Promise.all([
      ambiente.renovador.obterAccessToken(identificador),
      ambiente.renovador.obterAccessToken(identificador),
    ]);

    expect(resultados).toEqual([
      { situacao: "PROVEDOR_INDISPONIVEL", sessaoEncerrada: true },
      { situacao: "PROVEDOR_INDISPONIVEL", sessaoEncerrada: true },
    ]);
    expect(rotacionados).toEqual(["refresh-token-atual-confidencial"]);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
    ambiente.avancar(1_000);
    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({ situacao: "SESSAO_ENCERRADA" });
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it.each([
    ["sucesso", () => tokensRenovados(), "AUTORIZADO"],
    ["invalid_grant", () => respostaJson({ error: "invalid_grant" }, 400), "SESSAO_ENCERRADA"],
    ["falha de rede", () => Promise.reject(new TypeError("fetch failed")), "PROVEDOR_INDISPONIVEL"],
  ])("libera a entrada single-flight após %s", async (_caso, resposta, situacao) => {
    const pendente = adiar();
    const ambiente = cenario({ respostaToken: () => pendente.promessa });
    const identificador = sessaoPrestesAExpirar(ambiente);

    const resultado = ambiente.renovador.obterAccessToken(identificador);
    await aguardarRequisicoesToken(ambiente, 1);
    expect(ambiente.renovador.renovacoesEmAndamento()).toBe(1);
    Promise.resolve()
      .then(resposta)
      .then(pendente.resolver, pendente.rejeitar);

    expect((await resultado).situacao).toBe(situacao);
    expect(ambiente.renovador.renovacoesEmAndamento()).toBe(0);
  });

  it("libera a entrada single-flight quando a publicação das credenciais lança exceção", async () => {
    const ambiente = cenario();
    const identificador = sessaoPrestesAExpirar(ambiente);
    vi.spyOn(ambiente.servico, "atualizarCredenciais").mockImplementationOnce(() => {
      throw new Error("falha inesperada");
    });

    expect(await ambiente.renovador.obterAccessToken(identificador)).toEqual({
      situacao: "PROVEDOR_INDISPONIVEL",
      sessaoEncerrada: true,
    });
    expect(ambiente.renovador.renovacoesEmAndamento()).toBe(0);
    expect(ambiente.servico.obterSessao(identificador)).toBeUndefined();
  });
});
