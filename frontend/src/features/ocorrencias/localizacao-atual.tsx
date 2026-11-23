"use client";

import { useId, useRef, type Ref } from "react";

import { IconePublico } from "./icone-publico";
import estilos from "./registrar-ocorrencia-form.module.css";
import type { EstadoLocalizacao, MotivoDaFalha } from "./use-localizacao-atual";
import type { EstadoSugestao, MotivoDaFalhaDaSugestao } from "./use-sugestao-endereco";

const TEXTO_CAPTURANDO = "Obtendo a localização do dispositivo…";
const TEXTO_CONFERENCIA =
  "A localização obtida é a posição atual deste dispositivo. Confira se ela corresponde ao local da ocorrência.";
const TEXTO_DECLARACAO_PENDENTE =
  "Para usar esta posição no registro, responda Sim à pergunta sobre o dispositivo. Caso contrário, remova-a.";
const TEXTO_FORA_DO_LOCAL =
  "Como este dispositivo não está no local da ocorrência, a posição dele não será usada. Informe e confirme o endereço da ocorrência.";

const MENSAGENS_DE_FALHA: Record<MotivoDaFalha, string> = {
  indisponivel:
    "Este navegador ou dispositivo não oferece a localização (ela pode exigir uma conexão segura). Informe o endereço da ocorrência.",
  "contexto-inseguro":
    "A localização do dispositivo só está disponível em uma conexão segura (HTTPS). Informe o endereço da ocorrência.",
  "permissao-negada":
    "A permissão de localização foi negada. Informe o endereço da ocorrência ou permita o acesso nas configurações do navegador e tente novamente.",
  "posicao-indisponivel":
    "Não foi possível determinar a posição deste dispositivo. Informe o endereço da ocorrência ou tente novamente.",
  "tempo-esgotado":
    "A localização demorou demais para responder. Informe o endereço da ocorrência ou tente novamente.",
  "coordenadas-invalidas":
    "O dispositivo informou uma localização inválida, que foi descartada. Informe o endereço da ocorrência ou tente novamente.",
};

const TEXTO_CONSULTANDO_SUGESTAO = "Consultando uma sugestão demonstrativa de endereço…";
const TEXTO_SUGESTAO_DISPONIVEL = "Sugestão demonstrativa, ainda não confirmada.";
const TEXTO_SEM_COBERTURA = "Não há sugestão para esta posição. Você pode informar o endereço.";
const TEXTO_SUBSTITUICAO = "Aplicar substituirá o endereço digitado.";

const MENSAGENS_DE_FALHA_DA_SUGESTAO: Record<MotivoDaFalhaDaSugestao, string> = {
  indisponivel:
    "Não foi possível obter uma sugestão de endereço agora. Você pode informar o endereço ou registrar com a posição obtida.",
  "tempo-esgotado":
    "A sugestão de endereço demorou demais e foi cancelada. Você pode informar o endereço ou registrar com a posição obtida.",
  "limite-excedido":
    "Houve muitas consultas de sugestão em pouco tempo. Você pode informar o endereço ou registrar com a posição obtida.",
};

const FORMATO_COORDENADA = new Intl.NumberFormat("pt-BR", {
  minimumFractionDigits: 5,
  maximumFractionDigits: 5,
});

const FORMATO_PRECISAO = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 1 });

type Props = {
  estado: EstadoLocalizacao;
  desabilitado: boolean;
  dispositivoNoLocal: boolean | undefined;
  erroDaDeclaracao: string | undefined;
  refDaDeclaracao: Ref<HTMLInputElement>;
  sugestao: EstadoSugestao;
  substituiEnderecoDigitado: boolean;
  aoDeclarar: (dispositivoNoLocal: boolean) => void;
  aoCapturar: () => void;
  aoDescartar: () => void;
  aoAplicarSugestao: (endereco: string) => void;
  aoIgnorarSugestao: () => void;
};

