"use client";

import { useRef } from "react";

import estilos from "./registrar-ocorrencia-form.module.css";
import type { EstadoLocalizacao, MotivoDaFalha } from "./use-localizacao-atual";

const TEXTO_CAPTURANDO = "Obtendo a localização do dispositivo…";
const TEXTO_CONFERENCIA =
  "A localização obtida é a posição atual deste dispositivo. Confira se ela corresponde ao local da ocorrência.";

const MENSAGENS_DE_FALHA: Record<MotivoDaFalha, string> = {
  indisponivel:
    "Este navegador ou dispositivo não oferece a localização (ela pode exigir uma conexão segura). Informe o endereço da ocorrência.",
  "permissao-negada":
    "A permissão de localização foi negada. Informe o endereço da ocorrência ou permita o acesso nas configurações do navegador e tente novamente.",
  "posicao-indisponivel":
    "Não foi possível determinar a posição deste dispositivo. Informe o endereço da ocorrência ou tente novamente.",
  "tempo-esgotado":
    "A localização demorou demais para responder. Informe o endereço da ocorrência ou tente novamente.",
  "coordenadas-invalidas":
    "O dispositivo informou uma localização inválida, que foi descartada. Informe o endereço da ocorrência ou tente novamente.",
};

const FORMATO_COORDENADA = new Intl.NumberFormat("pt-BR", {
  minimumFractionDigits: 5,
  maximumFractionDigits: 5,
});

type Props = {
  estado: EstadoLocalizacao;
  desabilitado: boolean;
  aoCapturar: () => void;
  aoDescartar: () => void;
};

export function LocalizacaoAtual({ estado, desabilitado, aoCapturar, aoDescartar }: Props) {
  const botaoCapturaRef = useRef<HTMLButtonElement>(null);
  const capturando = estado.situacao === "capturando";

  function descartar(): void {
    aoDescartar();
    botaoCapturaRef.current?.focus();
  }

  return (
    <fieldset className={estilos.localizacao} aria-busy={capturando}>
      <legend>Localização do dispositivo (opcional)</legend>
      <p className={estilos.dica}>
        Use apenas se estiver no local da ocorrência. O navegador pedirá autorização somente depois que você
        acionar o botão, e as coordenadas não são guardadas no navegador.
      </p>

      <div className={estilos.acoes}>
        <button
          ref={botaoCapturaRef}
          type="button"
          className={estilos.botaoSecundario}
          disabled={desabilitado}
          aria-disabled={capturando}
          onClick={aoCapturar}
        >
          Usar minha localização atual
        </button>
        {capturando ? (
          <button type="button" className={estilos.botaoSecundario} disabled={desabilitado} onClick={descartar}>
            Cancelar captura
          </button>
        ) : null}
        {estado.situacao === "obtida" ? (
          <button type="button" className={estilos.botaoSecundario} disabled={desabilitado} onClick={descartar}>
            Remover localização
          </button>
        ) : null}
      </div>

      <div aria-live="polite" aria-atomic="true" className={estilos.regiaoLocalizacao}>
        {capturando ? <p>{TEXTO_CAPTURANDO}</p> : null}
        {estado.situacao === "obtida" ? (
          <>
            <dl className={estilos.coordenadas}>
              <div>
                <dt>Latitude</dt>
                <dd>{FORMATO_COORDENADA.format(estado.coordenadas.latitude)}</dd>
              </div>
              <div>
                <dt>Longitude</dt>
                <dd>{FORMATO_COORDENADA.format(estado.coordenadas.longitude)}</dd>
              </div>
            </dl>
            <p>{TEXTO_CONFERENCIA}</p>
          </>
        ) : null}
        {estado.situacao === "falha" ? (
          <p className={estilos.falhaLocalizacao}>
            <span aria-hidden="true">⚠ </span>
            {MENSAGENS_DE_FALHA[estado.motivo]}
          </p>
        ) : null}
      </div>
    </fieldset>
  );
}
