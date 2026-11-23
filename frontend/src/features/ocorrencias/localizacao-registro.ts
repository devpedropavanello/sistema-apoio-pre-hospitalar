import type { LocalizacaoRegistro, OrigemEndereco } from "../../lib/ocorrencias/tipos";
import {
  TAMANHO_MAXIMO_ENDERECO,
  contarPontosDeCodigo,
  removerEspacosComoJava,
} from "../../lib/ocorrencias/validacao";

export type Confirmacao = "pendente" | "confirmado" | "invalidada";

export type ProvenienciaEndereco =
  | { readonly tipo: "manual" }
  | { readonly tipo: "sugestao"; readonly base: string; readonly capturaAnterior: boolean };

export type EnderecoDoRascunho = {
  readonly texto: string;
  readonly proveniencia: ProvenienciaEndereco;
  readonly confirmacao: Confirmacao;
};

export type CapturaDoDispositivo = {
  readonly latitude: number;
  readonly longitude: number;
  readonly precisaoMetros?: number;
};

export type RascunhoLocalizacao = {
  readonly dispositivoNoLocal: boolean | undefined;
  readonly captura: CapturaDoDispositivo | undefined;
  readonly endereco: EnderecoDoRascunho;
};

export type ProblemaDoEndereco = "SEM_TEXTO" | "TAMANHO_EXCEDIDO" | "FORMATO_INVALIDO";

export type PendenciaLocalizacao = "DECLARACAO_NECESSARIA" | "ENDERECO_NAO_CONFIRMADO" | "LOCALIZACAO_INSUFICIENTE";

export type ProjecaoLocalizacao =
  | { readonly ok: true; readonly localizacao: LocalizacaoRegistro }
  | { readonly ok: false; readonly pendencias: readonly PendenciaLocalizacao[] };

const MANUAL: ProvenienciaEndereco = { tipo: "manual" };

export const ENDERECO_VAZIO: EnderecoDoRascunho = { texto: "", proveniencia: MANUAL, confirmacao: "pendente" };

export function precisaoValida(valor: unknown): valor is number {
  return typeof valor === "number" && Number.isFinite(valor) && valor >= 0;
}

function preenchido(texto: string): boolean {
  return removerEspacosComoJava(texto) !== "";
}

export function enderecoPreenchido(endereco: EnderecoDoRascunho): boolean {
  return preenchido(endereco.texto);
}

export function editarEndereco(atual: EnderecoDoRascunho, texto: string): EnderecoDoRascunho {
  if (!preenchido(texto)) {
    return { texto, proveniencia: atual.proveniencia, confirmacao: "pendente" };
  }
  const confirmacao = atual.confirmacao === "confirmado" ? "invalidada" : atual.confirmacao;
  return { texto, proveniencia: atual.proveniencia, confirmacao };
}

export function aplicarSugestao(sugestao: string): EnderecoDoRascunho {
  return {
    texto: sugestao,
    proveniencia: { tipo: "sugestao", base: sugestao, capturaAnterior: false },
    confirmacao: "pendente",
  };
}

export function enderecoDeCapturaAnterior(endereco: EnderecoDoRascunho): boolean {
  return enderecoPreenchido(endereco) && endereco.proveniencia.tipo === "sugestao" && endereco.proveniencia.capturaAnterior;
}

export function informarOutroEndereco(): EnderecoDoRascunho {
  return ENDERECO_VAZIO;
}

export function problemaDoEndereco(texto: string): ProblemaDoEndereco | undefined {
  const normalizado = removerEspacosComoJava(texto);
  if (normalizado === "") return "SEM_TEXTO";
  if (contarPontosDeCodigo(normalizado) > TAMANHO_MAXIMO_ENDERECO) return "TAMANHO_EXCEDIDO";
  if (normalizado.includes("\u0000")) return "FORMATO_INVALIDO";
  return undefined;
}

