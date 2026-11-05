import { inspect } from "node:util";

import { afterEach, describe, expect, it, vi } from "vitest";

import { CapacidadeEsgotadaError } from "../src/lib/autenticacao/armazenamento";
import { validarRequisicaoCsrf } from "../src/lib/autenticacao/csrf";
import { criarServicoSessoes, obterServicoSessoes } from "../src/lib/autenticacao/sessao";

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

    const { identificador, csrfToken } = servico.criarSessao(DADOS_SESSAO);

    expect(identificador).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(csrfToken).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(identificador).not.toBe(csrfToken);
    expect(servico.obterSessao(identificador)).toEqual({ ...DADOS_SESSAO, csrfToken });
  });

  it("não localiza sessões desconhecidas ou malformadas", () => {
    const { servico } = servicoComRelogio();
    servico.criarSessao(DADOS_SESSAO);

    expect(servico.obterSessao("desconhecida")).toBeUndefined();
    expect(servico.obterSessao("A".repeat(43))).toBeUndefined();
  });

  it("expira após 15 minutos de inatividade e renova a cada acesso", () => {
    const { servico, avancar } = servicoComRelogio();
    const { identificador } = servico.criarSessao(DADOS_SESSAO);

    avancar(14 * MINUTO);
    expect(servico.obterSessao(identificador)).toBeDefined();
    avancar(14 * MINUTO);
    expect(servico.obterSessao(identificador)).toBeDefined();

    avancar(15 * MINUTO);
    expect(servico.obterSessao(identificador)).toBeUndefined();
  });

  it("expira em 60 minutos mesmo com atividade contínua", () => {
    const { servico, avancar } = servicoComRelogio();
    const { identificador } = servico.criarSessao(DADOS_SESSAO);

    for (let i = 0; i < 5; i++) {
      avancar(10 * MINUTO);
      expect(servico.obterSessao(identificador)).toBeDefined();
    }
    avancar(10 * MINUTO);

    expect(servico.obterSessao(identificador)).toBeUndefined();
  });

  it("invalida explicitamente e nunca restaura a sessão invalidada", () => {
    const { servico } = servicoComRelogio();
    const { identificador } = servico.criarSessao(DADOS_SESSAO);

    expect(servico.invalidarSessao(identificador)).toBe(true);
    expect(servico.obterSessao(identificador)).toBeUndefined();

    servico.criarSessao(DADOS_SESSAO);
    expect(servico.obterSessao(identificador)).toBeUndefined();
    expect(servico.invalidarSessao(identificador)).toBe(false);
  });

  it("limita o número de sessões simultâneas a 100", () => {
    const { servico } = servicoComRelogio();
    for (let i = 0; i < 100; i++) {
      servico.criarSessao(DADOS_SESSAO);
    }

    expect(() => servico.criarSessao(DADOS_SESSAO)).toThrow(CapacidadeEsgotadaError);
  });

  it("libera capacidade quando sessões expiram", () => {
    const { servico, avancar } = servicoComRelogio();
    for (let i = 0; i < 100; i++) {
      servico.criarSessao(DADOS_SESSAO);
    }

    avancar(15 * MINUTO);

    expect(() => servico.criarSessao(DADOS_SESSAO)).not.toThrow();
  });

  it("devolve registros imutáveis para impedir alteração acidental do armazenamento", () => {
    const { servico } = servicoComRelogio();
    const { identificador } = servico.criarSessao(DADOS_SESSAO);
    const sessao = servico.obterSessao(identificador);

    expect(() => {
      (sessao as { assunto: string }).assunto = "outro";
    }).toThrow(TypeError);
    expect(servico.obterSessao(identificador)?.assunto).toBe(DADOS_SESSAO.assunto);
  });
});

describe("transações de autorização", () => {
  it("consome a transação uma única vez devolvendo os dados e o token CSRF vinculado", () => {
    const { servico } = servicoComRelogio();
    const { identificador, csrfToken } = servico.iniciarTransacao(DADOS_TRANSACAO);

    expect(servico.consumirTransacao(identificador)).toEqual({ ...DADOS_TRANSACAO, csrfToken });
    expect(servico.consumirTransacao(identificador)).toBeUndefined();
  });

  it("expira após 5 minutos", () => {
    const { servico, avancar } = servicoComRelogio();
    const { identificador } = servico.iniciarTransacao(DADOS_TRANSACAO);

    avancar(5 * MINUTO);

    expect(servico.consumirTransacao(identificador)).toBeUndefined();
  });

  it("entrega a transação a apenas um dos consumidores concorrentes", async () => {
    const { servico } = servicoComRelogio();
    const { identificador } = servico.iniciarTransacao(DADOS_TRANSACAO);

    const resultados = await Promise.all(
      Array.from({ length: 20 }, () => Promise.resolve().then(() => servico.consumirTransacao(identificador))),
    );

    expect(resultados.filter((resultado) => resultado !== undefined)).toHaveLength(1);
  });

  it("limita as transações pendentes a 100 sem interferir nas sessões", () => {
    const { servico } = servicoComRelogio();
    for (let i = 0; i < 100; i++) {
      servico.iniciarTransacao(DADOS_TRANSACAO);
    }

    expect(() => servico.iniciarTransacao(DADOS_TRANSACAO)).toThrow(CapacidadeEsgotadaError);
    expect(() => servico.criarSessao(DADOS_SESSAO)).not.toThrow();
  });

  it("não aceita um identificador de sessão como identificador de transação e vice-versa", () => {
    const { servico } = servicoComRelogio();
    const sessao = servico.criarSessao(DADOS_SESSAO);
    const transacao = servico.iniciarTransacao(DADOS_TRANSACAO);

    expect(servico.consumirTransacao(sessao.identificador)).toBeUndefined();
    expect(servico.obterSessao(transacao.identificador)).toBeUndefined();
  });
});

describe("vinculação do CSRF ao contexto", () => {
  it("aceita o token da própria sessão e rejeita o token de outra sessão", () => {
    const { servico } = servicoComRelogio();
    const a = servico.criarSessao(DADOS_SESSAO);
    const b = servico.criarSessao(DADOS_SESSAO);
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
    const { identificador, csrfToken } = servico.criarSessao(DADOS_SESSAO);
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
    const sessao = servico.criarSessao(DADOS_SESSAO);
    const transacao = servico.iniciarTransacao(DADOS_TRANSACAO);
    const sensiveis = [
      DADOS_SESSAO.accessToken,
      DADOS_SESSAO.refreshToken,
      DADOS_SESSAO.idToken,
      DADOS_TRANSACAO.codeVerifier,
      sessao.identificador,
      sessao.csrfToken,
      transacao.identificador,
      transacao.csrfToken,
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
      servico.criarSessao(DADOS_SESSAO);
    }

    let erro: Error | undefined;
    try {
      servico.criarSessao(DADOS_SESSAO);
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

    const sessao = servico.criarSessao(DADOS_SESSAO);
    servico.obterSessao(sessao.identificador);
    servico.invalidarSessao(sessao.identificador);
    servico.consumirTransacao(servico.iniciarTransacao(DADOS_TRANSACAO).identificador);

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
    const { identificador } = primeira.criarSessao(DADOS_SESSAO);

    vi.resetModules();
    const recarregado = await import("../src/lib/autenticacao/sessao");

    expect(recarregado.obterServicoSessoes()).toBe(primeira);
    expect(recarregado.obterServicoSessoes().obterSessao(identificador)?.assunto).toBe(DADOS_SESSAO.assunto);
  });
});
