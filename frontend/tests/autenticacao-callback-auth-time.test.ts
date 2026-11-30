import { describe, expect, it } from "vitest";

import { DURACAO_TRANSACAO_MS } from "../src/lib/autenticacao/sessao";
import {
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  criarAmbiente,
  iniciarLogin,
  linhaDoCookie,
  requisicaoCallback,
  valorDoCookie,
} from "./helpers/ambiente-autenticacao";

const TOLERANCIA_FUTURO_SEGUNDOS = 5;
const DESLOCAMENTO_SUBSEGUNDO_MS = 999;

function ambienteComAuthTime() {
  const controle: { authTime: () => unknown } = { authTime: () => undefined };
  const ambiente = criarAmbiente({ authTime: () => controle.authTime() });
  return { ambiente, controle };
}

async function concluirCallback(ambiente: ReturnType<typeof criarAmbiente>, login: Awaited<ReturnType<typeof iniciarLogin>>) {
  return ambiente.handlers.callback(requisicaoCallback({ cookie: login.cookie, state: login.state }));
}

async function expectarRejeicaoSemSessao(
  ambiente: ReturnType<typeof criarAmbiente>,
  login: Awaited<ReturnType<typeof iniciarLogin>>,
  resposta: Response,
) {
  expect(resposta.status).toBe(401);
  expect(await resposta.json()).toMatchObject({ codigo: "AUTENTICACAO_REJEITADA" });
  expect(ambiente.criarSessao).not.toHaveBeenCalled();
  expect(valorDoCookie(resposta, NOME_COOKIE_SESSAO)).toBeUndefined();
  expect(linhaDoCookie(resposta, NOME_COOKIE_TRANSACAO)).toContain("Max-Age=0");
  const repeticao = await concluirCallback(ambiente, login);
  expect(repeticao.status).toBe(400);
  expect(await repeticao.json()).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
  expect(ambiente.criarSessao).not.toHaveBeenCalled();
}

