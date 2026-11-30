import { afterEach, describe, expect, it, vi } from "vitest";

import { CAPACIDADE_CONTEXTOS, INATIVIDADE_SESSAO_MS } from "../src/lib/autenticacao/sessao";
import {
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  autenticar,
  criarAmbiente,
  iniciarLogin,
  linhaDoCookie,
  prepararContexto,
  requisicaoCallback,
  requisicaoGet,
  requisicaoLogout,
  valorDoCookie,
  type AmbienteAutenticacao,
  MARCADOR_PADRAO,
} from "./helpers/ambiente-autenticacao";
import { CLIENT_SECRET, ORIGEM_PUBLICA } from "./helpers/provedor-oidc-falso";
import { criarSessaoDeTeste } from "./helpers/sessao-de-teste";

const CAMINHO_CSRF = "/api/profissional/auth/csrf";
const CAMINHO_SESSAO = "/api/profissional/auth/sessao";
const IDENTIFICADOR = /^[A-Za-z0-9_-]{43}$/;

const DADOS_SESSAO = {
  assunto: "profissional-ficticio",
  nivelAutenticacao: 2,
  accessToken: "access-token-ficticio-confidencial",
  refreshToken: "refresh-token-ficticio-confidencial",
};

function sessaoDireta(ambiente: AmbienteAutenticacao, marcador?: string) {
  return criarSessaoDeTeste(ambiente.servico, DADOS_SESSAO, marcador);
}

function expectarSemEmissaoDeCookies(resposta: Response) {
  expect(resposta.headers.getSetCookie()).toEqual([]);
}

function expectarCabecalhosDeSeguranca(resposta: Response) {
  expect(resposta.headers.get("cache-control")).toBe("no-store");
  expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
  expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
}

function ocupacaoDeContextos(ambiente: AmbienteAutenticacao): number {
  let livres = 0;
  while (true) {
    try {
      ambiente.servico.iniciarContexto(MARCADOR_PADRAO);
      livres += 1;
    } catch {
      return CAPACIDADE_CONTEXTOS - livres;
    }
  }
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe("POST /api/profissional/auth/logout — sucesso", () => {
  it("encerra a sessão autenticada pelo fluxo completo e responde 204 sem corpo", async () => {
    const ambiente = criarAmbiente();
    const sessao = await autenticar(ambiente);

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }));

    expect(resposta.status).toBe(204);
    expect(await resposta.text()).toBe("");
    expect(resposta.headers.get("content-type")).toBeNull();
    expectarCabecalhosDeSeguranca(resposta);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
  });

  it("não emite cabeçalhos de expiração que possam apagar cookies de uma autenticação posterior", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }));

    expect(resposta.status).toBe(204);
    expectarSemEmissaoDeCookies(resposta);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(resposta.headers.get("clear-site-data")).toBeNull();
  });

  it("remove a sessão do servidor antes de devolver a resposta", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const encerrarSessao = vi.spyOn(ambiente.servico, "encerrarSessao");

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }));

    expect(encerrarSessao).toHaveBeenCalledExactlyOnceWith(sessao.identificador, expect.objectContaining({ csrfToken: sessao.csrfToken }));
    expect(resposta.status).toBe(204);
    const consulta = await ambiente.handlers.sessao(requisicaoGet(CAMINHO_SESSAO, sessao.cookie));
    expect(consulta.status).toBe(401);
  });

  it("não consulta o provedor de identidade nem exige corpo", async () => {
    const ambiente = criarAmbiente();
    const sessao = await autenticar(ambiente);
    const urlsAntes = ambiente.provedor.urlsConsultadas.length;
    const fetchEspiao = vi.spyOn(globalThis, "fetch");

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }));

    expect(resposta.status).toBe(204);
    expect(ambiente.provedor.urlsConsultadas).toHaveLength(urlsAntes);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(fetchEspiao).not.toHaveBeenCalled();
    expect(resposta.headers.get("location")).toBeNull();
  });

  it("não expõe tokens, segredo, identificadores ou assunto na resposta", async () => {
    const ambiente = criarAmbiente();
    const sessao = await autenticar(ambiente);

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }));
    const exposto = `${await resposta.text()}\n${JSON.stringify([...resposta.headers.entries()])}`;

    for (const sensivel of [
      "access-token-ficticio",
      "refresh-token-ficticio",
      CLIENT_SECRET,
      sessao.identificador,
      sessao.csrfToken,
      "profissional-ficticio",
    ]) {
      expect(exposto).not.toContain(sensivel);
    }
  });

  it("preserva outra sessão do mesmo profissional", async () => {
    const ambiente = criarAmbiente();
    const encerrada = sessaoDireta(ambiente);
    const outra = sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: encerrada.cookie, token: encerrada.csrfToken }),
    );

    expect(resposta.status).toBe(204);
    expect(ambiente.servico.obterSessao(outra.identificador)).toMatchObject({ assunto: DADOS_SESSAO.assunto });
    const consulta = await ambiente.handlers.sessao(requisicaoGet(CAMINHO_SESSAO, outra.cookie));
    expect(consulta.status).toBe(200);
  });

  it("repetição do logout responde 401 e mantém a sessão encerrada", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const requisicao = () => requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken });

    const primeira = await ambiente.handlers.logout(requisicao());
    const segunda = await ambiente.handlers.logout(requisicao());

    expect(primeira.status).toBe(204);
    expect(segunda.status).toBe(401);
    expect(await segunda.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
  });

  it("dois logouts concorrentes da mesma sessão encerram uma única vez", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const outra = sessaoDireta(ambiente);
    const invalidarSessao = vi.spyOn(ambiente.servico, "encerrarSessao");

    const respostas = await Promise.all([
      ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken })),
      ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken })),
    ]);

    expect(respostas.map((resposta) => resposta.status).sort()).toEqual([204, 401]);
    expect(invalidarSessao).toHaveBeenCalledTimes(1);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.servico.obterSessao(outra.identificador)).toBeDefined();
  });

  it("permite nova autenticação independente depois do logout", async () => {
    const ambiente = criarAmbiente();
    const primeira = await autenticar(ambiente);
    await ambiente.handlers.logout(requisicaoLogout({ cookie: primeira.cookie, token: primeira.csrfToken }));

    const segunda = await autenticar(ambiente);

    expect(segunda.identificador).toMatch(IDENTIFICADOR);
    expect(segunda.identificador).not.toBe(primeira.identificador);
    expect(segunda.csrfToken).not.toBe(primeira.csrfToken);
    expect(ambiente.servico.obterSessao(primeira.identificador)).toBeUndefined();
    expect(ambiente.servico.obterSessao(segunda.identificador)).toBeDefined();
  });
});

