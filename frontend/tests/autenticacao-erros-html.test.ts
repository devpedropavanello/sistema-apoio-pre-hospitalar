import { describe, expect, it, vi } from "vitest";

import {
  preferenciaPorHtml,
  respostaErro,
  respostaErroEmHtml,
  respostaJson,
  type CodigoErroAutenticacao,
} from "../src/lib/autenticacao/respostas";
import {
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  autenticar,
  criarAmbiente,
  iniciarLogin,
  prepararContexto,
  requisicaoCallback,
  requisicaoGet,
  requisicaoLogin,
  requisicaoLogout,
} from "./helpers/ambiente-autenticacao";
import { ORIGEM_PUBLICA } from "./helpers/provedor-oidc-falso";

const ACCEPT_FIREFOX = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8";
const ACCEPT_CHROMIUM =
  "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7";

const ACCEPTS_MALFORMADOS: readonly [string, string][] = [
  ["q sem sinal de igualdade nem valor", "application/json;q=0.5, text/html;q"],
  ["q inválido seguido de q válido", "text/html;q=alta;q=1"],
  ["q vazio", "text/html;q="],
  ["q duplicado", "text/html;q=0.8;q=1"],
  ["q duplicado e idêntico", "text/html;q=1;q=1"],
  ["q negativo", "text/html;q=-1"],
  ["q acima de 1", "text/html;q=1.5"],
  ["q com mais de três casas decimais", "text/html;q=0.9999"],
  ["Q em maiúscula sem valor", "text/html;Q"],
  ["q sem valor depois de outro parâmetro", "text/html;level=1;q"],
  ["q malformado com */* aceito", "text/html;q=alta, */*"],
  ["q sem valor com */* de menor qualidade", "text/html;q, */*;q=0.1"],
  ["q malformado com text/* aceito", "text/html;q=, text/*"],
  ["q malformado sem fallback para application/json", "text/html;q=0.8;q=1, application/json;q=0.5"],
];

const ACCEPT_FABRICA_HTML_EM_ASPAS = 'application/xml;note="a,text/html,b";q=0.5';
const ACCEPT_Q_EM_ASPAS = 'text/html;note="a;q=1";q=0.9, application/json;q=0.5';

const ACCEPTS_COM_ASPAS_QUE_PREFEREM_HTML: readonly [string, string][] = [
  ["q dentro de parâmetro entre aspas", ACCEPT_Q_EM_ASPAS],
  ["ponto e vírgula e q=0 dentro de aspas", 'text/html;note="x;q=0";q=0.9, application/json;q=0.5'],
  ["aspas escapadas seguidas de ponto e vírgula", 'text/html;note="a\\"b;q=0";q=0.9, application/json;q=0.5'],
  ["barra invertida escapada seguida de ponto e vírgula", 'text/html;note="a\\\\;q=0";q=0.9, application/json;q=0.5'],
  ["delimitadores depois de caracteres escapados", 'text/html;note="\\a,\\b;q=0";q=0.9, application/json;q=0.5'],
  ["barra invertida escapada fecha as aspas e a vírgula seguinte separa faixas", 'application/xml;note="a\\\\", text/html, application/json;q=0.5'],
  ["ponto e vírgula depois de aspas fechadas pela barra invertida escapada", 'application/json;note="a\\\\";q=0.5, text/html;q=0.9'],
  ["q válido depois de vírgula entre aspas", 'text/html;note="a,b";q=0.9, application/json;q=0.5'],
  ["várias faixas válidas com valores entre aspas", 'text/plain;q=0.3, text/html;note="a,b";q=0.8, application/json;q=0.6'],
  ["faixa application/json inválida descartada, como já aprovado", "application/json;q, text/html"],
  ["faixa application/json inválida com aspas descartada", 'application/json;note="a,b";q, text/html'],
];

