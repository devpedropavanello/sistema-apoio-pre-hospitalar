import { describe, expect, it } from "vitest";

import { criarServicoSessoes } from "../src/lib/autenticacao/sessao";
import {
  CAMINHO_PREPARACAO_LOGIN,
  NOME_COOKIE_PERFIL,
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  criarAmbiente,
  novoMarcador,
  requisicaoCallback,
  requisicaoGet,
  requisicaoLogin,
  requisicaoLogout,
  valorDoCookie,
  type AmbienteAutenticacao,
} from "./helpers/ambiente-autenticacao";
import { ORIGEM_PUBLICA } from "./helpers/provedor-oidc-falso";

const CAMINHO_SESSAO = "/api/profissional/auth/sessao";
const SUB_A = "sub-sintetico-central-a";
const SUB_B = "sub-sintetico-regulador-b";

class Navegador {
  readonly cookies = new Map<string, string>();

  constructor(readonly marcador: string | null = novoMarcador()) {
    if (marcador !== null) {
      this.cookies.set(NOME_COOKIE_PERFIL, marcador);
    }
  }

  cabecalho(): string {
    return [...this.cookies].map(([nome, valor]) => `${nome}=${valor}`).join("; ");
  }

  aplicar(resposta: Response): Response {
    for (const linha of resposta.headers.getSetCookie()) {
      const [par = "", ...atributos] = linha.split(";").map((parte) => parte.trim());
      const separador = par.indexOf("=");
      const nome = par.slice(0, separador);
      const valor = par.slice(separador + 1);
      const maxAge = atributos.find((atributo) => atributo.toLowerCase().startsWith("max-age="));
      if (valor === "" || (maxAge !== undefined && Number(maxAge.slice("max-age=".length)) <= 0)) {
        this.cookies.delete(nome);
      } else {
        this.cookies.set(nome, valor);
      }
    }
    return resposta;
  }
}

function ambienteComIdentidades() {
  const identidade = { sub: SUB_A };
  const ambiente = criarAmbiente({ claimsAdicionais: () => ({ sub: identidade.sub }) });
  return { ambiente, identidade };
}

function get(caminho: string, cookie: string, vinculo?: string): Request {
  return requisicaoGet(caminho, cookie, ORIGEM_PUBLICA, { marcador: null, ...(vinculo === undefined ? {} : { vinculo }) });
}

async function preparar(ambiente: AmbienteAutenticacao, navegador: Navegador) {
  const resposta = await ambiente.handlers.csrf(get(CAMINHO_PREPARACAO_LOGIN, navegador.cabecalho()));
  const corpo = (await resposta.clone().json()) as { csrfToken?: string; codigo?: string };
  return { resposta, corpo };
}

async function solicitarLogin(ambiente: AmbienteAutenticacao, cookie: string, token: string) {
  const resposta = await ambiente.handlers.login(requisicaoLogin({ cookie, token, marcador: null }));
  const parametros = ambiente.provedor.parametrosAutorizacao(new URL(resposta.headers.get("location") ?? "about:blank"));
  return { resposta, state: parametros?.get("state") ?? "", nonce: parametros?.get("nonce") ?? "" };
}

async function iniciar(ambiente: AmbienteAutenticacao, navegador: Navegador) {
  const { resposta, corpo } = await preparar(ambiente, navegador);
  navegador.aplicar(resposta);
  const login = await solicitarLogin(ambiente, navegador.cabecalho(), corpo.csrfToken ?? "");
  expect(login.resposta.status).toBe(303);
  return { ...login, cookieTransacao: valorDoCookie(login.resposta, NOME_COOKIE_TRANSACAO) ?? "" };
}

async function concluir(
  ambiente: AmbienteAutenticacao,
  cookie: string,
  login: { state: string; nonce: string },
): Promise<Response> {
  ambiente.provedor.nonceDaUltimaAutorizacao.valor = login.nonce;
  return ambiente.handlers.callback(requisicaoCallback({ cookie, state: login.state, marcador: null }));
}

