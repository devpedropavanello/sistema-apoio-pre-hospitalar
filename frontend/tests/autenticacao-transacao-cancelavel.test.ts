import { afterEach, describe, expect, it, vi } from "vitest";

import { CAPACIDADE_TRANSACOES, DURACAO_TRANSACAO_MS, criarServicoSessoes } from "../src/lib/autenticacao/sessao";
import {
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  criarAmbiente,
  iniciarLogin,
  requisicaoCallback,
  requisicaoLogout,
  valorDoCookie,
  type AmbienteAutenticacao,
} from "./helpers/ambiente-autenticacao";
import { gerarParRs256, type OpcoesProvedorFalso } from "./helpers/provedor-oidc-falso";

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

function capacidadeLivreDeTransacoes(ambiente: AmbienteAutenticacao): number {
  const criadas: string[] = [];
  try {
    while (true) {
      criadas.push(ambiente.servico.iniciarTransacao(DADOS_TRANSACAO).identificador);
    }
  } catch {
    for (const identificador of criadas) {
      ambiente.servico.cancelarTransacao(identificador);
    }
    return criadas.length;
  }
}

function sessaoParaLogout(ambiente: AmbienteAutenticacao) {
  const criada = ambiente.servico.criarSessao({ assunto: "sessao-do-logout", nivelAutenticacao: 2, accessToken: "a" });
  ambiente.criarSessao.mockClear();
  return { ...criada, cookie: `${NOME_COOKIE_SESSAO}=${criada.identificador}` };
}

async function logoutComTransacao(ambiente: AmbienteAutenticacao, cookieTransacao: string) {
  const sessao = sessaoParaLogout(ambiente);
  const resposta = await ambiente.handlers.logout(
    requisicaoLogout({ cookie: `${sessao.cookie}; ${cookieTransacao}`, token: sessao.csrfToken }),
  );
  expect(resposta.status).toBe(204);
  return resposta;
}

