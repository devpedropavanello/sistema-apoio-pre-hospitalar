import {
  TAMANHO_MAXIMO_DESCRICAO,
  contarPontosDeCodigo,
  removerEspacosComoJava,
} from "../../../lib/ocorrencias/validacao";

export type ModoDeAplicacao = "acrescentar" | "substituir";

export type MotivoDeRecusa = "texto-vazio" | "excede-limite" | "caractere-invalido";

export type ResultadoDaAplicacao =
  | { readonly ok: true; readonly descricao: string }
  | { readonly ok: false; readonly motivo: MotivoDeRecusa };

export type AplicadorDeTranscricao = (texto: string, modo: ModoDeAplicacao) => ResultadoDaAplicacao;

const SEPARADOR = "\n\n";
const ESPACOS_FINAIS = /\s+$/u;

export function combinarDescricao(
  descricaoAtual: string,
  textoRevisado: string,
  modo: ModoDeAplicacao,
): ResultadoDaAplicacao {
  const texto = removerEspacosComoJava(textoRevisado);
  if (texto === "") {
    return { ok: false, motivo: "texto-vazio" };
  }

  const base = modo === "acrescentar" ? descricaoAtual.replace(ESPACOS_FINAIS, "") : "";
  const descricao = removerEspacosComoJava(base) === "" ? texto : `${base}${SEPARADOR}${texto}`;

  if (removerEspacosComoJava(descricao).includes("\u0000")) {
    return { ok: false, motivo: "caractere-invalido" };
  }

  if (contarPontosDeCodigo(removerEspacosComoJava(descricao)) > TAMANHO_MAXIMO_DESCRICAO) {
    return { ok: false, motivo: "excede-limite" };
  }
  return { ok: true, descricao };
}
