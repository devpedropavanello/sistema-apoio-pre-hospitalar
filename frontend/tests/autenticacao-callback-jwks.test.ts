import * as client from "openid-client";
import { describe, expect, it } from "vitest";

import {
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  criarAmbiente,
  iniciarLogin,
  requisicaoCallback,
  valorDoCookie,
} from "./helpers/ambiente-autenticacao";
import { METADADOS } from "./helpers/provedor-oidc-falso";

type RespostaJwks = (sinal: AbortSignal | undefined) => Response | Promise<Response>;

function ambienteComJwks(respostaJwks: RespostaJwks, timeoutSegundos?: number) {
  return criarAmbiente(timeoutSegundos === undefined ? {} : { timeoutSegundos }, {
    obterProvedor: async (provedor) => {
      const configuracao = await provedor.provedor.obterConfiguracao();
      const fetchOriginal = configuracao[client.customFetch];
      if (fetchOriginal === undefined) {
        throw new Error("O provedor falso deve definir customFetch.");
      }
      configuracao[client.customFetch] = async (url, init) =>
        url === METADADOS.jwks_uri ? respostaJwks(init.signal ?? undefined) : fetchOriginal(url, init);
      return configuracao;
    },
  });
}

async function executarCallback(ambiente: ReturnType<typeof ambienteComJwks>) {
  const login = await iniciarLogin(ambiente);
  const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
  return { login, resposta };
}

function expectarSemSessao(ambiente: ReturnType<typeof ambienteComJwks>, resposta: Response) {
  expect(ambiente.criarSessao).not.toHaveBeenCalled();
  expect(valorDoCookie(resposta, NOME_COOKIE_SESSAO)).toBeUndefined();
  expect(resposta.headers.get("location")).toBeNull();
  expect(resposta.headers.get("cache-control")).toBe("no-store");
  expect(resposta.headers.getSetCookie().some((cookie) => cookie.startsWith(`${NOME_COOKIE_TRANSACAO}=;`))).toBe(true);
}

describe("GET /api/profissional/auth/callback — falhas do JWKS", () => {
  it("responde 503 e não cria sessão quando a rede falha ao obter o JWKS", async () => {
    const ambiente = ambienteComJwks(() => Promise.reject(new TypeError("fetch failed")));

    const { resposta } = await executarCallback(ambiente);

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expectarSemSessao(ambiente, resposta);
  });

  it("responde 503 e não cria sessão quando o JWKS responde 5xx", async () => {
    const ambiente = ambienteComJwks(() => new Response("erro", { status: 503 }));

    const { resposta } = await executarCallback(ambiente);

    expect(resposta.status).toBe(503);
    expectarSemSessao(ambiente, resposta);
  });

  it("responde 503 e não cria sessão quando o JWKS excede o timeout", async () => {
    const ambiente = ambienteComJwks(
      (sinal) =>
        new Promise<Response>((_resolve, rejeitar) => {
          sinal?.addEventListener("abort", () => rejeitar(sinal.reason));
        }),
      0.05,
    );

    const { resposta } = await executarCallback(ambiente);

    expect(resposta.status).toBe(503);
    expectarSemSessao(ambiente, resposta);
  });

  it.each([
    ["corpo que não é JSON", () => new Response("<html>", { status: 200, headers: { "content-type": "text/html" } })],
    ["JSON sem a lista de chaves", () => Response.json({ chaves: [] })],
    ["lista de chaves vazia", () => Response.json({ keys: [] })],
    ["chave sem parâmetros públicos", () => Response.json({ keys: [{ kty: "RSA", kid: "chave-ficticia" }] })],
  ])("rejeita com 401 e não cria sessão quando o JWKS tem %s", async (_nome, resposta) => {
    const ambiente = ambienteComJwks(resposta);

    const resultado = await executarCallback(ambiente);

    expect(resultado.resposta.status).toBe(401);
    expect(await resultado.resposta.json()).toMatchObject({ codigo: "AUTENTICACAO_REJEITADA" });
    expectarSemSessao(ambiente, resultado.resposta);
  });

  it("não vaza tokens nem detalhes do JWKS nas respostas de falha", async () => {
    const ambiente = ambienteComJwks(() => new Response("erro interno do jwks", { status: 500 }));

    const { resposta } = await executarCallback(ambiente);
    const texto = await resposta.text();

    for (const sensivel of ["access-token-ficticio", "refresh-token-ficticio", "jwks", "codigo-ficticio"]) {
      expect(texto).not.toContain(sensivel);
    }
  });
});
