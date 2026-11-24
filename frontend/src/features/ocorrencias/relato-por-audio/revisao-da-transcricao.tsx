"use client";

import { useId, useState, type KeyboardEvent } from "react";

import { TAMANHO_MAXIMO_DESCRICAO, removerEspacosComoJava } from "../../../lib/ocorrencias/validacao";
import estilos from "../registrar-ocorrencia-form.module.css";
import type {
  AplicadorDeTranscricao,
  ModoDeAplicacao,
  MotivoDeRecusa,
} from "./aplicacao-da-transcricao";

type Tentativa =
  | {
      readonly tipo: "aplicada";
      readonly texto: string;
      readonly descricao: string;
      readonly semOpcoes: boolean;
    }
  | {
      readonly tipo: "recusada";
      readonly motivo: MotivoDeRecusa;
      readonly texto: string;
      readonly descricao: string;
      readonly modo: ModoDeAplicacao;
    };

type Props = {
  readonly textoInicial: string;
  readonly descricaoAtual: string;
  readonly aoAplicar: AplicadorDeTranscricao;
  readonly bloqueada: boolean;
};

const AVISO_DA_TRANSCRICAO =
  "Este texto foi produzido por transcrição automática. Ele pode conter erros e não é diagnóstico nem informação clínica validada. Leia, corrija o que for preciso e só depois use o texto na descrição. Nada é aplicado à descrição sem a sua confirmação.";

const AVISO_DE_DESCARTE = "Descartar a gravação ou gravar novamente descarta também este texto.";

const TEXTO_APLICADO = "Texto aplicado à descrição. Confira a descrição antes de registrar a ocorrência.";

function mensagemDaRecusa(motivo: MotivoDeRecusa, modo: ModoDeAplicacao, semOpcoes: boolean): string {
  switch (motivo) {
    case "texto-vazio":
      return "Informe um texto antes de aplicar. A descrição não foi alterada.";
    case "caractere-invalido":
      return "O texto ou a descrição contém um caractere que não é permitido. Remova-o e tente novamente. A descrição não foi alterada.";
    case "excede-limite": {
      const alternativa = modo === "acrescentar" && !semOpcoes ? " ou escolha Substituir descrição" : "";
      return `Não foi possível aplicar: a descrição ficaria com mais de ${TAMANHO_MAXIMO_DESCRICAO} caracteres. A descrição não foi alterada. Reduza o texto acima${alternativa}.`;
    }
  }
}

function impedirEnvioPorEnter(evento: KeyboardEvent<HTMLInputElement>): void {
  if (evento.key === "Enter") {
    evento.preventDefault();
  }
}

