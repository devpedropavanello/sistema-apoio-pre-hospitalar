import { afterEach, describe, expect, it, vi } from "vitest";

import { INATIVIDADE_SESSAO_MS } from "../src/lib/autenticacao/sessao";
import {
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  autenticar,
  criarAmbiente,
  prepararContexto,
  requisicaoCallback,
  requisicaoGet,
  requisicaoLogin,
  requisicaoLogout,
  valorDoCookie,
  type AmbienteAutenticacao,
  MARCADOR_PADRAO,
} from "./helpers/ambiente-autenticacao";

const CAMINHO_CSRF = "/api/profissional/auth/csrf";
const CAMINHO_SESSAO = "/api/profissional/auth/sessao";

type Adiado = { promessa: Promise<void>; resolver: () => void };

function adiar(): Adiado {
  let resolver!: () => void;
  const promessa = new Promise<void>((aceitar) => {
    resolver = aceitar;
  });
  return { promessa, resolver };
}

function ambienteComDescobertasContadas() {
  const descobertas = { total: 0 };
  const ambiente = criarAmbiente(
    {},
    {
      obterProvedor: (provedor) => {
        descobertas.total += 1;
        return provedor.provedor.obterConfiguracao();
      },
    },
  );
  return { ambiente, descobertas };
}

async function sessaoEContextoNoMesmoNavegador(ambiente: AmbienteAutenticacao) {
  const sessao = await autenticar(ambiente);
  const contexto = await prepararContexto(ambiente);
  return { sessao, contexto, cookie: `${sessao.cookie}; ${contexto.cookie}` };
}

function espionarEfeitos(ambiente: AmbienteAutenticacao) {
  return {
    consumirContexto: vi.spyOn(ambiente.servico, "aceitarLogin"),
    iniciarTransacao: vi.spyOn(ambiente.servico, "aceitarLogin"),
    criarSessao: ambiente.criarSessao,
    invalidarSessao: vi.spyOn(ambiente.servico, "invalidarSessao"),
  };
}

async function expectarSessaoVigente(ambiente: AmbienteAutenticacao, cookie: string) {
  const resposta = await ambiente.handlers.sessao(requisicaoGet(CAMINHO_SESSAO, cookie));
  expect(resposta.status).toBe(200);
}

