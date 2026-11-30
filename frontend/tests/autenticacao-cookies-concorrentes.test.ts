import { describe, expect, it } from "vitest";

import { criarRenovadorTokens } from "../src/lib/autenticacao/renovacao";
import { criarAvaliacaoOcorrenciaProfissionalHandler } from "../src/lib/ocorrencias/avaliacao-profissional-handler";
import { criarConsultaOcorrenciasProfissionalHandler } from "../src/lib/ocorrencias/consulta-profissional-handler";
import { criarDetalheOcorrenciaProfissionalHandler } from "../src/lib/ocorrencias/detalhe-profissional-handler";
import {
  CAMINHO_PREPARACAO_LOGIN,
  NOME_COOKIE_PERFIL,
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  novoMarcador,
  criarAmbiente,
  requisicaoCallback,
  requisicaoGet,
  requisicaoLogin,
  requisicaoLogout,
  type AmbienteAutenticacao,
} from "./helpers/ambiente-autenticacao";
import { CONFIGURACAO, ORIGEM_PUBLICA } from "./helpers/provedor-oidc-falso";

const CAMINHO_SESSAO = "/api/profissional/auth/sessao";
const ID_OCORRENCIA = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const ORIGEM_API_INACESSIVEL = "http://127.0.0.1:9";

class Navegador {
  readonly cookies = new Map<string, string>();
  readonly marcador = novoMarcador();

