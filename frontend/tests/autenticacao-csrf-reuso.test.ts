import { describe, expect, it } from "vitest";

import { CAPACIDADE_CONTEXTOS, DURACAO_TRANSACAO_MS } from "../src/lib/autenticacao/sessao";
import {
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  criarAmbiente,
  iniciarLogin,
  prepararContexto,
  requisicaoCallback,
  requisicaoGet,
  requisicaoLogin,
  valorDoCookie,
  MARCADOR_PADRAO,
} from "./helpers/ambiente-autenticacao";

const CAMINHO_CSRF = "/api/profissional/auth/csrf?finalidade=login";

async function corpoJson(resposta: Response): Promise<Record<string, unknown>> {
  return (await resposta.json()) as Record<string, unknown>;
}

function ocupacaoDeContextos(ambiente: ReturnType<typeof criarAmbiente>): number {
  let ocupadas = 0;
  while (true) {
    try {
      ambiente.servico.iniciarContexto(MARCADOR_PADRAO);
      ocupadas += 1;
    } catch {
      return CAPACIDADE_CONTEXTOS - ocupadas;
    }
  }
}

describe("GET /api/profissional/auth/csrf com contexto pré-login existente", () => {
  it("reutiliza o contexto válido do mesmo navegador sem emitir novo cookie", async () => {
    const ambiente = criarAmbiente();
    const primeiro = await prepararContexto(ambiente);

    const segunda = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, primeiro.cookie));

    expect(segunda.status).toBe(200);
    expect(await corpoJson(segunda)).toEqual({ csrfToken: primeiro.csrfToken });
    expect(segunda.headers.getSetCookie()).toEqual([]);
    expect(segunda.headers.get("cache-control")).toBe("no-store");
  });

  it("não aumenta a ocupação de contextos em requisições repetidas com cookie válido", async () => {
    const ambiente = criarAmbiente();
    const primeiro = await prepararContexto(ambiente);

    for (let i = 0; i < 20; i += 1) {
      expect((await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, primeiro.cookie))).status).toBe(200);
    }

    expect(ocupacaoDeContextos(ambiente)).toBe(1);
  });

  it("mantém o login funcional com o token reutilizado", async () => {
    const ambiente = criarAmbiente();
    const primeiro = await prepararContexto(ambiente);
    const repetida = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, primeiro.cookie));
    const { csrfToken } = (await repetida.json()) as { csrfToken: string };

    const login = await ambiente.handlers.login(requisicaoLogin({ cookie: primeiro.cookie, token: csrfToken }));

    expect(login.status).toBe(303);
  });

  it("emite novo contexto quando o cookie é forjado, sem reaproveitar o valor recebido", async () => {
    const ambiente = criarAmbiente();
    const forjado = `${NOME_COOKIE_TRANSACAO}=${"f".repeat(43)}`;

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, forjado));
    const identificador = valorDoCookie(resposta, NOME_COOKIE_TRANSACAO);

    expect(resposta.status).toBe(200);
    expect(identificador).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(identificador).not.toBe("f".repeat(43));
  });

  it("emite novo contexto quando o cookie é malformado", async () => {
    const ambiente = criarAmbiente();

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, `${NOME_COOKIE_TRANSACAO}=invalido`));

    expect(resposta.status).toBe(200);
    expect(valorDoCookie(resposta, NOME_COOKIE_TRANSACAO)).toMatch(/^[A-Za-z0-9_-]{43}$/);
  });

  it("não aceita o cookie de sessão como contexto", async () => {
    const ambiente = criarAmbiente();
    const primeiro = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.csrf(
      requisicaoGet(CAMINHO_CSRF, `${NOME_COOKIE_SESSAO}=${primeiro.identificador}`),
    );

    expect(valorDoCookie(resposta, NOME_COOKIE_TRANSACAO)).not.toBe(primeiro.identificador);
    expect(((await corpoJson(resposta)).csrfToken as string) === primeiro.csrfToken).toBe(false);
  });

  it("emite novo contexto, com novo token, depois que o contexto expira", async () => {
    const ambiente = criarAmbiente();
    const primeiro = await prepararContexto(ambiente);
    ambiente.avancar(DURACAO_TRANSACAO_MS);

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, primeiro.cookie));
    const corpo = await corpoJson(resposta);

    expect(resposta.status).toBe(200);
    expect(valorDoCookie(resposta, NOME_COOKIE_TRANSACAO)).not.toBe(primeiro.identificador);
    expect(corpo.csrfToken).not.toBe(primeiro.csrfToken);
  });

  it("continua atendendo cookie válido com a capacidade esgotada e recusa apenas novos contextos", async () => {
    const ambiente = criarAmbiente();
    const primeiro = await prepararContexto(ambiente);
    for (let i = 1; i < CAPACIDADE_CONTEXTOS; i += 1) {
      await prepararContexto(ambiente);
    }

    const reutilizado = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, primeiro.cookie));
    const anonimo = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF));

    expect(reutilizado.status).toBe(200);
    expect(anonimo.status).toBe(503);
    expect(anonimo.headers.getSetCookie()).toEqual([]);
  });

  it("não expõe o identificador do contexto nem dados além do token CSRF", async () => {
    const ambiente = criarAmbiente();
    const primeiro = await prepararContexto(ambiente);

    const texto = await (await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, primeiro.cookie))).text();

    expect(Object.keys(JSON.parse(texto) as object)).toEqual(["csrfToken"]);
    expect(texto).not.toContain(primeiro.identificador);
  });
});