function expectarCallbackSemSessao(ambiente: AmbienteAutenticacao, resposta: Response) {
  expect(resposta.status).toBe(400);
  expect(valorDoCookie(resposta, NOME_COOKIE_SESSAO)).toBeUndefined();
  expect(resposta.headers.getSetCookie().some((linha) => linha.startsWith(`${NOME_COOKIE_TRANSACAO}=;`))).toBe(true);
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
    const { identificador, csrfToken } = servico.iniciarTransacao(DADOS_TRANSACAO);

    const primeira = servico.reivindicarTransacao(identificador);
    const segunda = servico.reivindicarTransacao(identificador);

    expect(primeira).toMatchObject({ ...DADOS_TRANSACAO, csrfToken });
    expect(segunda).toBeUndefined();
  });

  it("mantém a transação reivindicada identificável até a conclusão", () => {
    const { servico } = servicoComRelogio();
    const { identificador } = servico.iniciarTransacao(DADOS_TRANSACAO);
    const reivindicada = servico.reivindicarTransacao(identificador);
    if (reivindicada === undefined) throw new Error("reivindicação ausente");

    expect(servico.transacaoPendente(identificador)).toBe(true);
    expect(servico.reivindicacaoVigente(identificador, reivindicada)).toBe(true);
    expect(servico.concluirTransacao(identificador, reivindicada)).toBe(true);
    expect(servico.transacaoPendente(identificador)).toBe(false);
    expect(servico.concluirTransacao(identificador, reivindicada)).toBe(false);
    expect(servico.reivindicarTransacao(identificador)).toBeUndefined();
  });

  it("cancela transação pendente ou reivindicada e nunca a restaura", () => {
    const { servico } = servicoComRelogio();
    const pendente = servico.iniciarTransacao(DADOS_TRANSACAO);
    const emProcessamento = servico.iniciarTransacao(DADOS_TRANSACAO);
    const reivindicada = servico.reivindicarTransacao(emProcessamento.identificador);
    if (reivindicada === undefined) throw new Error("reivindicação ausente");

    expect(servico.cancelarTransacao(pendente.identificador)).toBe(true);
    expect(servico.cancelarTransacao(emProcessamento.identificador)).toBe(true);
    expect(servico.cancelarTransacao(emProcessamento.identificador)).toBe(false);

    expect(servico.reivindicarTransacao(pendente.identificador)).toBeUndefined();
    expect(servico.reivindicacaoVigente(emProcessamento.identificador, reivindicada)).toBe(false);
    expect(servico.concluirTransacao(emProcessamento.identificador, reivindicada)).toBe(false);
    expect(servico.transacaoPendente(emProcessamento.identificador)).toBe(false);
  });

  it("não prolonga o prazo de cinco minutos ao reivindicar", () => {
    const { servico, avancar } = servicoComRelogio();
    const { identificador } = servico.iniciarTransacao(DADOS_TRANSACAO);
    avancar(4 * MINUTO);
    const reivindicada = servico.reivindicarTransacao(identificador);
    if (reivindicada === undefined) throw new Error("reivindicação ausente");

    avancar(DURACAO_TRANSACAO_MS - 4 * MINUTO - 1);
    expect(servico.reivindicacaoVigente(identificador, reivindicada)).toBe(true);
    avancar(1);

    expect(servico.reivindicacaoVigente(identificador, reivindicada)).toBe(false);
    expect(servico.concluirTransacao(identificador, reivindicada)).toBe(false);
  });

  it("mantém a capacidade limitada contando transações reivindicadas", () => {
    const { servico } = servicoComRelogio();
    const primeira = servico.iniciarTransacao(DADOS_TRANSACAO);
    servico.reivindicarTransacao(primeira.identificador);
    for (let i = 1; i < CAPACIDADE_TRANSACOES; i += 1) {
      servico.iniciarTransacao(DADOS_TRANSACAO);
    }

    expect(() => servico.iniciarTransacao(DADOS_TRANSACAO)).toThrow();
    servico.cancelarTransacao(primeira.identificador);
    expect(() => servico.iniciarTransacao(DADOS_TRANSACAO)).not.toThrow();
  });

  it("não aceita reivindicação de outra transação para concluir", () => {
    const { servico } = servicoComRelogio();
    const primeira = servico.iniciarTransacao(DADOS_TRANSACAO);
    const segunda = servico.iniciarTransacao(DADOS_TRANSACAO);
    const reivindicadaPrimeira = servico.reivindicarTransacao(primeira.identificador);
    servico.reivindicarTransacao(segunda.identificador);
    if (reivindicadaPrimeira === undefined) throw new Error("reivindicação ausente");

    expect(servico.concluirTransacao(segunda.identificador, reivindicadaPrimeira)).toBe(false);
    expect(servico.transacaoPendente(segunda.identificador)).toBe(true);
  });

  it("não aceita identificadores de sessão ou contexto como transação", () => {
    const { servico } = servicoComRelogio();
    const sessao = servico.criarSessao({ assunto: "s", nivelAutenticacao: 2, accessToken: "a" });
    const contexto = servico.iniciarContexto();

    expect(servico.reivindicarTransacao(sessao.identificador)).toBeUndefined();
    expect(servico.reivindicarTransacao(contexto.identificador)).toBeUndefined();
    expect(servico.cancelarTransacao(sessao.identificador)).toBe(false);
    expect(servico.obterSessao(sessao.identificador)).toBeDefined();
    expect(servico.obterContexto(contexto.identificador)).toBeDefined();
  });
});

