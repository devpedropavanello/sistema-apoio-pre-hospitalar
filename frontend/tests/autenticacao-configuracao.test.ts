import { afterEach, describe, expect, it } from "vitest";

import {
  type AmbienteProfissional,
  CAMINHO_CALLBACK,
  ConfiguracaoProfissionalError,
  obterConfiguracaoProfissional,
} from "../src/lib/autenticacao/configuracao";
import { criarRegistroOcorrenciaHandler } from "../src/lib/ocorrencias/registro-handler";
import { iniciarUpstream, responderJson, type UpstreamDescartavel } from "./helpers/upstream";

const SEGREDO = "segredo-ficticio-para-testes";
const ID_OCORRENCIA = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";

const upstreamsAbertos: UpstreamDescartavel[] = [];

afterEach(async () => {
  await Promise.all(upstreamsAbertos.splice(0).map((upstream) => upstream.fechar()));
});

const ENV_VALIDO = {
  BFF_OIDC_ISSUER: "https://identidade.exemplo.test/realms/pre-hospitalar",
  BFF_PUBLIC_ORIGIN: "https://painel.exemplo.test",
  BFF_OIDC_CLIENT_ID: "pre-hospitalar-bff",
  BFF_OIDC_CLIENT_SECRET: SEGREDO,
} as const;

function envCom(alteracoes: Record<string, string | undefined>): AmbienteProfissional {
  return { ...ENV_VALIDO, ...alteracoes };
}

function falhaDe(env: AmbienteProfissional): ConfiguracaoProfissionalError {
  try {
    obterConfiguracaoProfissional(env);
  } catch (erro) {
    expect(erro).toBeInstanceOf(ConfiguracaoProfissionalError);
    return erro as ConfiguracaoProfissionalError;
  }
  throw new Error("A configuração deveria ter sido rejeitada.");
}

describe("configuração profissional válida", () => {
  it("devolve a configuração com callback derivado da origem canônica e caminho fixo", () => {
    const configuracao = obterConfiguracaoProfissional(envCom({}));

    expect(configuracao).toEqual({
      issuer: "https://identidade.exemplo.test/realms/pre-hospitalar",
      origemPublica: "https://painel.exemplo.test",
      urlCallback: `https://painel.exemplo.test${CAMINHO_CALLBACK}`,
      clientId: "pre-hospitalar-bff",
      clientSecret: SEGREDO,
      acrMinimo: 2,
    });
  });

  it("fixa o caminho do callback profissional em /api/profissional/auth/callback", () => {
    expect(CAMINHO_CALLBACK).toBe("/api/profissional/auth/callback");
    expect(obterConfiguracaoProfissional(envCom({})).urlCallback).toBe(
      "https://painel.exemplo.test/api/profissional/auth/callback",
    );
  });

  it("canoniza a origem pública removendo a barra final e a porta padrão", () => {
    const configuracao = obterConfiguracaoProfissional(envCom({ BFF_PUBLIC_ORIGIN: "https://PAINEL.exemplo.test:443/" }));

    expect(configuracao.origemPublica).toBe("https://painel.exemplo.test");
    expect(configuracao.urlCallback).toBe(`https://painel.exemplo.test${CAMINHO_CALLBACK}`);
  });

  it("preserva porta não padrão na origem pública", () => {
    const configuracao = obterConfiguracaoProfissional(envCom({ BFF_PUBLIC_ORIGIN: "https://painel.exemplo.test:8443" }));

    expect(configuracao.urlCallback).toBe(`https://painel.exemplo.test:8443${CAMINHO_CALLBACK}`);
  });

  it("aceita ACR mínimo superior a 2", () => {
    expect(obterConfiguracaoProfissional(envCom({ BFF_OIDC_MINIMUM_ACR: "3" })).acrMinimo).toBe(3);
  });

  it("não usa nenhuma variável NEXT_PUBLIC_ nem aceita callback vindo do ambiente do navegador", () => {
    const configuracao = obterConfiguracaoProfissional(
      envCom({ NEXT_PUBLIC_CALLBACK: "https://atacante.test/cb", BFF_CALLBACK_URL: "https://atacante.test/cb" }),
    );

    expect(configuracao.urlCallback).toBe(`https://painel.exemplo.test${CAMINHO_CALLBACK}`);
  });
});

