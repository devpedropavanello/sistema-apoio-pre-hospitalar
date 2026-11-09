import "server-only";

export const CAMINHO_CALLBACK = "/api/profissional/auth/callback";

const ACR_MINIMO_PERMITIDO = 2;
const MENSAGEM_PADRAO = "A configuração de autenticação profissional está ausente ou inválida.";

export type CodigoErroConfiguracao =
  | "AMBIENTE_INVALIDO"
  | "ISSUER_AUSENTE"
  | "ISSUER_INVALIDO"
  | "ORIGEM_PUBLICA_AUSENTE"
  | "ORIGEM_PUBLICA_INVALIDA"
  | "CLIENT_ID_AUSENTE"
  | "CLIENT_SECRET_AUSENTE"
  | "ACR_MINIMO_INVALIDO";

export class ConfiguracaoProfissionalError extends Error {
  readonly codigo: CodigoErroConfiguracao;

  constructor(codigo: CodigoErroConfiguracao) {
    super(MENSAGEM_PADRAO);
    this.name = "ConfiguracaoProfissionalError";
    this.codigo = codigo;
  }
}

export type AmbienteProfissional = Readonly<Record<string, string | undefined>>;

export type ConfiguracaoProfissional = {
  readonly issuer: string;
  readonly origemPublica: string;
  readonly urlCallback: string;
  readonly clientId: string;
  readonly clientSecret: string;
  readonly acrMinimo: number;
};

function textoObrigatorio(valor: string | undefined, codigo: CodigoErroConfiguracao): string {
  const texto = valor?.trim();
  if (!texto) {
    throw new ConfiguracaoProfissionalError(codigo);
  }
  return texto;
}

function urlHttpsSemAdicionais(texto: string, codigo: CodigoErroConfiguracao): URL {
  if (/[?#]/.test(texto)) {
    throw new ConfiguracaoProfissionalError(codigo);
  }
  let url: URL;
  try {
    url = new URL(texto);
  } catch {
    throw new ConfiguracaoProfissionalError(codigo);
  }
  if (url.protocol !== "https:" || url.hostname === "" || url.username !== "" || url.password !== "") {
    throw new ConfiguracaoProfissionalError(codigo);
  }
  return url;
}

function lerIssuer(valor: string | undefined): string {
  const texto = textoObrigatorio(valor, "ISSUER_AUSENTE");
  urlHttpsSemAdicionais(texto, "ISSUER_INVALIDO");
  return texto;
}

function lerOrigemPublica(valor: string | undefined): string {
  const texto = textoObrigatorio(valor, "ORIGEM_PUBLICA_AUSENTE");
  const url = urlHttpsSemAdicionais(texto, "ORIGEM_PUBLICA_INVALIDA");
  if (url.pathname !== "/") {
    throw new ConfiguracaoProfissionalError("ORIGEM_PUBLICA_INVALIDA");
  }
  return url.origin;
}

function lerAcrMinimo(valor: string | undefined): number {
  if (valor === undefined) {
    return ACR_MINIMO_PERMITIDO;
  }
  const texto = valor.trim();
  const acr = /^\d{1,3}$/.test(texto) ? Number(texto) : Number.NaN;
  if (!Number.isInteger(acr) || acr < ACR_MINIMO_PERMITIDO) {
    throw new ConfiguracaoProfissionalError("ACR_MINIMO_INVALIDO");
  }
  return acr;
}

export function obterConfiguracaoProfissional(env: AmbienteProfissional = process.env): ConfiguracaoProfissional {
  if (typeof window !== "undefined") {
    throw new ConfiguracaoProfissionalError("AMBIENTE_INVALIDO");
  }

  const issuer = lerIssuer(env.BFF_OIDC_ISSUER);
  const origemPublica = lerOrigemPublica(env.BFF_PUBLIC_ORIGIN);
  const clientId = textoObrigatorio(env.BFF_OIDC_CLIENT_ID, "CLIENT_ID_AUSENTE");
  const clientSecret = textoObrigatorio(env.BFF_OIDC_CLIENT_SECRET, "CLIENT_SECRET_AUSENTE");
  const acrMinimo = lerAcrMinimo(env.BFF_OIDC_MINIMUM_ACR);

  return {
    issuer,
    origemPublica,
    urlCallback: new URL(CAMINHO_CALLBACK, origemPublica).href,
    clientId,
    clientSecret,
    acrMinimo,
  };
}
