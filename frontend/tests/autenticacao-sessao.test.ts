import { inspect } from "node:util";

import { afterEach, describe, expect, it, vi } from "vitest";

import { CapacidadeEsgotadaError } from "../src/lib/autenticacao/armazenamento";
import { validarRequisicaoCsrf } from "../src/lib/autenticacao/csrf";
import {
  avaliarPrazoAccessToken,
  criarServicoSessoes,
  obterServicoSessoes,
  prazoInformado,
} from "../src/lib/autenticacao/sessao";
import { criarSessaoDeTeste, iniciarTransacaoDeTeste, marcadorDeTeste } from "./helpers/sessao-de-teste";

const MINUTO = 60_000;
const ORIGEM = "https://painel.exemplo.test";
const CHAVE_GLOBAL = Symbol.for("prehospitalar.autenticacao.servico-sessoes");

const DADOS_SESSAO = {
  assunto: "usuario-ficticio",
  nivelAutenticacao: 2,
  accessToken: "access-token-ficticio-confidencial",
  refreshToken: "refresh-token-ficticio-confidencial",
  idToken: "id-token-ficticio-confidencial",
};

const DADOS_TRANSACAO = {
  state: "state-ficticio",
  nonce: "nonce-ficticio",
  codeVerifier: "code-verifier-ficticio-confidencial",
  iniciadaEm: 0,
};

function servicoComRelogio() {
  let agora = 5_000_000;
  const servico = criarServicoSessoes({ relogio: () => agora });
  return {
    servico,
    avancar: (ms: number) => {
      agora += ms;
    },
  };
}

function requisicao(origem: string): Request {
  return new Request(`${ORIGEM}/api/auth/logout`, { method: "POST", headers: { Origin: origem } });
}

afterEach(() => {
  delete (globalThis as Record<symbol, unknown>)[CHAVE_GLOBAL];
  vi.resetModules();
});

describe("sessões profissionais", () => {
  it("cria sessão com identificador opaco e token CSRF vinculado, sem expor credenciais no identificador", () => {
    const { servico } = servicoComRelogio();

    const { identificador, csrfToken } = criarSessaoDeTeste(servico, DADOS_SESSAO);

    expect(identificador).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(csrfToken).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(identificador).not.toBe(csrfToken);
    expect(servico.obterSessao(identificador)).toEqual({
      ...DADOS_SESSAO,
      csrfToken,
      perfil: expect.any(String),
      geracao: expect.any(Number),
    });
  });

  it("não localiza sessões desconhecidas ou malformadas", () => {
    const { servico } = servicoComRelogio();
    criarSessaoDeTeste(servico, DADOS_SESSAO);

    expect(servico.obterSessao("desconhecida")).toBeUndefined();
    expect(servico.obterSessao("A".repeat(43))).toBeUndefined();
  });

  it("expira após 15 minutos de inatividade e renova a cada acesso", () => {
    const { servico, avancar } = servicoComRelogio();
    const { identificador } = criarSessaoDeTeste(servico, DADOS_SESSAO);

    avancar(14 * MINUTO);
    expect(servico.obterSessao(identificador)).toBeDefined();
    avancar(14 * MINUTO);
    expect(servico.obterSessao(identificador)).toBeDefined();

    avancar(15 * MINUTO);
    expect(servico.obterSessao(identificador)).toBeUndefined();
  });

  it("expira em 60 minutos mesmo com atividade contínua", () => {
    const { servico, avancar } = servicoComRelogio();
    const { identificador } = criarSessaoDeTeste(servico, DADOS_SESSAO);

    for (let i = 0; i < 5; i++) {
      avancar(10 * MINUTO);
      expect(servico.obterSessao(identificador)).toBeDefined();
    }
    avancar(10 * MINUTO);

    expect(servico.obterSessao(identificador)).toBeUndefined();
  });

  it("invalida explicitamente e nunca restaura a sessão invalidada", () => {
    const { servico } = servicoComRelogio();
    const { identificador } = criarSessaoDeTeste(servico, DADOS_SESSAO);

    expect(servico.invalidarSessao(identificador)).toBe(true);
    expect(servico.obterSessao(identificador)).toBeUndefined();

    criarSessaoDeTeste(servico, DADOS_SESSAO);
    expect(servico.obterSessao(identificador)).toBeUndefined();
    expect(servico.invalidarSessao(identificador)).toBe(false);
  });

  it("limita o número de sessões simultâneas a 100", () => {
    const { servico } = servicoComRelogio();
    for (let i = 0; i < 100; i++) {
      criarSessaoDeTeste(servico, DADOS_SESSAO);
    }

    expect(() => criarSessaoDeTeste(servico, DADOS_SESSAO)).toThrow(CapacidadeEsgotadaError);
  });

  it("libera capacidade quando sessões expiram", () => {
    const { servico, avancar } = servicoComRelogio();
    for (let i = 0; i < 100; i++) {
      criarSessaoDeTeste(servico, DADOS_SESSAO);
    }

    avancar(15 * MINUTO);

    expect(() => criarSessaoDeTeste(servico, DADOS_SESSAO)).not.toThrow();
  });

  it("devolve registros imutáveis para impedir alteração acidental do armazenamento", () => {
    const { servico } = servicoComRelogio();
    const { identificador } = criarSessaoDeTeste(servico, DADOS_SESSAO);
    const sessao = servico.obterSessao(identificador);

    expect(() => {
      (sessao as { assunto: string }).assunto = "outro";
    }).toThrow(TypeError);
    expect(servico.obterSessao(identificador)?.assunto).toBe(DADOS_SESSAO.assunto);
  });
});

