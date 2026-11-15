"use client";

import { useEffect, useId, useRef, useState, type FormEvent, type MouseEvent } from "react";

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

type Props = {
  fase: FaseAvaliacao;
  bloqueada: boolean;
  incertezaAnterior: boolean;
  aoConfirmar: (observacoes: string) => Promise<DesfechoEnvio>;
};

type Etapa = "edicao" | "revisao";

type Foco = "campo" | "titulo" | null;

export function AvaliarOcorrenciaForm({ fase, bloqueada, incertezaAnterior, aoConfirmar }: Props) {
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
    <p className={`${estilos.mensagem} ${estilos.atencao}`} data-testid="aviso-incerteza">
      <strong>Atenção.</strong> O resultado de um envio anterior desta avaliação não foi confirmado. A avaliação pode
      ter sido registrada; confirmar novamente pode resultar em conflito caso isso tenha ocorrido.
    </p>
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
          <h4 ref={tituloRef} tabIndex={-1}>
            Avaliação manual
          </h4>
          {aviso}
          <div className={estilos.campo}>
            <label htmlFor={idCampo}>Observações da avaliação</label>
            <p id={idDica} className={estilos.dica}>
              O texto é enviado exatamente como digitado. O serviço remove espaços das bordas, aceita até 4.000
              caracteres (pontos de código Unicode) depois dessa remoção e rejeita texto vazio, apenas com espaços ou
              com caracteres não permitidos. Você revisará o texto antes de confirmar.
            </p>
            <textarea
              id={idCampo}
              ref={campoRef}
              rows={6}
              value={texto}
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
                {MENSAGENS_CAMPO[erro]}
              </p>
            ) : null}
          </div>
          <button type="submit" className={estilos.botao} disabled={travada}>
            Revisar avaliação
          </button>
        </>
      ) : (
        <>
          <h4 ref={tituloRef} tabIndex={-1}>
            Revisar avaliação
          </h4>
          {aviso}
          <div className={estilos.textoLivre} data-testid="revisao-observacoes">
            {texto}
          </div>
          <p className={`${estilos.mensagem} ${estilos.atencao}`}>
            <strong>Atenção.</strong> Uma avaliação registrada não pode ser sobrescrita nem editada. Confirme somente se
            o texto acima estiver correto.
          </p>
          <div className={estilos.acoes}>
            <button type="button" className={estilos.botaoSecundario} onClick={voltar} disabled={travada}>
              Voltar à edição
            </button>
            <button type="submit" className={estilos.botao} disabled={travada} onClick={aoClicarConfirmar}>
              Confirmar avaliação
            </button>
          </div>
        </>
      )}
      <div role="status" aria-live="polite" aria-atomic="true">
        {emEnvio ? <p>Enviando avaliação…</p> : null}
      </div>
    </form>
  );
}