const ACCEPTS_COM_ASPAS_QUE_PRESERVAM_JSON: readonly [string, string][] = [
  ["preferência por HTML fabricada dentro de aspas", ACCEPT_FABRICA_HTML_EM_ASPAS],
  ["text/html fabricado em parâmetro de */*", '*/*;q=0.1;note="a,text/html,b"'],
  ["text/html fabricado em parâmetro de text/*", 'text/*;q=0.1;note="a,text/html,b"'],
  ["vírgula entre aspas com q abaixo do de application/json", 'text/html;note="a,b";q=0.4, application/json;q=0.5'],
  ["empate com valores entre aspas", 'text/html;note="a,b";q=0.5, application/json;q=0.5'],
  ["empate com */* e valores entre aspas", 'text/html;note="a,b";q=0.5, */*;q=0.5'],
  ["q duplicado depois de valor entre aspas", 'application/json;q=0.5, text/html;note="a,b";q=0.8;q=1'],
  ["q inválido depois de valor entre aspas", 'application/json;q=0.5, text/html;note="a;b";q=alta'],
  ["q sem valor depois de valor entre aspas", 'application/json;q=0.5, text/html;note="a;b";q'],
  ["q entre aspas", 'application/json;q=0.5, text/html;q="0.9"'],
  ["q fora do intervalo depois de valor entre aspas", 'application/json;q=0.5, text/html;note="a,b";q=1.5'],
  ["q=0 depois de valor entre aspas", 'text/html;note="a,b";q=0'],
  ["aspas sem fechamento", 'text/html;note="abc'],
  ["aspas sem fechamento depois de faixa application/json", 'application/json;q=0.5, text/html;note="abc'],
  ["aspas sem fechamento invalidam faixas anteriores", 'text/html, application/xml;note="a'],
  ["aspas sem fechamento com vírgula e HTML internos", 'application/xml;note="a,text/html,b'],
  ["escape incompleto no fim", 'text/html;note="abc\\'],
  ["aspas escapadas impedem o fechamento", 'text/html;note="abc\\"'],
  ["aspas escapadas e delimitadores internos mantêm o HTML dentro do valor", 'application/xml;note="a\\",text/html,b";q=0.5'],
];

const CODIGOS: readonly [CodigoErroAutenticacao, number][] = [
  ["CSRF_INVALIDO", 403],
  ["TRANSACAO_INVALIDA", 400],
  ["LOGIN_EM_ANDAMENTO", 409],
  ["SESSAO_JA_AUTENTICADA", 409],
  ["SESSAO_AUSENTE", 401],
  ["AUTENTICACAO_REJEITADA", 401],
  ["PROVEDOR_INDISPONIVEL", 503],
  ["CAPACIDADE_ESGOTADA", 503],
  ["SERVICO_NAO_CONFIGURADO", 503],
  ["ERRO_INTERNO", 500],
];

function comAccept(requisicao: Request, accept: string | undefined): Request {
  const headers = new Headers(requisicao.headers);
  if (accept !== undefined) {
    headers.set("accept", accept);
  }
  return new Request(requisicao, { headers });
}

function expectarCabecalhosDeSeguranca(resposta: Response): void {
  expect(resposta.headers.get("cache-control")).toBe("no-store");
  expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
  expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
}

function expectarDocumentoHtml(texto: string): void {
  expect(texto.startsWith("<!doctype html>")).toBe(true);
  expect(texto).toContain('<html lang="pt-BR">');
  expect(texto).toContain("<main>");
  expect(texto).toContain("<h1>");
  expect(texto).toContain('<a href="/profissional">');
  expect(texto).toContain('<link rel="icon" href="/icon.svg" type="image/svg+xml">');
  expect(texto.toLowerCase()).not.toContain("<script");
  expect(texto.toLowerCase()).not.toMatch(/\son[a-z]+=/);
}

