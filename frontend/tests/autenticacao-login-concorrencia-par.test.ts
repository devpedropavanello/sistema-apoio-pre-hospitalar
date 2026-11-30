import { describe, expect, it, vi } from "vitest";

import { DURACAO_TRANSACAO_MS } from "../src/lib/autenticacao/sessao";
import {
  NOME_COOKIE_SESSAO,
  NOME_COOKIE_TRANSACAO,
  criarAmbiente,
  prepararContexto,
  requisicaoCallback,
  requisicaoGet,
  requisicaoLogin,
  requisicaoLogout,
  valorDoCookie,
  type AmbienteAutenticacao,
  MARCADOR_PADRAO,
  novoMarcador,
} from "./helpers/ambiente-autenticacao";
import { PREFIXO_REQUEST_URI } from "./helpers/provedor-oidc-falso";
import { criarSessaoDeTeste, iniciarTransacaoDeTeste } from "./helpers/sessao-de-teste";

type ControlePar = {
  respostaPar: (corpo: URLSearchParams) => Promise<Response>;
  chegada: (indice: number) => Promise<URLSearchParams>;
  liberar: (indice: number, resposta?: Response) => void;
};

function respostaParPadrao(indice: number): Response {
  return new Response(JSON.stringify({ request_uri: `${PREFIXO_REQUEST_URI}par-${indice}`, expires_in: 60 }), {
    status: 201,
    headers: { "content-type": "application/json" },
  });
}

function parControlado(): ControlePar {
  const chegadas: Array<(corpo: URLSearchParams) => void> = [];
  const aguardandoChegada: Array<Promise<URLSearchParams>> = [];
  const liberacoes: Array<(resposta: Response) => void> = [];
  const aguardandoResposta: Array<Promise<Response>> = [];
  let proxima = 0;

  function garantir(indice: number): void {
    while (aguardandoChegada.length <= indice) {
      let sinalizar!: (corpo: URLSearchParams) => void;
      aguardandoChegada.push(
        new Promise<URLSearchParams>((resolver) => {
          sinalizar = resolver;
        }),
      );
      chegadas.push(sinalizar);
      let liberar!: (resposta: Response) => void;
      aguardandoResposta.push(
        new Promise<Response>((resolver) => {
          liberar = resolver;
        }),
      );
      liberacoes.push(liberar);
    }
  }

  return {
    respostaPar: (corpo) => {
      const indice = proxima;
      proxima += 1;
      garantir(indice);
      chegadas[indice]?.(corpo);
      return aguardandoResposta[indice] as Promise<Response>;
    },
    chegada: (indice) => {
      garantir(indice);
      return aguardandoChegada[indice] as Promise<URLSearchParams>;
    },
    liberar: (indice, resposta) => {
      garantir(indice);
      liberacoes[indice]?.(resposta ?? respostaParPadrao(indice));
    },
  };
}

function sessaoParaLogout(ambiente: AmbienteAutenticacao) {
  const criada = criarSessaoDeTeste(
    ambiente.servico,
    { assunto: "sessao-vigente", nivelAutenticacao: 2, accessToken: "a" },
    MARCADOR_PADRAO,
  );
  ambiente.criarSessao.mockClear();
  return criada;
}

function cancelarContextosPorOutroLogin(ambiente: AmbienteAutenticacao) {
  iniciarTransacaoDeTeste(ambiente.servico, {}, MARCADOR_PADRAO);
}

function aceites(espiao: { mock: { results: Array<{ value: unknown }> } }): number {
  return espiao.mock.results.filter((resultado) => (resultado.value as { tipo?: string } | undefined)?.tipo === "aceito").length;
}

async function corpoJson(resposta: Response): Promise<Record<string, unknown>> {
  return (await resposta.json()) as Record<string, unknown>;
}

function transacaoDaResposta(ambiente: AmbienteAutenticacao, resposta: Response, marcador: string = MARCADOR_PADRAO) {
  const identificador = valorDoCookie(resposta, NOME_COOKIE_TRANSACAO);
  return identificador === undefined ? undefined : ambiente.servico.reivindicarTransacao(identificador, marcador);
}

