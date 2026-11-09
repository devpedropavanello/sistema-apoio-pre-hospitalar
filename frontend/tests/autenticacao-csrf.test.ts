import { describe, expect, it } from "vitest";

import { compararTokensCsrf, gerarTokenCsrf, validarRequisicaoCsrf } from "../src/lib/autenticacao/csrf";

const ORIGEM = "https://painel.exemplo.test";

function requisicao(origem: string | null | undefined): Request {
  const headers = new Headers();
  if (origem !== undefined && origem !== null) {
    headers.set("Origin", origem);
  }
  return new Request(`${ORIGEM}/api/auth/logout`, { method: "POST", headers });
}

describe("geração de tokens CSRF", () => {
  it("produz tokens aleatórios de 256 bits em base64url", () => {
    const token = gerarTokenCsrf();

    expect(token).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(new Set(Array.from({ length: 1000 }, () => gerarTokenCsrf())).size).toBe(1000);
  });
});

describe("comparação de tokens CSRF", () => {
  it("aceita somente tokens idênticos", () => {
    const token = gerarTokenCsrf();

    expect(compararTokensCsrf(token, token)).toBe(true);
    expect(compararTokensCsrf(token, gerarTokenCsrf())).toBe(false);
  });

  it.each([
    ["ausente", undefined],
    ["nulo", null],
    ["vazio", ""],
    ["de comprimento diferente", "curto"],
    ["com sufixo", "x"],
  ])("rejeita token recebido %s", (_descricao, recebido) => {
    expect(compararTokensCsrf(gerarTokenCsrf(), recebido as string | undefined | null)).toBe(false);
  });

  it("rejeita quando o token esperado está ausente ou vazio", () => {
    expect(compararTokensCsrf(undefined, "qualquer")).toBe(false);
    expect(compararTokensCsrf("", "")).toBe(false);
  });
});

describe("validação de requisição CSRF", () => {
  it("aceita origem exata e token correspondente", () => {
    const token = gerarTokenCsrf();

    expect(
      validarRequisicaoCsrf(requisicao(ORIGEM), { origemEsperada: ORIGEM, tokenEsperado: token, tokenRecebido: token }),
    ).toEqual({ valido: true });
  });

  it("rejeita origem ausente sem recorrer ao Referer", () => {
    const token = gerarTokenCsrf();
    const semOrigem = new Request(`${ORIGEM}/api/auth/logout`, {
      method: "POST",
      headers: { Referer: `${ORIGEM}/pagina` },
    });

    expect(validarRequisicaoCsrf(semOrigem, { origemEsperada: ORIGEM, tokenEsperado: token, tokenRecebido: token })).toEqual({
      valido: false,
      motivo: "ORIGEM_AUSENTE",
    });
  });

  it.each([
    ["outro domínio", "https://atacante.test"],
    ["subdomínio", "https://api.painel.exemplo.test"],
    ["sufixo enganoso", "https://painel.exemplo.test.atacante.test"],
    ["esquema HTTP", "http://painel.exemplo.test"],
    ["porta diferente", "https://painel.exemplo.test:8443"],
    ["com barra final", `${ORIGEM}/`],
    ["com caixa diferente", "https://PAINEL.exemplo.test"],
    ["literal null", "null"],
    ["vazia", ""],
  ])("rejeita origem divergente: %s", (_descricao, origem) => {
    const token = gerarTokenCsrf();
    const requisicaoDivergente = new Request(`${ORIGEM}/api/auth/logout`, {
      method: "POST",
      headers: { Origin: origem },
    });

    const resultado = validarRequisicaoCsrf(requisicaoDivergente, {
      origemEsperada: ORIGEM,
      tokenEsperado: token,
      tokenRecebido: token,
    });

    expect(resultado.valido).toBe(false);
  });

  it("rejeita origem divergente mesmo com token correto", () => {
    const token = gerarTokenCsrf();

    expect(
      validarRequisicaoCsrf(requisicao("https://atacante.test"), {
        origemEsperada: ORIGEM,
        tokenEsperado: token,
        tokenRecebido: token,
      }),
    ).toEqual({ valido: false, motivo: "ORIGEM_DIVERGENTE" });
  });

  it("rejeita token ausente", () => {
    expect(
      validarRequisicaoCsrf(requisicao(ORIGEM), {
        origemEsperada: ORIGEM,
        tokenEsperado: gerarTokenCsrf(),
        tokenRecebido: null,
      }),
    ).toEqual({ valido: false, motivo: "TOKEN_AUSENTE" });
  });

  it("rejeita token incorreto, inclusive um token válido de outro contexto", () => {
    const tokenDoContextoA = gerarTokenCsrf();
    const tokenDoContextoB = gerarTokenCsrf();

    expect(
      validarRequisicaoCsrf(requisicao(ORIGEM), {
        origemEsperada: ORIGEM,
        tokenEsperado: tokenDoContextoA,
        tokenRecebido: tokenDoContextoB,
      }),
    ).toEqual({ valido: false, motivo: "TOKEN_INVALIDO" });
  });

  it("rejeita quando não há token esperado vinculado ao contexto", () => {
    expect(
      validarRequisicaoCsrf(requisicao(ORIGEM), {
        origemEsperada: ORIGEM,
        tokenEsperado: undefined,
        tokenRecebido: "qualquer-coisa",
      }),
    ).toEqual({ valido: false, motivo: "TOKEN_INVALIDO" });
  });

  it("rejeita a origem esperada vazia", () => {
    const token = gerarTokenCsrf();

    expect(
      validarRequisicaoCsrf(requisicao(""), { origemEsperada: "", tokenEsperado: token, tokenRecebido: token }).valido,
    ).toBe(false);
  });

  it("não inclui tokens nem origens no resultado de falha", () => {
    const esperado = gerarTokenCsrf();
    const recebido = gerarTokenCsrf();

    const resultado = validarRequisicaoCsrf(requisicao(ORIGEM), {
      origemEsperada: ORIGEM,
      tokenEsperado: esperado,
      tokenRecebido: recebido,
    });

    const serializado = JSON.stringify(resultado);
    expect(serializado).not.toContain(esperado);
    expect(serializado).not.toContain(recebido);
  });
});
