"use client";

import { useEffect, useRef } from "react";

import { IconePublico } from "../icone-publico";
import estilos from "../registrar-ocorrencia-form.module.css";
import type { AplicadorDeTranscricao } from "./aplicacao-da-transcricao";
import { MENSAGENS_INDISPONIVEL } from "./mensagens";
import { RevisaoDaTranscricao } from "./revisao-da-transcricao";
import { LIMITE_DURACAO_MS } from "./suporte-audio";
import { useRelatoPorAudio, type AudioGravado, type EstadoRelato } from "./use-relato-por-audio";

const SEGUNDOS_LIMITE = LIMITE_DURACAO_MS / 1_000;

function formatarRelogio(segundos: number): string {
  const minutos = Math.floor(segundos / 60);
  const resto = segundos % 60;
  return `${String(minutos).padStart(2, "0")}:${String(resto).padStart(2, "0")}`;
}

function textoDeStatus(estado: EstadoRelato): string {
  switch (estado.situacao) {
    case "indisponivel":
      return MENSAGENS_INDISPONIVEL[estado.motivo];
    case "ocioso":
      return "";
    case "solicitando-permissao":
      return "Aguardando a permissão do microfone…";
    case "gravando":
      return "Gravando. Use o botão Parar gravação quando terminar.";
    case "finalizando":
      return "Finalizando a gravação…";
    case "audio-pronto": {
      const base = `Gravação pronta (cerca de ${estado.audio.duracaoSegundos} s). Ouça se quiser e solicite a transcrição novamente.`;
      return estado.aviso === undefined ? base : `${estado.aviso} ${base}`;
    }
    case "transcrevendo":
      return "Gravação concluída. Transcrevendo o áudio… Isso pode levar até cerca de 30 segundos.";
    case "transcrito":
      return "Transcrição concluída. Revise e corrija o texto abaixo. Nada foi alterado na descrição até que você escolha usar o texto.";
    case "erro":
      return estado.erro.mensagem;
  }
}

function audioDoEstado(estado: EstadoRelato): AudioGravado | undefined {
  switch (estado.situacao) {
    case "audio-pronto":
    case "transcrevendo":
    case "transcrito":
    case "erro":
      return estado.audio;
    default:
      return undefined;
  }
}

type Props = {
  readonly descricaoAtual: string;
  readonly aoAplicar: AplicadorDeTranscricao;
  readonly aplicacaoBloqueada: boolean;
};