describe("negociação do formato de erro pelo cabeçalho Accept", () => {
  it.each([
    ["Firefox em navegação", ACCEPT_FIREFOX],
    ["Chromium em navegação", ACCEPT_CHROMIUM],
    ["somente text/html", "text/html"],
    ["text/html em maiúsculas e com espaços", " TEXT/HTML ; charset=utf-8"],
    ["text/html acima de application/json", "application/json;q=0.5, text/html"],
    ["text/html acima de */*", "text/html, */*;q=0.1"],
    ["text/html com q=0.9 acima de application/json com q=0.5", "text/html;q=0.9, application/json;q=0.5"],
    ["text/html com q=1 explícito", "text/html;q=1, application/json;q=0.9"],
    ["parâmetro q em maiúscula", "text/html;Q=0.9, application/json;q=0.5"],
    ["outro parâmetro antes do q", "text/html;level=1;q=0.9, application/json;q=0.5"],
    ["q com três casas decimais", "text/html;q=0.001, application/json;q=0"],
  ])("prefere HTML quando text/html é aceito explicitamente: %s", (_caso, accept) => {
    expect(preferenciaPorHtml(accept)).toBe(true);
  });

  it.each([
    ["Accept ausente", null],
    ["Accept vazio", ""],
    ["application/json", "application/json"],
    ["*/*", "*/*"],
    ["text/*", "text/*"],
    ["text/html com q=0", "text/html;q=0"],
    ["text/html com q=0.000", "text/html;q=0.000"],
    ["empate entre application/json e text/html", "application/json, text/html"],
    ["empate em ordem inversa", "text/html, application/json"],
    ["application/json acima de text/html", "text/html;q=0.5, application/json"],
    ["*/* acima de text/html", "text/html;q=0.5, */*"],
    ["application/* acima de text/html", "text/html;q=0.4, application/*;q=0.6"],
    ["qualidade inválida", "text/html;q=2"],
    ["qualidade não numérica", "text/html;q=alta"],
    ["tipo semelhante", "text/htmlx"],
    ["application/xhtml+xml sem text/html", "application/xhtml+xml"],
  ])("preserva JSON quando não há preferência explícita por HTML: %s", (_caso, accept) => {
    expect(preferenciaPorHtml(accept)).toBe(false);
  });

  it.each(ACCEPTS_MALFORMADOS)("preserva JSON quando a preferência por HTML é malformada: %s", (_caso, accept) => {
    expect(preferenciaPorHtml(accept)).toBe(false);
  });

  it.each(ACCEPTS_COM_ASPAS_QUE_PREFEREM_HTML)(
    "respeita aspas e escapes e prefere HTML pela faixa real: %s",
    (_caso, accept) => {
      expect(preferenciaPorHtml(accept)).toBe(true);
    },
  );

  it.each(ACCEPTS_COM_ASPAS_QUE_PRESERVAM_JSON)(
    "respeita aspas e escapes e preserva JSON: %s",
    (_caso, accept) => {
      expect(preferenciaPorHtml(accept)).toBe(false);
    },
  );
});

describe("representação HTML de erros de autenticação", () => {
  it.each(CODIGOS)("%s preserva o status %i e mostra somente a mensagem sanitizada", async (codigo, status) => {
    const json = respostaErro(codigo);
    const mensagem = ((await json.clone().json()) as { mensagem: string }).mensagem;

    const html = respostaErroEmHtml(json);
    const texto = await html.text();

    expect(html.status).toBe(status);
    expect(html.headers.get("content-type")).toBe("text/html; charset=utf-8");
    expectarCabecalhosDeSeguranca(html);
    expectarDocumentoHtml(texto);
    expect(texto).toContain(mensagem);
  });

  it("preserva múltiplos Set-Cookie e todos os cabeçalhos de segurança", () => {
    const cookies = [
      `${NOME_COOKIE_SESSAO}=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Lax`,
      `${NOME_COOKIE_TRANSACAO}=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Lax`,
    ];

    const html = respostaErroEmHtml(respostaErro("TRANSACAO_INVALIDA", cookies));

    expect(html.headers.getSetCookie()).toEqual(cookies);
    expectarCabecalhosDeSeguranca(html);
  });

  it("restringe o documento por Content-Security-Policy sem permitir scripts", () => {
    const html = respostaErroEmHtml(respostaErro("CSRF_INVALIDO"));
    const politica = html.headers.get("content-security-policy") ?? "";

    expect(politica).toContain("default-src 'none'");
    expect(politica).toContain("frame-ancestors 'none'");
    expect(politica).toContain("form-action 'none'");
    expect(politica).toContain("img-src 'self'");
    expect(politica).not.toContain("script-src");
    expect(politica).not.toContain("unsafe-inline");
  });

  it("mantém inalterada uma resposta que não é erro de autenticação conhecido", async () => {
    const original = respostaJson(200, { csrfToken: "token" });

    const resultado = respostaErroEmHtml(original);

    expect(resultado).toBe(original);
  });
});

