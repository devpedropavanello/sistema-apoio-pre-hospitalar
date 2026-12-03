import { describe, expect, it } from "vitest";

import { criarAdmissao } from "../src/lib/admissao";
import {
  avaliarIngressoCidadao,
  ehJsonUtf8,
  lerChaveDeIdempotencia,
  type AmbienteIngressoCidadao,
} from "../src/lib/ingresso-cidadao";

const ORIGEM = "https://demo.exemplo.test";
const SEGREDO = "segredo-sintetico-de-teste-0123456789abcdef";
const AMBIENTE: AmbienteIngressoCidadao = { habilitado: "true", origem: ORIGEM, prova: SEGREDO };
const CHAVE = "6f1c1e0a-3b7d-4c1e-9a52-0d4f3c2b1a90";

function requisicao(headers: Record<string, string | string[]> = {}): Request {
  const cabecalhos = new Headers();
  for (const [nome, valor] of Object.entries(headers)) {
    for (const item of Array.isArray(valor) ? valor : [valor]) {
      cabecalhos.append(nome, item);
    }
  }
  return new Request("http://localhost:3000/api/v1/ocorrencias", { method: "POST", headers: cabecalhos });
}

const REMOTO = {
  origin: ORIGEM,
  "x-bff-ingresso-remoto": "1",
  "x-bff-proxy-proof": `remoto:${SEGREDO}`,
};

const LOCAL = { "x-bff-proxy-proof": `local:${SEGREDO}` };

describe("avaliarIngressoCidadao com o modo remoto desabilitado", () => {
  it.each([
    ["sem configuração", {}],
    ["com valor diferente do literal true", { habilitado: "TRUE", origem: ORIGEM, prova: SEGREDO }],
    ["com false", { habilitado: "false", origem: ORIGEM, prova: SEGREDO }],
    ["vazio", { habilitado: "", origem: ORIGEM, prova: SEGREDO }],
  ])("aceita chamadas locais comuns %s", (_nome, ambiente) => {
    expect(avaliarIngressoCidadao(requisicao({ origin: "http://localhost:3000" }), ambiente)).toEqual({
      ok: true,
      ingresso: "LOCAL",
    });
  });

  it.each([
    ["marcador", { "x-bff-ingresso-remoto": "1" }],
    ["prova", { "x-bff-proxy-proof": `local:${SEGREDO}` }],
    ["marcador vazio", { "x-bff-ingresso-remoto": "" }],
    ["prova vazia", { "x-bff-proxy-proof": "" }],
  ])("rejeita tentativa de usar o cabeçalho reservado: %s", (_nome, headers) => {
    expect(avaliarIngressoCidadao(requisicao(headers), {})).toEqual({ ok: false, recusa: "INGRESSO_NAO_AUTORIZADO" });
  });
});

