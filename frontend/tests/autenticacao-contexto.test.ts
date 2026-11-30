import { describe, expect, it } from "vitest";

import { CapacidadeEsgotadaError } from "../src/lib/autenticacao/armazenamento";
import {
  CAPACIDADE_CONTEXTOS,
  DURACAO_TRANSACAO_MS,
  criarServicoSessoes,
} from "../src/lib/autenticacao/sessao";
import { criarSessaoDeTeste, iniciarTransacaoDeTeste } from "./helpers/sessao-de-teste";
import { MARCADOR_PADRAO } from "./helpers/ambiente-autenticacao";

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

    const { identificador, csrfToken } = servico.iniciarContexto(MARCADOR_PADRAO);

    expect(identificador).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(csrfToken).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(identificador).not.toBe(csrfToken);
    const contexto = servico.obterContexto(identificador, MARCADOR_PADRAO);
    expect(contexto).toEqual({ csrfToken, perfil: expect.any(String), geracaoBase: expect.any(Number) });
    expect(contexto?.perfil).not.toBe(MARCADOR_PADRAO);
  });

  it("consome o contexto uma única vez no aceite do login", () => {
    const { servico } = servicoComRelogio();
    const { identificador } = servico.iniciarContexto(MARCADOR_PADRAO);
    const contexto = servico.obterContexto(identificador, MARCADOR_PADRAO);
    const entrada = {
      identificadorContexto: identificador,
      contexto: contexto!,
      marcador: MARCADOR_PADRAO,
      identificadorSessao: undefined,
      dados: { state: "s", nonce: "n", codeVerifier: "v", iniciadaEm: 0 },
    };

    expect(servico.aceitarLogin(entrada).tipo).toBe("aceito");
    expect(servico.aceitarLogin(entrada)).toEqual({ tipo: "contexto-invalido" });
    expect(servico.obterContexto(identificador, MARCADOR_PADRAO)).toBeUndefined();
  });

  it("logout da sessão vigente do perfil invalida os contextos desse perfil", () => {
    const { servico } = servicoComRelogio();
    const sessao = criarSessaoDeTeste(servico, { assunto: "a", nivelAutenticacao: 2, accessToken: "t" }, MARCADOR_PADRAO);
    const { identificador } = servico.iniciarContexto(MARCADOR_PADRAO);
    const registro = servico.obterSessao(sessao.identificador);

    expect(servico.encerrarSessao(sessao.identificador, registro!)).toBe(true);
    expect(servico.obterContexto(identificador, MARCADOR_PADRAO)).toBeUndefined();
  });

  it("expira após a duração da transação, sem renovação por consulta", () => {
    const { servico, avancar } = servicoComRelogio();
    const { identificador } = servico.iniciarContexto(MARCADOR_PADRAO);

    avancar(DURACAO_TRANSACAO_MS - 1);
    expect(servico.obterContexto(identificador, MARCADOR_PADRAO)).toBeDefined();
    avancar(1);

    expect(servico.obterContexto(identificador, MARCADOR_PADRAO)).toBeUndefined();
  });

  it("limita a capacidade e a libera com a expiração", () => {
    const { servico, avancar } = servicoComRelogio();
    for (let i = 0; i < CAPACIDADE_CONTEXTOS; i += 1) {
      servico.iniciarContexto(MARCADOR_PADRAO);
    }

    expect(() => servico.iniciarContexto(MARCADOR_PADRAO)).toThrow(CapacidadeEsgotadaError);
    avancar(DURACAO_TRANSACAO_MS);
    expect(() => servico.iniciarContexto(MARCADOR_PADRAO)).not.toThrow();
  });

  it("não se confunde com transações nem sessões", () => {
    const { servico } = servicoComRelogio();
    const contexto = servico.iniciarContexto(MARCADOR_PADRAO);
    const transacao = iniciarTransacaoDeTeste(servico);
    const sessao = criarSessaoDeTeste(servico, { assunto: "a", nivelAutenticacao: 2, accessToken: "t" });

    expect(servico.reivindicarTransacao(contexto.identificador, MARCADOR_PADRAO)).toBeUndefined();
    expect(servico.obterSessao(contexto.identificador)).toBeUndefined();
    expect(servico.obterContexto(transacao.identificador, MARCADOR_PADRAO)).toBeUndefined();
    expect(servico.obterContexto(sessao.identificador, MARCADOR_PADRAO)).toBeUndefined();
    expect(servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)).toBeDefined();
  });
});
