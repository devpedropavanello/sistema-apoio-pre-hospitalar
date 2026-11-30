import { describe, expect, it } from "vitest";

import { CapacidadeEsgotadaError } from "../src/lib/autenticacao/armazenamento";
import {
  CAPACIDADE_CONTEXTOS,
  DURACAO_TRANSACAO_MS,
  criarServicoSessoes,
} from "../src/lib/autenticacao/sessao";

function servicoComRelogio() {
  let agora = 7_000_000;
  const servico = criarServicoSessoes({ relogio: () => agora });
  return {
    servico,
    avancar: (ms: number) => {
      agora += ms;
    },
  };
}

describe("contextos temporários de CSRF pré-login", () => {
  it("cria contexto com identificador opaco e token CSRF independentes", () => {
    const { servico } = servicoComRelogio();

    const { identificador, csrfToken } = servico.iniciarContexto();

    expect(identificador).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(csrfToken).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(identificador).not.toBe(csrfToken);
    expect(servico.obterContexto(identificador)).toEqual({ csrfToken });
  });

  it("consome o contexto uma única vez", () => {
    const { servico } = servicoComRelogio();
    const { identificador, csrfToken } = servico.iniciarContexto();

    expect(servico.consumirContexto(identificador)).toEqual({ csrfToken });
    expect(servico.consumirContexto(identificador)).toBeUndefined();
    expect(servico.obterContexto(identificador)).toBeUndefined();
  });

  it("invalida contextos explicitamente", () => {
    const { servico } = servicoComRelogio();
    const { identificador } = servico.iniciarContexto();

    expect(servico.invalidarContexto(identificador)).toBe(true);
    expect(servico.invalidarContexto(identificador)).toBe(false);
    expect(servico.obterContexto(identificador)).toBeUndefined();
  });

  it("expira após a duração da transação, sem renovação por consulta", () => {
    const { servico, avancar } = servicoComRelogio();
    const { identificador } = servico.iniciarContexto();

    avancar(DURACAO_TRANSACAO_MS - 1);
    expect(servico.obterContexto(identificador)).toBeDefined();
    avancar(1);

    expect(servico.obterContexto(identificador)).toBeUndefined();
  });

  it("limita a capacidade e a libera com a expiração", () => {
    const { servico, avancar } = servicoComRelogio();
    for (let i = 0; i < CAPACIDADE_CONTEXTOS; i += 1) {
      servico.iniciarContexto();
    }

    expect(() => servico.iniciarContexto()).toThrow(CapacidadeEsgotadaError);
    avancar(DURACAO_TRANSACAO_MS);
    expect(() => servico.iniciarContexto()).not.toThrow();
  });

  it("não se confunde com transações nem sessões", () => {
    const { servico } = servicoComRelogio();
    const contexto = servico.iniciarContexto();
    const transacao = servico.iniciarTransacao({ state: "s", nonce: "n", codeVerifier: "v", iniciadaEm: 0 });
    const sessao = servico.criarSessao({ assunto: "a", nivelAutenticacao: 2, accessToken: "t" });

    expect(servico.reivindicarTransacao(contexto.identificador)).toBeUndefined();
    expect(servico.obterSessao(contexto.identificador)).toBeUndefined();
    expect(servico.obterContexto(transacao.identificador)).toBeUndefined();
    expect(servico.obterContexto(sessao.identificador)).toBeUndefined();
    expect(servico.obterContexto(contexto.identificador)).toBeDefined();
  });
});