describe("POST /api/profissional/auth/login — erros de navegação", () => {
  it("responde HTML a uma navegação de formulário com CSRF inválido, preservando status e código de erro", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      comAccept(requisicaoLogin({ cookie: contexto.cookie, token: "token-forjado", via: "formulario" }), ACCEPT_FIREFOX),
    );
    const texto = await resposta.text();

    expect(resposta.status).toBe(403);
    expect(resposta.headers.get("content-type")).toBe("text/html; charset=utf-8");
    expectarCabecalhosDeSeguranca(resposta);
    expectarDocumentoHtml(texto);
    expect(texto).toContain("CSRF_INVALIDO");
    expect(texto).not.toContain("token-forjado");
    expect(texto).not.toContain(contexto.csrfToken);
  });

  it.each([
    ["Accept ausente", undefined],
    ["Accept: application/json", "application/json"],
    ["Accept: */*", "*/*"],
  ])("preserva o JSON legado com %s", async (_caso, accept) => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      comAccept(requisicaoLogin({ cookie: contexto.cookie, token: "token-forjado", via: "formulario" }), accept),
    );

    expect(resposta.status).toBe(403);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expect(await resposta.json()).toEqual({
      codigo: "CSRF_INVALIDO",
      mensagem: "A requisição não passou na validação de segurança.",
    });
  });

  it.each(ACCEPTS_MALFORMADOS)("login preserva o JSON com Accept malformado: %s", async (_caso, accept) => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      comAccept(requisicaoLogin({ cookie: contexto.cookie, token: "token-forjado", via: "formulario" }), accept),
    );

    expect(resposta.status).toBe(403);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expectarCabecalhosDeSeguranca(resposta);
    expect(resposta.headers.get("content-security-policy")).toBeNull();
    expect(await resposta.json()).toEqual({
      codigo: "CSRF_INVALIDO",
      mensagem: "A requisição não passou na validação de segurança.",
    });
  });

  it("login responde HTML quando text/html tem qualidade válida e superior à de application/json", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      comAccept(
        requisicaoLogin({ cookie: contexto.cookie, token: "token-forjado", via: "formulario" }),
        "text/html;q=0.9, application/json;q=0.5",
      ),
    );

    expect(resposta.status).toBe(403);
    expect(resposta.headers.get("content-type")).toBe("text/html; charset=utf-8");
    expect(await resposta.text()).toContain("CSRF_INVALIDO");
  });

  it("login responde JSON no empate entre text/html e application/json", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      comAccept(
        requisicaoLogin({ cookie: contexto.cookie, token: "token-forjado", via: "formulario" }),
        "text/html;q=0.5, application/json;q=0.5",
      ),
    );

    expect(resposta.status).toBe(403);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
  });

  it("responde HTML 409 SESSAO_JA_AUTENTICADA sem consumir o contexto nem emitir cookies", async () => {
    const ambiente = criarAmbiente();
    const sessao = await autenticar(ambiente);
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      comAccept(
        requisicaoLogin({ cookie: `${contexto.cookie}; ${sessao.cookie}`, token: contexto.csrfToken, via: "formulario" }),
        ACCEPT_FIREFOX,
      ),
    );

    expect(resposta.status).toBe(409);
    expect(await resposta.text()).toContain("SESSAO_JA_AUTENTICADA");
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(resposta.headers.get("location")).toBeNull();
    expect(ambiente.servico.obterContexto(contexto.identificador)?.csrfToken).toBe(contexto.csrfToken);
  });

  it("responde HTML 503 quando a configuração está ausente", async () => {
    const ambiente = criarAmbiente(
      {},
      {
        configuracao: () => {
          throw new Error("configuração ausente");
        },
      },
    );

    const resposta = await ambiente.handlers.login(comAccept(requisicaoLogin({ token: "x" }), ACCEPT_FIREFOX));

    expect(resposta.status).toBe(503);
    expect(resposta.headers.get("content-type")).toBe("text/html; charset=utf-8");
    expect(await resposta.text()).toContain("SERVICO_NAO_CONFIGURADO");
  });

  it("responde HTML 500 quando o handler falha de forma inesperada", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);
    vi.spyOn(ambiente.servico, "obterContexto").mockImplementation(() => {
      throw new Error("falha do armazenamento com detalhe interno");
    });

    const resposta = await ambiente.handlers.login(
      comAccept(requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken, via: "formulario" }), ACCEPT_FIREFOX),
    );
    const texto = await resposta.text();

    expect(resposta.status).toBe(500);
    expect(texto).toContain("ERRO_INTERNO");
    expect(texto).not.toContain("detalhe interno");
  });

  it("mantém o redirecionamento 303 ao provedor quando a navegação é válida", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      comAccept(requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken, via: "formulario" }), ACCEPT_FIREFOX),
    );

    expect(resposta.status).toBe(303);
    expect(resposta.headers.get("location")).toMatch(/^https:\/\/identidade\.exemplo\.test\//);
    expect(resposta.headers.get("content-type")).toBeNull();
  });
});

