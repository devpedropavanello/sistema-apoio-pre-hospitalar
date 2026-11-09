import { describe, expect, it } from "vitest";

import {
  COOKIE_SESSAO,
  COOKIE_TRANSACAO,
  expirarCookie,
  lerCookie,
  serializarCookie,
} from "../src/lib/autenticacao/cookies";

function requisicao(cookie?: string): Request {
  return new Request("https://painel.exemplo.test/", { headers: cookie ? { cookie } : {} });
}

describe("cookies do BFF profissional", () => {
  it("usa os nomes com prefixo __Host- aprovados", () => {
    expect(COOKIE_TRANSACAO).toBe("__Host-aph-transacao");
    expect(COOKIE_SESSAO).toBe("__Host-aph-sessao");
  });

  it("serializa com HttpOnly, Secure, SameSite=Lax, Path=/ e sem Domain", () => {
    const linha = serializarCookie(COOKIE_SESSAO, "valor", 3600);

    expect(linha).toBe("__Host-aph-sessao=valor; Max-Age=3600; Path=/; HttpOnly; Secure; SameSite=Lax");
    expect(linha.toLowerCase()).not.toContain("domain");
  });

  it("expira o cookie com os mesmos atributos", () => {
    expect(expirarCookie(COOKIE_TRANSACAO)).toBe(
      "__Host-aph-transacao=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Lax",
    );
  });

  it("lê o valor do cookie pelo nome exato", () => {
    expect(lerCookie(requisicao("outro=1; __Host-aph-sessao=abc; x=y"), COOKIE_SESSAO)).toBe("abc");
  });

  it("não confunde nomes que apenas contêm o nome procurado", () => {
    expect(lerCookie(requisicao("x__Host-aph-sessao=abc; __Host-aph-sessao-extra=def"), COOKIE_SESSAO)).toBeUndefined();
  });

  it("retorna undefined sem cabeçalho, sem cookie ou com valor vazio", () => {
    expect(lerCookie(requisicao(), COOKIE_SESSAO)).toBeUndefined();
    expect(lerCookie(requisicao("outro=1"), COOKIE_SESSAO)).toBeUndefined();
    expect(lerCookie(requisicao("__Host-aph-sessao="), COOKIE_SESSAO)).toBeUndefined();
  });

  it("retorna undefined quando o cookie aparece mais de uma vez", () => {
    expect(lerCookie(requisicao("__Host-aph-sessao=a; __Host-aph-sessao=b"), COOKIE_SESSAO)).toBeUndefined();
  });
});