describe("POST /api/profissional/auth/logout — sessão inválida", () => {
  it("responde 401 sem cookie de sessão e sem emitir cookies", async () => {
    const ambiente = criarAmbiente();
    sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ token: "qualquer" }));

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expectarCabecalhosDeSeguranca(resposta);
  });

  it.each([
    ["desconhecido", `${NOME_COOKIE_SESSAO}=${"d".repeat(43)}`],
    ["malformado", `${NOME_COOKIE_SESSAO}=invalido`],
  ])("responde 401 com cookie de sessão %s, sem invalidar outras sessões", async (_caso, cookie) => {
    const ambiente = criarAmbiente();
    const existente = sessaoDireta(ambiente);
    const invalidarSessao = vi.spyOn(ambiente.servico, "invalidarSessao");

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie, token: existente.csrfToken }));

    expect(resposta.status).toBe(401);
    expect(invalidarSessao).not.toHaveBeenCalled();
    expect(ambiente.servico.obterSessao(existente.identificador)).toBeDefined();
  });

  it("responde 401 com cookie de sessão duplicado sem escolher um dos valores", async () => {
    const ambiente = criarAmbiente();
    const primeira = sessaoDireta(ambiente);
    const segunda = sessaoDireta(ambiente);
    const cookie = `${primeira.cookie}; ${segunda.cookie}`;

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie, token: primeira.csrfToken }));

    expect(resposta.status).toBe(401);
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(primeira.identificador)).toBeDefined();
    expect(ambiente.servico.obterSessao(segunda.identificador)).toBeDefined();
  });

  it("responde 401 sem emitir cookies quando a sessão expirou por inatividade", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    ambiente.avancar(INATIVIDADE_SESSAO_MS);

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }));

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expectarSemEmissaoDeCookies(resposta);
  });

  it("não aceita o identificador de um contexto pré-login como sessão", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: `${NOME_COOKIE_SESSAO}=${contexto.identificador}`, token: contexto.csrfToken }),
    );

    expect(resposta.status).toBe(401);
    expect(ambiente.servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)).toBeDefined();
  });
});