export function RelatoPorAudio({ descricaoAtual, aoAplicar, aplicacaoBloqueada }: Props) {
  const { estado, iniciar, parar, descartar, transcrever, cancelarTranscricao } = useRelatoPorAudio();
  const grupoRef = useRef<HTMLFieldSetElement>(null);
  const situacaoAnterior = useRef(estado.situacao);

  useEffect(() => {
    if (situacaoAnterior.current === estado.situacao) {
      return;
    }
    situacaoAnterior.current = estado.situacao;
    const grupo = grupoRef.current;
    const ativo = document.activeElement;
    const foco = grupo?.querySelector<HTMLElement>('[data-foco="primario"]');
    if (foco && (ativo === null || ativo === document.body || grupo?.contains(ativo))) {
      foco.focus();
    }
  }, [estado.situacao]);

  const audio = audioDoEstado(estado);
  const ocupado = estado.situacao === "solicitando-permissao" || estado.situacao === "finalizando" || estado.situacao === "transcrevendo";
  const gravando = estado.situacao === "gravando";
  const podeRetomar = estado.situacao === "erro" && estado.erro.podeTentarNovamente && estado.audio !== undefined;
  const erroSemAudio = estado.situacao === "erro" && estado.audio === undefined;
  const status = textoDeStatus(estado);

  return (
    <fieldset ref={grupoRef} className={estilos.painel} aria-busy={ocupado}>
      <legend>
        <IconePublico nome="microfone" className={estilos.icone} />
        Relato por áudio (opcional)
      </legend>
      <p className={estilos.avisoAudio}>
        Grave um relato de até {SEGUNDOS_LIMITE} segundos para obter um texto de apoio.{" "}
        <strong>
          Ao finalizar a gravação, inclusive quando ela terminar sozinha no limite de {SEGUNDOS_LIMITE} segundos, o áudio
          é enviado automaticamente ao serviço de transcrição.
        </strong>{" "}
        Cancelar a gravação descarta a captura e nada é enviado. Você pode preencher a descrição manualmente a qualquer
        momento. A descrição não é alterada automaticamente, a transcrição pode conter erros, precisa ser revisada por
        você e não é diagnóstico.
      </p>
      <p className={estilos.dica}>
        O navegador pedirá acesso ao microfone somente depois que você acionar o botão. A gravação não é guardada no
        navegador. Em caso de urgência, ligue 192.
      </p>

      {gravando ? (
        <p className={estilos.gravacaoAtiva}>
          <span aria-hidden="true" className={estilos.pontoGravacao}>
            ●{" "}
          </span>
          <strong>Gravando</strong>{" "}
          <span role="timer" aria-label="Duração da gravação" className={estilos.relogio}>
            {formatarRelogio(estado.segundos)} de {formatarRelogio(SEGUNDOS_LIMITE)}
          </span>
        </p>
      ) : null}

      {audio !== undefined ? (
        <audio
          key={audio.url}
          className={estilos.player}
          controls
          preload="metadata"
          src={audio.url}
          aria-label="Reprodução da gravação"
        />
      ) : null}

      <div className={estilos.acoes}>
        {estado.situacao === "ocioso" || erroSemAudio ? (
          <button
            type="button"
            className={`${estilos.botaoSecundario} ${estilos.botaoDestaque}`}
            data-foco="primario"
            onClick={() => void iniciar()}
          >
            <IconePublico nome="microfone" className={estilos.icone} />
            Gravar relato por áudio
          </button>
        ) : null}
        {gravando ? (
          <button type="button" className={estilos.botaoSecundario} data-foco="primario" onClick={parar}>
            Parar gravação
          </button>
        ) : null}
        {estado.situacao === "solicitando-permissao" || gravando || estado.situacao === "finalizando" ? (
          <button type="button" className={estilos.botaoSecundario} onClick={descartar}>
            Cancelar gravação
          </button>
        ) : null}
        {estado.situacao === "audio-pronto" ? (
          <button type="button" className={estilos.botaoSecundario} data-foco="primario" onClick={() => void transcrever()}>
            Transcrever áudio
          </button>
        ) : null}
        {podeRetomar ? (
          <button type="button" className={estilos.botaoSecundario} data-foco="primario" onClick={() => void transcrever()}>
            Tentar transcrever novamente
          </button>
        ) : null}
        {estado.situacao === "transcrevendo" ? (
          <button type="button" className={estilos.botaoSecundario} data-foco="primario" onClick={cancelarTranscricao}>
            Cancelar transcrição
          </button>
        ) : null}
        {audio !== undefined && estado.situacao !== "transcrevendo" ? (
          <>
            <button
              type="button"
              className={estilos.botaoSecundario}
              data-foco={estado.situacao === "erro" && !podeRetomar ? "primario" : undefined}
              onClick={() => void iniciar()}
            >
              Gravar novamente
            </button>
            <button type="button" className={estilos.botaoSecundario} onClick={descartar}>
              Descartar gravação
            </button>
          </>
        ) : null}
      </div>

      <div aria-live="polite" aria-atomic="true" className={estilos.regiaoLocalizacao}>
        {status === "" ? null : estado.situacao === "erro" || estado.situacao === "indisponivel" ? (
          <p className={estilos.falhaLocalizacao}>
            <span aria-hidden="true">⚠ </span>
            {status}
          </p>
        ) : (
          <p>{status}</p>
        )}
      </div>

      {estado.situacao === "transcrito" ? (
        <RevisaoDaTranscricao
          key={`revisao-${estado.audio.url}`}
          textoInicial={estado.texto}
          descricaoAtual={descricaoAtual}
          aoAplicar={aoAplicar}
          bloqueada={aplicacaoBloqueada}
        />
      ) : null}
    </fieldset>
  );
}