describe("callback — corridas com cancelamento da transação", () => {
  it("rejeita callback de transação cancelada antes da chegada", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    await logoutComTransacao(ambiente, login.cookie);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expectarCallbackSemSessao(ambiente, resposta);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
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

    await logoutComTransacao(ambiente, login.cookie);
    descoberta.liberar();

    expectarCallbackSemSessao(ambiente, await callback);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
  });

  it("não publica sessão quando cancelada durante a troca do código", async () => {
    const { ambiente, login, callback, liberar } = await cenarioRetido((reter) => ({ retencaoToken: reter }));

    await logoutComTransacao(ambiente, login.cookie);
    liberar();

    expectarCallbackSemSessao(ambiente, await callback);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
    expect(ambiente.servico.transacaoPendente(login.identificador)).toBe(false);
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
    await logoutComTransacao(ambiente, login.cookie);
    controle.liberar();

    expectarCallbackSemSessao(ambiente, await callback);
  });

  it("não publica sessão quando o cancelamento ocorre após o retorno do provedor e antes da publicação", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    const concluirOriginal = ambiente.servico.concluirTransacao.bind(ambiente.servico);
    let cancelamentoAntesDaPublicacao = false;
    vi.spyOn(ambiente.servico, "concluirTransacao").mockImplementation((identificador, reivindicada) => {
      if (!cancelamentoAntesDaPublicacao) {
        cancelamentoAntesDaPublicacao = true;
        expect(ambiente.provedor.requisicoesToken).toHaveLength(1);
        ambiente.servico.cancelarTransacao(identificador);
      }
      return concluirOriginal(identificador, reivindicada);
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
    const livresAntes = capacidadeLivreDeTransacoes(ambiente);

    const primeiro = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
    const replay = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(primeiro.status).toBe(303);
    expect(valorDoCookie(primeiro, NOME_COOKIE_SESSAO)).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(replay.status).toBe(400);
    expect(ambiente.servico.transacaoPendente(login.identificador)).toBe(false);
    expect(capacidadeLivreDeTransacoes(ambiente)).toBe(livresAntes + 1);
  });

  it("libera o registro quando o callback falha após a reivindicação", async () => {
    const ambiente = criarAmbiente({ respostaToken: () => new Response("erro interno", { status: 500 }) });
    const login = await iniciarLogin(ambiente);
    const livresAntes = capacidadeLivreDeTransacoes(ambiente);

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(resposta.status).toBe(503);
    expect(ambiente.servico.transacaoPendente(login.identificador)).toBe(false);
    expect(capacidadeLivreDeTransacoes(ambiente)).toBe(livresAntes + 1);
  });

  it("libera o registro quando o callback lança erro inesperado após a reivindicação", async () => {
    const ambiente = criarAmbiente();
    const login = await iniciarLogin(ambiente);
    vi.spyOn(ambiente.servico, "criarSessao").mockImplementation(() => {
      throw new Error("falha inesperada");
    });

    const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect(resposta.status).toBe(500);
    expect(ambiente.servico.transacaoPendente(login.identificador)).toBe(false);
  });

  it("rejeita callback cuja transação expira durante o processamento", async () => {
    const { ambiente, login, callback, liberar } = await cenarioRetido((reter) => ({ retencaoToken: reter }));

    ambiente.avancar(DURACAO_TRANSACAO_MS);
    liberar();

    expectarCallbackSemSessao(ambiente, await callback);
    expect(ambiente.servico.transacaoPendente(login.identificador)).toBe(false);
  });

  it.each([
    ["state incorreto", { state: "state-divergente" }, {}],
    ["nonce incorreto", {}, { nonceEmitido: () => "nonce-de-outra-transacao" }],
  ])("consome a transação e libera o registro com %s", async (_caso, callbackExtra, opcoesProvedor) => {
    const ambiente = criarAmbiente(opcoesProvedor);
    const login = await iniciarLogin(ambiente);
    const livresAntes = capacidadeLivreDeTransacoes(ambiente);

    const resposta = await ambiente.handlers.callback(
      requisicaoCallback({ cookie: login.cookie, state: login.state, ...callbackExtra }),
    );
    const repeticao = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));

    expect([400, 401]).toContain(resposta.status);
    expect(repeticao.status).toBe(400);
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
    expect(capacidadeLivreDeTransacoes(ambiente)).toBe(livresAntes + 1);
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
