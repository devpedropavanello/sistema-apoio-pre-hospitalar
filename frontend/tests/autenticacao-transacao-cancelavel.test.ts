import { afterEach, describe, expect, it, vi } from "vitest";

import { CAPACIDADE_TRANSACOES, DURACAO_TRANSACAO_MS, criarServicoSessoes } from "../src/lib/autenticacao/sessao";
import {
  NOME_COOKIE_SESSAO,
  criarAmbiente,
  iniciarLogin,
  requisicaoCallback,
  requisicaoLogout,
  superarTransacao,
  valorDoCookie,
  type AmbienteAutenticacao,
  MARCADOR_PADRAO,
} from "./helpers/ambiente-autenticacao";
import { gerarParRs256, type OpcoesProvedorFalso } from "./helpers/provedor-oidc-falso";
import { criarSessaoDeTeste, iniciarTransacaoDeTeste } from "./helpers/sessao-de-teste";

const MINUTO = 60_000;
const DADOS_TRANSACAO = { state: "state-ficticio", nonce: "nonce-ficticio", codeVerifier: "verificador-ficticio", iniciadaEm: 0 };

type Barreira = { promessa: Promise<void>; liberar: () => void; alcancada: Promise<void> };

function barreira(): Barreira & { sinalizar: () => void } {
  let liberar!: () => void;
  let sinalizar!: () => void;
  const promessa = new Promise<void>((resolver) => {
    liberar = resolver;
  });
  const alcancada = new Promise<void>((resolver) => {
    sinalizar = resolver;
  });
  return { promessa, liberar, alcancada, sinalizar };
}

function retencao() {
  const controle = barreira();
  return {
    ...controle,
    reter: async () => {
      controle.sinalizar();
      await controle.promessa;
    },
  };
}

function servicoComRelogio() {
  let agora = 5_000_000;
  return {
    servico: criarServicoSessoes({ relogio: () => agora }),
    avancar: (ms: number) => {
      agora += ms;
    },
  };
}

function sessaoParaLogout(ambiente: AmbienteAutenticacao) {
  const criada = criarSessaoDeTeste(ambiente.servico, { assunto: "sessao-do-logout", nivelAutenticacao: 2, accessToken: "a" });
  ambiente.criarSessao.mockClear();
  return criada;
}

async function cancelarPorSupersessao(ambiente: AmbienteAutenticacao) {
  const posterior = await superarTransacao(ambiente);
  expect(posterior.resposta.status).toBe(303);
  return posterior;
}

function expectarCallbackSemSessao(ambiente: AmbienteAutenticacao, resposta: Response) {
  expect(resposta.status).toBe(400);
  expect(valorDoCookie(resposta, NOME_COOKIE_SESSAO)).toBeUndefined();
  expect(resposta.headers.getSetCookie()).toEqual([]);
  expect(ambiente.criarSessao).not.toHaveBeenCalled();
}

async function cenarioRetido(opcoesProvedor: (reter: () => Promise<void>) => OpcoesProvedorFalso) {
  const controle = retencao();
  const ambiente = criarAmbiente(opcoesProvedor(controle.reter));
  const login = await iniciarLogin(ambiente);
  const callback = ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
  await controle.alcancada;
  return { ambiente, login, callback, liberar: controle.liberar };
}

afterEach(() => {
  vi.restoreAllMocks();
});

