import "server-only";

import { createHash } from "node:crypto";

export type CodigoErroAutenticacao =
  | "CSRF_INVALIDO"
  | "TRANSACAO_INVALIDA"
  | "LOGIN_EM_ANDAMENTO"
  | "SESSAO_JA_AUTENTICADA"
  | "SESSAO_AUSENTE"
  | "PERFIL_NAO_PREPARADO"
  | "VINCULO_SESSAO_INVALIDO"
  | "AUTENTICACAO_REJEITADA"
  | "PROVEDOR_INDISPONIVEL"
  | "CAPACIDADE_ESGOTADA"
  | "SERVICO_NAO_CONFIGURADO"
  | "ERRO_INTERNO";

const ERROS: Record<CodigoErroAutenticacao, { status: number; mensagem: string }> = {
  CSRF_INVALIDO: { status: 403, mensagem: "A requisição não passou na validação de segurança." },
  TRANSACAO_INVALIDA: {
    status: 400,
    mensagem: "A transação de autenticação é inválida, expirou ou já foi utilizada.",
  },
  LOGIN_EM_ANDAMENTO: { status: 409, mensagem: "Já existe um login em andamento neste navegador." },
  SESSAO_JA_AUTENTICADA: {
    status: 409,
    mensagem: "Já existe uma sessão profissional ativa neste navegador. Encerre-a antes de iniciar outra autenticação.",
  },
  SESSAO_AUSENTE: { status: 401, mensagem: "A sessão está ausente, é inválida ou expirou." },
  PERFIL_NAO_PREPARADO: {
    status: 409,
    mensagem: "O navegador não está preparado para iniciar a autenticação profissional com segurança.",
  },
  VINCULO_SESSAO_INVALIDO: {
    status: 403,
    mensagem: "A requisição não corresponde à sessão profissional apresentada.",
  },
  AUTENTICACAO_REJEITADA: { status: 401, mensagem: "A autenticação não pôde ser concluída." },
  PROVEDOR_INDISPONIVEL: { status: 503, mensagem: "O serviço de identidade está indisponível." },
  CAPACIDADE_ESGOTADA: { status: 503, mensagem: "O serviço está temporariamente sem capacidade." },
  SERVICO_NAO_CONFIGURADO: { status: 503, mensagem: "A autenticação profissional não está configurada." },
  ERRO_INTERNO: { status: 500, mensagem: "Não foi possível processar a requisição." },
};

const CABECALHOS_BASE = {
  "Cache-Control": "no-store",
  "Referrer-Policy": "no-referrer",
  "X-Content-Type-Options": "nosniff",
} as const;

function cabecalhos(cookies: readonly string[], extras: Record<string, string> = {}): Headers {
  const headers = new Headers({ ...CABECALHOS_BASE, ...extras });
  for (const cookie of cookies) {
    headers.append("Set-Cookie", cookie);
  }
  return headers;
}

export function respostaJson(status: number, corpo: unknown, cookies: readonly string[] = []): Response {
  return new Response(JSON.stringify(corpo), {
    status,
    headers: cabecalhos(cookies, { "Content-Type": "application/json; charset=utf-8" }),
  });
}

const codigosDasRespostasDeErro = new WeakMap<Response, CodigoErroAutenticacao>();

export function respostaErro(codigo: CodigoErroAutenticacao, cookies: readonly string[] = []): Response {
  const { status, mensagem } = ERROS[codigo];
  const corpo = codigo === "SESSAO_AUSENTE" ? { autenticado: false, codigo, mensagem } : { codigo, mensagem };
  const resposta = respostaJson(status, corpo, cookies);
  codigosDasRespostasDeErro.set(resposta, codigo);
  return resposta;
}

const QUALIDADE_VALIDA = /^(?:0(?:\.\d{0,3})?|1(?:\.0{0,3})?)$/;

type FaixaAceita = { tipo: string; subtipo: string; qualidade: number };

function dividirFaixas(accept: string): string[][] | null {
  const faixas: string[][] = [];
  let partes: string[] = [];
  let atual = "";
  let entreAspas = false;
  let escapado = false;
  for (const caractere of accept) {
    if (entreAspas) {
      atual += caractere;
      if (escapado) {
        escapado = false;
      } else if (caractere === "\\") {
        escapado = true;
      } else if (caractere === '"') {
        entreAspas = false;
      }
    } else if (caractere === '"') {
      entreAspas = true;
      atual += caractere;
    } else if (caractere === ";" || caractere === ",") {
      partes.push(atual);
      atual = "";
      if (caractere === ",") {
        faixas.push(partes);
        partes = [];
      }
    } else {
      atual += caractere;
    }
  }
  if (entreAspas) {
    return null;
  }
  partes.push(atual);
  faixas.push(partes);
  return faixas;
}