async function consultarSessao(ambiente: AmbienteAutenticacao, cookie: string, vinculo?: string) {
  const resposta = await ambiente.handlers.sessao(get(CAMINHO_SESSAO, cookie, vinculo));
  return { status: resposta.status, corpo: (await resposta.json()) as Record<string, unknown> };
}

async function autenticarNoNavegador(
  ambiente: AmbienteAutenticacao,
  identidade: { sub: string },
  navegador: Navegador,
  sub: string,
) {
  identidade.sub = sub;
  const login = await iniciar(ambiente, navegador);
  navegador.aplicar(login.resposta);
  const callback = navegador.aplicar(await concluir(ambiente, navegador.cabecalho(), login));
  expect(callback.status).toBe(303);
  const identificador = valorDoCookie(callback, NOME_COOKIE_SESSAO) ?? "";
  const sessao = await consultarSessao(ambiente, navegador.cabecalho());
  return { identificador, csrfToken: sessao.corpo.csrfToken as string };
}

describe("R1-01 — publicação tardia de sessão superada", () => {
  it("callback de A retido e entregue depois da sessão B não devolve autoridade a A", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();

    identidade.sub = SUB_A;
    const loginA = await iniciar(ambiente, navegador);
    navegador.aplicar(loginA.resposta);
    const callbackARetido = await concluir(ambiente, navegador.cabecalho(), loginA);
    expect(callbackARetido.status).toBe(303);
    const identificadorA = valorDoCookie(callbackARetido, NOME_COOKIE_SESSAO) ?? "";

    const sessaoB = await autenticarNoNavegador(ambiente, identidade, navegador, SUB_B);
    expect(navegador.cookies.get(NOME_COOKIE_SESSAO)).toBe(sessaoB.identificador);

    navegador.aplicar(callbackARetido);
    expect(navegador.cookies.get(NOME_COOKIE_SESSAO)).toBe(identificadorA);

    const comCookieA = await consultarSessao(ambiente, navegador.cabecalho());
    expect(comCookieA.status).toBe(401);
    expect(comCookieA.corpo).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expect(comCookieA.corpo).not.toHaveProperty("csrfToken");
    expect(ambiente.servico.obterSessao(identificadorA)).toBeUndefined();
  });

  it("após a publicação tardia, a recuperação exige novo login explícito e não reaproveita A", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    identidade.sub = SUB_A;
    const loginA = await iniciar(ambiente, navegador);
    navegador.aplicar(loginA.resposta);
    const callbackARetido = await concluir(ambiente, navegador.cabecalho(), loginA);
    await autenticarNoNavegador(ambiente, identidade, navegador, SUB_B);
    navegador.aplicar(callbackARetido);

    const preparacao = await preparar(ambiente, navegador);
    expect(preparacao.resposta.status).toBe(200);
    navegador.aplicar(preparacao.resposta);
    const novo = await autenticarNoNavegador(ambiente, identidade, navegador, SUB_B);
    const atual = await consultarSessao(ambiente, navegador.cabecalho());

    expect(atual.status).toBe(200);
    expect(atual.corpo.csrfToken).toBe(novo.csrfToken);
    expect(ambiente.servico.obterSessao(novo.identificador)?.assunto).toBe(SUB_B);
  });

  it("sessão A válida perde autoridade quando o login B é aceito com o cookie de A inacessível", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    const sessaoA = await autenticarNoNavegador(ambiente, identidade, navegador, SUB_A);
    const cookieA = navegador.cabecalho();
    expect((await consultarSessao(ambiente, cookieA)).status).toBe(200);

    navegador.cookies.delete(NOME_COOKIE_SESSAO);
    identidade.sub = SUB_B;
    const loginB = await iniciar(ambiente, navegador);

    expect((await consultarSessao(ambiente, cookieA)).status).toBe(401);
    expect(ambiente.servico.obterSessao(sessaoA.identificador)).toBeUndefined();
    navegador.aplicar(loginB.resposta);
  });

  it("login B abandonado após o aceite não restaura a sessão A superada", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    const sessaoA = await autenticarNoNavegador(ambiente, identidade, navegador, SUB_A);
    const cookieA = navegador.cabecalho();
    navegador.cookies.delete(NOME_COOKIE_SESSAO);

    identidade.sub = SUB_B;
    await iniciar(ambiente, navegador);
    ambiente.avancar(5 * 60_000 + 1);

    expect((await consultarSessao(ambiente, cookieA)).status).toBe(401);
    expect(ambiente.servico.obterSessao(sessaoA.identificador)).toBeUndefined();
  });

  it("falha do PAR de B antes do aceite preserva a sessão A", async () => {
    const parIndisponivel = { valor: false };
    const identidade = { sub: SUB_A };
    const ambiente = criarAmbiente({ claimsAdicionais: () => ({ sub: identidade.sub }), parIndisponivel });
    const navegador = new Navegador();
    await autenticarNoNavegador(ambiente, identidade, navegador, SUB_A);
    const cookieA = navegador.cabecalho();

    parIndisponivel.valor = true;
    const semSessao = new Navegador(navegador.marcador);
    const preparoB = await preparar(ambiente, semSessao);
    semSessao.aplicar(preparoB.resposta);
    const loginB = await solicitarLogin(ambiente, semSessao.cabecalho(), preparoB.corpo.csrfToken ?? "");

    expect(loginB.resposta.status).toBe(503);
    expect((await consultarSessao(ambiente, cookieA)).status).toBe(200);
  });

  it("callback da transação A superada por B é rejeitado mesmo concluindo depois de B", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    identidade.sub = SUB_A;
    const loginA = await iniciar(ambiente, navegador);
    const cookieTransacaoA = `${NOME_COOKIE_PERFIL}=${navegador.marcador}; ${NOME_COOKIE_TRANSACAO}=${loginA.cookieTransacao}`;

    identidade.sub = SUB_B;
    const loginB = await iniciar(ambiente, navegador);
    navegador.aplicar(loginB.resposta);
    const callbackB = navegador.aplicar(await concluir(ambiente, navegador.cabecalho(), loginB));
    expect(callbackB.status).toBe(303);

    identidade.sub = SUB_A;
    const callbackA = await concluir(ambiente, cookieTransacaoA, loginA);

    expect(callbackA.status).toBe(400);
    expect(await callbackA.json()).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(callbackA.headers.getSetCookie()).toEqual([]);
    const vigente = await consultarSessao(ambiente, navegador.cabecalho());
    expect(vigente.status).toBe(200);
    expect(ambiente.servico.obterSessao(valorDoCookie(callbackB, NOME_COOKIE_SESSAO) ?? "")?.assunto).toBe(SUB_B);
  });

  it("callbacks processados em ordem inversa: somente a geração vigente recebe sessão", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    identidade.sub = SUB_A;
    const loginA = await iniciar(ambiente, navegador);
    const cookieTransacaoA = `${NOME_COOKIE_PERFIL}=${navegador.marcador}; ${NOME_COOKIE_TRANSACAO}=${loginA.cookieTransacao}`;
    identidade.sub = SUB_B;
    const loginB = await iniciar(ambiente, navegador);
    const cookieTransacaoB = `${NOME_COOKIE_PERFIL}=${navegador.marcador}; ${NOME_COOKIE_TRANSACAO}=${loginB.cookieTransacao}`;

    identidade.sub = SUB_A;
    const callbackA = await concluir(ambiente, cookieTransacaoA, loginA);
    identidade.sub = SUB_B;
    const callbackB = await concluir(ambiente, cookieTransacaoB, loginB);

    expect(callbackA.status).toBe(400);
    expect(callbackB.status).toBe(303);
    navegador.aplicar(callbackB);
    navegador.aplicar(callbackA);
    expect((await consultarSessao(ambiente, navegador.cabecalho())).status).toBe(200);
  });

  it("dois logins disputando o mesmo contexto: somente um é aceito", async () => {
    const { ambiente } = ambienteComIdentidades();
    const navegador = new Navegador();
    const { resposta, corpo } = await preparar(ambiente, navegador);
    navegador.aplicar(resposta);

    const [primeiro, segundo] = await Promise.all([
      solicitarLogin(ambiente, navegador.cabecalho(), corpo.csrfToken ?? ""),
      solicitarLogin(ambiente, navegador.cabecalho(), corpo.csrfToken ?? ""),
    ]);

    expect([primeiro.resposta.status, segundo.resposta.status].sort()).toEqual([303, 400]);
  });

  it("preparações simultâneas não alteram a precedência nem invalidam a sessão vigente", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    const sessaoA = await autenticarNoNavegador(ambiente, identidade, navegador, SUB_A);
    const semSessao = new Navegador(navegador.marcador);

    const respostas = await Promise.all([preparar(ambiente, semSessao), preparar(ambiente, semSessao)]);

    expect(respostas.map((r) => r.resposta.status)).toEqual([200, 200]);
    expect((await consultarSessao(ambiente, navegador.cabecalho())).status).toBe(200);
    expect(ambiente.servico.obterSessao(sessaoA.identificador)).toBeDefined();
  });
});