describe("avaliarIngressoCidadao com o modo remoto habilitado", () => {
  it.each([
    ["origem ausente", { habilitado: "true", prova: SEGREDO }],
    ["prova ausente", { habilitado: "true", origem: ORIGEM }],
    ["origem HTTP", { habilitado: "true", origem: "http://demo.exemplo.test", prova: SEGREDO }],
    ["origem com caminho", { habilitado: "true", origem: `${ORIGEM}/app`, prova: SEGREDO }],
    ["origem com barra final", { habilitado: "true", origem: `${ORIGEM}/`, prova: SEGREDO }],
    ["origem com credenciais", { habilitado: "true", origem: "https://u:p@demo.exemplo.test", prova: SEGREDO }],
    ["origem com query", { habilitado: "true", origem: `${ORIGEM}?x=1`, prova: SEGREDO }],
    ["origem com fragmento", { habilitado: "true", origem: `${ORIGEM}#x`, prova: SEGREDO }],
    ["origem curinga", { habilitado: "true", origem: "https://*.exemplo.test", prova: SEGREDO }],
    ["origem com maiúsculas", { habilitado: "true", origem: "https://Demo.Exemplo.test", prova: SEGREDO }],
    ["origem com porta padrão", { habilitado: "true", origem: `${ORIGEM}:443`, prova: SEGREDO }],
    ["origem com espaços", { habilitado: "true", origem: ` ${ORIGEM}`, prova: SEGREDO }],
    ["origem com lista", { habilitado: "true", origem: `${ORIGEM},${ORIGEM}`, prova: SEGREDO }],
    ["prova curta", { habilitado: "true", origem: ORIGEM, prova: "curta" }],
    ["prova com espaço", { habilitado: "true", origem: ORIGEM, prova: `${SEGREDO} ${SEGREDO}` }],
    ["prova com caractere de controle", { habilitado: "true", origem: ORIGEM, prova: `${SEGREDO}\n` }],
  ])("falha fechado com configuração incompleta ou inválida: %s", (_nome, ambiente) => {
    expect(avaliarIngressoCidadao(requisicao(REMOTO), ambiente)).toEqual({
      ok: false,
      recusa: "SERVICO_NAO_CONFIGURADO",
    });
  });

  it("aceita origem com porta explícita não padrão", () => {
    const ambiente = { ...AMBIENTE, origem: "https://demo.exemplo.test:8443" };

    expect(avaliarIngressoCidadao(requisicao({ ...REMOTO, origin: "https://demo.exemplo.test:8443" }), ambiente)).toEqual(
      { ok: true, ingresso: "REMOTO" },
    );
  });

  it("classifica como remoto marcador 1, prova remota e Origin exata", () => {
    expect(avaliarIngressoCidadao(requisicao(REMOTO), AMBIENTE)).toEqual({ ok: true, ingresso: "REMOTO" });
  });

  it.each([
    ["ausente", undefined],
    ["vazia", ""],
    ["null", "null"],
    ["divergente", "https://outro.exemplo.test"],
    ["com esquema diferente", "http://demo.exemplo.test"],
    ["com barra final", `${ORIGEM}/`],
    ["com maiúsculas", "https://DEMO.exemplo.test"],
  ])("recusa o ingresso remoto com Origin %s", (_nome, origem) => {
    const headers: Record<string, string> = {
      "x-bff-ingresso-remoto": REMOTO["x-bff-ingresso-remoto"],
      "x-bff-proxy-proof": REMOTO["x-bff-proxy-proof"],
    };
    if (origem !== undefined) {
      headers.origin = origem;
    }

    expect(avaliarIngressoCidadao(requisicao(headers), AMBIENTE)).toEqual({ ok: false, recusa: "ORIGEM_NAO_PERMITIDA" });
  });

  it("recusa Origin duplicada, mesmo com valores idênticos", () => {
    expect(avaliarIngressoCidadao(requisicao({ ...REMOTO, origin: [ORIGEM, ORIGEM] }), AMBIENTE)).toEqual({
      ok: false,
      recusa: "ORIGEM_NAO_PERMITIDA",
    });
  });

  it.each([
    ["prova ausente", { origin: ORIGEM, "x-bff-ingresso-remoto": "1" }],
    ["prova vazia", { ...REMOTO, "x-bff-proxy-proof": "" }],
    ["prova incorreta", { ...REMOTO, "x-bff-proxy-proof": `remoto:${SEGREDO}x` }],
    ["prova com comprimento menor", { ...REMOTO, "x-bff-proxy-proof": "remoto:" }],
    ["prova sem prefixo", { ...REMOTO, "x-bff-proxy-proof": SEGREDO }],
    ["prova com prefixo local no ingresso remoto", { ...REMOTO, "x-bff-proxy-proof": `local:${SEGREDO}` }],
    ["prova duplicada", { ...REMOTO, "x-bff-proxy-proof": [`remoto:${SEGREDO}`, `remoto:${SEGREDO}`] }],
    ["prova combinada", { ...REMOTO, "x-bff-proxy-proof": `remoto:${SEGREDO}, local:${SEGREDO}` }],
    ["marcador com valor diferente de 1", { ...REMOTO, "x-bff-ingresso-remoto": "true" }],
    ["marcador vazio", { ...REMOTO, "x-bff-ingresso-remoto": "" }],
    ["marcador duplicado", { ...REMOTO, "x-bff-ingresso-remoto": ["1", "1"] }],
    ["marcador ausente com prova remota", { origin: ORIGEM, "x-bff-proxy-proof": `remoto:${SEGREDO}` }],
    ["sem nenhum cabeçalho de procedência", { origin: ORIGEM }],
  ])("recusa por procedência: %s", (_nome, headers) => {
    expect(avaliarIngressoCidadao(requisicao(headers), AMBIENTE)).toEqual({
      ok: false,
      recusa: "INGRESSO_NAO_AUTORIZADO",
    });
  });

  it("classifica como local marcador ausente e prova com prefixo local", () => {
    expect(avaliarIngressoCidadao(requisicao({ ...LOCAL, origin: "http://localhost:3000" }), AMBIENTE)).toEqual({
      ok: true,
      ingresso: "LOCAL",
    });
    expect(avaliarIngressoCidadao(requisicao(LOCAL), AMBIENTE)).toEqual({ ok: true, ingresso: "LOCAL" });
  });

  it("rejeita no ramo local a origem remota configurada", () => {
    expect(avaliarIngressoCidadao(requisicao({ ...LOCAL, origin: ORIGEM }), AMBIENTE)).toEqual({
      ok: false,
      recusa: "ORIGEM_NAO_PERMITIDA",
    });
  });

  it("recusa chamadas sem prova quando o modo remoto está habilitado", () => {
    expect(avaliarIngressoCidadao(requisicao({ origin: "http://localhost:3000" }), AMBIENTE)).toEqual({
      ok: false,
      recusa: "INGRESSO_NAO_AUTORIZADO",
    });
  });

  it("não depende de Host nem de cabeçalhos de encaminhamento", () => {
    const headers = {
      ...REMOTO,
      origin: "https://outro.exemplo.test",
      host: "demo.exemplo.test",
      forwarded: `host=${ORIGEM}`,
      "x-forwarded-host": "demo.exemplo.test",
      "x-forwarded-proto": "https",
    };

    expect(avaliarIngressoCidadao(requisicao(headers), AMBIENTE)).toEqual({ ok: false, recusa: "ORIGEM_NAO_PERMITIDA" });
  });
});