function expectarRespostaSemEfeitos(resposta: Response) {
  expect(resposta.headers.getSetCookie()).toEqual([]);
  expect(resposta.headers.get("location")).toBeNull();
  expect(resposta.headers.get("cache-control")).toBe("no-store");
  expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
  expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe("POST /api/profissional/auth/login com sessão profissional vigente", () => {
  it.each(["cabecalho", "formulario"] as const)(
    "rejeita com 409 SESSAO_JA_AUTENTICADA o contexto pré-login válido enviado por %s, sem efeitos",
    async (via) => {
      const { ambiente, descobertas } = ambienteComDescobertasContadas();
      const { sessao, contexto, cookie } = await sessaoEContextoNoMesmoNavegador(ambiente);
      const registro = ambiente.servico.obterSessao(sessao.identificador);
      const descobertasAntes = descobertas.total;
      const efeitos = espionarEfeitos(ambiente);
      efeitos.criarSessao.mockClear();

      const resposta = await ambiente.handlers.login(requisicaoLogin({ cookie, token: contexto.csrfToken, via }));
      const texto = await resposta.text();

      expect(resposta.status).toBe(409);
      expect(JSON.parse(texto)).toEqual({
        codigo: "SESSAO_JA_AUTENTICADA",
        mensagem: "Já existe uma sessão profissional ativa neste navegador. Encerre-a antes de iniciar outra autenticação.",
      });
      expectarRespostaSemEfeitos(resposta);
      for (const interno of [sessao.identificador, contexto.identificador, sessao.csrfToken, contexto.csrfToken]) {
        expect(texto).not.toContain(interno);
      }
      expect(descobertas.total).toBe(descobertasAntes);
      expect(efeitos.consumirContexto).not.toHaveBeenCalled();
      expect(efeitos.iniciarTransacao).not.toHaveBeenCalled();
      expect(efeitos.criarSessao).not.toHaveBeenCalled();
      expect(efeitos.invalidarSessao).not.toHaveBeenCalled();
      expect(ambiente.servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)?.csrfToken).toBe(contexto.csrfToken);
      expect(ambiente.servico.obterSessao(sessao.identificador)).toBe(registro);
      await expectarSessaoVigente(ambiente, sessao.cookie);
    },
  );

  it("permite nova autenticação depois do logout da sessão que bloqueava o login", async () => {
    const ambiente = criarAmbiente();
    const { sessao, contexto, cookie } = await sessaoEContextoNoMesmoNavegador(ambiente);

    const rejeitado = await ambiente.handlers.login(requisicaoLogin({ cookie, token: contexto.csrfToken }));
    const logout = await ambiente.handlers.logout(requisicaoLogout({ cookie, token: sessao.csrfToken }));
    expect(ambiente.servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)).toBeUndefined();
    const novoContexto = await prepararContexto(ambiente);
    const aceito = await ambiente.handlers.login(
      requisicaoLogin({ cookie: novoContexto.cookie, token: novoContexto.csrfToken }),
    );

    expect(rejeitado.status).toBe(409);
    expect(logout.status).toBe(204);
    expect(aceito.status).toBe(303);
    expect(valorDoCookie(aceito, NOME_COOKIE_TRANSACAO)).toMatch(/^[A-Za-z0-9_-]{43}$/);
  });

  it.each([
    ["contexto inexistente", "TRANSACAO_INVALIDA", 400, () => `${NOME_COOKIE_TRANSACAO}=${"x".repeat(43)}`, undefined],
    ["token CSRF incorreto", "CSRF_INVALIDO", 403, (contexto: string) => contexto, "token-forjado"],
  ])(
    "com %s e sessão vigente responde %s sem ler a sessão nem renovar sua inatividade",
    async (_caso, codigo, status, cookieContexto, token) => {
      const ambiente = criarAmbiente();
      const { sessao, contexto } = await sessaoEContextoNoMesmoNavegador(ambiente);
      const obterSessao = vi.spyOn(ambiente.servico, "inspecionarSessao");
      const efeitos = espionarEfeitos(ambiente);

      const resposta = await ambiente.handlers.login(
        requisicaoLogin({
          cookie: `${sessao.cookie}; ${cookieContexto(contexto.cookie)}`,
          token: token ?? contexto.csrfToken,
        }),
      );

      expect(resposta.status).toBe(status);
      expect(await resposta.json()).toMatchObject({ codigo });
      expectarRespostaSemEfeitos(resposta);
      expect(obterSessao).not.toHaveBeenCalled();
      expect(efeitos.iniciarTransacao).not.toHaveBeenCalled();
      expect(efeitos.consumirContexto).not.toHaveBeenCalled();
      ambiente.avancar(INATIVIDADE_SESSAO_MS - 1);
      await expectarSessaoVigente(ambiente, sessao.cookie);
    },
  );

  it("rejeita Origin divergente com sessão vigente sem ler a sessão", async () => {
    const ambiente = criarAmbiente();
    const { contexto, cookie } = await sessaoEContextoNoMesmoNavegador(ambiente);
    const obterSessao = vi.spyOn(ambiente.servico, "inspecionarSessao");

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie, token: contexto.csrfToken, origem: "https://atacante.exemplo.test" }),
    );

    expect(resposta.status).toBe(403);
    expect(await resposta.json()).toMatchObject({ codigo: "CSRF_INVALIDO" });
    expectarRespostaSemEfeitos(resposta);
    expect(obterSessao).not.toHaveBeenCalled();
    expect(ambiente.servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)?.csrfToken).toBe(contexto.csrfToken);
  });
});