describe("GET /api/profissional/auth/callback — autenticação recente (auth_time)", () => {
  it("rejeita ID token sem auth_time", async () => {
    const { ambiente } = ambienteComAuthTime();
    const login = await iniciarLogin(ambiente);

    const resposta = await concluirCallback(ambiente, login);

    await expectarRejeicaoSemSessao(ambiente, login, resposta);
  });

  it.each([
    ["texto numérico", "10000"],
    ["nulo", null],
    ["booleano", true],
    ["objeto", { valor: 10_000 }],
    ["lista", [10_000]],
    ["negativo", -1],
  ])("rejeita auth_time %s", async (_descricao, valor) => {
    const { ambiente, controle } = ambienteComAuthTime();
    controle.authTime = () => valor;
    const login = await iniciarLogin(ambiente);

    const resposta = await concluirCallback(ambiente, login);

    await expectarRejeicaoSemSessao(ambiente, login, resposta);
  });

  it("rejeita autenticação reaproveitada de uma sessão SSO anterior ao início da transação", async () => {
    const { ambiente, controle } = ambienteComAuthTime();
    const autenticacaoAnterior = Math.floor(ambiente.relogio() / 1000) - 3600;
    controle.authTime = () => autenticacaoAnterior;
    const login = await iniciarLogin(ambiente);

    const resposta = await concluirCallback(ambiente, login);

    await expectarRejeicaoSemSessao(ambiente, login, resposta);
  });

  it("rejeita autenticação concluída um segundo antes do segundo de início da transação", async () => {
    const { ambiente, controle } = ambienteComAuthTime();
    ambiente.avancar(DESLOCAMENTO_SUBSEGUNDO_MS);
    const segundoDeInicio = Math.floor(ambiente.relogio() / 1000);
    controle.authTime = () => segundoDeInicio - 1;
    const login = await iniciarLogin(ambiente);

    const resposta = await concluirCallback(ambiente, login);

    await expectarRejeicaoSemSessao(ambiente, login, resposta);
  });

  it("rejeita auth_time fracionário anterior ao segundo de início da transação", async () => {
    const { ambiente, controle } = ambienteComAuthTime();
    const segundoDeInicio = Math.floor(ambiente.relogio() / 1000);
    controle.authTime = () => segundoDeInicio - 0.5;
    const login = await iniciarLogin(ambiente);

    const resposta = await concluirCallback(ambiente, login);

    await expectarRejeicaoSemSessao(ambiente, login, resposta);
  });

  it("aceita autenticação no mesmo segundo do início, apesar da precisão em milissegundos do BFF", async () => {
    const { ambiente, controle } = ambienteComAuthTime();
    ambiente.avancar(DESLOCAMENTO_SUBSEGUNDO_MS);
    const segundoDeInicio = Math.floor(ambiente.relogio() / 1000);
    controle.authTime = () => segundoDeInicio;
    const login = await iniciarLogin(ambiente);

    const resposta = await concluirCallback(ambiente, login);

    expect(resposta.status).toBe(303);
    expect(ambiente.criarSessao).toHaveBeenCalledTimes(1);
    expect(valorDoCookie(resposta, NOME_COOKIE_SESSAO)).toMatch(/^[A-Za-z0-9_-]{43}$/);
  });

  it("aceita autenticação concluída entre o início da transação e o callback", async () => {
    const { ambiente, controle } = ambienteComAuthTime();
    const login = await iniciarLogin(ambiente);
    ambiente.avancar(40_000);
    const segundoDaAutenticacao = Math.floor(ambiente.relogio() / 1000) - 10;
    controle.authTime = () => segundoDaAutenticacao;

    const resposta = await concluirCallback(ambiente, login);

    expect(resposta.status).toBe(303);
    expect(ambiente.criarSessao).toHaveBeenCalledWith(expect.objectContaining({ nivelAutenticacao: 2 }));
  });

  it("aceita auth_time no limite da tolerância de relógio para o futuro", async () => {
    const { ambiente, controle } = ambienteComAuthTime();
    const login = await iniciarLogin(ambiente);
    controle.authTime = () => Math.floor(ambiente.relogio() / 1000) + TOLERANCIA_FUTURO_SEGUNDOS;

    const resposta = await concluirCallback(ambiente, login);

    expect(resposta.status).toBe(303);
    expect(ambiente.criarSessao).toHaveBeenCalledTimes(1);
  });

  it("rejeita auth_time além da tolerância de relógio para o futuro", async () => {
    const { ambiente, controle } = ambienteComAuthTime();
    const login = await iniciarLogin(ambiente);
    controle.authTime = () => Math.floor(ambiente.relogio() / 1000) + TOLERANCIA_FUTURO_SEGUNDOS + 1;

    const resposta = await concluirCallback(ambiente, login);

    await expectarRejeicaoSemSessao(ambiente, login, resposta);
  });

  it("rejeita auth_time posterior ao prazo da transação, ainda que dentro da tolerância de relógio", async () => {
    const { ambiente, controle } = ambienteComAuthTime();
    const inicio = ambiente.relogio();
    const login = await iniciarLogin(ambiente);
    ambiente.avancar(DURACAO_TRANSACAO_MS - 1000);
    controle.authTime = () => Math.floor((inicio + DURACAO_TRANSACAO_MS) / 1000) + 1;

    const resposta = await concluirCallback(ambiente, login);

    await expectarRejeicaoSemSessao(ambiente, login, resposta);
  });

  it("aceita auth_time no último segundo do prazo da transação", async () => {
    const { ambiente, controle } = ambienteComAuthTime();
    const inicio = ambiente.relogio();
    const login = await iniciarLogin(ambiente);
    ambiente.avancar(DURACAO_TRANSACAO_MS - 1000);
    controle.authTime = () => Math.floor((inicio + DURACAO_TRANSACAO_MS) / 1000);

    const resposta = await concluirCallback(ambiente, login);

    expect(resposta.status).toBe(303);
    expect(ambiente.criarSessao).toHaveBeenCalledTimes(1);
  });

  it("rejeita callback de transação expirada mesmo com auth_time recente", async () => {
    const { ambiente, controle } = ambienteComAuthTime();
    const login = await iniciarLogin(ambiente);
    ambiente.avancar(DURACAO_TRANSACAO_MS);
    controle.authTime = () => Math.floor(ambiente.relogio() / 1000);

    const resposta = await concluirCallback(ambiente, login);

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });

  it("rejeita ACR insuficiente mesmo com auth_time recente", async () => {
    const ambiente = criarAmbiente({ claimsAdicionais: { acr: "1" } });
    const login = await iniciarLogin(ambiente);

    const resposta = await concluirCallback(ambiente, login);

    await expectarRejeicaoSemSessao(ambiente, login, resposta);
  });

  it("não trata auth_time recente como substituto do ACR ausente", async () => {
    const ambiente = criarAmbiente({ claimsAdicionais: { acr: undefined } });
    const login = await iniciarLogin(ambiente);

    const resposta = await concluirCallback(ambiente, login);

    await expectarRejeicaoSemSessao(ambiente, login, resposta);
  });

  it("não cria sessão quando a transação é cancelada durante a troca do código, mesmo com auth_time válido", async () => {
    let liberar!: () => void;
    const retencao = new Promise<void>((resolver) => {
      liberar = resolver;
    });
    let alcancada!: () => void;
    const troca = new Promise<void>((resolver) => {
      alcancada = resolver;
    });
    const ambiente = criarAmbiente({
      retencaoToken: async () => {
        alcancada();
        await retencao;
      },
    });
    const login = await iniciarLogin(ambiente);

    const pendente = concluirCallback(ambiente, login);
    await troca;
    expect(ambiente.servico.cancelarTransacao(login.identificador)).toBe(true);
    liberar();
    const resposta = await pendente;

    expect(resposta.status).toBe(400);
    expect(await resposta.json()).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });
});