describe("POST /api/profissional/auth/logout — Origin", () => {
  it.each([
    ["ausente", null],
    ["null", "null"],
    ["de outro site", "https://atacante.exemplo.test"],
    ["com outra porta", `${ORIGEM_PUBLICA}:8443`],
    ["com outro esquema", ORIGEM_PUBLICA.replace("https:", "http:")],
    ["com barra final", `${ORIGEM_PUBLICA}/`],
  ])("responde 403 com Origin %s sem tocar na sessão", async (_caso, origem) => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const obterSessao = vi.spyOn(ambiente.servico, "obterSessao");
    const invalidarSessao = vi.spyOn(ambiente.servico, "invalidarSessao");

    const resposta = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken, origem }),
    );

    expect(resposta.status).toBe(403);
    expect(await resposta.json()).toMatchObject({ codigo: "CSRF_INVALIDO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expectarCabecalhosDeSeguranca(resposta);
    expect(obterSessao).not.toHaveBeenCalled();
    expect(invalidarSessao).not.toHaveBeenCalled();
    obterSessao.mockRestore();
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
  });

  it("rejeita requisição cross-site mesmo com token e cookie válidos", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.logout(
      requisicaoLogout({
        cookie: sessao.cookie,
        token: sessao.csrfToken,
        origem: "https://atacante.exemplo.test",
        cabecalhos: { "sec-fetch-site": "cross-site" },
      }),
    );

    expect(resposta.status).toBe(403);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
  });

  it("não confia em Host ou X-Forwarded-Host informados pelo cliente", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.logout(
      requisicaoLogout({
        cookie: sessao.cookie,
        token: sessao.csrfToken,
        origem: "https://atacante.exemplo.test",
        cabecalhos: { host: "atacante.exemplo.test", "x-forwarded-host": "atacante.exemplo.test" },
      }),
    );

    expect(resposta.status).toBe(403);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
  });

  it("não renova a inatividade da sessão quando a Origin é rejeitada", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    ambiente.avancar(INATIVIDADE_SESSAO_MS - 1);

    await ambiente.handlers.logout(
      requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken, origem: "https://atacante.exemplo.test" }),
    );
    ambiente.avancar(1);

    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
  });

  it("não adiciona cabeçalhos CORS", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);

    const respostas = [
      await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken, origem: "https://atacante.exemplo.test" })),
      await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken })),
    ];

    for (const resposta of respostas) {
      expect([...resposta.headers.keys()].filter((nome) => nome.startsWith("access-control-"))).toEqual([]);
    }
  });
});

describe("POST /api/profissional/auth/logout — token CSRF", () => {
  it.each([
    ["ausente", null],
    ["vazio", ""],
    ["inválido", "token-forjado"],
  ])("responde 403 com token %s e preserva sessão e cookies", async (_caso, token) => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token }));

    expect(resposta.status).toBe(403);
    expect(await resposta.json()).toMatchObject({ codigo: "CSRF_INVALIDO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
  });

  it("rejeita o token CSRF de outra sessão", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const outra = sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: outra.csrfToken }));

    expect(resposta.status).toBe(403);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
    expect(ambiente.servico.obterSessao(outra.identificador)).toBeDefined();
  });

  it("rejeita o token do contexto pré-login", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);
    const sessao = sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: `${sessao.cookie}; ${contexto.cookie}`, token: contexto.csrfToken }),
    );

    expect(resposta.status).toBe(403);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
    expect(ambiente.servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)).toBeDefined();
  });

  it.each([
    ["na query", { consulta: "?csrfToken=TOKEN" }],
    ["no Authorization", { cabecalhos: { authorization: "Bearer TOKEN" } }],
    ["em corpo JSON", { cabecalhos: { "content-type": "application/json" }, corpo: JSON.stringify({ csrfToken: "TOKEN" }) }],
    [
      "em corpo de formulário",
      { cabecalhos: { "content-type": "application/x-www-form-urlencoded" }, corpo: "csrfToken=TOKEN" },
    ],
  ])("não aceita o token %s como alternativa ao cabeçalho", async (_caso, variante) => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const substituir = (texto: string | undefined) => texto?.replaceAll("TOKEN", sessao.csrfToken);
    const cabecalhos = Object.fromEntries(
      Object.entries((variante as { cabecalhos?: Record<string, string> }).cabecalhos ?? {}).map(([nome, valor]) => [
        nome,
        substituir(valor) ?? "",
      ]),
    );

    const resposta = await ambiente.handlers.logout(
      requisicaoLogout({
        cookie: sessao.cookie,
        cabecalhos,
        corpo: substituir((variante as { corpo?: string }).corpo),
        consulta: substituir((variante as { consulta?: string }).consulta),
      }),
    );

    expect(resposta.status).toBe(403);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
  });

  it("não consome o token: rejeição anterior não impede o logout com o token correto", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);

    const rejeitada = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: "token-forjado" }));
    const preparada = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, sessao.cookie));
    const aceita = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }));

    expect(rejeitada.status).toBe(403);
    expect(await preparada.json()).toEqual({ csrfToken: sessao.csrfToken });
    expect(aceita.status).toBe(204);
  });

  it("não escreve o token, o cookie ou credenciais no console", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const espioes = (["log", "info", "warn", "error", "debug"] as const).map((metodo) =>
      vi.spyOn(console, metodo).mockImplementation(() => undefined),
    );

    await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: "token-forjado" }));
    await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }));

    for (const espiao of espioes) {
      expect(espiao).not.toHaveBeenCalled();
    }
  });
});