export function confirmarEndereco(
  atual: EnderecoDoRascunho,
): { readonly ok: true; readonly endereco: EnderecoDoRascunho } | { readonly ok: false; readonly problema: ProblemaDoEndereco } {
  const problema = problemaDoEndereco(atual.texto);
  if (problema !== undefined) {
    return { ok: false, problema };
  }
  if (atual.proveniencia.tipo === "sugestao" && atual.proveniencia.capturaAnterior) {
    return {
      ok: true,
      endereco: { ...atual, proveniencia: { ...atual.proveniencia, capturaAnterior: false }, confirmacao: "confirmado" },
    };
  }
  return { ok: true, endereco: atual.confirmacao === "confirmado" ? atual : { ...atual, confirmacao: "confirmado" } };
}

function revisarConfirmacao(atual: EnderecoDoRascunho): EnderecoDoRascunho {
  return atual.confirmacao === "confirmado" ? { ...atual, confirmacao: "invalidada" } : atual;
}

export function revisarAposNovaCaptura(atual: EnderecoDoRascunho): EnderecoDoRascunho {
  if (atual.proveniencia.tipo !== "sugestao") return atual;
  return { ...revisarConfirmacao(atual), proveniencia: { ...atual.proveniencia, capturaAnterior: true } };
}

export function declararDispositivo(atual: RascunhoLocalizacao, dispositivoNoLocal: boolean): RascunhoLocalizacao {
  if (!dispositivoNoLocal) {
    return { dispositivoNoLocal, captura: undefined, endereco: revisarConfirmacao(atual.endereco) };
  }
  return { ...atual, dispositivoNoLocal };
}

export function origemDoEndereco(endereco: EnderecoDoRascunho): OrigemEndereco | undefined {
  if (!enderecoPreenchido(endereco)) return undefined;
  const { proveniencia } = endereco;
  if (proveniencia.tipo === "manual") return "MANUAL";
  return removerEspacosComoJava(endereco.texto) === removerEspacosComoJava(proveniencia.base)
    ? "SUGESTAO"
    : "SUGESTAO_CORRIGIDA";
}

export function pendenciasDaLocalizacao(rascunho: RascunhoLocalizacao): PendenciaLocalizacao[] {
  const { dispositivoNoLocal, captura, endereco } = rascunho;
  const pendencias: PendenciaLocalizacao[] = [];
  const temTexto = enderecoPreenchido(endereco);
  if (captura !== undefined && dispositivoNoLocal !== true) {
    pendencias.push("DECLARACAO_NECESSARIA");
  }
  if (temTexto && endereco.confirmacao !== "confirmado") {
    pendencias.push("ENDERECO_NAO_CONFIRMADO");
  }
  if (!temTexto && captura === undefined) {
    pendencias.push("LOCALIZACAO_INSUFICIENTE");
  }
  return pendencias;
}

export function projetarLocalizacao(rascunho: RascunhoLocalizacao): ProjecaoLocalizacao {
  const pendencias = pendenciasDaLocalizacao(rascunho);
  if (pendencias.length > 0) {
    return { ok: false, pendencias };
  }

  const { dispositivoNoLocal, captura, endereco } = rascunho;
  const localizacao: LocalizacaoRegistro = {};
  if (captura !== undefined) {
    localizacao.latitude = captura.latitude;
    localizacao.longitude = captura.longitude;
    if (precisaoValida(captura.precisaoMetros)) {
      localizacao.precisaoMetros = captura.precisaoMetros;
    }
    localizacao.origemCoordenadas = "DISPOSITIVO";
  }
  if (dispositivoNoLocal !== undefined) {
    localizacao.dispositivoNoLocal = dispositivoNoLocal;
  }
  const origemEndereco = origemDoEndereco(endereco);
  if (origemEndereco !== undefined) {
    localizacao.enderecoInformado = endereco.texto;
    localizacao.origemEndereco = origemEndereco;
    localizacao.enderecoConfirmado = true;
  }
  return { ok: true, localizacao };
}

export function localizacaoInformada(rascunho: RascunhoLocalizacao): LocalizacaoRegistro {
  const { captura, endereco } = rascunho;
  const localizacao: LocalizacaoRegistro = {};
  if (enderecoPreenchido(endereco)) {
    localizacao.enderecoInformado = endereco.texto;
  }
  if (captura !== undefined) {
    localizacao.latitude = captura.latitude;
    localizacao.longitude = captura.longitude;
  }
  return localizacao;
}