function faixasAceitas(accept: string): FaixaAceita[] {
  const faixas: FaixaAceita[] = [];
  for (const item of dividirFaixas(accept) ?? []) {
    const [midia = "", ...parametros] = item.map((parte) => parte.trim());
    const [tipo, subtipo, ...excedente] = midia.toLowerCase().split("/");
    if (!tipo || !subtipo || excedente.length > 0) {
      continue;
    }
    let qualidade = 1;
    let qualidadeInformada = false;
    let valida = true;
    for (const parametro of parametros) {
      const separador = parametro.indexOf("=");
      const nome = (separador < 0 ? parametro : parametro.slice(0, separador)).trim().toLowerCase();
      if (nome !== "q") {
        continue;
      }
      const valor = separador < 0 ? "" : parametro.slice(separador + 1).trim();
      if (qualidadeInformada || !QUALIDADE_VALIDA.test(valor)) {
        valida = false;
        break;
      }
      qualidadeInformada = true;
      qualidade = Number(valor);
    }
    if (valida) {
      faixas.push({ tipo, subtipo, qualidade });
    }
  }
  return faixas;
}

function qualidadeAtribuida(faixas: readonly FaixaAceita[], tipo: string, subtipo: string): number {
  let especificidade = -1;
  let qualidade = 0;
  for (const faixa of faixas) {
    const nivel =
      faixa.tipo === tipo && faixa.subtipo === subtipo
        ? 2
        : faixa.tipo === tipo && faixa.subtipo === "*"
          ? 1
          : faixa.tipo === "*" && faixa.subtipo === "*"
            ? 0
            : -1;
    if (nivel > especificidade) {
      especificidade = nivel;
      qualidade = faixa.qualidade;
    }
  }
  return qualidade;
}

export function preferenciaPorHtml(accept: string | null): boolean {
  if (!accept) {
    return false;
  }
  const faixas = faixasAceitas(accept);
  const html = faixas.find((faixa) => faixa.tipo === "text" && faixa.subtipo === "html");
  return html !== undefined && html.qualidade > qualidadeAtribuida(faixas, "application", "json");
}

const ESTILO_DOCUMENTO_ERRO =
  'body{margin:0;font-family:system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;line-height:1.5}' +
  "main{max-width:40rem;margin:0 auto;padding:1.5rem 1rem}" +
  "a{font-weight:600}a:focus-visible{outline:3px solid currentColor;outline-offset:2px}";

const POLITICA_DOCUMENTO_ERRO = [
  "default-src 'none'",
  `style-src 'sha256-${createHash("sha256").update(ESTILO_DOCUMENTO_ERRO, "utf8").digest("base64")}'`,
  "img-src 'self'",
  "base-uri 'none'",
  "form-action 'none'",
  "frame-ancestors 'none'",
].join("; ");

const CABECALHOS_SUBSTITUIDOS_NO_HTML: ReadonlySet<string> = new Set(["content-type", "content-length", "set-cookie"]);

function escaparHtml(texto: string): string {
  return texto
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function documentoErro(codigo: CodigoErroAutenticacao): string {
  const { status, mensagem } = ERROS[codigo];
  return [
    "<!doctype html>",
    '<html lang="pt-BR">',
    "<head>",
    '<meta charset="utf-8">',
    '<meta name="viewport" content="width=device-width, initial-scale=1">',
    '<meta name="color-scheme" content="light dark">',
    '<meta name="robots" content="noindex">',
    '<link rel="icon" href="/icon.png" type="image/png">',
    "<title>Acesso profissional não concluído</title>",
    `<style>${ESTILO_DOCUMENTO_ERRO}</style>`,
    "</head>",
    "<body>",
    "<main>",
    "<h1>Acesso profissional não concluído</h1>",
    `<p>${escaparHtml(mensagem)}</p>`,
    `<p>Código do erro: <code>${escaparHtml(codigo)}</code> (HTTP ${status}).</p>`,
    "<p>Protótipo acadêmico, sem integração operacional com o SAMU.</p>",
    '<p><a href="/profissional">Voltar à área profissional</a></p>',
    "</main>",
    "</body>",
    "</html>",
    "",
  ].join("\n");
}

export function respostaErroEmHtml(resposta: Response): Response {
  const codigo = codigosDasRespostasDeErro.get(resposta);
  if (codigo === undefined) {
    return resposta;
  }
  const headers = new Headers();
  for (const [nome, valor] of resposta.headers) {
    if (!CABECALHOS_SUBSTITUIDOS_NO_HTML.has(nome)) {
      headers.append(nome, valor);
    }
  }
  for (const cookie of resposta.headers.getSetCookie()) {
    headers.append("Set-Cookie", cookie);
  }
  headers.set("Content-Type", "text/html; charset=utf-8");
  headers.set("Content-Security-Policy", POLITICA_DOCUMENTO_ERRO);
  return new Response(documentoErro(codigo), { status: resposta.status, headers });
}

export function respostaSemConteudo(cookies: readonly string[]): Response {
  return new Response(null, { status: 204, headers: cabecalhos(cookies) });
}

export function respostaMetodoNaoPermitido(permitido: string): Response {
  return new Response(null, { status: 405, headers: cabecalhos([], { Allow: permitido }) });
}

export function respostaRedirecionamento(destino: string, cookies: readonly string[]): Response {
  return new Response(null, { status: 303, headers: cabecalhos(cookies, { Location: destino }) });
}