describe("R1-01 — marcador de perfil", () => {
  it("preparação de login sem marcador responde 409 PERFIL_NAO_PREPARADO sem criar contexto", async () => {
    const { ambiente } = ambienteComIdentidades();
    const { resposta, corpo } = await preparar(ambiente, new Navegador(null));

    expect(resposta.status).toBe(409);
    expect(corpo).toMatchObject({ codigo: "PERFIL_NAO_PREPARADO" });
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });

  it.each([
    ["malformado", `${NOME_COOKIE_PERFIL}=curto`],
    ["duplicado", `${NOME_COOKIE_PERFIL}=${novoMarcador()}; ${NOME_COOKIE_PERFIL}=${novoMarcador()}`],
  ])("preparação com marcador %s responde 409 PERFIL_NAO_PREPARADO", async (_caso, cookie) => {
    const { ambiente } = ambienteComIdentidades();
    const resposta = await ambiente.handlers.csrf(get(CAMINHO_PREPARACAO_LOGIN, cookie));

    expect(resposta.status).toBe(409);
    expect(await resposta.json()).toMatchObject({ codigo: "PERFIL_NAO_PREPARADO" });
  });

  it("sessão apresentada com marcador divergente, ausente ou duplicado não tem autoridade", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    const sessao = await autenticarNoNavegador(ambiente, identidade, navegador, SUB_A);
    const cookieSessao = `${NOME_COOKIE_SESSAO}=${sessao.identificador}`;

    for (const cookie of [
      cookieSessao,
      `${NOME_COOKIE_PERFIL}=${novoMarcador()}; ${cookieSessao}`,
      `${NOME_COOKIE_PERFIL}=${navegador.marcador}; ${NOME_COOKIE_PERFIL}=${navegador.marcador}; ${cookieSessao}`,
      `${NOME_COOKIE_PERFIL}=invalido; ${cookieSessao}`,
    ]) {
      const resultado = await consultarSessao(ambiente, cookie);
      expect(resultado.status).toBe(401);
      expect(resultado.corpo).not.toHaveProperty("csrfToken");
    }
    expect((await consultarSessao(ambiente, navegador.cabecalho())).status).toBe(200);
  });

  it("logout com marcador divergente não encerra a sessão", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    const sessao = await autenticarNoNavegador(ambiente, identidade, navegador, SUB_A);

    const resposta = await ambiente.handlers.logout(
      requisicaoLogout({
        cookie: `${NOME_COOKIE_PERFIL}=${novoMarcador()}; ${NOME_COOKIE_SESSAO}=${sessao.identificador}`,
        token: sessao.csrfToken,
        marcador: null,
      }),
    );

    expect(resposta.status).toBe(401);
    expect((await consultarSessao(ambiente, navegador.cabecalho())).status).toBe(200);
  });

  it("callback com marcador divergente é rejeitado e não cria sessão", async () => {
    const { ambiente } = ambienteComIdentidades();
    const navegador = new Navegador();
    const login = await iniciar(ambiente, navegador);

    const callback = await concluir(
      ambiente,
      `${NOME_COOKIE_PERFIL}=${novoMarcador()}; ${NOME_COOKIE_TRANSACAO}=${login.cookieTransacao}`,
      login,
    );

    expect(callback.status).toBe(400);
    expect(await callback.json()).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });

  it("login com contexto de outro perfil é rejeitado", async () => {
    const { ambiente } = ambienteComIdentidades();
    const navegador = new Navegador();
    const { resposta, corpo } = await preparar(ambiente, navegador);
    const contexto = valorDoCookie(resposta, NOME_COOKIE_TRANSACAO) ?? "";

    const login = await solicitarLogin(
      ambiente,
      `${NOME_COOKIE_PERFIL}=${novoMarcador()}; ${NOME_COOKIE_TRANSACAO}=${contexto}`,
      corpo.csrfToken ?? "",
    );

    expect(login.resposta.status).toBe(400);
    expect(ambiente.provedor.requisicoesPar).toHaveLength(0);
  });

  it("o marcador isolado não obtém CSRF autenticado nem autoriza logout", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    const sessao = await autenticarNoNavegador(ambiente, identidade, navegador, SUB_A);
    const somenteMarcador = `${NOME_COOKIE_PERFIL}=${navegador.marcador}`;

    const csrf = await ambiente.handlers.csrf(get("/api/profissional/auth/csrf", somenteMarcador));
    const corpoCsrf = (await csrf.json()) as Record<string, unknown>;
    const logout = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: somenteMarcador, token: sessao.csrfToken, marcador: null }),
    );

    expect(csrf.status).toBe(401);
    expect(corpoCsrf).not.toHaveProperty("csrfToken");
    expect(logout.status).toBe(401);
    expect((await consultarSessao(ambiente, navegador.cabecalho())).status).toBe(200);
  });

  it("nenhuma resposta do BFF escreve o marcador de perfil", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    const marcadorOriginal = navegador.marcador;
    const sessao = await autenticarNoNavegador(ambiente, identidade, navegador, SUB_A);
    const logout = navegador.aplicar(
      await ambiente.handlers.logout(
        requisicaoLogout({ cookie: navegador.cabecalho(), token: sessao.csrfToken, marcador: null }),
      ),
    );

    expect(logout.status).toBe(204);
    expect(navegador.cookies.get(NOME_COOKIE_PERFIL)).toBe(marcadorOriginal);
  });

  it("perda do marcador torna a sessão incompatível; o novo marcador não herda a sessão", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    const sessao = await autenticarNoNavegador(ambiente, identidade, navegador, SUB_A);
    const substituto = novoMarcador();
    navegador.cookies.set(NOME_COOKIE_PERFIL, substituto);

    expect((await consultarSessao(ambiente, navegador.cabecalho())).status).toBe(401);
    const preparo = await preparar(ambiente, navegador);
    expect(preparo.resposta.status).toBe(200);
    navegador.cookies.set(NOME_COOKIE_PERFIL, navegador.marcador ?? "");
    expect((await consultarSessao(ambiente, navegador.cabecalho())).status).toBe(200);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeDefined();
  });

  it("reinício do BFF elimina sessões; o marcador residual prepara novo login sem restaurar a sessão", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const navegador = new Navegador();
    await autenticarNoNavegador(ambiente, identidade, navegador, SUB_A);
    const reiniciado = criarAmbiente();

    expect((await consultarSessao(reiniciado, navegador.cabecalho())).status).toBe(401);
    const preparo = await preparar(reiniciado, new Navegador(navegador.marcador));
    expect(preparo.resposta.status).toBe(200);
  });
});