describe("serviço — reivindicação cancelável de transações", () => {
  it("entrega a transação a uma única reivindicação, com os dados originais", () => {
    const { servico } = servicoComRelogio();
    const { identificador, marcador } = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);

    const primeira = servico.reivindicarTransacao(identificador, marcador);
    const segunda = servico.reivindicarTransacao(identificador, marcador);

    expect(primeira).toMatchObject(DADOS_TRANSACAO);
    expect(segunda).toBeUndefined();
  });

  it("mantém a transação reivindicada identificável até a conclusão", () => {
    const { servico } = servicoComRelogio();
    const { identificador, marcador } = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);
    const reivindicada = servico.reivindicarTransacao(identificador, marcador);
    if (reivindicada === undefined) throw new Error("reivindicação ausente");

    expect(servico.transacaoPendente(identificador, marcador)).toBe(true);
    expect(servico.reivindicacaoVigente(identificador, reivindicada)).toBe(true);
    expect(servico.concluirTransacao(identificador, reivindicada)).toBe(true);
    expect(servico.transacaoPendente(identificador, marcador)).toBe(false);
    expect(servico.concluirTransacao(identificador, reivindicada)).toBe(false);
    expect(servico.reivindicarTransacao(identificador, marcador)).toBeUndefined();
  });

  it("supersessão no mesmo perfil cancela transação pendente ou reivindicada e nunca a restaura", () => {
    const { servico } = servicoComRelogio();
    const pendente = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);
    const emProcessamento = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);
    const reivindicada = servico.reivindicarTransacao(emProcessamento.identificador, emProcessamento.marcador);
    if (reivindicada === undefined) throw new Error("reivindicação ausente");

    const posteriorPendente = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO, pendente.marcador);
    const posteriorEmProcessamento = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO, emProcessamento.marcador);

    expect(servico.reivindicarTransacao(pendente.identificador, pendente.marcador)).toBeUndefined();
    expect(servico.reivindicacaoVigente(emProcessamento.identificador, reivindicada)).toBe(false);
    expect(servico.concluirTransacao(emProcessamento.identificador, reivindicada)).toBe(false);
    expect(servico.transacaoPendente(emProcessamento.identificador, emProcessamento.marcador)).toBe(false);
    expect(servico.transacaoPendente(posteriorPendente.identificador, pendente.marcador)).toBe(true);
    expect(servico.transacaoPendente(posteriorEmProcessamento.identificador, emProcessamento.marcador)).toBe(true);
  });

  it("não prolonga o prazo de cinco minutos ao reivindicar", () => {
    const { servico, avancar } = servicoComRelogio();
    const { identificador, marcador } = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);
    avancar(4 * MINUTO);
    const reivindicada = servico.reivindicarTransacao(identificador, marcador);
    if (reivindicada === undefined) throw new Error("reivindicação ausente");

    avancar(DURACAO_TRANSACAO_MS - 4 * MINUTO - 1);
    expect(servico.reivindicacaoVigente(identificador, reivindicada)).toBe(true);
    avancar(1);

    expect(servico.reivindicacaoVigente(identificador, reivindicada)).toBe(false);
    expect(servico.concluirTransacao(identificador, reivindicada)).toBe(false);
  });

  it("mantém a capacidade limitada contando transações reivindicadas", () => {
    const { servico } = servicoComRelogio();
    const primeira = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);
    const reivindicada = servico.reivindicarTransacao(primeira.identificador, primeira.marcador);
    if (reivindicada === undefined) throw new Error("reivindicação ausente");
    for (let i = 1; i < CAPACIDADE_TRANSACOES; i += 1) {
      iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);
    }

    expect(() => iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO)).toThrow();
    servico.concluirTransacao(primeira.identificador, reivindicada);
    expect(() => iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO)).not.toThrow();
  });

  it("não aceita reivindicação de outra transação para concluir", () => {
    const { servico } = servicoComRelogio();
    const primeira = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);
    const segunda = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);
    const reivindicadaPrimeira = servico.reivindicarTransacao(primeira.identificador, primeira.marcador);
    servico.reivindicarTransacao(segunda.identificador, segunda.marcador);
    if (reivindicadaPrimeira === undefined) throw new Error("reivindicação ausente");

    expect(servico.concluirTransacao(segunda.identificador, reivindicadaPrimeira)).toBe(false);
    expect(servico.transacaoPendente(segunda.identificador, segunda.marcador)).toBe(true);
  });

  it("não aceita identificadores de sessão ou contexto como transação", () => {
    const { servico } = servicoComRelogio();
    const sessao = criarSessaoDeTeste(servico, { assunto: "s", nivelAutenticacao: 2, accessToken: "a" });
    const contexto = servico.iniciarContexto(MARCADOR_PADRAO);

    expect(servico.reivindicarTransacao(sessao.identificador, MARCADOR_PADRAO)).toBeUndefined();
    expect(servico.reivindicarTransacao(contexto.identificador, MARCADOR_PADRAO)).toBeUndefined();
    expect(servico.obterSessao(sessao.identificador)).toBeDefined();
    expect(servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)).toBeDefined();
  });
});