describe("POST /api/profissional/auth/logout — falhas", () => {
  it("responde 503 sem configuração, sem tocar na sessão", async () => {
    const ambiente = criarAmbiente(
      {},
      {
        configuracao: () => {
          throw new Error("configuração ausente");
        },
      },
    );
    const sessao = sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }));

    expect(resposta.status).toBe(503);
    expect(await resposta.json()).toMatchObject({ codigo: "SERVICO_NAO_CONFIGURADO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
  });

  it("responde 500 sanitizado e não devolve 204 quando a invalidação local falha", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    vi.spyOn(ambiente.servico, "encerrarSessao").mockImplementation(() => {
      throw new Error(`falha interna ${sessao.identificador} ${DADOS_SESSAO.accessToken}`);
    });

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }));
    const texto = await resposta.text();

    expect(resposta.status).toBe(500);
    expect(JSON.parse(texto)).toMatchObject({ codigo: "ERRO_INTERNO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(texto).not.toContain(sessao.identificador);
    expect(texto).not.toContain(DADOS_SESSAO.accessToken);
  });

  it("responde 500 quando a leitura da sessão falha", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    vi.spyOn(ambiente.servico, "inspecionarSessao").mockImplementation(() => {
      throw new Error("falha de armazenamento");
    });

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }));

    expect(resposta.status).toBe(500);
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });

  it("mantém a sessão encerrada quando uma falha ocorre depois da invalidação", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const encerrarOriginal = ambiente.servico.encerrarSessao;
    vi.spyOn(ambiente.servico, "encerrarSessao").mockImplementation((identificador, registro) => {
      encerrarOriginal(identificador, registro);
      throw new Error("falha posterior");
    });

    const resposta = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: `${sessao.cookie}; ${NOME_COOKIE_TRANSACAO}=${"t".repeat(43)}`, token: sessao.csrfToken }),
    );

    expect(resposta.status).toBe(500);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
  });
});

describe("POST /api/profissional/auth/logout — transação OIDC identificável", () => {
  it("não cancela a transação OIDC de outro perfil, mesmo identificada pelo cookie", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: `${sessao.cookie}; ${login.cookie}`, token: sessao.csrfToken }),
    );
    const callback = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(resposta.status).toBe(204);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(callback.status).toBe(303);
  });

  it("descarta o contexto CSRF pré-login do perfil da sessão encerrada", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente, MARCADOR_PADRAO);
    const contexto = await prepararContexto(ambiente);

    await ambiente.handlers.logout(requisicaoLogout({ cookie: `${sessao.cookie}; ${contexto.cookie}`, token: sessao.csrfToken }));

    expect(ambiente.servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)).toBeUndefined();
  });

  it("encerra a sessão sem cancelar transação quando o cookie temporário é ambíguo", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const login = await iniciarLogin(ambiente);
    const ambiguo = `${login.cookie}; ${NOME_COOKIE_TRANSACAO}=${"o".repeat(43)}`;

    const resposta = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: `${sessao.cookie}; ${ambiguo}`, token: sessao.csrfToken }),
    );

    expect(resposta.status).toBe(204);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.servico.transacaoPendente(login.identificador, MARCADOR_PADRAO)).toBe(true);
    expectarSemEmissaoDeCookies(resposta);
  });

  it.each([
    ["sessão ausente", false, 401],
    ["CSRF inválido", true, 403],
  ])("não cancela a transação quando o logout é rejeitado por %s", async (_caso, comSessao, status) => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const login = await iniciarLogin(ambiente);
    const cookie = comSessao ? `${sessao.cookie}; ${login.cookie}` : login.cookie;

    const resposta = await ambiente.handlers.logout(requisicaoLogout({ cookie, token: "token-forjado" }));

    expect(resposta.status).toBe(status);
    expect(ambiente.servico.transacaoPendente(login.identificador, MARCADOR_PADRAO)).toBe(true);
  });
});