describe("POST /api/profissional/auth/login sem sessão profissional vigente", () => {
  it("prossegue com o fluxo pré-login quando a sessão expirou por inatividade", async () => {
    const ambiente = criarAmbiente();
    const sessao = await autenticar(ambiente);
    ambiente.avancar(INATIVIDADE_SESSAO_MS);
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: `${sessao.cookie}; ${contexto.cookie}`, token: contexto.csrfToken }),
    );

    expect(resposta.status).toBe(303);
    expect(resposta.headers.getSetCookie()).toHaveLength(1);
    expect(valorDoCookie(resposta, NOME_COOKIE_TRANSACAO)).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(valorDoCookie(resposta, NOME_COOKIE_SESSAO)).toBeUndefined();
  });

  it.each([
    ["forjada", () => `${NOME_COOKIE_SESSAO}=${"d".repeat(43)}`],
    ["malformada", () => `${NOME_COOKIE_SESSAO}=invalida`],
  ])("prossegue com o fluxo pré-login quando a sessão apresentada é %s", async (_caso, cookieSessao) => {
    const ambiente = criarAmbiente();
    await autenticar(ambiente);
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: `${cookieSessao()}; ${contexto.cookie}`, token: contexto.csrfToken }),
    );

    expect(resposta.status).toBe(303);
    expect(resposta.headers.getSetCookie()).toHaveLength(1);
  });

  it("trata cookie de sessão duplicado como sessão inacessível: o novo login é aceito e supera a sessão anterior", async () => {
    const ambiente = criarAmbiente();
    const sessao = await autenticar(ambiente);
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({
        cookie: `${sessao.cookie}; ${sessao.cookie}; ${contexto.cookie}`,
        token: contexto.csrfToken,
      }),
    );

    expect(resposta.status).toBe(303);
    expect(valorDoCookie(resposta, NOME_COOKIE_SESSAO)).toBeUndefined();
    expect((await ambiente.handlers.sessao(requisicaoGet(CAMINHO_SESSAO, sessao.cookie))).status).toBe(401);
  });

  it("permite novo login depois do logout concluído, mesmo com o cookie da sessão encerrada reapresentado", async () => {
    const ambiente = criarAmbiente();
    const sessao = await autenticar(ambiente);
    expect(
      (await ambiente.handlers.logout(requisicaoLogout({ cookie: sessao.cookie, token: sessao.csrfToken }))).status,
    ).toBe(204);
    const contexto = await prepararContexto(ambiente);

    const resposta = await ambiente.handlers.login(
      requisicaoLogin({ cookie: `${sessao.cookie}; ${contexto.cookie}`, token: contexto.csrfToken }),
    );

    expect(resposta.status).toBe(303);
  });

  it("não inicia transação quando o mesmo contexto produz uma sessão durante a descoberta do provedor", async () => {
    const retencao = adiar();
    const alcancada = adiar();
    let descobertas = 0;
    const ambiente = criarAmbiente(
      {},
      {
        obterProvedor: async (provedor) => {
          descobertas += 1;
          if (descobertas === 1) {
            alcancada.resolver();
            await retencao.promessa;
          }
          return provedor.provedor.obterConfiguracao();
        },
      },
    );
    const contexto = await prepararContexto(ambiente);
    const iniciarTransacao = vi.spyOn(ambiente.servico, "aceitarLogin");

    const retido = ambiente.handlers.login(requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }));
    await alcancada.promessa;
    const concorrente = await ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );
    const destino = new URL(concorrente.headers.get("location") ?? "about:blank");
    const parametros = ambiente.provedor.parametrosAutorizacao(destino);
    ambiente.provedor.nonceDaUltimaAutorizacao.valor = parametros?.get("nonce") ?? "";
    const callback = await ambiente.handlers.callback(
      requisicaoCallback({
        cookie: `${NOME_COOKIE_TRANSACAO}=${valorDoCookie(concorrente, NOME_COOKIE_TRANSACAO) ?? ""}`,
        state: parametros?.get("state") ?? "",
      }),
    );
    const cookieSessao = `${NOME_COOKIE_SESSAO}=${valorDoCookie(callback, NOME_COOKIE_SESSAO) ?? ""}`;
    retencao.resolver();
    const tardio = await retido;

    expect(concorrente.status).toBe(303);
    expect(callback.status).toBe(303);
    expect(tardio.status).toBe(400);
    expect(await tardio.json()).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expectarRespostaSemEfeitos(tardio);
    expect(iniciarTransacao.mock.results.filter((resultado) => resultado.value.tipo === "aceito")).toHaveLength(1);
    await expectarSessaoVigente(ambiente, cookieSessao);
    const csrf = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_CSRF, cookieSessao));
    expect(csrf.headers.getSetCookie()).toEqual([]);
  });
});