export function RevisaoDaTranscricao({ textoInicial, descricaoAtual, aoAplicar, bloqueada }: Props) {
  const base = useId();
  const [texto, setTexto] = useState(textoInicial);
  const [modo, setModo] = useState<ModoDeAplicacao | undefined>(undefined);
  const [tentativa, setTentativa] = useState<Tentativa | undefined>(undefined);

  const textoVazio = removerEspacosComoJava(texto) === "";
  const descricaoVazia = removerEspacosComoJava(descricaoAtual) === "";

  const vigente =
    tentativa !== undefined && tentativa.texto === texto && tentativa.descricao === descricaoAtual ? tentativa : undefined;
  const jaAplicado = vigente?.tipo === "aplicada";
  const semOpcoes = descricaoVazia || (vigente?.tipo === "aplicada" && vigente.semOpcoes);
  const modoEfetivo: ModoDeAplicacao | undefined = semOpcoes ? "acrescentar" : modo;
  const recusa = vigente?.tipo === "recusada" && vigente.modo === modoEfetivo ? vigente : undefined;

  function aplicar(): void {
    if (modoEfetivo === undefined || bloqueada || textoVazio || jaAplicado) {
      return;
    }
    const resultado = aoAplicar(texto, modoEfetivo);
    setTentativa(
      resultado.ok
        ? { tipo: "aplicada", texto, descricao: resultado.descricao, semOpcoes }
        : { tipo: "recusada", motivo: resultado.motivo, texto, descricao: descricaoAtual, modo: modoEfetivo },
    );
  }

  const nomeDasOpcoes = `${base}-modo`;

  return (
    <div role="group" aria-labelledby={`${base}-titulo`} className={estilos.revisao}>
      <p id={`${base}-titulo`} className={estilos.tituloRevisao}>
        Revisão da transcrição
      </p>
      <p id={`${base}-aviso`} className={estilos.dica}>
        {AVISO_DA_TRANSCRICAO}
      </p>

      <div className={estilos.campo}>
        <label htmlFor={`${base}-texto`}>Texto transcrito para revisão</label>
        <textarea
          id={`${base}-texto`}
          rows={6}
          value={texto}
          onChange={(evento) => setTexto(evento.target.value)}
          data-foco="primario"
          aria-describedby={`${base}-aviso ${base}-descarte`}
        />
        <p id={`${base}-descarte`} className={estilos.dica}>
          {AVISO_DE_DESCARTE}
        </p>
      </div>

      {semOpcoes ? null : (
        <fieldset className={estilos.opcoes}>
          <legend>A descrição já tem conteúdo. Como usar este texto?</legend>
          <div className={estilos.opcao}>
            <label htmlFor={`${base}-acrescentar`} className={estilos.rotuloOpcao}>
              <input
                type="radio"
                id={`${base}-acrescentar`}
                name={nomeDasOpcoes}
                checked={modo === "acrescentar"}
                onChange={() => setModo("acrescentar")}
                onKeyDown={impedirEnvioPorEnter}
                aria-describedby={`${base}-acrescentar-dica`}
              />
              <span>Acrescentar à descrição</span>
            </label>
            <p id={`${base}-acrescentar-dica`} className={estilos.dica}>
              Mantém o que você escreveu e coloca o texto abaixo dele.
            </p>
          </div>
          <div className={estilos.opcao}>
            <label htmlFor={`${base}-substituir`} className={estilos.rotuloOpcao}>
              <input
                type="radio"
                id={`${base}-substituir`}
                name={nomeDasOpcoes}
                checked={modo === "substituir"}
                onChange={() => setModo("substituir")}
                onKeyDown={impedirEnvioPorEnter}
                aria-describedby={`${base}-substituir-dica`}
              />
              <span>Substituir descrição</span>
            </label>
            <p id={`${base}-substituir-dica`} className={estilos.dica}>
              O conteúdo atual da descrição será removido e trocado por este texto.
            </p>
          </div>
        </fieldset>
      )}

      {textoVazio ? <p className={estilos.dica}>Informe um texto para poder usá-lo na descrição.</p> : null}
      {!semOpcoes && modo === undefined ? (
        <p className={estilos.dica}>Escolha uma das opções acima para poder aplicar o texto.</p>
      ) : null}

      <div className={estilos.acoes}>
        <button
          type="button"
          className={estilos.botaoSecundario}
          disabled={bloqueada || textoVazio || modoEfetivo === undefined}
          aria-disabled={jaAplicado ? true : undefined}
          onClick={aplicar}
        >
          {semOpcoes ? "Usar na descrição" : "Aplicar à descrição"}
        </button>
      </div>

      <div aria-live="polite" aria-atomic="true" className={estilos.regiaoLocalizacao}>
        {jaAplicado ? <p>{TEXTO_APLICADO}</p> : null}
        {recusa !== undefined ? (
          <p className={estilos.falhaLocalizacao}>
            <span aria-hidden="true">⚠ </span>
            {mensagemDaRecusa(recusa.motivo, recusa.modo, semOpcoes)}
          </p>
        ) : null}
      </div>
    </div>
  );
}
