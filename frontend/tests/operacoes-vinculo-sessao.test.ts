import { afterEach, describe, expect, it, vi } from "vitest";

import { criarRenovadorTokens } from "../src/lib/autenticacao/renovacao";
import { criarAvaliacaoOcorrenciaProfissionalHandler } from "../src/lib/ocorrencias/avaliacao-profissional-handler";
import { criarConsultaOcorrenciasProfissionalHandler } from "../src/lib/ocorrencias/consulta-profissional-handler";
import { criarDetalheOcorrenciaProfissionalHandler } from "../src/lib/ocorrencias/detalhe-profissional-handler";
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
} from "./helpers/ambiente-autenticacao";
import { CONFIGURACAO, ORIGEM_PUBLICA } from "./helpers/provedor-oidc-falso";
import { iniciarUpstream, responderJson, type RequisicaoRecebida, type UpstreamDescartavel } from "./helpers/upstream";

const ID = "9c634733-8067-4ad6-9ddc-a792a1b95b0f";
const REGISTRADA_EM = "2026-10-20T15:00:00Z";
const AVALIADA_EM = "2026-10-20T15:05:00.123456Z";

type Identidade = { sub: string; papel: "CENTRAL" | "REGULADOR"; accessToken: string };

function tokenSintetico(sub: string, papel: string): string {
  const parte = (valor: object) => Buffer.from(JSON.stringify(valor)).toString("base64url");
  return `${parte({ alg: "none" })}.${parte({ sub, resource_access: { "pre-hospitalar-api": { roles: [papel] } } })}.assinatura`;
}

const A: Identidade = { sub: "sub-sintetico-central-a", papel: "CENTRAL", accessToken: tokenSintetico("sub-sintetico-central-a", "CENTRAL") };
const B: Identidade = {
  sub: "sub-sintetico-regulador-b",
  papel: "REGULADOR",
  accessToken: tokenSintetico("sub-sintetico-regulador-b", "REGULADOR"),
};
const C: Identidade = {
  sub: "sub-sintetico-regulador-c",
  papel: "REGULADOR",
  accessToken: tokenSintetico("sub-sintetico-regulador-c", "REGULADOR"),
};

const upstreams: UpstreamDescartavel[] = [];

afterEach(async () => {
  await Promise.all(upstreams.splice(0).map((upstream) => upstream.fechar()));
});

function barreira() {
  let liberar: () => void = () => undefined;
  const aberta = new Promise<void>((resolver) => {
    liberar = resolver;
  });
  return { aberta, liberar };
}

async function aguardarRequisicao(upstream: UpstreamDescartavel, quantidade = 1): Promise<void> {
  await vi.waitFor(() => expect(upstream.requisicoes.length).toBeGreaterThanOrEqual(quantidade));
}

function identidadeDoBearer(requisicao: RequisicaoRecebida): string | undefined {
  const bearer = String(requisicao.headers.authorization ?? "").replace(/^Bearer /, "");
  return [A, B, C].find((identidade) => identidade.accessToken === bearer)?.sub;
}