describe("GET /api/profissional/auth/csrf com transação OIDC pendente", () => {
  it("responde 409 sanitizado sem modificar o cookie da transação", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, login.cookie));
    const texto = await resposta.text();

    expect(resposta.status).toBe(409);
    expect(JSON.parse(texto)).toMatchObject({ codigo: "LOGIN_EM_ANDAMENTO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(resposta.headers.get("cache-control")).toBe("no-store");
    for (const sensivel of [login.identificador, login.state, login.nonce, login.contexto.csrfToken]) {
      expect(texto).not.toContain(sensivel);
    }
  });

  it("não invalida a transação: o callback legítimo ainda a consome e cria a sessão", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, login.cookie));
    await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, login.cookie));
    const callback = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(callback.status).toBe(303);
    expect(valorDoCookie(callback, NOME_COOKIE_SESSAO)).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(ambiente.criarSessao).toHaveBeenCalledTimes(1);
  });

  it("depois do callback, o mesmo cookie deixa de indicar login em andamento", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, login.cookie));

    expect(resposta.status).toBe(200);
    expect(valorDoCookie(resposta, NOME_COOKIE_TRANSACAO)).not.toBe(login.identificador);
  });

  it("depois da expiração da transação, volta a emitir contexto novo", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    ambiente.avancar(DURACAO_TRANSACAO_MS);

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, login.cookie));

    expect(resposta.status).toBe(200);
    expect(valorDoCookie(resposta, NOME_COOKIE_TRANSACAO)).toMatch(/^[A-Za-z0-9_-]{43}$/);
  });

  it("não promove contexto incorreto quando GET /csrf chega durante o login em andamento", async () => {
    let liberar: () => void = () => undefined;
    const portao = new Promise<void>((resolve) => {
      liberar = resolve;
    });
    const ambiente = criarAmbiente(
      {},
      {
        obterProvedor: async (provedor) => {
          await portao;
          return provedor.provedor.obterConfiguracao();
        },
      },
    );
    const contexto = await prepararContexto(ambiente);

    const loginPendente = ambiente.handlers.login(requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }));
    const concorrente = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, contexto.cookie));
    liberar();
    const login = await loginPendente;

    expect(concorrente.status).toBe(200);
    expect(concorrente.headers.getSetCookie()).toEqual([]);
    expect(login.status).toBe(303);
    const identificador = valorDoCookie(login, NOME_COOKIE_TRANSACAO) ?? "";
    const cookie = `${NOME_COOKIE_TRANSACAO}=${identificador}`;
    const parametros = ambiente.provedor.parametrosAutorizacao(new URL(login.headers.get("location") ?? "about:blank"));
    const state = parametros?.get("state") ?? "";
    const posterior = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, cookie));
    expect(posterior.status).toBe(409);
    ambiente.provedor.nonceDaUltimaAutorizacao.valor = parametros?.get("nonce") ?? "";
    const callback = await ambiente.handlers.callback(requisicaoCallback({ cookie, state }));
    expect(callback.status).toBe(303);
  });
});
