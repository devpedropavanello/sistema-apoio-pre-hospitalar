"use client";

import { useEffect, useId, useRef, useState, type FormEvent, type MouseEvent, type ReactNode } from "react";

import { IconePublico } from "../ocorrencias/icone-publico";
import estilos from "./area-profissional.module.css";
import type { CodigoRejeicaoObservacoes } from "./cliente-bff";

export type DesfechoEnvio =
  { tipo: "campo"; codigo: CodigoRejeicaoObservacoes } | { tipo: "voltar-edicao" } | { tipo: "permanecer" };

export type FaseAvaliacao = "livre" | "enviando" | "ocupada";

const MENSAGENS_CAMPO: Record<CodigoRejeicaoObservacoes, string> = {
  OBRIGATORIO: "As observações são obrigatórias.",
  TAMANHO_EXCEDIDO:
    "As observações excedem o limite de 4.000 caracteres (pontos de código Unicode) aceito pelo serviço, contado depois de remover os espaços das bordas.",
  FORMATO_INVALIDO: "As observações contêm caracteres não permitidos pelo serviço.",
};

type Pictograma = "prancheta" | "revisar" | "editar" | "atencao";

const TRACOS: Record<Pictograma, ReactNode> = {
  prancheta: (
    <>
      <path d="M9 4.5H6.5A1.5 1.5 0 0 0 5 6v13.5A1.5 1.5 0 0 0 6.5 21h11a1.5 1.5 0 0 0 1.5-1.5V6a1.5 1.5 0 0 0-1.5-1.5H15" />
      <path d="M9 3h6v3H9zM8.5 11h7M8.5 15h5" />
    </>
  ),
  revisar: (
    <>
      <path d="M13 3H6.5A1.5 1.5 0 0 0 5 4.5v15A1.5 1.5 0 0 0 6.5 21H10M13 3l5 5v2.5M13 3v5h5" />
      <circle cx="15.5" cy="15.5" r="3" />
      <path d="M17.7 17.7 20.5 20.5" />
    </>
  ),
  editar: <path d="M4 20h4L19 9a2.8 2.8 0 0 0-4-4L4 16zM13.5 6.5l4 4" />,
  atencao: (
    <>
      <path d="M12 3.8 21 19.5H3z" />
      <path d="M12 10v4M12 16.8v.1" />
    </>
  ),
};

function PictogramaAvaliacao({ nome, className }: { readonly nome: Pictograma; readonly className?: string }) {
  return (
    <svg
      className={className ?? estilos.pictograma}
      viewBox="0 0 24 24"
      width="24"
      height="24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
    >
      {TRACOS[nome]}
    </svg>
  );
}

type Props = {
  idOcorrencia: string;
  fase: FaseAvaliacao;
  bloqueada: boolean;
  incertezaAnterior: boolean;
  aoConfirmar: (observacoes: string) => Promise<DesfechoEnvio>;
};

type Etapa = "edicao" | "revisao";

type Foco = "campo" | "titulo" | null;