async function cenario(
  opcoes: { reter?: Promise<void>; retencaoToken?: () => Promise<void>; retencaoPar?: () => Promise<void> } = {},
) {
  const emissao: { identidade: Identidade } = { identidade: A };
  const camposToken: Record<string, unknown> = {};
  const ambiente = criarAmbiente({
    claimsAdicionais: () => ({ sub: emissao.identidade.sub }),
    camposToken,
    ...(opcoes.retencaoToken === undefined ? {} : { retencaoToken: opcoes.retencaoToken }),
    ...(opcoes.retencaoPar === undefined ? {} : { retencaoPar: opcoes.retencaoPar }),
  });
  const upstream = await iniciarUpstream((requisicao, resposta) => {
    const responder = () => {
      const sub = identidadeDoBearer(requisicao);
      if (requisicao.metodo === "POST") {
        responderJson(resposta, 200, { id: ID, status: "AVALIADA", avaliadaEm: AVALIADA_EM, autor: sub });
      } else if (requisicao.caminho.includes(ID)) {
        responderJson(resposta, 200, {
          id: ID,
          status: "RECEBIDA",
          registradaEm: REGISTRADA_EM,
          descricao: `Ocorrência sintética lida por ${sub}`,
          telefoneContato: "+5511999999999",
          localizacao: { latitude: null, longitude: null, enderecoInformado: "Endereço sintético" },
        });
      } else {
        responderJson(resposta, 200, {
          itens: [{ id: ID, status: "RECEBIDA", registradaEm: REGISTRADA_EM }],
          page: 0,
          size: 20,
          totalElementos: 1,
          totalPaginas: 1,
        });
      }
    };
    if (opcoes.reter === undefined) {
      responder();
    } else {
      void opcoes.reter.then(responder);
    }
  });
  upstreams.push(upstream);
  const dependencias = {
    servico: ambiente.servico,
    renovador: criarRenovadorTokens({
      servico: ambiente.servico,
      obterConfiguracao: () => CONFIGURACAO,
      obterProvedor: () => ambiente.provedor.provedor,
      relogio: ambiente.relogio,
    }),
    obterOrigem: () => upstream.origem,
    timeoutMs: 5_000,
  };
  const consulta = criarConsultaOcorrenciasProfissionalHandler(dependencias);
  const detalhe = criarDetalheOcorrenciaProfissionalHandler(dependencias);
  const avaliacao = criarAvaliacaoOcorrenciaProfissionalHandler({ ...dependencias, obterConfiguracao: () => CONFIGURACAO });
  const contexto = { params: Promise.resolve({ id: ID }) };

  async function autenticar(identidade: Identidade, marcador: string, expiresIn?: number) {
    emissao.identidade = identidade;
    camposToken.access_token = identidade.accessToken;
    if (expiresIn !== undefined) {
      camposToken.expires_in = expiresIn;
    } else {
      delete camposToken.expires_in;
    }
    const preparo = await ambiente.handlers.csrf(requisicaoGet(CAMINHO_PREPARACAO_LOGIN, undefined, ORIGEM_PUBLICA, { marcador }));
    const { csrfToken } = (await preparo.json()) as { csrfToken: string };
    const contextoLogin = valorDoCookie(preparo, NOME_COOKIE_TRANSACAO) ?? "";
    const login = await ambiente.handlers.login(
      requisicaoLogin({ cookie: `${NOME_COOKIE_TRANSACAO}=${contextoLogin}`, token: csrfToken, marcador }),
    );
    expect(login.status).toBe(303);
    const parametros = ambiente.provedor.parametrosAutorizacao(new URL(login.headers.get("location") ?? "about:blank"));
    ambiente.provedor.nonceDaUltimaAutorizacao.valor = parametros?.get("nonce") ?? "";
    const transacao = valorDoCookie(login, NOME_COOKIE_TRANSACAO) ?? "";
    const callback = await ambiente.handlers.callback(
      requisicaoCallback({ cookie: `${NOME_COOKIE_TRANSACAO}=${transacao}`, state: parametros?.get("state") ?? "", marcador }),
    );
    expect(callback.status).toBe(303);
    const identificador = valorDoCookie(callback, NOME_COOKIE_SESSAO) ?? "";
    const cookie = `${NOME_COOKIE_PERFIL}=${marcador}; ${NOME_COOKIE_SESSAO}=${identificador}`;
    const sessao = await ambiente.handlers.sessao(requisicaoGet("/api/profissional/auth/sessao", cookie, ORIGEM_PUBLICA, { marcador: null }));
    const { csrfToken: vinculo } = (await sessao.json()) as { csrfToken: string };
    return { identificador, cookie, vinculo, marcador, identidade };
  }

  function cabecalhos(cookie: string, vinculo?: string): Record<string, string> {
    return vinculo === undefined ? { cookie } : { cookie, "x-csrf-token": vinculo };
  }

  return {
    ambiente,
    upstream,
    autenticar,
    listar: (cookie: string, vinculo?: string) =>
      consulta(new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias?page=0&size=20`, { headers: cabecalhos(cookie, vinculo) })),
    detalhar: (cookie: string, vinculo?: string) =>
      detalhe(new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias/${ID}`, { headers: cabecalhos(cookie, vinculo) }), contexto),
    avaliar: (cookie: string, vinculo: string, corpo: BodyInit = JSON.stringify({ observacoes: "Observação sintética." })) =>
      avaliacao(
        new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias/${ID}/avaliacao`, {
          method: "POST",
          headers: { ...cabecalhos(cookie, vinculo), origin: ORIGEM_PUBLICA, "content-type": "application/json" },
          body: corpo,
          ...(typeof corpo === "string" ? {} : { duplex: "half" }),
        } as RequestInit),
        contexto,
      ),
  };
}

async function superarNoMesmoPerfil(ambiente: Awaited<ReturnType<typeof cenario>>, marcador: string, identidade: Identidade) {
  return ambiente.autenticar(identidade, marcador);
}

describe("R1-01 — leituras protegidas exigem vínculo da sessão apresentada", () => {
  it("cookie de B com vínculo de A é rejeitado com 403 VINCULO_SESSAO_INVALIDO antes da API", async () => {
    const ambiente = await cenario();
    const marcador = novoMarcador();
    const sessaoA = await ambiente.autenticar(A, marcador);
    const sessaoB = await superarNoMesmoPerfil(ambiente, marcador, B);

    for (const resposta of [await ambiente.listar(sessaoB.cookie, sessaoA.vinculo), await ambiente.detalhar(sessaoB.cookie, sessaoA.vinculo)]) {
      expect(resposta.status).toBe(403);
      expect(await resposta.json()).toMatchObject({ codigo: "VINCULO_SESSAO_INVALIDO" });
    }
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("cookie de A superado com o vínculo de A responde 401 SESSAO_AUSENTE sem acessar a API", async () => {
    const ambiente = await cenario();
    const marcador = novoMarcador();
    const sessaoA = await ambiente.autenticar(A, marcador);
    await superarNoMesmoPerfil(ambiente, marcador, B);

    for (const resposta of [await ambiente.listar(sessaoA.cookie, sessaoA.vinculo), await ambiente.detalhar(sessaoA.cookie, sessaoA.vinculo)]) {
      expect(resposta.status).toBe(401);
      expect(await resposta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    }
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("leitura sem vínculo é rejeitada com 403 VINCULO_SESSAO_INVALIDO sem acessar a API", async () => {
    const ambiente = await cenario();
    const sessaoB = await ambiente.autenticar(B, novoMarcador());

    for (const resposta of [await ambiente.listar(sessaoB.cookie), await ambiente.detalhar(sessaoB.cookie)]) {
      expect(resposta.status).toBe(403);
      expect(await resposta.json()).toMatchObject({ codigo: "VINCULO_SESSAO_INVALIDO" });
    }
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("leituras com vínculo válido usam a credencial da sessão apresentada e podeAvaliar segue o papel efetivo", async () => {
    const ambiente = await cenario();
    const sessaoA = await ambiente.autenticar(A, novoMarcador());
    const sessaoB = await ambiente.autenticar(B, novoMarcador());

    const [listaA, listaB, detalheA, detalheB] = await Promise.all([
      ambiente.listar(sessaoA.cookie, sessaoA.vinculo),
      ambiente.listar(sessaoB.cookie, sessaoB.vinculo),
      ambiente.detalhar(sessaoA.cookie, sessaoA.vinculo),
      ambiente.detalhar(sessaoB.cookie, sessaoB.vinculo),
    ]);

    expect([listaA.status, listaB.status, detalheA.status, detalheB.status]).toEqual([200, 200, 200, 200]);
    const corpoA = (await detalheA.json()) as { ocorrencia: { descricao: string }; podeAvaliar: boolean };
    const corpoB = (await detalheB.json()) as { ocorrencia: { descricao: string }; podeAvaliar: boolean };
    expect(corpoA.ocorrencia.descricao).toBe(`Ocorrência sintética lida por ${A.sub}`);
    expect(corpoA.podeAvaliar).toBe(false);
    expect(corpoB.ocorrencia.descricao).toBe(`Ocorrência sintética lida por ${B.sub}`);
    expect(corpoB.podeAvaliar).toBe(true);
    expect(ambiente.upstream.requisicoes.map(identidadeDoBearer).sort()).toEqual([A.sub, A.sub, B.sub, B.sub]);
  });

  it("consulta cuja resposta chega após a supersessão não expõe os dados", async () => {
    const retencao = barreira();
    const ambiente = await cenario({ reter: retencao.aberta });
    const marcador = novoMarcador();
    const sessaoA = await ambiente.autenticar(A, marcador);

    const pendente = ambiente.detalhar(sessaoA.cookie, sessaoA.vinculo);
    await aguardarRequisicao(ambiente.upstream);
    await superarNoMesmoPerfil(ambiente, marcador, B);
    retencao.liberar();
    const resposta = await pendente;

    expect(resposta.status).toBe(401);
    const corpo = await resposta.text();
    expect(corpo).not.toContain("Ocorrência sintética");
    expect(identidadeDoBearer(ambiente.upstream.requisicoes[0] as RequisicaoRecebida)).toBe(A.sub);
  });

  it("vínculo inválido não prolonga a inatividade da sessão", async () => {
    const ambiente = await cenario();
    const sessaoB = await ambiente.autenticar(B, novoMarcador());
    ambiente.ambiente.avancar(14 * 60_000);

    expect((await ambiente.listar(sessaoB.cookie, "vinculo-incorreto")).status).toBe(403);
    ambiente.ambiente.avancar(60_000);

    expect((await ambiente.listar(sessaoB.cookie, sessaoB.vinculo)).status).toBe(401);
  });

  it("401 da API invalida somente a sessão que originou a chamada", async () => {
    const ambiente = await cenario();
    const sessao1 = await ambiente.autenticar(B, novoMarcador());
    const sessao2 = await ambiente.autenticar(B, novoMarcador());
    const upstream401 = await iniciarUpstream((_requisicao, resposta) => responderJson(resposta, 401, {}));
    upstreams.push(upstream401);
    const consulta401 = criarConsultaOcorrenciasProfissionalHandler({
      servico: ambiente.ambiente.servico,
      renovador: criarRenovadorTokens({
        servico: ambiente.ambiente.servico,
        obterConfiguracao: () => CONFIGURACAO,
        obterProvedor: () => ambiente.ambiente.provedor.provedor,
        relogio: ambiente.ambiente.relogio,
      }),
      obterOrigem: () => upstream401.origem,
      timeoutMs: 500,
    });

    const rejeitada = await consulta401(
      new Request(`${ORIGEM_PUBLICA}/api/profissional/ocorrencias`, { headers: { cookie: sessao1.cookie, "x-csrf-token": sessao1.vinculo } }),
    );

    expect(rejeitada.status).toBe(401);
    expect(ambiente.ambiente.servico.obterSessao(sessao1.identificador)).toBeUndefined();
    expect((await ambiente.listar(sessao2.cookie, sessao2.vinculo)).status).toBe(200);
  });
});

describe("R1-01 — renovação e logout concorrentes", () => {
  it("refresh concluído após a supersessão não restaura a sessão nem expõe dados", async () => {
    const tokenRetido = barreira();
    let reterProximo = false;
    const ambiente = await cenario({
      retencaoToken: () => (reterProximo ? tokenRetido.aberta : Promise.resolve()),
    });
    const marcador = novoMarcador();
    const sessaoA = await ambiente.autenticar(A, marcador, 20);
    reterProximo = true;

    const pendente = ambiente.listar(sessaoA.cookie, sessaoA.vinculo);
    await vi.waitFor(() => expect(ambiente.ambiente.provedor.requisicoesToken.length).toBeGreaterThanOrEqual(2));
    reterProximo = false;
    const sessaoB = await superarNoMesmoPerfil(ambiente, marcador, B);
    tokenRetido.liberar();
    const resposta = await pendente;

    expect(resposta.status).toBe(401);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
    expect(ambiente.ambiente.servico.obterSessao(sessaoA.identificador)).toBeUndefined();
    expect((await ambiente.listar(sessaoB.cookie, sessaoB.vinculo)).status).toBe(200);
  });

  it("logout de sessão superada durante o callback não cancela a geração posterior", async () => {
    const tokenRetido = barreira();
    let reter = false;
    const ambiente = await cenario({ retencaoToken: () => (reter ? tokenRetido.aberta : Promise.resolve()) });
    const marcador = novoMarcador();
    const sessaoA = await ambiente.autenticar(A, marcador);

    reter = true;
    const sessaoBPendente = ambiente.autenticar(B, marcador);
    await vi.waitFor(() => expect(ambiente.ambiente.provedor.requisicoesToken.length).toBeGreaterThanOrEqual(2));
    const logoutA = await ambiente.ambiente.handlers.logout(
      requisicaoLogout({ cookie: sessaoA.cookie, token: sessaoA.vinculo, marcador: null }),
    );
    tokenRetido.liberar();
    const sessaoB = await sessaoBPendente;

    expect(logoutA.status).toBe(401);
    expect((await ambiente.listar(sessaoB.cookie, sessaoB.vinculo)).status).toBe(200);
  });

  it("logout válido durante o PAR de outro login invalida o contexto correlato e o login não é aceito", async () => {
    const parRetido = barreira();
    const parAlcancado = barreira();
    let reterPar = false;
    const ambiente = await cenario({
      retencaoPar: async () => {
        if (reterPar) {
          parAlcancado.liberar();
          await parRetido.aberta;
        }
      },
    });
    const marcador = novoMarcador();
    const sessaoA = await ambiente.autenticar(A, marcador);
    const preparo = await ambiente.ambiente.handlers.csrf(
      requisicaoGet(CAMINHO_PREPARACAO_LOGIN, undefined, ORIGEM_PUBLICA, { marcador }),
    );
    const { csrfToken } = (await preparo.json()) as { csrfToken: string };
    const contexto = valorDoCookie(preparo, NOME_COOKIE_TRANSACAO) ?? "";
    reterPar = true;

    const loginPendente = ambiente.ambiente.handlers.login(
      requisicaoLogin({ cookie: `${NOME_COOKIE_TRANSACAO}=${contexto}`, token: csrfToken, marcador }),
    );
    await parAlcancado.aberta;
    const logout = await ambiente.ambiente.handlers.logout(
      requisicaoLogout({ cookie: sessaoA.cookie, token: sessaoA.vinculo, marcador: null }),
    );
    parRetido.liberar();
    const login = await loginPendente;

    expect(logout.status).toBe(204);
    expect(login.status).toBe(400);
    expect(await login.json()).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
  });
});

describe("R1-01 — avaliação vinculada à sessão de origem", () => {
  it("avaliação válida é encaminhada com a credencial da identidade autorizada", async () => {
    const ambiente = await cenario();
    const sessaoB = await ambiente.autenticar(B, novoMarcador());

    const resposta = await ambiente.avaliar(sessaoB.cookie, sessaoB.vinculo);

    expect(resposta.status).toBe(200);
    expect(ambiente.upstream.requisicoes).toHaveLength(1);
    expect(identidadeDoBearer(ambiente.upstream.requisicoes[0] as RequisicaoRecebida)).toBe(B.sub);
  });

  it("avaliação que perde a vigência antes do despacho responde 401 sem encaminhar", async () => {
    const ambiente = await cenario();
    const marcador = novoMarcador();
    const sessaoB = await ambiente.autenticar(B, marcador);
    let controlador: ReadableStreamDefaultController<Uint8Array> | undefined;
    const leituraSolicitada = barreira();
    const corpo = new ReadableStream<Uint8Array>(
      {
        start(c) {
          controlador = c;
        },
        pull() {
          leituraSolicitada.liberar();
        },
      },
      { highWaterMark: 0 },
    );

    const pendente = ambiente.avaliar(sessaoB.cookie, sessaoB.vinculo, corpo);
    await leituraSolicitada.aberta;
    await superarNoMesmoPerfil(ambiente, marcador, C);
    controlador?.enqueue(new TextEncoder().encode(JSON.stringify({ observacoes: "Observação sintética." })));
    controlador?.close();
    const resposta = await pendente;

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });

  it("avaliação que perde a vigência após o despacho responde 409 SESSAO_ALTERADA incerta, sem confirmar à geração posterior", async () => {
    const retencao = barreira();
    const ambiente = await cenario({ reter: retencao.aberta });
    const marcador = novoMarcador();
    const sessaoB = await ambiente.autenticar(B, marcador);

    const pendente = ambiente.avaliar(sessaoB.cookie, sessaoB.vinculo);
    await aguardarRequisicao(ambiente.upstream);
    await superarNoMesmoPerfil(ambiente, marcador, C);
    retencao.liberar();
    const resposta = await pendente;

    expect(resposta.status).toBe(409);
    const corpo = (await resposta.json()) as Record<string, unknown>;
    expect(corpo).toMatchObject({ codigo: "SESSAO_ALTERADA", avaliacaoIncerta: true });
    expect(corpo).not.toHaveProperty("avaliadaEm");
    expect(corpo).not.toHaveProperty("id");
    expect(identidadeDoBearer(ambiente.upstream.requisicoes[0] as RequisicaoRecebida)).toBe(B.sub);
  });

  it("POST com cookie de C e vínculo de B é recusado antes da API", async () => {
    const ambiente = await cenario();
    const marcador = novoMarcador();
    const sessaoB = await ambiente.autenticar(B, marcador);
    const sessaoC = await superarNoMesmoPerfil(ambiente, marcador, C);

    const resposta = await ambiente.avaliar(sessaoC.cookie, sessaoB.vinculo);

    expect(resposta.status).toBe(403);
    expect(ambiente.upstream.requisicoes).toHaveLength(0);
  });
});