describe("lerChaveDeIdempotencia", () => {
  it("devolve AUSENTE sem o cabeçalho", () => {
    expect(lerChaveDeIdempotencia(requisicao())).toEqual({ situacao: "AUSENTE" });
  });

  it.each([CHAVE, CHAVE.toUpperCase(), "6F1c1e0a-3b7d-4C1e-Ba52-0d4f3c2b1a90"])(
    "aceita UUID v4 canônico %s sem alterá-lo",
    (chave) => {
      expect(lerChaveDeIdempotencia(requisicao({ "idempotency-key": chave }))).toEqual({ situacao: "VALIDA", chave });
    },
  );

  it.each([
    ["vazia", ""],
    ["em branco", " "],
    ["malformada", "abc"],
    ["UUID v1", "6f1c1e0a-3b7d-1c1e-9a52-0d4f3c2b1a90"],
    ["UUID v4 com variante inválida", "6f1c1e0a-3b7d-4c1e-1a52-0d4f3c2b1a90"],
    ["com chaves", `{${CHAVE}}`],
    ["sem hifens", CHAVE.replaceAll("-", "")],
    ["com 35 caracteres", CHAVE.slice(1)],
    ["com 37 caracteres", `${CHAVE}a`],
  ])("rejeita chave %s", (_nome, chave) => {
    expect(lerChaveDeIdempotencia(requisicao({ "idempotency-key": chave }))).toEqual({ situacao: "INVALIDA" });
  });

  it("rejeita cabeçalho duplicado e valores combinados", () => {
    expect(lerChaveDeIdempotencia(requisicao({ "idempotency-key": [CHAVE, CHAVE] }))).toEqual({ situacao: "INVALIDA" });
    expect(lerChaveDeIdempotencia(requisicao({ "idempotency-key": `${CHAVE}, ${CHAVE}` }))).toEqual({
      situacao: "INVALIDA",
    });
  });
});

describe("ehJsonUtf8", () => {
  it.each(["application/json", "application/json; charset=utf-8", 'application/json;charset="UTF-8"', "Application/JSON"])(
    "aceita %s",
    (tipo) => {
      expect(ehJsonUtf8(tipo)).toBe(true);
    },
  );

  it.each([null, "", "text/plain", "application/json; charset=iso-8859-1", "application/json; boundary=x", "application/jsonx"])(
    "rejeita %s",
    (tipo) => {
      expect(ehJsonUtf8(tipo)).toBe(false);
    },
  );
});

