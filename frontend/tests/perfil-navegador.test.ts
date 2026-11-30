import { describe, expect, it, vi } from "vitest";

import {
  NOME_COOKIE_PERFIL,
  garantirMarcadorPerfil,
  type AmbienteMarcadorPerfil,
  type GerenciadorLocks,
} from "../src/features/profissional/perfil-navegador";

const FORMATO = /^[A-Za-z0-9_-]{43}$/;

function locksSerializados(): GerenciadorLocks & { nomes: string[]; modos: string[] } {
  let fila: Promise<unknown> = Promise.resolve();
  const nomes: string[] = [];
  const modos: string[] = [];
  return {
    nomes,
    modos,
    request: (nome, opcoes, chamada) => {
      nomes.push(nome);
      modos.push(opcoes.mode);
      const execucao = fila.then(async () => {
        await Promise.resolve();
        return chamada();
      });
      fila = execucao.catch(() => undefined);
      return execucao;
    },
  };
}

function navegador(opcoes: Partial<AmbienteMarcadorPerfil> & { cookies?: string[]; gravavel?: boolean } = {}) {
  const cookies = [...(opcoes.cookies ?? [])];
  const escritas: string[] = [];
  const ambiente: AmbienteMarcadorPerfil = {
    locks: "locks" in opcoes ? opcoes.locks : locksSerializados(),
    lerCookies: () => cookies.join("; "),
    escreverCookie: (linha) => {
      escritas.push(linha);
      if (opcoes.gravavel === false) {
        return;
      }
      const par = linha.split(";")[0] ?? "";
      const nome = par.slice(0, par.indexOf("="));
      const indice = cookies.findIndex((cookie) => cookie.startsWith(`${nome}=`));
      if (indice >= 0) {
        cookies[indice] = par;
      } else {
        cookies.push(par);
      }
    },
    aleatorio: opcoes.aleatorio ?? ((bytes) => crypto.getRandomValues(bytes)),
    documentoSeguroDePrimeiroNivel: opcoes.documentoSeguroDePrimeiroNivel ?? (() => true),
  };
  return { ambiente, cookies, escritas };
}

function marcadores(cookies: string[]): string[] {
  return cookies.filter((cookie) => cookie.startsWith(`${NOME_COOKIE_PERFIL}=`)).map((cookie) => cookie.split("=")[1] ?? "");
}

describe("marcador de perfil de navegador", () => {
  it("cria um marcador aleatório de 32 bytes, legível por script, com Secure, SameSite=Lax, Path=/, sem Domain e de sessão", async () => {
    const { ambiente, cookies, escritas } = navegador();

    expect(await garantirMarcadorPerfil(ambiente)).toEqual({ tipo: "preparado" });

    expect(marcadores(cookies)).toHaveLength(1);
    expect(marcadores(cookies)[0]).toMatch(FORMATO);
    expect(escritas).toHaveLength(1);
    const atributos = (escritas[0] ?? "").split(";").slice(1).map((atributo) => atributo.trim().toLowerCase());
    expect(atributos).toEqual(["path=/", "secure", "samesite=lax"]);
    expect(atributos.some((atributo) => atributo.startsWith("domain") || atributo.startsWith("max-age") || atributo.startsWith("expires") || atributo === "httponly")).toBe(false);
  });

  it("coordena o lock exclusivo e preserva o marcador válido existente", async () => {
    const existente = "a".repeat(43);
    const locks = locksSerializados();
    const { ambiente, cookies, escritas } = navegador({ locks, cookies: [`${NOME_COOKIE_PERFIL}=${existente}`] });

    expect(await garantirMarcadorPerfil(ambiente)).toEqual({ tipo: "preparado" });

    expect(escritas).toEqual([]);
    expect(marcadores(cookies)).toEqual([existente]);
    expect(locks.modos).toEqual(["exclusive"]);
  });

  it("duas preparações concorrentes da mesma origem resultam em um único marcador", async () => {
    const locks = locksSerializados();
    const { ambiente, cookies, escritas } = navegador({ locks });

    const resultados = await Promise.all([garantirMarcadorPerfil(ambiente), garantirMarcadorPerfil(ambiente)]);

    expect(resultados).toEqual([{ tipo: "preparado" }, { tipo: "preparado" }]);
    expect(escritas).toHaveLength(1);
    expect(marcadores(cookies)).toHaveLength(1);
    expect(new Set(locks.nomes).size).toBe(1);
  });

  it("falha de modo seguro sem Web Locks, sem gravar cookie nem recorrer a corrida de leitura e escrita", async () => {
    const { ambiente, escritas } = navegador({ locks: undefined });

    expect(await garantirMarcadorPerfil(ambiente)).toEqual({ tipo: "indisponivel" });
    expect(escritas).toEqual([]);
  });

  it("falha de modo seguro fora de documento HTTPS de primeiro nível", async () => {
    const { ambiente, escritas } = navegador({ documentoSeguroDePrimeiroNivel: () => false });

    expect(await garantirMarcadorPerfil(ambiente)).toEqual({ tipo: "indisponivel" });
    expect(escritas).toEqual([]);
  });

  it("detecta escrita bloqueada pela confirmação de leitura", async () => {
    const { ambiente } = navegador({ gravavel: false });

    expect(await garantirMarcadorPerfil(ambiente)).toEqual({ tipo: "falha" });
  });

  it.each([
    ["malformado", [`${NOME_COOKIE_PERFIL}=curto`]],
    ["duplicado", [`${NOME_COOKIE_PERFIL}=${"a".repeat(43)}`, `${NOME_COOKIE_PERFIL}=${"b".repeat(43)}`]],
  ])("não substitui marcador %s e falha de modo seguro", async (_caso, existentes) => {
    const { ambiente, escritas } = navegador({ cookies: existentes });

    expect(await garantirMarcadorPerfil(ambiente)).toEqual({ tipo: "invalido" });
    expect(escritas).toEqual([]);
  });

  it("falha de modo seguro quando o lock é recusado", async () => {
    const { ambiente, escritas } = navegador({
      locks: { request: vi.fn(() => Promise.reject(new Error("lock indisponível"))) },
    });

    expect(await garantirMarcadorPerfil(ambiente)).toEqual({ tipo: "falha" });
    expect(escritas).toEqual([]);
  });

  it("não deriva o marcador de dados do usuário: usa somente a fonte aleatória", async () => {
    const aleatorio = vi.fn((bytes: Uint8Array<ArrayBuffer>) => bytes.fill(7));
    const { ambiente, cookies } = navegador({ aleatorio });

    await garantirMarcadorPerfil(ambiente);

    expect(aleatorio).toHaveBeenCalledOnce();
    expect(aleatorio.mock.calls[0]?.[0]).toHaveLength(32);
    expect(marcadores(cookies)[0]).toBe(Buffer.alloc(32, 7).toString("base64url"));
  });
});