describe("POST /api/profissional/auth/login — concorrência durante a solicitação PAR", () => {
  it("publica no máximo uma transação quando dois logins concorrentes usam o mesmo contexto", async () => {
    const par = parControlado();
    const ambiente = criarAmbiente({ respostaPar: par.respostaPar });
    const contexto = await prepararContexto(ambiente);
    const requisicao = () => requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken });

    const primeira = ambiente.handlers.login(requisicao());
    await par.chegada(0);
    const segunda = ambiente.handlers.login(requisicao());
    await par.chegada(1);
    par.liberar(0);
    par.liberar(1);
    const [a, b] = await Promise.all([primeira, segunda]);

    const aceitas = [a, b].filter((resposta) => resposta.status === 303);
    const recusadas = [a, b].filter((resposta) => resposta.status !== 303);
    expect(aceitas).toHaveLength(1);
    expect(recusadas).toHaveLength(1);
    expect(await corpoJson(recusadas[0] as Response)).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(transacaoDaResposta(ambiente, aceitas[0] as Response)).toBeDefined();
    expect(valorDoCookie(recusadas[0] as Response, NOME_COOKIE_TRANSACAO)).toBeUndefined();
    expect(ambiente.servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)).toBeUndefined();
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });

  it("não publica transação quando o contexto expira enquanto o PAR está pendente", async () => {
    const par = parControlado();
    const ambiente = criarAmbiente({ respostaPar: par.respostaPar });
    const contexto = await prepararContexto(ambiente);
    const iniciarTransacao = vi.spyOn(ambiente.servico, "aceitarLogin");

    const pendente = ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );
    await par.chegada(0);
    ambiente.avancar(DURACAO_TRANSACAO_MS);
    par.liberar(0);
    const resposta = await pendente;

    expect(resposta.status).toBe(400);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(resposta.headers.get("location")).toBeNull();
    expect(aceites(iniciarTransacao)).toBe(0);
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });

  it("não publica transação quando o logout cancela o contexto durante o PAR, sem restaurar a sessão encerrada", async () => {
    const par = parControlado();
    const ambiente = criarAmbiente({ respostaPar: par.respostaPar });
    const sessao = sessaoParaLogout(ambiente);
    const contexto = await prepararContexto(ambiente);
    const iniciarTransacao = vi.spyOn(ambiente.servico, "aceitarLogin");

    const pendente = ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );
    await par.chegada(0);
    const logout = await ambiente.handlers.logout(
      requisicaoLogout({ cookie: `${sessao.cookie}; ${contexto.cookie}`, token: sessao.csrfToken }),
    );
    par.liberar(0);
    const resposta = await pendente;

    expect(logout.status).toBe(204);
    expect(resposta.status).toBe(400);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(aceites(iniciarTransacao)).toBe(0);
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    expect(ambiente.servico.obterContexto(contexto.identificador, MARCADOR_PADRAO)).toBeUndefined();
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
  });

  it("não consome o contexto seguinte quando o contexto anterior é substituído durante o PAR", async () => {
    const par = parControlado();
    const ambiente = criarAmbiente({ respostaPar: par.respostaPar });
    const anterior = await prepararContexto(ambiente);

    const pendente = ambiente.handlers.login(
      requisicaoLogin({ cookie: anterior.cookie, token: anterior.csrfToken }),
    );
    await par.chegada(0);
    ambiente.avancar(DURACAO_TRANSACAO_MS);
    const seguinte = await prepararContexto(ambiente);
    par.liberar(0);
    const resposta = await pendente;

    expect(resposta.status).toBe(400);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "TRANSACAO_INVALIDA" });
    expect(seguinte.identificador).not.toBe(anterior.identificador);
    expect(ambiente.servico.obterContexto(seguinte.identificador, MARCADOR_PADRAO)?.csrfToken).toBe(seguinte.csrfToken);
  });

  it("preserva perfis de navegador independentes com solicitações PAR simultâneas", async () => {
    const par = parControlado();
    const ambiente = criarAmbiente({ respostaPar: par.respostaPar });
    const marcadorUm = novoMarcador();
    const marcadorDois = novoMarcador();
    const primeiro = await prepararContexto(ambiente, marcadorUm);
    const segundo = await prepararContexto(ambiente, marcadorDois);

    const umPendente = ambiente.handlers.login(
      requisicaoLogin({ cookie: primeiro.cookie, token: primeiro.csrfToken, marcador: marcadorUm }),
    );
    const parametrosDoPrimeiro = await par.chegada(0);
    const doisPendente = ambiente.handlers.login(
      requisicaoLogin({ cookie: segundo.cookie, token: segundo.csrfToken, marcador: marcadorDois }),
    );
    const parametrosDoSegundo = await par.chegada(1);
    par.liberar(1);
    par.liberar(0);
    const [um, dois] = await Promise.all([umPendente, doisPendente]);

    expect([um.status, dois.status]).toEqual([303, 303]);
    const transacaoUm = transacaoDaResposta(ambiente, um, marcadorUm);
    const transacaoDois = transacaoDaResposta(ambiente, dois, marcadorDois);
    expect(transacaoUm).toBeDefined();
    expect(transacaoDois).toBeDefined();
    expect(transacaoUm?.state).not.toBe(transacaoDois?.state);
    expect(transacaoUm?.nonce).not.toBe(transacaoDois?.nonce);
    expect(transacaoUm?.codeVerifier).not.toBe(transacaoDois?.codeVerifier);
    expect(new URL(um.headers.get("location") ?? "").searchParams.get("request_uri")).toBe(
      `${PREFIXO_REQUEST_URI}par-0`,
    );
    expect(new URL(dois.headers.get("location") ?? "").searchParams.get("request_uri")).toBe(
      `${PREFIXO_REQUEST_URI}par-1`,
    );
    for (const parametros of [parametrosDoPrimeiro, parametrosDoSegundo]) {
      expect(parametros.get("acr_values")).toBe("2");
      expect(parametros.get("prompt")).toBe("login");
      expect(parametros.get("max_age")).toBe("0");
      expect(parametros.get("code_challenge_method")).toBe("S256");
    }
  });

  it("mantém a exigência de MFA e autenticação recente na solicitação PAR que vence a concorrência", async () => {
    const par = parControlado();
    const ambiente = criarAmbiente({ respostaPar: par.respostaPar });
    const contexto = await prepararContexto(ambiente);
    const requisicao = () => requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken });

    const primeira = ambiente.handlers.login(requisicao());
    const parametros = await par.chegada(0);
    const segunda = ambiente.handlers.login(requisicao());
    await par.chegada(1);
    par.liberar(0);
    par.liberar(1);
    await Promise.all([primeira, segunda]);

    expect(parametros.get("acr_values")).toBe("2");
    expect(parametros.getAll("prompt")).toEqual(["login"]);
    expect(parametros.getAll("max_age")).toEqual(["0"]);
    expect(parametros.get("code_challenge")).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(parametros.get("code_verifier")).toBeNull();
  });

  it("descarta a resposta PAR tardia da tentativa perdedora sem criar segunda transação utilizável", async () => {
    const par = parControlado();
    const ambiente = criarAmbiente({ respostaPar: par.respostaPar });
    const contexto = await prepararContexto(ambiente);
    const requisicao = () => requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken });

    const vencedora = ambiente.handlers.login(requisicao());
    await par.chegada(0);
    const perdedora = ambiente.handlers.login(requisicao());
    await par.chegada(1);
    par.liberar(0);
    const respostaVencedora = await vencedora;
    par.liberar(1);
    const respostaPerdedora = await perdedora;

    expect(respostaVencedora.status).toBe(303);
    expect(respostaPerdedora.status).toBe(400);
    expect(valorDoCookie(respostaPerdedora, NOME_COOKIE_TRANSACAO)).toBeUndefined();
    expect(ambiente.provedor.requisicoesPar).toHaveLength(2);
  });

  it("não cria sessão a partir de contexto cancelado durante o PAR, mesmo com callback recebido depois", async () => {
    const par = parControlado();
    const ambiente = criarAmbiente({ respostaPar: par.respostaPar });
    const contexto = await prepararContexto(ambiente);

    const pendente = ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );
    await par.chegada(0);
    cancelarContextosPorOutroLogin(ambiente);
    par.liberar(0);
    const login = await pendente;

    const parametrosEnviados = ambiente.provedor.requisicoesPar[0]?.corpo;
    const callback = await ambiente.handlers.callback(
      requisicaoCallback({ cookie: contexto.cookie, state: parametrosEnviados?.get("state") ?? "ausente" }),
    );

    expect(login.status).toBe(400);
    expect(callback.status).toBe(400);
    expect(valorDoCookie(callback, NOME_COOKIE_SESSAO)).toBeUndefined();
    expect(ambiente.criarSessao).not.toHaveBeenCalled();
    expect(ambiente.provedor.requisicoesToken).toHaveLength(0);
  });

  it("distingue indisponibilidade do provedor de restauração de identidade quando o PAR falha após o logout", async () => {
    const par = parControlado();
    const ambiente = criarAmbiente({ respostaPar: par.respostaPar });
    const sessao = sessaoParaLogout(ambiente);
    const contexto = await prepararContexto(ambiente);

    const pendente = ambiente.handlers.login(
      requisicaoLogin({ cookie: contexto.cookie, token: contexto.csrfToken }),
    );
    await par.chegada(0);
    await ambiente.handlers.logout(
      requisicaoLogout({ cookie: `${sessao.cookie}; ${contexto.cookie}`, token: sessao.csrfToken }),
    );
    par.liberar(0, new Response(JSON.stringify({ error: "server_error" }), { status: 503 }));
    const resposta = await pendente;

    expect(resposta.status).toBe(503);
    expect(await corpoJson(resposta)).toMatchObject({ codigo: "PROVEDOR_INDISPONIVEL" });
    expect(ambiente.servico.obterSessao(sessao.identificador)).toBeUndefined();
    const sessaoAposFalha = await ambiente.handlers.sessao(requisicaoGet("/api/profissional/auth/sessao", sessao.cookie));
    expect(sessaoAposFalha.status).toBe(401);
  });
});