describe("GET /api/profissional/auth/callback — erros de navegação", () => {
  it("responde HTML sem refletir code, state, URL ou mensagens do provedor e preserva a limpeza do cookie", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    const descricao = "<script>alert('provedor')</script> detalhe-bruto-do-provedor";

    const resposta = await ambiente.handlers.callback(
      comAccept(
        requisicaoCallback({
          cookie: login.cookie,
          state: login.state,
          code: "codigo-secreto-de-autorizacao",
          extras: { error: "access_denied", error_description: descricao, error_uri: "https://atacante.exemplo.test/" },
        }),
        ACCEPT_FIREFOX,
      ),
    );
    const texto = await resposta.text();

    expect(resposta.status).toBe(401);
    expect(resposta.headers.get("content-type")).toBe("text/html; charset=utf-8");
    expectarCabecalhosDeSeguranca(resposta);
    expectarDocumentoHtml(texto);
    expect(texto).toContain("AUTENTICACAO_REJEITADA");
    for (const refletido of [
      "codigo-secreto-de-autorizacao",
      login.state,
      "access_denied",
      "detalhe-bruto-do-provedor",
      "atacante.exemplo.test",
      "/api/profissional/auth/callback",
      ORIGEM_PUBLICA,
    ]) {
      expect(texto).not.toContain(refletido);
    }
    expect(resposta.headers.getSetCookie()).toEqual([
      `${NOME_COOKIE_TRANSACAO}=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Lax`,
    ]);
  });

  it("preserva a invalidação da transação: a resposta HTML não permite reutilizá-la", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const rejeitado = await ambiente.handlers.callback(
      comAccept(requisicaoCallback({ cookie: login.cookie, state: "state-divergente" }), ACCEPT_FIREFOX),
    );
    const repetido = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(rejeitado.status).toBe(400);
    expect(await rejeitado.text()).toContain("TRANSACAO_INVALIDA");
    expect(repetido.status).toBe(400);
    expect(await repetido.json()).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });

  it("preserva o JSON legado do callback sem negociação HTML explícita", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      comAccept(requisicaoCallback({ cookie: login.cookie, state: "state-divergente" }), "application/json"),
    );

    expect(resposta.status).toBe(400);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expect(await resposta.json()).toEqual({
      codigo: "TRANSACAO_INVALIDA",
      mensagem: "A transação de autenticação é inválida, expirou ou já foi utilizada.",
    });
    expect(resposta.headers.getSetCookie()).toHaveLength(1);
  });

  it.each(ACCEPTS_MALFORMADOS)("callback preserva o JSON e a limpeza do cookie com Accept malformado: %s", async (_caso, accept) => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      comAccept(requisicaoCallback({ cookie: login.cookie, state: "state-divergente" }), accept),
    );

    expect(resposta.status).toBe(400);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expectarCabecalhosDeSeguranca(resposta);
    expect(resposta.headers.get("content-security-policy")).toBeNull();
    expect(await resposta.json()).toEqual({
      codigo: "TRANSACAO_INVALIDA",
      mensagem: "A transação de autenticação é inválida, expirou ou já foi utilizada.",
    });
    expect(resposta.headers.getSetCookie()).toEqual([
      `${NOME_COOKIE_TRANSACAO}=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Lax`,
    ]);
  });

  it("callback responde HTML quando text/html tem qualidade válida e superior à de application/json", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      comAccept(
        requisicaoCallback({ cookie: login.cookie, state: "state-divergente" }),
        "text/html;q=0.9, application/json;q=0.5",
      ),
    );

    expect(resposta.status).toBe(400);
    expect(resposta.headers.get("content-type")).toBe("text/html; charset=utf-8");
    expect(await resposta.text()).toContain("TRANSACAO_INVALIDA");
    expect(resposta.headers.getSetCookie()).toHaveLength(1);
  });

  it("mantém o redirecionamento 303 de sucesso para a área profissional", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      comAccept(requisicaoCallback({ cookie: login.cookie, state: login.state }), ACCEPT_FIREFOX),
    );

    expect(resposta.status).toBe(303);
    expect(resposta.headers.get("location")).toBe(`${ORIGEM_PUBLICA}/profissional`);
    expect(resposta.headers.getSetCookie().some((linha) => linha.startsWith(`${NOME_COOKIE_SESSAO}=`))).toBe(true);
  });
});