describe("R1-01 — perfis independentes", () => {
  it("login, supersessão e logout no perfil 1 não afetam a sessão do perfil 2 com o mesmo sub", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const perfil1 = new Navegador();
    const perfil2 = new Navegador();
    const sessao2 = await autenticarNoNavegador(ambiente, identidade, perfil2, SUB_A);
    const sessao1 = await autenticarNoNavegador(ambiente, identidade, perfil1, SUB_A);

    perfil1.cookies.delete(NOME_COOKIE_SESSAO);
    await autenticarNoNavegador(ambiente, identidade, perfil1, SUB_A);
    expect(ambiente.servico.obterSessao(sessao1.identificador)).toBeUndefined();
    const vigente1 = await consultarSessao(ambiente, perfil1.cabecalho());
    const logout = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: perfil1.cabecalho(), token: vigente1.corpo.csrfToken as string, marcador: null }),
    );

    expect(logout.status).toBe(204);
    const resultado2 = await consultarSessao(ambiente, perfil2.cabecalho());
    expect(resultado2.status).toBe(200);
    expect(resultado2.corpo.csrfToken).toBe(sessao2.csrfToken);
  });

  it("cookie de sessão do perfil 2 apresentado com o marcador do perfil 1 não tem autoridade", async () => {
    const { ambiente, identidade } = ambienteComIdentidades();
    const perfil1 = new Navegador();
    const perfil2 = new Navegador();
    const sessao2 = await autenticarNoNavegador(ambiente, identidade, perfil2, SUB_B);

    const cruzado = await consultarSessao(
      ambiente,
      `${NOME_COOKIE_PERFIL}=${perfil1.marcador}; ${NOME_COOKIE_SESSAO}=${sessao2.identificador}`,
    );

    expect(cruzado.status).toBe(401);
  });
});