describe("atualização de credenciais da sessão", () => {
  const NOVAS = {
    accessToken: "access-token-renovado-confidencial",
    accessTokenExpiraEm: 9_000_000,
    refreshToken: "refresh-token-rotacionado-confidencial",
    refreshTokenExpiraEm: 9_500_000,
  };

  it("substitui o conjunto de credenciais preservando identidade, nível e CSRF", () => {
    const { servico } = servicoComRelogio();
    const { identificador, csrfToken } = criarSessaoDeTeste(servico, { ...DADOS_SESSAO, accessTokenExpiraEm: 5_100_000 });
    const atual = servico.obterSessao(identificador);
    if (atual === undefined) throw new Error("sessão ausente");

    const atualizada = servico.atualizarCredenciais(identificador, atual, NOVAS);

    expect(atualizada).toEqual({
      assunto: DADOS_SESSAO.assunto,
      nivelAutenticacao: 2,
      idToken: DADOS_SESSAO.idToken,
      csrfToken,
      perfil: atual?.perfil,
      geracao: atual?.geracao,
      ...NOVAS,
    });
    expect(servico.obterSessao(identificador)).toBe(atualizada);
    expect(Object.isFrozen(atualizada)).toBe(true);
  });

  it("remove metadados temporais não informados em vez de herdar valores antigos", () => {
    const { servico } = servicoComRelogio();
    const { identificador } = criarSessaoDeTeste(servico, {
      ...DADOS_SESSAO,
      accessTokenExpiraEm: 5_100_000,
      refreshTokenExpiraEm: 5_200_000,
    });
    const atual = servico.obterSessao(identificador);
    if (atual === undefined) throw new Error("sessão ausente");

    const atualizada = servico.atualizarCredenciais(identificador, atual, { accessToken: "novo" });

    expect(atualizada).not.toHaveProperty("accessTokenExpiraEm");
    expect(atualizada).not.toHaveProperty("refreshToken");
    expect(atualizada).not.toHaveProperty("refreshTokenExpiraEm");
  });

  it("recusa atualização baseada em versão desatualizada da sessão", () => {
    const { servico } = servicoComRelogio();
    const { identificador } = criarSessaoDeTeste(servico, DADOS_SESSAO);
    const antiga = servico.obterSessao(identificador);
    if (antiga === undefined) throw new Error("sessão ausente");
    const vigente = servico.atualizarCredenciais(identificador, antiga, NOVAS);

    expect(servico.atualizarCredenciais(identificador, antiga, { accessToken: "tardio" })).toBeUndefined();
    expect(servico.obterSessao(identificador)).toBe(vigente);
  });

  it("não restaura sessão invalidada nem prolonga a inatividade", () => {
    const { servico, avancar } = servicoComRelogio();
    const primeira = criarSessaoDeTeste(servico, DADOS_SESSAO);
    const segunda = criarSessaoDeTeste(servico, DADOS_SESSAO);
    const sessaoPrimeira = servico.obterSessao(primeira.identificador);
    const sessaoSegunda = servico.obterSessao(segunda.identificador);
    if (sessaoPrimeira === undefined || sessaoSegunda === undefined) throw new Error("sessão ausente");
    servico.invalidarSessao(primeira.identificador);

    expect(servico.atualizarCredenciais(primeira.identificador, sessaoPrimeira, NOVAS)).toBeUndefined();
    expect(servico.obterSessao(primeira.identificador)).toBeUndefined();

    avancar(14 * MINUTO);
    expect(servico.atualizarCredenciais(segunda.identificador, sessaoSegunda, NOVAS)).toBeDefined();
    avancar(MINUTO);
    expect(servico.obterSessao(segunda.identificador)).toBeUndefined();
  });

  it("informa a vigência da versão sem renovar a janela de inatividade", () => {
    const { servico, avancar } = servicoComRelogio();
    const { identificador } = criarSessaoDeTeste(servico, DADOS_SESSAO);
    const sessao = servico.obterSessao(identificador);
    if (sessao === undefined) throw new Error("sessão ausente");

    avancar(14 * MINUTO);
    expect(servico.sessaoVigente(identificador, sessao)).toBe(true);
    avancar(MINUTO);
    expect(servico.sessaoVigente(identificador, sessao)).toBe(false);
  });
});