describe("negociação com valores entre aspas nos handlers de login e callback", () => {
  const JSON_CSRF = {
    codigo: "CSRF_INVALIDO",
    mensagem: "A requisição não passou na validação de segurança.",
  };
  const JSON_TRANSACAO = {
    codigo: "TRANSACAO_INVALIDA",
    mensagem: "A transação de autenticação é inválida, expirou ou já foi utilizada.",
  };
  const COOKIE_TRANSACAO_EXPIRADO = `${NOME_COOKIE_TRANSACAO}=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Lax`;
  const VALORES_QUE_NAO_PODEM_SER_REFLETIDOS = ["note", "a,text/html", "a;q=1", "q=0.9", "application/json", "application/xml"];

  it("login responde JSON quando o text/html está somente dentro de um parâmetro entre aspas", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      comAccept(
        requisicaoLogin({ cookie: contexto.cookie, token: "token-forjado", via: "formulario" }),
        ACCEPT_FABRICA_HTML_EM_ASPAS,
      ),
    );

    expect(resposta.status).toBe(403);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expectarCabecalhosDeSeguranca(resposta);
    expect(resposta.headers.get("content-security-policy")).toBeNull();
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expect(await resposta.json()).toEqual(JSON_CSRF);
  });

  it("login responde HTML quando o q dentro de aspas é ignorado e a faixa real vence", async () => {
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      comAccept(
        requisicaoLogin({ cookie: contexto.cookie, token: "token-forjado", via: "formulario" }),
        ACCEPT_Q_EM_ASPAS,
      ),
    );
    const texto = await resposta.text();

    expect(resposta.status).toBe(403);
    expect(resposta.headers.get("content-type")).toBe("text/html; charset=utf-8");
    expectarCabecalhosDeSeguranca(resposta);
    expect(resposta.headers.get("content-security-policy")).toContain("default-src 'none'");
    expect(resposta.headers.getSetCookie()).toEqual([]);
    expectarDocumentoHtml(texto);
    expect(texto).toContain("CSRF_INVALIDO");
    for (const valor of VALORES_QUE_NAO_PODEM_SER_REFLETIDOS) {
      expect(texto).not.toContain(valor);
    }
  });

  it("callback responde JSON e limpa o cookie quando o text/html está somente dentro de aspas", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      comAccept(requisicaoCallback({ cookie: login.cookie, state: "state-divergente" }), ACCEPT_FABRICA_HTML_EM_ASPAS),
    );

    expect(resposta.status).toBe(400);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expectarCabecalhosDeSeguranca(resposta);
    expect(resposta.headers.get("content-security-policy")).toBeNull();
    expect(resposta.headers.getSetCookie()).toEqual([COOKIE_TRANSACAO_EXPIRADO]);
    expect(await resposta.json()).toEqual(JSON_TRANSACAO);
  });

  it("callback responde HTML e limpa o cookie quando o q dentro de aspas é ignorado", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      comAccept(requisicaoCallback({ cookie: login.cookie, state: "state-divergente" }), ACCEPT_Q_EM_ASPAS),
    );
    const texto = await resposta.text();

    expect(resposta.status).toBe(400);
    expect(resposta.headers.get("content-type")).toBe("text/html; charset=utf-8");
    expectarCabecalhosDeSeguranca(resposta);
    expect(resposta.headers.get("content-security-policy")).toContain("default-src 'none'");
    expect(resposta.headers.getSetCookie()).toEqual([COOKIE_TRANSACAO_EXPIRADO]);
    expectarDocumentoHtml(texto);
    expect(texto).toContain("TRANSACAO_INVALIDA");
    for (const valor of VALORES_QUE_NAO_PODEM_SER_REFLETIDOS) {
      expect(texto).not.toContain(valor);
    }
  });

  it("aspas sem fechamento preservam o JSON no login e no callback", async () => {
    const accept = 'text/html, application/xml;note="a';
    const ambiente = criarAmbiente();
    const contexto = await prepararContexto(ambiente);
    const login = await iniciarLogin(ambiente);

    const respostaLogin = await ambiente.handlers.login(
      comAccept(requisicaoLogin({ cookie: contexto.cookie, token: "token-forjado", via: "formulario" }), accept),
    );
    const respostaCallback = await ambiente.handlers.callback(
      comAccept(requisicaoCallback({ cookie: login.cookie, state: "state-divergente" }), accept),
    );

    expect(respostaLogin.status).toBe(403);
    expect(respostaLogin.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expect(await respostaLogin.json()).toEqual(JSON_CSRF);
    expect(respostaCallback.status).toBe(400);
    expect(respostaCallback.headers.get("content-type")).toBe("application/json; charset=utf-8");
    expect(respostaCallback.headers.getSetCookie()).toEqual([COOKIE_TRANSACAO_EXPIRADO]);
    expect(await respostaCallback.json()).toEqual(JSON_TRANSACAO);
  });
});

describe("rotas sem navegação continuam somente JSON", () => {
  it.each([
    ["GET /sessao", (ambiente: ReturnType<typeof criarAmbiente>) => ambiente.handlers.sessao(comAccept(requisicaoGet("/api/profissional/auth/sessao"), ACCEPT_FIREFOX))],
    ["POST /logout", (ambiente: ReturnType<typeof criarAmbiente>) => ambiente.handlers.logout(comAccept(requisicaoLogout(), ACCEPT_FIREFOX))],
  ])("%s responde JSON mesmo com Accept de navegação", async (_rota, executar) => {
    const resposta = await executar(criarAmbiente());

    expect(resposta.status).toBe(401);
    expect(resposta.headers.get("content-type")).toBe("application/json; charset=utf-8");
  });
});
