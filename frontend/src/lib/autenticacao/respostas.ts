import "server-only";

export type CodigoErroAutenticacao =
  | "CSRF_INVALIDO"
  | "TRANSACAO_INVALIDA"
  | "LOGIN_EM_ANDAMENTO"
  | "SESSAO_JA_AUTENTICADA"
  | "SESSAO_AUSENTE"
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

export function respostaErro(codigo: CodigoErroAutenticacao, cookies: readonly string[] = []): Response {
  const { status, mensagem } = ERROS[codigo];
  const corpo = codigo === "SESSAO_AUSENTE" ? { autenticado: false, codigo, mensagem } : { codigo, mensagem };
  return respostaJson(status, corpo, cookies);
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
