import { describe, expect, it } from "vitest";

import { DURACAO_ABSOLUTA_SESSAO_MS, INATIVIDADE_SESSAO_MS } from "../src/lib/autenticacao/sessao";
import {
  NOME_COOKIE_SESSAO,
  criarAmbiente,
  iniciarLogin,
  linhaDoCookie,
  requisicaoCallback,
  requisicaoGet,
  valorDoCookie,
  type AmbienteAutenticacao,
} from "./helpers/ambiente-autenticacao";

const CAMINHO = "/api/profissional/auth/sessao";

async function autenticar(ambiente: AmbienteAutenticacao) {
  const login = await iniciarLogin(ambiente);
  const resposta = await ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
  const identificador = valorDoCookie(resposta, NOME_COOKIE_SESSAO) ?? "";
  return { identificador, cookie: `${NOME_COOKIE_SESSAO}=${identificador}`, login };
}

function consultar(ambiente: AmbienteAutenticacao, cookie?: string) {
  return ambiente.handlers.sessao(requisicaoGet(CAMINHO, cookie));
}

describe("GET /api/profissional/auth/sessao", () => {
  it("responde 200 com estado mínimo para sessão criada pelo login, sem expor credenciais", async () => {
    const ambiente = criarAmbiente();
    const { cookie, identificador, login } = await autenticar(ambiente);

    const resposta = await consultar(ambiente, cookie);
    const texto = await resposta.text();

    expect(resposta.status).toBe(200);
    expect(JSON.parse(texto)).toEqual({ autenticado: true });
    for (const sensivel of [
      "access-token-ficticio",
      "refresh-token-ficticio",
      "id-token",
      identificador,
      login.identificador,
      login.contexto.csrfToken,
      "profissional-ficticio",
    ]) {
      expect(texto).not.toContain(sensivel);
    }
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });

  it("não depende de chamadas externas ao provedor de identidade", async () => {
    const ambiente = criarAmbiente();
    const { cookie } = await autenticar(ambiente);
    const consultasAntes = ambiente.provedor.urlsConsultadas.length;
    const chamadasToken = ambiente.provedor.requisicoesToken.length;

    await consultar(ambiente, cookie);
    await consultar(ambiente, cookie);

    expect(ambiente.provedor.urlsConsultadas).toHaveLength(consultasAntes);
    expect(ambiente.provedor.requisicoesToken).toHaveLength(chamadasToken);
  });

  it("desabilita cache e mantém política de referência restritiva em todas as respostas", async () => {
    const ambiente = criarAmbiente();
    const { cookie } = await autenticar(ambiente);

    for (const resposta of [await consultar(ambiente, cookie), await consultar(ambiente)]) {
      expect(resposta.headers.get("cache-control")).toBe("no-store");
      expect(resposta.headers.get("referrer-policy")).toBe("no-referrer");
      expect(resposta.headers.get("x-content-type-options")).toBe("nosniff");
    }
  });

  it.each([
    ["sem cookie", () => undefined],
    ["cookie desconhecido", () => `${NOME_COOKIE_SESSAO}=${"d".repeat(43)}`],
    ["cookie malformado", () => `${NOME_COOKIE_SESSAO}=invalido`],
    ["cookie vazio", () => `${NOME_COOKIE_SESSAO}=`],
  ])("responde 401: %s", async (_nome, cookie) => {
    const ambiente = criarAmbiente();
    await autenticar(ambiente);

    const resposta = await consultar(ambiente, cookie());

    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ autenticado: false, codigo: "SESSAO_AUSENTE" });
  });

  it("responde 401 com cookie duplicado, mesmo que um dos valores seja válido", async () => {
    const ambiente = criarAmbiente();
    const { cookie } = await autenticar(ambiente);

    const resposta = await consultar(ambiente, `${cookie}; ${NOME_COOKIE_SESSAO}=${"e".repeat(43)}`);

    expect(resposta.status).toBe(401);
  });

  it("não aceita o cookie de transação como sessão", async () => {
    const ambiente = criarAmbiente();
    const { login } = await autenticar(ambiente);

    const resposta = await consultar(ambiente, `${NOME_COOKIE_SESSAO}=${login.identificador}`);

    expect(resposta.status).toBe(401);
  });

  it("expira por inatividade e renova a janela a cada consulta válida", async () => {
    const ambiente = criarAmbiente();
    const { cookie } = await autenticar(ambiente);

    ambiente.avancar(INATIVIDADE_SESSAO_MS - 1);
    expect((await consultar(ambiente, cookie)).status).toBe(200);
    ambiente.avancar(INATIVIDADE_SESSAO_MS - 1);
    expect((await consultar(ambiente, cookie)).status).toBe(200);
    ambiente.avancar(INATIVIDADE_SESSAO_MS);

    const resposta = await consultar(ambiente, cookie);
    expect(resposta.status).toBe(401);
    expect(await resposta.json()).toMatchObject({ codigo: "SESSAO_AUSENTE" });
  });

  it("expira de forma absoluta mesmo com atividade contínua", async () => {
    const ambiente = criarAmbiente();
    const { cookie } = await autenticar(ambiente);

    let decorrido = 0;
    while (decorrido + 10 * 60_000 < DURACAO_ABSOLUTA_SESSAO_MS) {
      ambiente.avancar(10 * 60_000);
      decorrido += 10 * 60_000;
      expect((await consultar(ambiente, cookie)).status).toBe(200);
    }
    ambiente.avancar(DURACAO_ABSOLUTA_SESSAO_MS - decorrido);

    expect((await consultar(ambiente, cookie)).status).toBe(401);
  });

  it("não usa nem exige a configuração do provedor para consultar a sessão", async () => {
    const ambiente = criarAmbiente(
      {},
      {
        configuracao: () => {
          throw new Error("configuração ausente");
        },
      },
    );

    const resposta = await consultar(ambiente);

    expect(resposta.status).toBe(401);
  });
});