describe("criarAdmissao", () => {
  function criar(prioridade?: "CONCORRENCIA" | "QUOTA") {
    const relogio = { agora: 0 };
    const admissao = criarAdmissao({
      maxConcorrentes: 4,
      maxPorJanela: 12,
      janelaMs: 60_000,
      agora: () => relogio.agora,
      ...(prioridade === undefined ? {} : { prioridade }),
    });
    return { relogio, admissao };
  }

  it("admite quatro simultâneas e recusa a quinta sem fila", () => {
    const { admissao } = criar();

    const admitidas = Array.from({ length: 4 }, () => admissao.admitir());
    const quinta = admissao.admitir();

    expect(admitidas.every((resultado) => resultado.admitida)).toBe(true);
    expect(quinta).toEqual({ admitida: false, codigo: "CONCORRENCIA_EXCEDIDA" });
  });

  it("libera a vaga uma única vez, mesmo se liberar for chamada repetidamente", () => {
    const { admissao } = criar();
    const [primeira] = Array.from({ length: 4 }, () => admissao.admitir());

    if (primeira?.admitida !== true) throw new Error("admissão esperada");
    primeira.liberar();
    primeira.liberar();
    primeira.liberar();

    expect(admissao.admitir().admitida).toBe(true);
    expect(admissao.admitir()).toEqual({ admitida: false, codigo: "CONCORRENCIA_EXCEDIDA" });
  });

  it("recusa a 13ª admissão na janela móvel com Retry-After até a expiração da mais antiga", () => {
    const { relogio, admissao } = criar();
    for (let i = 0; i < 12; i++) {
      relogio.agora = i * 1000;
      const resultado = admissao.admitir();
      if (resultado.admitida) resultado.liberar();
    }

    relogio.agora = 12_000;
    expect(admissao.admitir()).toEqual({ admitida: false, codigo: "QUOTA_EXCEDIDA", retryAfterSegundos: 48 });

    relogio.agora = 59_001;
    expect(admissao.admitir()).toEqual({ admitida: false, codigo: "QUOTA_EXCEDIDA", retryAfterSegundos: 1 });

    relogio.agora = 60_000;
    expect(admissao.admitir().admitida).toBe(true);
  });

  it("arredonda Retry-After para cima e usa no mínimo um segundo", () => {
    const { relogio, admissao } = criar();
    for (let i = 0; i < 12; i++) {
      const resultado = admissao.admitir();
      if (resultado.admitida) resultado.liberar();
    }

    relogio.agora = 59_999.5;
    expect(admissao.admitir()).toMatchObject({ retryAfterSegundos: 1 });
    relogio.agora = 500;
    expect(admissao.admitir()).toMatchObject({ retryAfterSegundos: 60 });
  });

  it("conta a admissão mesmo que a vaga seja liberada imediatamente após uma falha", () => {
    const { admissao } = criar();

    for (let i = 0; i < 12; i++) {
      const resultado = admissao.admitir();
      if (!resultado.admitida) throw new Error("admissão esperada");
      resultado.liberar();
    }

    expect(admissao.admitir()).toMatchObject({ admitida: false, codigo: "QUOTA_EXCEDIDA" });
  });

  it("prioriza a cota quando ambos os limites estão ativos na prioridade QUOTA", () => {
    const { admissao } = criar("QUOTA");
    for (let i = 0; i < 8; i++) {
      const resultado = admissao.admitir();
      if (resultado.admitida) resultado.liberar();
    }
    Array.from({ length: 4 }, () => admissao.admitir());

    expect(admissao.admitir()).toMatchObject({ admitida: false, codigo: "QUOTA_EXCEDIDA" });
  });

  it("prioriza a concorrência quando ambos os limites estão ativos na prioridade padrão", () => {
    const { admissao } = criar();
    for (let i = 0; i < 8; i++) {
      const resultado = admissao.admitir();
      if (resultado.admitida) resultado.liberar();
    }
    Array.from({ length: 4 }, () => admissao.admitir());

    expect(admissao.admitir()).toEqual({ admitida: false, codigo: "CONCORRENCIA_EXCEDIDA" });
  });

  it("não retém mais instantes que o limite da janela", () => {
    const { relogio, admissao } = criar();

    for (let i = 0; i < 500; i++) {
      relogio.agora = i * 10_000;
      const resultado = admissao.admitir();
      if (resultado.admitida) resultado.liberar();
      expect(admissao.instantesRetidos()).toBeLessThanOrEqual(12);
    }
  });

  it("mantém instâncias independentes entre si", () => {
    const registro = criar().admissao;
    const sugestao = criar().admissao;
    for (let i = 0; i < 12; i++) {
      const resultado = registro.admitir();
      if (resultado.admitida) resultado.liberar();
    }

    expect(registro.admitir()).toMatchObject({ admitida: false });
    expect(sugestao.admitir().admitida).toBe(true);
  });
});