describe("configuração profissional inválida", () => {
  it.each([
    ["ACR igual a 1", "1"],
    ["ACR igual a 0", "0"],
    ["ACR negativo", "-1"],
    ["ACR decimal", "2.5"],
    ["ACR textual", "dois"],
    ["ACR vazio", ""],
  ])("rejeita %s", (_descricao, valor) => {
    expect(falhaDe(envCom({ BFF_OIDC_MINIMUM_ACR: valor })).codigo).toBe("ACR_MINIMO_INVALIDO");
  });

  it("rejeita issuer em HTTP", () => {
    expect(falhaDe(envCom({ BFF_OIDC_ISSUER: "http://identidade.exemplo.test/realms/pre-hospitalar" })).codigo).toBe(
      "ISSUER_INVALIDO",
    );
  });

  it("rejeita origem pública em HTTP", () => {
    expect(falhaDe(envCom({ BFF_PUBLIC_ORIGIN: "http://painel.exemplo.test" })).codigo).toBe("ORIGEM_PUBLICA_INVALIDA");
  });

  it.each([
    ["issuer com credenciais", "BFF_OIDC_ISSUER", "https://usuario:senha@identidade.exemplo.test/realms/x"],
    ["issuer com query", "BFF_OIDC_ISSUER", "https://identidade.exemplo.test/realms/x?a=1"],
    ["issuer com fragmento", "BFF_OIDC_ISSUER", "https://identidade.exemplo.test/realms/x#a"],
    ["issuer não URL", "BFF_OIDC_ISSUER", "identidade"],
    ["origem com caminho", "BFF_PUBLIC_ORIGIN", "https://painel.exemplo.test/app"],
    ["origem com query", "BFF_PUBLIC_ORIGIN", "https://painel.exemplo.test/?a=1"],
    ["origem com credenciais", "BFF_PUBLIC_ORIGIN", "https://usuario:senha@painel.exemplo.test"],
    ["origem não URL", "BFF_PUBLIC_ORIGIN", "painel"],
  ])("rejeita %s", (_descricao, variavel, valor) => {
    expect(() => obterConfiguracaoProfissional(envCom({ [variavel]: valor }))).toThrow(ConfiguracaoProfissionalError);
  });

  it.each([
    ["BFF_OIDC_ISSUER", "ISSUER_AUSENTE"],
    ["BFF_PUBLIC_ORIGIN", "ORIGEM_PUBLICA_AUSENTE"],
    ["BFF_OIDC_CLIENT_ID", "CLIENT_ID_AUSENTE"],
    ["BFF_OIDC_CLIENT_SECRET", "CLIENT_SECRET_AUSENTE"],
  ])("rejeita a ausência de %s", (variavel, codigo) => {
    expect(falhaDe(envCom({ [variavel]: undefined })).codigo).toBe(codigo);
    expect(falhaDe(envCom({ [variavel]: "   " })).codigo).toBe(codigo);
  });

  it("não vaza o segredo nem valores informados nas mensagens de erro", () => {
    const erros = [
      falhaDe(envCom({ BFF_OIDC_ISSUER: `http://usuario:${SEGREDO}@identidade.exemplo.test/x` })),
      falhaDe(envCom({ BFF_PUBLIC_ORIGIN: `http://painel.exemplo.test/${SEGREDO}` })),
      falhaDe(envCom({ BFF_OIDC_MINIMUM_ACR: `1-${SEGREDO}` })),
    ];

    for (const erro of erros) {
      expect(erro.message).not.toContain(SEGREDO);
      expect(erro.message).not.toContain("exemplo.test");
      expect(String(erro.stack)).not.toContain(SEGREDO);
    }
  });
});

describe("ausência da configuração profissional", () => {
  it("falha de forma sanitizada somente quando a configuração é solicitada", () => {
    const erro = falhaDe({});

    expect(erro.codigo).toBe("ISSUER_AUSENTE");
    expect(erro.message).toBe("A configuração de autenticação profissional está ausente ou inválida.");
  });

  it("não impede o BFF público de registrar ocorrências, que segue encaminhado ao backend sem configuração profissional", async () => {
    const upstream = await iniciarUpstream((_requisicao, resposta) =>
      responderJson(resposta, 201, {
        id: ID_OCORRENCIA,
        status: "RECEBIDA",
        registradaEm: "2026-10-20T15:00:00.123456Z",
      }),
    );
    upstreamsAbertos.push(upstream);
    const handler = criarRegistroOcorrenciaHandler({ obterOrigem: () => upstream.origem, timeoutMs: 2000 });

    expect(falhaDe({}).codigo).toBe("ISSUER_AUSENTE");

    const resposta = await handler(
      new Request("http://localhost:3000/api/v1/ocorrencias", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          descricao: "Ocorrência sintética para demonstração.",
          telefoneContato: "+5500000000000",
          localizacao: { enderecoInformado: "Local fictício" },
        }),
      }),
    );

    expect(resposta.status).toBe(201);
    expect(await resposta.json()).toEqual({
      id: ID_OCORRENCIA,
      status: "RECEBIDA",
      registradaEm: "2026-10-20T15:00:00.123456Z",
    });
    expect(upstream.requisicoes).toHaveLength(1);
    expect(upstream.requisicoes[0]?.caminho).toBe("/api/v1/ocorrencias");
  });
});