describe("GET /api/profissional/auth/sessao — expiração do cookie de sessão inválida", () => {
  function atributos(linha: string | undefined): string[] {
    return (linha ?? "").split(";").map((parte) => parte.trim());
  }

  it("expira o cookie quando o identificador não corresponde a nenhuma sessão", async () => {
    const ambiente = criarAmbiente();

    const resposta = await consultar(ambiente, `${NOME_COOKIE_SESSAO}=${"d".repeat(43)}`);
    const linha = linhaDoCookie(resposta, NOME_COOKIE_SESSAO);

    expect(resposta.status).toBe(401);
    expect(linha?.startsWith(`${NOME_COOKIE_SESSAO}=;`)).toBe(true);
    expect(atributos(linha)).toEqual(
      expect.arrayContaining(["Max-Age=0", "HttpOnly", "Secure", "SameSite=Lax", "Path=/"]),
    );
    expect(linha?.toLowerCase()).not.toContain("domain");
    expect(resposta.headers.getSetCookie()).toHaveLength(1);
  });

  it("expira o cookie de uma sessão que expirou por inatividade, sem revelar dados da sessão", async () => {
    const ambiente = criarAmbiente();
    const { cookie, identificador } = await autenticar(ambiente);
    ambiente.avancar(INATIVIDADE_SESSAO_MS);

    const resposta = await consultar(ambiente, cookie);
    const texto = await resposta.text();

    expect(resposta.status).toBe(401);
    expect(atributos(linhaDoCookie(resposta, NOME_COOKIE_SESSAO))).toContain("Max-Age=0");
    expect(JSON.parse(texto)).toEqual({
      autenticado: false,
      codigo: "SESSAO_AUSENTE",
      mensagem: "A sessão está ausente, é inválida ou expirou.",
    });
    expect(texto).not.toContain(identificador);
  });

  it("expira o cookie de valor malformado", async () => {
    const ambiente = criarAmbiente();

    const resposta = await consultar(ambiente, `${NOME_COOKIE_SESSAO}=invalido`);

    expect(resposta.status).toBe(401);
    expect(atributos(linhaDoCookie(resposta, NOME_COOKIE_SESSAO))).toContain("Max-Age=0");
  });

  it("não emite Set-Cookie quando a requisição não traz cookie de sessão", async () => {
    const ambiente = criarAmbiente();

    const resposta = await consultar(ambiente);

    expect(resposta.status).toBe(401);
    expect(resposta.headers.getSetCookie()).toEqual([]);
  });

  it("não expira o cookie de uma sessão válida nem a invalida", async () => {
    const ambiente = criarAmbiente();
    const { cookie } = await autenticar(ambiente);

    const primeira = await consultar(ambiente, cookie);
    const segunda = await consultar(ambiente, cookie);

    expect(primeira.headers.getSetCookie()).toEqual([]);
    expect(segunda.status).toBe(200);
  });
});