  constructor() {
    this.cookies.set(NOME_COOKIE_PERFIL, this.marcador);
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

function rotasDeOcorrencias(ambiente: AmbienteAutenticacao) {
  const dependencias = {
    servico: ambiente.servico,
    renovador: criarRenovadorTokens({
      servico: ambiente.servico,
      obterConfiguracao: () => CONFIGURACAO,
      obterProvedor: () => ambiente.provedor.provedor,
      relogio: ambiente.relogio,
    }),
    obterOrigem: () => ORIGEM_API_INACESSIVEL,
    timeoutMs: 1_000,
  };
  const consulta = criarConsultaOcorrenciasProfissionalHandler(dependencias);
  const detalhe = criarDetalheOcorrenciaProfissionalHandler(dependencias);
  const avaliacao = criarAvaliacaoOcorrenciaProfissionalHandler({ ...dependencias, obterConfiguracao: () => CONFIGURACAO });
  const contexto = { params: Promise.resolve({ id: ID_OCORRENCIA }) };
  return {
    consultar: (cookie: string) =>
      consulta(new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias?page=0&size=20`, { headers: { cookie } })),
    detalhar: (cookie: string) =>
      detalhe(new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias/${ID_OCORRENCIA}`, { headers: { cookie } }), contexto),
    avaliar: (cookie: string, csrfToken: string) =>
      avaliacao(
        new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias/${ID_OCORRENCIA}/avaliacao`, {
          method: "POST",
          headers: {
            cookie,
            origin: ORIGEM_PUBLICA,
            "content-type": "application/json",
            "x-csrf-token": csrfToken,
          },
          body: JSON.stringify({ observacoes: "Observação sintética." }),
        }),
        contexto,
      ),
  };
}

async function obterContexto(ambiente: AmbienteAutenticacao, navegador: Navegador) {
  const resposta = navegador.aplicar(
    await ambiente.handlers.csrf(requisicaoGet(CAMINHO_PREPARACAO_LOGIN, navegador.cabecalho())),
  );
  const { csrfToken } = (await resposta.json()) as { csrfToken: string };
  return { status: resposta.status, csrfToken };
}

async function iniciarLogin(ambiente: AmbienteAutenticacao, navegador: Navegador): Promise<string> {
  const { csrfToken } = await obterContexto(ambiente, navegador);
  const login = navegador.aplicar(
    await ambiente.handlers.login(requisicaoLogin({ cookie: navegador.cabecalho(), token: csrfToken })),
  );
  expect(login.status).toBe(303);
  const parametros = ambiente.provedor.parametrosAutorizacao(new URL(login.headers.get("location") ?? "about:blank"));
  ambiente.provedor.nonceDaUltimaAutorizacao.valor = parametros?.get("nonce") ?? "";
  return parametros?.get("state") ?? "";
}

async function concluirLogin(ambiente: AmbienteAutenticacao, navegador: Navegador, state: string) {
  const callback = navegador.aplicar(
    await ambiente.handlers.callback(requisicaoCallback({ cookie: navegador.cabecalho(), state })),
  );
  expect(callback.status).toBe(303);
  const identificador = navegador.cookies.get(NOME_COOKIE_SESSAO) ?? "";
  const cookie = `${NOME_COOKIE_PERFIL}=${navegador.marcador}; ${NOME_COOKIE_SESSAO}=${identificador}`;
  const sessao = await ambiente.handlers.sessao(requisicaoGet(CAMINHO_SESSAO, cookie));
  const { csrfToken } = (await sessao.json()) as { csrfToken: string };
  return { identificador, csrfToken, cookie };
}

async function autenticar(ambiente: AmbienteAutenticacao, navegador: Navegador) {
  return concluirLogin(ambiente, navegador, await iniciarLogin(ambiente, navegador));
}

async function expectarSessaoVigente(ambiente: AmbienteAutenticacao, navegador: Navegador, identificador: string) {
  expect(navegador.cookies.get(NOME_COOKIE_SESSAO)).toBe(identificador);
  expect(ambiente.servico.obterSessao(identificador)).toBeDefined();
  const sessao = await ambiente.handlers.sessao(requisicaoGet(CAMINHO_SESSAO, navegador.cabecalho()));
  expect(sessao.status).toBe(200);
}

describe("resposta tardia de logout entregue depois de uma nova autenticação", () => {
  it("o 204 da sessão A, aplicado depois do login de B, não remove o cookie de B", async () => {
    const ambiente = criarAmbiente();
    const navegador = new Navegador();
    const anterior = await autenticar(ambiente, navegador);

    const logoutRetido = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: navegador.cabecalho(), token: anterior.csrfToken }),
    );
    expect(logoutRetido.status).toBe(204);
    expect(ambiente.servico.obterSessao(anterior.identificador)).toBeUndefined();

    const nova = await autenticar(ambiente, navegador);
    expect(nova.identificador).not.toBe(anterior.identificador);
    navegador.aplicar(logoutRetido);

    await expectarSessaoVigente(ambiente, navegador, nova.identificador);
    expect(logoutRetido.headers.getSetCookie()).toEqual([]);
    expect(ambiente.servico.obterSessao(anterior.identificador)).toBeUndefined();
  });

  it("o 204 da sessão A, aplicado durante o login de B, preserva a transação de B e permite concluí-lo", async () => {
    const ambiente = criarAmbiente();
    const navegador = new Navegador();
    const anterior = await autenticar(ambiente, navegador);
    const logoutRetido = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: navegador.cabecalho(), token: anterior.csrfToken }),
    );
    expect(logoutRetido.status).toBe(204);

    const state = await iniciarLogin(ambiente, navegador);
    const transacao = navegador.cookies.get(NOME_COOKIE_TRANSACAO);
    navegador.aplicar(logoutRetido);

    expect(navegador.cookies.get(NOME_COOKIE_TRANSACAO)).toBe(transacao);
    const nova = await concluirLogin(ambiente, navegador, state);
    await expectarSessaoVigente(ambiente, navegador, nova.identificador);
  });
});

describe("respostas tardias de rejeição da sessão encerrada", () => {
  it("o 401 de /auth/sessao para o cookie de A, aplicado depois do login de B, não remove o cookie de B", async () => {
    const ambiente = criarAmbiente();
    const navegador = new Navegador();
    const anterior = await autenticar(ambiente, navegador);
    expect((await ambiente.handlers.logout(requisicaoLogout({ cookie: anterior.cookie, token: anterior.csrfToken }))).status).toBe(204);

    const rejeicaoRetida = await ambiente.handlers.sessao(requisicaoGet(CAMINHO_SESSAO, anterior.cookie));
    expect(rejeicaoRetida.status).toBe(401);
    const nova = await autenticar(ambiente, navegador);
    navegador.aplicar(rejeicaoRetida);

    await expectarSessaoVigente(ambiente, navegador, nova.identificador);
    expect(rejeicaoRetida.headers.getSetCookie()).toEqual([]);
  });

  it.each([
    ["consulta", (rotas: ReturnType<typeof rotasDeOcorrencias>, cookie: string) => rotas.consultar(cookie)],
    ["detalhe", (rotas: ReturnType<typeof rotasDeOcorrencias>, cookie: string) => rotas.detalhar(cookie)],
    [
      "avaliação",
      (rotas: ReturnType<typeof rotasDeOcorrencias>, cookie: string, csrfToken?: string) =>
        rotas.avaliar(cookie, csrfToken ?? ""),
    ],
  ])("o 401 da %s para o cookie de A, aplicado depois do login de B, não remove o cookie de B", async (_rota, requisitar) => {
    const ambiente = criarAmbiente();
    const rotas = rotasDeOcorrencias(ambiente);
    const navegador = new Navegador();
    const anterior = await autenticar(ambiente, navegador);
    expect((await ambiente.handlers.logout(requisicaoLogout({ cookie: anterior.cookie, token: anterior.csrfToken }))).status).toBe(204);

    const rejeicaoRetida = await requisitar(rotas, anterior.cookie, anterior.csrfToken);
    expect(rejeicaoRetida.status).toBe(401);
    expect(await rejeicaoRetida.clone().json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    const nova = await autenticar(ambiente, navegador);
    navegador.aplicar(rejeicaoRetida);

    await expectarSessaoVigente(ambiente, navegador, nova.identificador);
    expect(rejeicaoRetida.headers.getSetCookie()).toEqual([]);
  });
});

describe("respostas tardias de callbacks de transações encerradas", () => {
  it.each([
    ["cancelado pelo provedor (401)", 401, { code: null, extras: { error: "access_denied" } }],
    ["com state divergente (400)", 400, { stateDivergente: true }],
  ] as const)("o callback %s, aplicado durante um login posterior, preserva a transação nova", async (_caso, status, variacao) => {
    const ambiente = criarAmbiente();
    const navegador = new Navegador();
    const stateAnterior = await iniciarLogin(ambiente, navegador);
    const callbackRetido = await ambiente.handlers.callback(
      requisicaoCallback({
        cookie: navegador.cabecalho(),
        state: "stateDivergente" in variacao ? `${stateAnterior}-divergente` : stateAnterior,
        ...("code" in variacao ? { code: variacao.code, extras: variacao.extras } : {}),
      }),
    );
    expect(callbackRetido.status).toBe(status);

    const state = await iniciarLogin(ambiente, navegador);
    const transacao = navegador.cookies.get(NOME_COOKIE_TRANSACAO);
    navegador.aplicar(callbackRetido);

    expect(navegador.cookies.get(NOME_COOKIE_TRANSACAO)).toBe(transacao);
    expect(callbackRetido.headers.getSetCookie()).toEqual([]);
    const nova = await concluirLogin(ambiente, navegador, state);
    await expectarSessaoVigente(ambiente, navegador, nova.identificador);
  });
});

describe("cookie residual de uma sessão encerrada", () => {
  it("permanece no navegador sem autoridade, sem renovação e sem restaurar a sessão", async () => {
    const ambiente = criarAmbiente();
    const rotas = rotasDeOcorrencias(ambiente);
    const navegador = new Navegador();
    const anterior = await autenticar(ambiente, navegador);
    navegador.aplicar(
      await ambiente.handlers.logout(requisicaoLogout({ cookie: navegador.cabecalho(), token: anterior.csrfToken })),
    );
    expect(navegador.cookies.get(NOME_COOKIE_SESSAO)).toBe(anterior.identificador);
    const requisicoesTokenAntes = ambiente.provedor.requisicoesToken.length;

    const sessao = navegador.aplicar(await ambiente.handlers.sessao(requisicaoGet(CAMINHO_SESSAO, navegador.cabecalho())));
    const consulta = navegador.aplicar(await rotas.consultar(navegador.cabecalho()));
    const detalhe = navegador.aplicar(await rotas.detalhar(navegador.cabecalho()));
    const avaliacao = navegador.aplicar(await rotas.avaliar(navegador.cabecalho(), anterior.csrfToken));
    const repeticao = navegador.aplicar(
      await ambiente.handlers.logout(requisicaoLogout({ cookie: navegador.cabecalho(), token: anterior.csrfToken })),
    );

    expect([sessao.status, consulta.status, detalhe.status, avaliacao.status, repeticao.status]).toEqual([401, 401, 401, 401, 401]);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(requisicoesTokenAntes);
    expect(ambiente.servico.obterSessao(anterior.identificador)).toBeUndefined();

    const contexto = await obterContexto(ambiente, navegador);
    expect(contexto.status).toBe(200);
    expect(contexto.csrfToken).not.toBe(anterior.csrfToken);
    expect(ambiente.servico.obterSessao(anterior.identificador)).toBeUndefined();
  });

  it("não impede um novo login, que substitui o cookie residual", async () => {
    const ambiente = criarAmbiente();
    const navegador = new Navegador();
    const anterior = await autenticar(ambiente, navegador);
    navegador.aplicar(
      await ambiente.handlers.logout(requisicaoLogout({ cookie: navegador.cabecalho(), token: anterior.csrfToken })),
    );

    const nova = await autenticar(ambiente, navegador);

    expect(nova.identificador).not.toBe(anterior.identificador);
    expect(nova.csrfToken).not.toBe(anterior.csrfToken);
    await expectarSessaoVigente(ambiente, navegador, nova.identificador);
    expect(ambiente.servico.obterSessao(anterior.identificador)).toBeUndefined();
  });

  it("o contexto pré-login expirado é substituído sem bloquear o login", async () => {
    const ambiente = criarAmbiente();
    const navegador = new Navegador();
    await obterContexto(ambiente, navegador);
    const contextoExpirado = navegador.cookies.get(NOME_COOKIE_TRANSACAO);
    ambiente.avancar(5 * 60_000);

    const nova = await autenticar(ambiente, navegador);

    expect(navegador.cookies.get(NOME_COOKIE_TRANSACAO)).not.toBe(contextoExpirado);
    await expectarSessaoVigente(ambiente, navegador, nova.identificador);
  });
});

describe("logout vinculado à sessão de origem da interface", () => {
  it("o token da interface de A com o cookie de B é rejeitado com 403, preserva B e o logout explícito de B responde 204", async () => {
    const ambiente = criarAmbiente();
    const navegador = new Navegador();
    const anterior = await autenticar(ambiente, navegador);
    navegador.aplicar(
      await ambiente.handlers.logout(requisicaoLogout({ cookie: navegador.cabecalho(), token: anterior.csrfToken })),
    );
    const nova = await autenticar(ambiente, navegador);

    const obsoleto = navegador.aplicar(
      await ambiente.handlers.logout(requisicaoLogout({ cookie: navegador.cabecalho(), token: anterior.csrfToken })),
    );

    expect(obsoleto.status).toBe(403);
    expect(await obsoleto.json()).toMatchObject({ codigo: "CSRF_INVALIDO" });
    await expectarSessaoVigente(ambiente, navegador, nova.identificador);
    expect(obsoleto.headers.getSetCookie()).toEqual([]);

    const explicito = navegador.aplicar(
      await ambiente.handlers.logout(requisicaoLogout({ cookie: navegador.cabecalho(), token: nova.csrfToken })),
    );
    expect(explicito.status).toBe(204);
    expect(ambiente.servico.obterSessao(nova.identificador)).toBeUndefined();
  });

  it("o logout em um perfil não encerra a sessão de outro perfil independente", async () => {
    const ambiente = criarAmbiente();
    const perfilA = new Navegador();
    const perfilB = new Navegador();
    const sessaoA = await autenticar(ambiente, perfilA);
    const sessaoB = await autenticar(ambiente, perfilB);

    const logout = perfilA.aplicar(
      await ambiente.handlers.logout(requisicaoLogout({ cookie: perfilA.cabecalho(), token: sessaoA.csrfToken })),
    );

    expect(logout.status).toBe(204);
    expect(ambiente.servico.obterSessao(sessaoA.identificador)).toBeUndefined();
    await expectarSessaoVigente(ambiente, perfilB, sessaoB.identificador);
  });
});