describe("GET /api/profissional/auth/csrf com sessão autenticada", () => {
  it("devolve somente o token CSRF da sessão vigente", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, sessao.cookie));
    const texto = await resposta.text();

    expect(resposta.status).toBe(200);
    expect(JSON.parse(texto)).toEqual({ csrfToken: sessao.csrfToken });
    expectarCabecalhosDeSeguranca(resposta);
    for (const sensivel of [sessao.identificador, DADOS_SESSAO.assunto, DADOS_SESSAO.accessToken, DADOS_SESSAO.refreshToken]) {
      expect(texto).not.toContain(sensivel);
    }
  });

  it("não cria contexto pré-login nem ocupa capacidade", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const iniciarContexto = vi.spyOn(ambiente.servico, "iniciarContexto");

    for (let i = 0; i < 5; i += 1) {
      expect((await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, sessao.cookie))).status).toBe(200);
    }

    expect(iniciarContexto).not.toHaveBeenCalled();
    iniciarContexto.mockRestore();
    expect(ocupacaoDeContextos(ambiente)).toBe(0);
  });

  it("não emite nem altera cookies", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, sessao.cookie));

    expect(resposta.headers.getSetCookie()).toEqual([]);
  });

  it("prioriza o token da sessão e preserva a transação OIDC pendente", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, `${sessao.cookie}; ${login.cookie}`));

    expect(resposta.status).toBe(200);
    expect(await resposta.json()).toEqual({ csrfToken: sessao.csrfToken });
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.transacaoPendente(login.identificador, MARCADOR_PADRAO)).toBe(true);
    const callback = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
    expect(callback.status).toBe(303);
  });

  it("sem sessão vigente, a consulta autenticada responde 401 sem efeitos e a preparação explícita cria o contexto", async () => {
    const ambiente = criarAmbiente();
    const sessao = sessaoDireta(ambiente);
    ambiente.avancar(INATIVIDADE_SESSAO_MS);

    const consulta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, sessao.cookie));
    const resposta = await ambiente.handlers.csrf(requisicaoGet(`${CAMINHO_CSRF}?finalidade=login`, sessao.cookie));
    const { csrfToken } = (await resposta.json()) as { csrfToken: string };

    expect(consulta.status).toBe(401);
    expect(await consulta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expect(consulta.headers.getSetCookie()).toEqual([]);
    expect(resposta.status).toBe(200);
    expect(csrfToken).not.toBe(sessao.csrfToken);
    expect(valorDoCookie(resposta, NOME_COOKIE_TRANSACAO)).toMatch(IDENTIFICADOR);
    expect(linhaDoCookie(resposta, NOME_COOKIE_SESSAO)).toBeUndefined();
  });

  it("mantém 409 com transação pré-login pendente quando a sessão não é vigente", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.csrf(
      requisicaoGet(`${CAMINHO_CSRF}?finalidade=login`, `${NOME_COOKIE_SESSAO}=${"d".repeat(43)}; ${login.cookie}`),
    );

    expect(resposta.status).toBe(409);
    expect(await resposta.json()).toMatchObject({ codigo: "LOGIN_EM_ANDAMENTO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });

  it("não usa sessão quando o cookie de sessão é duplicado", async () => {
    const ambiente = criarAmbiente();
    const primeira = sessaoDireta(ambiente);
    const segunda = sessaoDireta(ambiente);

    const resposta = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, `${primeira.cookie}; ${segunda.cookie}`));
    const texto = await resposta.text();

    expect(resposta.status).toBe(401);
    expect(texto).not.toContain(primeira.csrfToken);
    expect(texto).not.toContain(segunda.csrfToken);
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });

  it("preserva o contrato de GET /auth/sessao", async () => {
    const ambiente = criarAmbiente();
    const sessao = await autenticar(ambiente);

    const resposta = await ambiente.handlers.sessao(requisicaoGet(CAMINHO_SESSAO, sessao.cookie));

    expect(resposta.status).toBe(200);
    expect(await resposta.json()).toEqual({ autenticado: true, csrfToken: sessao.csrfToken });
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });
});