describe("transações de autorização", () => {
  it("consome a transação uma única vez devolvendo os dados e o token CSRF vinculado", () => {
    const { servico } = servicoComRelogio();
    const { identificador, marcador } = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);

    expect(servico.reivindicarTransacao(identificador, marcador)).toEqual({
      ...DADOS_TRANSACAO,
      csrfToken: expect.any(String),
      perfil: expect.any(String),
      geracao: expect.any(Number),
    });
    expect(servico.reivindicarTransacao(identificador, marcador)).toBeUndefined();
  });

  it("expira após 5 minutos", () => {
    const { servico, avancar } = servicoComRelogio();
    const { identificador, marcador } = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);

    avancar(5 * MINUTO);

    expect(servico.reivindicarTransacao(identificador, marcador)).toBeUndefined();
  });

  it("entrega a transação a apenas um dos consumidores concorrentes", async () => {
    const { servico } = servicoComRelogio();
    const { identificador, marcador } = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);

    const resultados = await Promise.all(
      Array.from({ length: 20 }, () => Promise.resolve().then(() => servico.reivindicarTransacao(identificador, marcador))),
    );

    expect(resultados.filter((resultado) => resultado !== undefined)).toHaveLength(1);
  });

  it("limita as transações pendentes a 100 por meio dos perfis, sem impedir a conclusão em perfil existente", () => {
    const { servico } = servicoComRelogio();
    const marcadores = Array.from({ length: 100 }, () => iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO).marcador);

    expect(() => iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO)).toThrow(CapacidadeEsgotadaError);
    expect(() => criarSessaoDeTeste(servico, DADOS_SESSAO, marcadores[0])).not.toThrow();
  });

  it("não aceita um identificador de sessão como identificador de transação e vice-versa", () => {
    const { servico } = servicoComRelogio();
    const sessao = criarSessaoDeTeste(servico, DADOS_SESSAO);
    const transacao = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);

    expect(servico.reivindicarTransacao(sessao.identificador, sessao.marcador)).toBeUndefined();
    expect(servico.obterSessao(transacao.identificador)).toBeUndefined();
  });
});

describe("vinculação do CSRF ao contexto", () => {
  it("aceita o token da própria sessão e rejeita o token de outra sessão", () => {
    const { servico } = servicoComRelogio();
    const a = criarSessaoDeTeste(servico, DADOS_SESSAO);
    const b = criarSessaoDeTeste(servico, DADOS_SESSAO);
    const sessaoA = servico.obterSessao(a.identificador);

    expect(
      validarRequisicaoCsrf(requisicao(ORIGEM), {
        origemEsperada: ORIGEM,
        tokenEsperado: sessaoA?.csrfToken,
        tokenRecebido: a.csrfToken,
      }),
    ).toEqual({ valido: true });
    expect(
      validarRequisicaoCsrf(requisicao(ORIGEM), {
        origemEsperada: ORIGEM,
        tokenEsperado: sessaoA?.csrfToken,
        tokenRecebido: b.csrfToken,
      }),
    ).toEqual({ valido: false, motivo: "TOKEN_INVALIDO" });
  });

  it("não permite reutilizar o token CSRF de uma sessão invalidada", () => {
    const { servico } = servicoComRelogio();
    const { identificador, csrfToken } = criarSessaoDeTeste(servico, DADOS_SESSAO);
    servico.invalidarSessao(identificador);

    expect(
      validarRequisicaoCsrf(requisicao(ORIGEM), {
        origemEsperada: ORIGEM,
        tokenEsperado: servico.obterSessao(identificador)?.csrfToken,
        tokenRecebido: csrfToken,
      }),
    ).toEqual({ valido: false, motivo: "TOKEN_INVALIDO" });
  });
});