describe("callback — corridas com cancelamento da transação", () => {
  it("rejeita callback de transação superada antes da chegada", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    await cancelarPorSupersessao(ambiente);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expectarCallbackSemSessao(ambiente, resposta);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
  });

  it("logout de sessão de outro perfil, mesmo com o cookie da transação, não cancela a transação alheia", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    const outra = sessaoParaLogout(ambiente);

    const logout = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: `${outra.cookie}; ${login.cookie}`, token: outra.csrfToken, marcador: null }),
    );
    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(logout.status).toBe(204);
    expect(resposta.status).toBe(303);
  });

  it("não troca o código nem publica sessão quando cancelada durante a descoberta", async () => {
    const descoberta = retencao();
    let reterDescoberta = false;
    const ambiente = criarAmbiente(
      {},
      {
        obterProvedor: async (provedor) => {
          if (reterDescoberta) {
            await descoberta.reter();
          }
          return provedor.provedor.obterConfiguracao();
        },
      },
    );
    const login = await iniciarLogin(ambiente);
    reterDescoberta = true;
    const callback = ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
    await descoberta.alcancada;
    reterDescoberta = false;

    await cancelarPorSupersessao(ambiente);
    descoberta.liberar();

    expectarCallbackSemSessao(ambiente, await callback);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
  });

  it("não publica sessão quando cancelada durante a troca do código", async () => {
    const { ambiente, login, callback, liberar } = await cenarioRetido((reter) => ({ retencaoToken: reter }));

    await cancelarPorSupersessao(ambiente);
    liberar();

    expectarCallbackSemSessao(ambiente, await callback);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.servico.transacaoPendente(login.identificador, MARCADOR_PADRAO)).toBe(false);
  });

  it("descarta os tokens recebidos depois do cancelamento, durante a validação do ID token", async () => {
    const chaves = gerarParRs256();
    const controle = retencao();
    const ambiente = criarAmbiente({
      chavesAssinatura: chaves,
      respostaJwks: async () => {
        await controle.reter();
        return new Response(JSON.stringify({ keys: [chaves.jwk] }), {
          status: 200,
          headers: { "content-type": "application/json" },
        });
      },
    });
    const login = await iniciarLogin(ambiente);
    const callback = ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
    await controle.alcancada;

    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    await cancelarPorSupersessao(ambiente);
    controle.liberar();

    expectarCallbackSemSessao(ambiente, await callback);
  });

  it("não publica sessão quando o cancelamento ocorre após o retorno do provedor e antes da publicação", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    const instalarOriginal = ambiente.servico.instalarSessao;
    let cancelamentoAntesDaPublicacao = false;
    vi.spyOn(ambiente.servico, "instalarSessao").mockImplementation((identificador, reivindicada, dados) => {
      if (!cancelamentoAntesDaPublicacao) {
        cancelamentoAntesDaPublicacao = true;
        expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
        iniciarTransacaoDeTeste(ambiente.servico, {}, MARCADOR_PADRAO);
      }
      return instalarOriginal(identificador, reivindicada, dados);
    });

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(cancelamentoAntesDaPublicacao).toBe(true);
    expectarCallbackSemSessao(ambiente, resposta);
  });

  it("rejeita segundo callback concorrente enquanto o primeiro processa a transação", async () => {
    const { ambiente, login, callback, liberar } = await cenarioRetido((reter) => ({ retencaoToken: reter }));

    const concorrente = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
    liberar();
    const primeiro = await callback;

    expect(concorrente.status).toBe(400);
    expect(valorDoCookie(concorrente, NOME_COOKIE_SESSAO)).toBeUndefined();
    expect(primeiro.status).toBe(303);
    expect(ambiente.criarSessao).toHaveBeenCalledTimes(1);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
  });

  it("conclui normalmente, libera o registro e rejeita replay", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);

    const primeiro = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
    const replay = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(primeiro.status).toBe(303);
    expect(valorDoCookie(primeiro, NOME_COOKIE_SESSAO)).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(replay.status).toBe(400);
    expect(ambiente.servico.transacaoPendente(login.identificador, MARCADOR_PADRAO)).toBe(false);
  });

  it("libera o registro quando o callback falha após a reivindicação", async () => {
    const ambiente = criarAmbiente({ respostaToken: () => new Response("erro interno", { status: 500 }) });
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(resposta.status).toBe(503);
    expect(ambiente.servico.transacaoPendente(login.identificador, MARCADOR_PADRAO)).toBe(false);
  });

  it("libera o registro quando o callback lança erro inesperado após a reivindicação", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    vi.spyOn(ambiente.servico, "instalarSessao").mockImplementation(() => {
      throw new Error("falha inesperada");
    });

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(resposta.status).toBe(500);
    expect(ambiente.servico.transacaoPendente(login.identificador, MARCADOR_PADRAO)).toBe(false);
  });

  it("rejeita callback cuja transação expira durante o processamento", async () => {
    const { ambiente, login, callback, liberar } = await cenarioRetido((reter) => ({ retencaoToken: reter }));

    ambiente.avancar(DURACAO_TRANSACAO_MS);
    liberar();

    expectarCallbackSemSessao(ambiente, await callback);
    expect(ambiente.servico.transacaoPendente(login.identificador, MARCADOR_PADRAO)).toBe(false);
  });

  it.each([
    ["state incorreto", { state: "state-divergente" }, {}],
    ["nonce incorreto", {}, { nonceEmitido: () => "nonce-de-outra-transacao" }],
  ])("consome a transação e libera o registro com %s", async (_caso, callbackExtra, opcoesProvedor) => {
    const ambiente = criarAmbiente(opcoesProvedor);
    const login = await iniciarLogin(ambiente);

    const resposta = await ambiente.handlers.callback(
      requisicaoCallback({ cookie: login.cookie, state: login.state, ...callbackExtra }),
    );
    const repeticao = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect([400, 401]).toContain(resposta.status);
    expect(repeticao.status).toBe(400);
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
    expect(ambiente.servico.transacaoPendente(login.identificador, MARCADOR_PADRAO)).toBe(false);
  });

  it("logout de outra sessão sem o cookie da transação não interfere no callback", async () => {
    const { ambiente, callback, liberar } = await cenarioRetido((reter) => ({ retencaoToken: reter }));
    const outra = sessaoParaLogout(ambiente);

    const logout = await ambiente.handlers.logout(requisicaoLogout({ cookie: outra.cookie, token: outra.csrfToken }));
    liberar();
    const resposta = await callback;

    expect(logout.status).toBe(204);
    expect(resposta.status).toBe(303);
    expect(ambiente.servico.obterSessao(valorDoCookie(resposta, NOME_COOKIE_SESSAO) ?? "")).toBeDefined();
  });
});