export function LocalizacaoAtual({
  estado,
  desabilitado,
  dispositivoNoLocal,
  erroDaDeclaracao,
  refDaDeclaracao,
  sugestao,
  substituiEnderecoDigitado,
  aoDeclarar,
  aoCapturar,
  aoDescartar,
  aoAplicarSugestao,
  aoIgnorarSugestao,
}: Props) {
  const base = useId();
  const botaoCapturaRef = useRef<HTMLButtonElement>(null);
  const capturando = estado.situacao === "capturando";
  const idDicaDeclaracao = `${base}-declaracao-dica`;
  const idErroDeclaracao = `${base}-declaracao-erro`;
  const idSubstituicao = `${base}-sugestao-substituicao`;

  function descartar(): void {
    aoDescartar();
    botaoCapturaRef.current?.focus();
  }

  function ignorarSugestao(): void {
    aoIgnorarSugestao();
    botaoCapturaRef.current?.focus();
  }

  return (
    <fieldset className={estilos.painel} aria-busy={capturando}>
      <legend>Localização do dispositivo (opcional)</legend>
      <p className={estilos.dica}>
        Use apenas se estiver no local da ocorrência. O navegador pedirá autorização somente depois que você
        acionar o botão, e as coordenadas não são guardadas no navegador.
      </p>

      <fieldset
        className={estilos.opcoes}
        role="radiogroup"
        aria-invalid={erroDaDeclaracao !== undefined}
        aria-describedby={erroDaDeclaracao === undefined ? idDicaDeclaracao : `${idDicaDeclaracao} ${idErroDeclaracao}`}
      >
        <legend>Este dispositivo está no local da ocorrência?</legend>
        <p id={idDicaDeclaracao} className={estilos.dica}>
          Responda Sim somente se você estiver junto da ocorrência. A resposta não é obrigatória para registrar
          apenas com o endereço.
        </p>
        <div className={estilos.opcao}>
          <label htmlFor={`${base}-declaracao-sim`} className={estilos.rotuloOpcao}>
            <input
              ref={refDaDeclaracao}
              id={`${base}-declaracao-sim`}
              type="radio"
              name={`${base}-declaracao`}
              value="sim"
              checked={dispositivoNoLocal === true}
              disabled={desabilitado}
              onChange={() => aoDeclarar(true)}
            />
            <span>Sim</span>
          </label>
        </div>
        <div className={estilos.opcao}>
          <label htmlFor={`${base}-declaracao-nao`} className={estilos.rotuloOpcao}>
            <input
              id={`${base}-declaracao-nao`}
              type="radio"
              name={`${base}-declaracao`}
              value="nao"
              checked={dispositivoNoLocal === false}
              disabled={desabilitado}
              onChange={() => aoDeclarar(false)}
            />
            <span>Não</span>
          </label>
        </div>
        {erroDaDeclaracao !== undefined ? (
          <p id={idErroDeclaracao} className={estilos.erroCampo}>
            <span aria-hidden="true">⚠ </span>
            {erroDaDeclaracao}
          </p>
        ) : null}
      </fieldset>

      {dispositivoNoLocal === false ? <p className={estilos.dica}>{TEXTO_FORA_DO_LOCAL}</p> : null}

      <div className={estilos.acoes}>
        <button
          ref={botaoCapturaRef}
          type="button"
          className={estilos.botaoSecundario}
          disabled={desabilitado || dispositivoNoLocal !== true}
          aria-disabled={capturando}
          onClick={aoCapturar}
        >
          <IconePublico nome="mira" className={estilos.icone} />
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
            <p className={estilos.posicaoObtida}>
              <IconePublico nome="confirmacao" className={estilos.icone} />
              Posição estimada do dispositivo:
            </p>
            <dl className={estilos.coordenadas}>
              <div>
                <dt>Latitude</dt>
                <dd>{FORMATO_COORDENADA.format(estado.coordenadas.latitude)}</dd>
              </div>
              <div>
                <dt>Longitude</dt>
                <dd>{FORMATO_COORDENADA.format(estado.coordenadas.longitude)}</dd>
              </div>
              {estado.precisaoMetros !== undefined ? (
                <div>
                  <dt>Precisão estimada</dt>
                  <dd>± {FORMATO_PRECISAO.format(estado.precisaoMetros)} m</dd>
                </div>
              ) : null}
            </dl>
            <p>{TEXTO_CONFERENCIA}</p>
            {dispositivoNoLocal !== true ? <p>{TEXTO_DECLARACAO_PENDENTE}</p> : null}
          </>
        ) : null}
        {estado.situacao === "falha" ? (
          <p className={estilos.falhaLocalizacao}>
            <span aria-hidden="true">⚠ </span>
            {MENSAGENS_DE_FALHA[estado.motivo]}
          </p>
        ) : null}
      </div>

      <div aria-live="polite" aria-busy={sugestao.situacao === "consultando"} className={estilos.regiaoLocalizacao}>
        {sugestao.situacao === "consultando" ? <p>{TEXTO_CONSULTANDO_SUGESTAO}</p> : null}
        {sugestao.situacao === "disponivel" ? (
          <div className={estilos.sugestao}>
            <p>
              <strong>{TEXTO_SUGESTAO_DISPONIVEL}</strong>
            </p>
            <p translate="no">{sugestao.endereco}</p>
            {substituiEnderecoDigitado ? <p id={idSubstituicao}>{TEXTO_SUBSTITUICAO}</p> : null}
            <div className={estilos.acoes}>
              <button
                type="button"
                className={estilos.botaoSecundario}
                disabled={desabilitado}
                aria-describedby={substituiEnderecoDigitado ? idSubstituicao : undefined}
                onClick={() => aoAplicarSugestao(sugestao.endereco)}
              >
                Aplicar sugestão
              </button>
              <button type="button" className={estilos.botaoSecundario} disabled={desabilitado} onClick={ignorarSugestao}>
                Ignorar sugestão
              </button>
            </div>
          </div>
        ) : null}
        {sugestao.situacao === "sem-cobertura" ? <p>{TEXTO_SEM_COBERTURA}</p> : null}
        {sugestao.situacao === "falha" ? <p>{MENSAGENS_DE_FALHA_DA_SUGESTAO[sugestao.motivo]}</p> : null}
      </div>
    </fieldset>
  );
}