describe("ausência de vazamento", () => {
  it("não expõe tokens, segredos ou identificadores ao serializar ou inspecionar o serviço", () => {
    const { servico } = servicoComRelogio();
    const sessao = criarSessaoDeTeste(servico, DADOS_SESSAO);
    const transacao = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO);
    const sensiveis = [
      DADOS_SESSAO.accessToken,
      DADOS_SESSAO.refreshToken,
      DADOS_SESSAO.idToken,
      DADOS_TRANSACAO.codeVerifier,
      sessao.identificador,
      sessao.csrfToken,
      transacao.identificador,
      sessao.marcador,
      transacao.marcador,
    ];

    for (const texto of [JSON.stringify(servico), inspect(servico, { depth: 10, showHidden: true })]) {
      for (const sensivel of sensiveis) {
        expect(texto).not.toContain(sensivel);
      }
    }
  });

  it("não inclui credenciais nem identificadores na mensagem do erro de capacidade", () => {
    const { servico } = servicoComRelogio();
    for (let i = 0; i < 100; i++) {
      criarSessaoDeTeste(servico, DADOS_SESSAO);
    }

    let erro: Error | undefined;
    try {
      criarSessaoDeTeste(servico, DADOS_SESSAO);
    } catch (falha) {
      erro = falha as Error;
    }

    const texto = `${erro?.message}${erro?.stack}`;
    expect(texto).not.toContain(DADOS_SESSAO.accessToken);
    expect(texto).not.toContain(DADOS_SESSAO.refreshToken);
  });

  it("não escreve no console ao operar sessões e transações", () => {
    const espioes = (["log", "info", "warn", "error", "debug"] as const).map((metodo) =>
      vi.spyOn(console, metodo).mockImplementation(() => undefined),
    );
    const { servico } = servicoComRelogio();

    const sessao = criarSessaoDeTeste(servico, DADOS_SESSAO);
    servico.obterSessao(sessao.identificador);
    servico.invalidarSessao(sessao.identificador);
    const transacao = iniciarTransacaoDeTeste(servico, DADOS_TRANSACAO, marcadorDeTeste());
    servico.reivindicarTransacao(transacao.identificador, transacao.marcador);

    for (const espiao of espioes) {
      expect(espiao).not.toHaveBeenCalled();
      espiao.mockRestore();
    }
  });
});

describe("instância compartilhada", () => {
  it("reutiliza a mesma instância no processo", () => {
    expect(obterServicoSessoes()).toBe(obterServicoSessoes());
  });

  it("preserva a instância mesmo quando o módulo é carregado novamente", async () => {
    const primeira = obterServicoSessoes();
    const { identificador } = criarSessaoDeTeste(primeira, DADOS_SESSAO);

    vi.resetModules();
    const recarregado = await import("../src/lib/autenticacao/sessao");

    expect(recarregado.obterServicoSessoes()).toBe(primeira);
    expect(recarregado.obterServicoSessoes().obterSessao(identificador)?.assunto).toBe(DADOS_SESSAO.assunto);
  });
});

describe("prazos informados pelo provedor", () => {
  it("calcula o instante de expiração a partir de segundos positivos", () => {
    expect(prazoInformado(300, 1_000)).toBe(301_000);
    expect(prazoInformado(0.5, 1_000)).toBe(1_500);
  });

  it.each([
    ["zero", 0],
    ["negativo", -1],
    ["NaN", Number.NaN],
    ["infinito", Number.POSITIVE_INFINITY],
    ["textual", "300"],
    ["nulo", null],
    ["ausente", undefined],
    ["com instante calculado não finito", 1e308],
  ])("não informa prazo para segundos %s", (_caso, segundos) => {
    expect(prazoInformado(segundos, 1_000)).toBeUndefined();
  });

  it("não informa prazo quando o relógio não é finito", () => {
    expect(prazoInformado(300, Number.NaN)).toBeUndefined();
  });

  it("distingue access token sem prazo informado de prazo informado como esgotado ou inválido", () => {
    expect(avaliarPrazoAccessToken(undefined, 1_000)).toEqual({ aceito: true });
    expect(avaliarPrazoAccessToken(300, 1_000)).toEqual({ aceito: true, expiraEm: 301_000 });
    for (const invalido of [0, -1, Number.NaN, 1e308, "300", null]) {
      expect(avaliarPrazoAccessToken(invalido, 1_000)).toEqual({ aceito: false });
    }
  });
});