export function AvaliarOcorrenciaForm({ idOcorrencia, fase, bloqueada, incertezaAnterior, aoConfirmar }: Props) {
  const idCampo = useId();
  const idDica = useId();
  const idErro = useId();
  const [etapa, setEtapa] = useState<Etapa>("edicao");
  const [texto, setTexto] = useState("");
  const [erro, setErro] = useState<CodigoRejeicaoObservacoes | null>(null);
  const campoRef = useRef<HTMLTextAreaElement>(null);
  const tituloRef = useRef<HTMLHeadingElement>(null);
  const foco = useRef<Foco>(null);

  const emEnvio = fase === "enviando";
  const travada = fase !== "livre" || bloqueada;

  useEffect(() => {
    if (foco.current === "campo") {
      campoRef.current?.focus();
    } else if (foco.current === "titulo") {
      tituloRef.current?.focus();
    }
    foco.current = null;
  }, [etapa, erro]);

  function revisar(evento: FormEvent<HTMLFormElement>): void {
    evento.preventDefault();
    if (travada) {
      return;
    }
    foco.current = texto === "" ? "campo" : "titulo";
    if (texto === "") {
      setErro("OBRIGATORIO");
      return;
    }
    setErro(null);
    setEtapa("revisao");
  }

  async function confirmar(evento: FormEvent<HTMLFormElement>): Promise<void> {
    evento.preventDefault();
    if (travada) {
      return;
    }
    const desfecho = await aoConfirmar(texto);
    if (desfecho.tipo === "campo") {
      foco.current = "campo";
      setErro(desfecho.codigo);
      setEtapa("edicao");
    } else if (desfecho.tipo === "voltar-edicao") {
      foco.current = "campo";
      setEtapa("edicao");
    }
  }

  function aoClicarConfirmar(evento: MouseEvent<HTMLButtonElement>): void {
    if (evento.detail > 1) {
      evento.preventDefault();
    }
  }

  function voltar(): void {
    foco.current = "campo";
    setEtapa("edicao");
  }

  const aviso = incertezaAnterior ? (
    <div className={`${estilos.feedback} ${estilos.atencao}`} data-testid="aviso-incerteza">
      <PictogramaAvaliacao nome="atencao" className={estilos.feedbackIcone} />
      <p className={estilos.feedbackTexto}>
        <strong className={estilos.feedbackTitulo}>Resultado anterior incerto</strong> O resultado de um envio anterior
        desta avaliação não foi confirmado. A avaliação pode ter sido registrada; confirmar novamente pode resultar em
        conflito caso isso tenha ocorrido.
      </p>
    </div>
  ) : null;

  return (
    <form
      className={estilos.formularioAvaliacao}
      onSubmit={etapa === "edicao" ? revisar : (evento) => void confirmar(evento)}
      aria-busy={emEnvio}
      noValidate
    >
      {etapa === "edicao" ? (
        <>
          <div className={estilos.tituloAvaliacao}>
            <PictogramaAvaliacao nome="prancheta" className={estilos.tituloAvaliacaoIcone} />
            <h4 ref={tituloRef} tabIndex={-1}>
              Avaliação do regulador
            </h4>
          </div>
          {aviso}
          <div className={estilos.campo}>
            <label htmlFor={idCampo}>Observações</label>
            <p id={idDica} className={estilos.dica}>
              Enviado exatamente como digitado: até 4.000 caracteres (pontos de código Unicode), sem contar espaços nas
              bordas.
            </p>
            <textarea
              id={idCampo}
              ref={campoRef}
              rows={4}
              value={texto}
              placeholder="Registre suas observações..."
              autoComplete="off"
              spellCheck
              readOnly={travada}
              aria-invalid={erro !== null ? true : undefined}
              aria-describedby={erro !== null ? `${idDica} ${idErro}` : idDica}
              onChange={(evento) => {
                setTexto(evento.target.value);
                setErro(null);
              }}
            />
            {erro !== null ? (
              <p id={idErro} className={estilos.erroCampo}>
                <PictogramaAvaliacao nome="atencao" className={estilos.pictogramaPequeno} />
                {MENSAGENS_CAMPO[erro]}
              </p>
            ) : null}
          </div>
          <button type="submit" className={`${estilos.botao} ${estilos.botaoLargo}`} disabled={travada}>
            <PictogramaAvaliacao nome="revisar" />
            Revisar avaliação
          </button>
        </>
      ) : (
        <div className={estilos.cartaoRevisao}>
          <h4 ref={tituloRef} tabIndex={-1}>
            Revisar avaliação
          </h4>
          <p className={estilos.revisaoOcorrencia}>
            Ocorrência{" "}
            <code translate="no" className={estilos.identificador}>
              {idOcorrencia}
            </code>
          </p>
          {aviso}
          <p className={estilos.rotuloRevisao}>Observações</p>
          <div className={`${estilos.textoLivre} ${estilos.textoRevisao}`} data-testid="revisao-observacoes">
            {texto}
          </div>
          <p className={estilos.orientacaoRevisao}>
            <PictogramaAvaliacao nome="atencao" className={estilos.pictogramaPequeno} />
            <span>
              Uma avaliação registrada não pode ser sobrescrita nem editada. Confirme somente se o texto acima estiver
              correto.
            </span>
          </p>
          <div className={estilos.acoes}>
            <button type="button" className={estilos.botaoSecundario} onClick={voltar} disabled={travada}>
              <PictogramaAvaliacao nome="editar" />
              Voltar à edição
            </button>
            <button type="submit" className={estilos.botao} disabled={travada} onClick={aoClicarConfirmar}>
              <IconePublico nome="confirmacao" className={estilos.pictograma} />
              Confirmar avaliação
            </button>
          </div>
        </div>
      )}
      <div role="status" aria-live="polite" aria-atomic="true" className={estilos.regiaoAviso}>
        {emEnvio ? <p className={estilos.carregando}>Enviando avaliação…</p> : null}
      </div>
    </form>
  );
}