describe("R1-01 — capacidade e coleta de perfis", () => {
  async function ocuparPerfis(ambiente: AmbienteAutenticacao, quantidade: number) {
    const navegadores: Navegador[] = [];
    for (let indice = 0; indice < quantidade; indice += 1) {
      const navegador = new Navegador();
      const login = await iniciar(ambiente, navegador);
      navegador.aplicar(login.resposta);
      const callback = navegador.aplicar(await concluir(ambiente, navegador.cabecalho(), login));
      expect(callback.status).toBe(303);
      navegadores.push(navegador);
    }
    return navegadores;
  }

  it("com 100 perfis vigentes, um novo perfil recebe 503 sem desalojar outro perfil", async () => {
    const { ambiente } = ambienteComIdentidades();
    const navegadores = await ocuparPerfis(ambiente, 100);

    const novo = await preparar(ambiente, new Navegador());

    expect(novo.resposta.status).toBe(503);
    expect(novo.corpo).toMatchObject({ codigo: "CAPACIDADE_ESGOTADA" });
    expect(novo.resposta.headers.getSetCookie()).toEqual([]);
    for (const navegador of navegadores) {
      expect((await consultarSessao(ambiente, navegador.cabecalho())).status).toBe(200);
    }
  });

  it("perfis sem referências válidas são coletados antes de admitir novos", async () => {
    const { ambiente } = ambienteComIdentidades();
    for (let indice = 0; indice < 100; indice += 1) {
      expect((await preparar(ambiente, new Navegador())).resposta.status).toBe(200);
    }
    ambiente.avancar(5 * 60_000);

    const novo = await preparar(ambiente, new Navegador());

    expect(novo.resposta.status).toBe(200);
  });

  it("a coleta de perfis não renova a inatividade das sessões inspecionadas", async () => {
    const { ambiente } = ambienteComIdentidades();
    const [navegador] = await ocuparPerfis(ambiente, 1);
    ambiente.avancar(14 * 60_000);
    for (let indice = 0; indice < 5; indice += 1) {
      await preparar(ambiente, new Navegador());
    }
    ambiente.avancar(60_000);

    expect((await consultarSessao(ambiente, navegador?.cabecalho() ?? "")).status).toBe(401);
  });

  it("a geração não é reutilizada após recriação do registro de perfil", () => {
    let agora = 0;
    const servico = criarServicoSessoes({ relogio: () => agora });
    const marcador = novoMarcador();
    const primeiro = servico.iniciarContexto(marcador);
    agora += 5 * 60_000;
    for (let indice = 0; indice < 100; indice += 1) {
      servico.iniciarContexto(novoMarcador());
    }
    agora += 5 * 60_000;
    servico.iniciarContexto(novoMarcador());
    const segundo = servico.iniciarContexto(marcador);

    expect(servico.obterContexto(primeiro.identificador, marcador)).toBeUndefined();
    expect(servico.obterContexto(segundo.identificador, marcador)).toBeDefined();
  });
});
