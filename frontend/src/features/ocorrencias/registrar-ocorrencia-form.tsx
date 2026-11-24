"use client";

import { useCallback, useEffect, useId, useRef, useState, type ChangeEvent, type FormEvent } from "react";

import type { ErroValidacao, RegistroOcorrenciaPayload } from "../../lib/ocorrencias/tipos";
import { TAMANHO_MAXIMO_DESCRICAO, TAMANHO_MAXIMO_ENDERECO, validarRegistro } from "../../lib/ocorrencias/validacao";
import { IconePublico } from "./icone-publico";
import { LocalizacaoAtual } from "./localizacao-atual";
import {
  ENDERECO_VAZIO,
  aplicarSugestao,
  confirmarEndereco,
  declararDispositivo,
  editarEndereco,
  enderecoDeCapturaAnterior,
  enderecoPreenchido,
  informarOutroEndereco,
  localizacaoInformada,
  origemDoEndereco,
  projetarLocalizacao,
  revisarAposNovaCaptura,
  type CapturaDoDispositivo,
  type EnderecoDoRascunho,
  type PendenciaLocalizacao,
  type RascunhoLocalizacao,
} from "./localizacao-registro";
import estilos from "./registrar-ocorrencia-form.module.css";
import {
  combinarDescricao,
  type ModoDeAplicacao,
  type ResultadoDaAplicacao,
} from "./relato-por-audio/aplicacao-da-transcricao";
import { RelatoPorAudio } from "./relato-por-audio/relato-por-audio";
import { useLocalizacaoAtual, type EstadoLocalizacao } from "./use-localizacao-atual";
import { useSugestaoEndereco } from "./use-sugestao-endereco";

const ROTA_BFF = "/api/v1/ocorrencias";
const FORMATO_LIMITE = new Intl.NumberFormat("pt-BR");
const TEMPO_LIMITE_CLIENTE_MS = 15_000;

type Campo = "descricao" | "telefone" | "endereco" | "dispositivo";
type ErroDoCampo = { codigo: string; mensagem: string };
type ErrosPorCampo = Partial<Record<Campo, ErroDoCampo>>;

const ORDEM_DOS_CAMPOS: readonly Campo[] = ["descricao", "telefone", "endereco", "dispositivo"];

type Mensagem =
  | { tipo: "enviando"; texto: string }
  | { tipo: "sucesso"; texto: string; identificador: string }
  | { tipo: "validacao" | "erro" | "incerto"; texto: string };

const TEXTO_ENVIANDO = "Enviando o registro…";
const TEXTO_VALIDACAO = "Corrija os campos destacados antes de enviar.";
const TEXTO_SUCESSO = "Registro recebido pelo protótipo, que não aciona o SAMU.";
const TEXTO_INCERTO =
  "Não foi possível confirmar o registro. A ocorrência pode ter sido registrada. Um novo envio pode criar um registro duplicado; seus dados continuam preenchidos.";

const FORMATO_TELEFONE = "Use +, código do país, DDD e número.";

function mensagemDoCampo(campo: Campo, codigo: string): string {
  switch (campo) {
    case "descricao":
      if (codigo === "OBRIGATORIO") return "Informe a descrição da ocorrência.";
      if (codigo === "TAMANHO_EXCEDIDO") {
        return `A descrição deve ter no máximo ${TAMANHO_MAXIMO_DESCRICAO} caracteres.`;
      }
      if (codigo === "FORMATO_INVALIDO") return "A descrição contém caracteres não permitidos.";
      return "A descrição informada é inválida.";
    case "telefone":
      if (codigo === "OBRIGATORIO") return "Informe o telefone de contato no formato internacional, como +5500000000000.";
      return "O telefone deve estar no formato internacional (E.164): sinal de +, código do país, DDD e número, somente com dígitos, sem espaços, parênteses ou hífens. Exemplo: +5500000000000.";
    case "endereco":
      if (codigo === "OBRIGATORIO" || codigo === "LOCALIZACAO_INSUFICIENTE") {
        return "Informe o endereço da ocorrência ou use a localização atual do dispositivo.";
      }
      if (codigo === "FORA_DO_INTERVALO" || codigo === "COORDENADAS_INCOMPLETAS") {
        return "A localização do dispositivo não foi aceita. Remova-a e informe o endereço da ocorrência.";
      }
      if (codigo === "TAMANHO_EXCEDIDO") {
        return `O endereço deve ter no máximo ${TAMANHO_MAXIMO_ENDERECO} caracteres.`;
      }
      if (codigo === "FORMATO_INVALIDO") return "O endereço contém caracteres não permitidos.";
      if (codigo === "NAO_CONFIRMADO") {
        return "Confirme o endereço com o botão “Confirmar endereço” antes de enviar.";
      }
      if (codigo === "SEM_TEXTO") return "Digite o endereço da ocorrência antes de confirmá-lo.";
      if (codigo === "METADADOS_INCOMPATIVEIS") {
        return "As informações sobre o endereço não foram aceitas. Revise o endereço e confirme-o novamente.";
      }
      return "O endereço informado é inválido.";
    case "dispositivo":
      if (codigo === "DECLARACAO_NECESSARIA") {
        return "Responda se este aparelho está no local da ocorrência para usar a localização obtida, ou remova a localização.";
      }
      return "As informações sobre a localização do dispositivo não foram aceitas. Remova a localização, revise a resposta sobre o dispositivo e tente novamente.";
  }
}

function campoDoContrato(campo: string): Campo | undefined {
  switch (campo) {
    case "descricao":
      return "descricao";
    case "telefoneContato":
      return "telefone";
    case "localizacao":
    case "enderecoInformado":
    case "latitude":
    case "longitude":
    case "origemEndereco":
    case "enderecoConfirmado":
      return "endereco";
    case "precisaoMetros":
    case "origemCoordenadas":
    case "dispositivoNoLocal":
      return "dispositivo";
    default:
      return undefined;
  }
}

function erroDoCampo(campo: Campo, codigo: string): ErroDoCampo {
  return { codigo, mensagem: mensagemDoCampo(campo, codigo) };
}

const ERROS_DE_LOCALIZACAO_AUSENTE: ReadonlySet<string> = new Set(["OBRIGATORIO", "LOCALIZACAO_INSUFICIENTE"]);
const ERROS_DE_COORDENADAS: ReadonlySet<string> = new Set(["FORA_DO_INTERVALO", "COORDENADAS_INCOMPLETAS"]);

function sincronizarErrosComLocalizacao(atuais: ErrosPorCampo, haCoordenadas: boolean): ErrosPorCampo {
  let resultado = atuais;
  const codigoEndereco = atuais.endereco?.codigo;
  if (
    codigoEndereco !== undefined &&
    (ERROS_DE_COORDENADAS.has(codigoEndereco) || (haCoordenadas && ERROS_DE_LOCALIZACAO_AUSENTE.has(codigoEndereco)))
  ) {
    resultado = semErroDoCampo(resultado, "endereco");
  }
  const codigoDispositivo = atuais.dispositivo?.codigo;
  if (codigoDispositivo !== undefined && !(haCoordenadas && codigoDispositivo === "DECLARACAO_NECESSARIA")) {
    resultado = semErroDoCampo(resultado, "dispositivo");
  }
  return resultado;
}

function semErroDoCampo(atuais: ErrosPorCampo, campo: Campo): ErrosPorCampo {
  if (atuais[campo] === undefined) return atuais;
  const restantes = { ...atuais };
  delete restantes[campo];
  return restantes;
}

function errosPorCampo(erros: readonly ErroValidacao[]): ErrosPorCampo {
  const resultado: ErrosPorCampo = {};
  for (const { campo, codigo } of erros) {
    const controle = campoDoContrato(campo);
    if (controle !== undefined && resultado[controle] === undefined) {
      resultado[controle] = erroDoCampo(controle, codigo);
    }
  }
  return resultado;
}

const CONTROLE_DA_PENDENCIA: Record<PendenciaLocalizacao, { campo: Campo; codigo: string }> = {
  DECLARACAO_NECESSARIA: { campo: "dispositivo", codigo: "DECLARACAO_NECESSARIA" },
  ENDERECO_NAO_CONFIRMADO: { campo: "endereco", codigo: "NAO_CONFIRMADO" },
  LOCALIZACAO_INSUFICIENTE: { campo: "endereco", codigo: "LOCALIZACAO_INSUFICIENTE" },
};

function comPendencias(erros: ErrosPorCampo, pendencias: readonly PendenciaLocalizacao[]): ErrosPorCampo {
  const resultado = { ...erros };
  for (const pendencia of pendencias) {
    const { campo, codigo } = CONTROLE_DA_PENDENCIA[pendencia];
    if (resultado[campo] === undefined) {
      resultado[campo] = erroDoCampo(campo, codigo);
    }
  }
  return resultado;
}

function capturaDoEstado(estado: EstadoLocalizacao): CapturaDoDispositivo | undefined {
  if (estado.situacao !== "obtida") return undefined;
  const { coordenadas, precisaoMetros } = estado;
  return precisaoMetros === undefined ? coordenadas : { ...coordenadas, precisaoMetros };
}

const TEXTO_DA_ORIGEM: Record<string, string> = {
  SUGESTAO: "Texto aplicado da sugestão demonstrativa.",
  SUGESTAO_CORRIGIDA: "Texto da sugestão demonstrativa corrigido por você.",
};

const TEXTO_CAPTURA_ANTERIOR =
  "Este endereço veio de uma sugestão de localização anterior. Confira se corresponde ao local da ocorrência antes de confirmar.";

function origemDaConfirmacaoVisivel(endereco: EnderecoDoRascunho): boolean {
  return enderecoDeCapturaAnterior(endereco) || TEXTO_DA_ORIGEM[origemDoEndereco(endereco) ?? ""] !== undefined;
}

function textoDaConfirmacao(endereco: EnderecoDoRascunho): string {
  if (!enderecoPreenchido(endereco)) return "";
  const origem = enderecoDeCapturaAnterior(endereco)
    ? TEXTO_CAPTURA_ANTERIOR
    : TEXTO_DA_ORIGEM[origemDoEndereco(endereco) ?? ""];
  const prefixo = origem === undefined ? "" : `${origem} `;
  switch (endereco.confirmacao) {
    case "confirmado":
      return `${prefixo}Endereço confirmado por você.`;
    case "invalidada":
      return `${prefixo}A confirmação anterior foi desfeita. Confirme novamente.`;
    case "pendente":
      return `${prefixo}Endereço ainda não confirmado.`;
  }
}

function estiloDaConfirmacao(endereco: EnderecoDoRascunho): string | undefined {
  if (endereco.confirmacao === "confirmado") {
    return origemDaConfirmacaoVisivel(endereco) ? estilos.confirmacaoConfirmada : estilos.somenteLeitorDeTela;
  }
  if (endereco.confirmacao === "invalidada") return estilos.confirmacaoInvalidada;
  return endereco.proveniencia.tipo === "sugestao" ? estilos.confirmacaoSugestao : estilos.confirmacaoPendente;
}

function ehObjeto(valor: unknown): valor is Record<string, unknown> {
  return typeof valor === "object" && valor !== null && !Array.isArray(valor);
}

async function lerJson(resposta: Response): Promise<unknown> {
  try {
    return (await resposta.json()) as unknown;
  } catch {
    return undefined;
  }
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const INSTANTE_ISO = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?(Z|[+-]\d{2}:\d{2})$/;

function identificadorConfirmado(corpo: unknown): string | undefined {
  if (
    ehObjeto(corpo) &&
    typeof corpo.id === "string" &&
    UUID.test(corpo.id) &&
    corpo.status === "RECEBIDA" &&
    typeof corpo.registradaEm === "string" &&
    INSTANTE_ISO.test(corpo.registradaEm)
  ) {
    return corpo.id;
  }
  return undefined;
}

type Desfecho =
  | { tipo: "confirmado"; identificador: string }
  | { tipo: "campos"; erros: ErrosPorCampo }
  | { tipo: "mensagem"; mensagem: Mensagem };

async function interpretarResposta(resposta: Response): Promise<Desfecho> {
  const corpo = await lerJson(resposta);

  if (resposta.status === 201) {
    const identificador = identificadorConfirmado(corpo);
    return identificador === undefined
      ? { tipo: "mensagem", mensagem: { tipo: "incerto", texto: TEXTO_INCERTO } }
      : { tipo: "confirmado", identificador };
  }

  if (resposta.status === 422) {
    if (ehObjeto(corpo) && typeof corpo.campo === "string" && typeof corpo.codigo === "string") {
      const controle = campoDoContrato(corpo.campo);
      if (controle !== undefined) {
        return { tipo: "campos", erros: { [controle]: erroDoCampo(controle, corpo.codigo) } };
      }
    }
    return {
      tipo: "mensagem",
      mensagem: { tipo: "erro", texto: "Os dados não foram aceitos. Revise as informações e tente novamente." },
    };
  }

  switch (resposta.status) {
    case 400:
      return {
        tipo: "mensagem",
        mensagem: { tipo: "erro", texto: "O registro não foi confirmado: revise os dados informados e tente novamente." },
      };
    case 413:
      return {
        tipo: "mensagem",
        mensagem: { tipo: "erro", texto: "O conteúdo informado é grande demais para ser enviado. Reduza o texto e tente novamente." },
      };
    case 415:
      return {
        tipo: "mensagem",
        mensagem: {
          tipo: "erro",
          texto: "Não foi possível enviar o registro: o formato dos dados não é suportado pelo serviço. Tente novamente mais tarde.",
        },
      };
    default:
      if (resposta.status === 503 && ehObjeto(corpo) && corpo.codigo === "SERVICO_NAO_CONFIGURADO") {
        return {
          tipo: "mensagem",
          mensagem: {
            tipo: "erro",
            texto: "O serviço de registro está indisponível no momento. O registro não foi enviado; tente novamente mais tarde.",
          },
        };
      }
      return { tipo: "mensagem", mensagem: { tipo: "incerto", texto: TEXTO_INCERTO } };
  }
}

function descreverCampo(base: string, campo: Campo, temErro: boolean): string {
  return temErro ? `${base}-${campo}-dica ${base}-${campo}-erro` : `${base}-${campo}-dica`;
}

export function RegistrarOcorrenciaForm() {
  const base = useId();
  const [descricao, setDescricao] = useState("");
  const [telefone, setTelefone] = useState("");
  const [endereco, setEndereco] = useState<EnderecoDoRascunho>(ENDERECO_VAZIO);
  const [dispositivoNoLocal, setDispositivoNoLocal] = useState<boolean | undefined>(undefined);
  const [erros, setErros] = useState<ErrosPorCampo>({});
  const [mensagem, setMensagem] = useState<Mensagem | null>(null);
  const [enviando, setEnviando] = useState(false);
  const [registrosConfirmados, setRegistrosConfirmados] = useState(0);
  const localizacao = useLocalizacaoAtual();
  const sugestao = useSugestaoEndereco();
  const coordenadas = localizacao.estado.situacao === "obtida" ? localizacao.estado.coordenadas : undefined;
  const enderecoObrigatorio = coordenadas === undefined;

  const [coordenadasVistas, setCoordenadasVistas] = useState(coordenadas);
  if (coordenadasVistas !== coordenadas) {
    setCoordenadasVistas(coordenadas);
    const sincronizados = sincronizarErrosComLocalizacao(erros, coordenadas !== undefined);
    if (sincronizados !== erros) {
      setErros(sincronizados);
      if (Object.keys(sincronizados).length === 0) {
        setMensagem((atual) => (atual?.tipo === "validacao" ? null : atual));
      }
    }
  }

  const envioEmAndamento = useRef(false);
  const descricaoRef = useRef<HTMLTextAreaElement>(null);
  const telefoneRef = useRef<HTMLInputElement>(null);
  const enderecoRef = useRef<HTMLInputElement>(null);
  const botaoConfirmarRef = useRef<HTMLButtonElement>(null);
  const declaracaoRef = useRef<HTMLInputElement>(null);
  const botaoEnviarRef = useRef<HTMLButtonElement>(null);
  const focoAposEnvio = useRef<ErrosPorCampo | null>(null);

  const capturaElegivel =
    dispositivoNoLocal === true && localizacao.estado.situacao === "obtida" ? localizacao.estado : undefined;
  const consultarSugestao = sugestao.consultar;
  useEffect(() => {
    if (capturaElegivel !== undefined) {
      consultarSugestao(capturaElegivel.captura, capturaElegivel.coordenadas);
    }
  }, [capturaElegivel, consultarSugestao]);

  useEffect(() => {
    const ativo = document.activeElement;
    if (registrosConfirmados > 0 && (ativo === null || ativo === document.body)) {
      botaoEnviarRef.current?.focus();
    }
  }, [registrosConfirmados]);

  const focarPrimeiroInvalido = useCallback((invalidos: ErrosPorCampo): void => {
    const primeiro = ORDEM_DOS_CAMPOS.find((campo) => invalidos[campo] !== undefined);
    const confirmacaoPendente = invalidos.endereco?.codigo === "NAO_CONFIRMADO";
    const elementos = {
      descricao: descricaoRef,
      telefone: telefoneRef,
      endereco: confirmacaoPendente ? botaoConfirmarRef : enderecoRef,
      dispositivo: declaracaoRef,
    };
    if (primeiro !== undefined) {
      elementos[primeiro].current?.focus();
    }
  }, []);

  useEffect(() => {
    const invalidos = focoAposEnvio.current;
    if (enviando || invalidos === null) return;
    focoAposEnvio.current = null;
    focarPrimeiroInvalido(invalidos);
  }, [enviando, focarPrimeiroInvalido]);

  function aoAlterar(campo: Campo, definir: (valor: string) => void) {
    return (evento: ChangeEvent<HTMLInputElement | HTMLTextAreaElement>) => {
      definir(evento.target.value);
      setErros((atuais) => semErroDoCampo(atuais, campo));
    };
  }

  function aoEditarEndereco(texto: string): void {
    setEndereco((atual) => editarEndereco(atual, texto));
  }

  function aoConfirmarEndereco(): void {
    const resultado = confirmarEndereco(endereco);
    if (!resultado.ok) {
      setErros((atuais) => ({ ...atuais, endereco: erroDoCampo("endereco", resultado.problema) }));
      enderecoRef.current?.focus();
      return;
    }
    setEndereco(resultado.endereco);
    setErros((atuais) => semErroDoCampo(atuais, "endereco"));
  }

  function aoAplicarSugestao(texto: string): void {
    setEndereco(aplicarSugestao(texto));
    sugestao.descartar();
    setErros((atuais) => semErroDoCampo(atuais, "endereco"));
    enderecoRef.current?.focus();
  }

  function aoInformarOutroEndereco(): void {
    setEndereco(informarOutroEndereco());
    setErros((atuais) => semErroDoCampo(atuais, "endereco"));
    enderecoRef.current?.focus();
  }

  function aoDeclarar(valor: boolean): void {
    if (valor === dispositivoNoLocal) return;
    const proximo = declararDispositivo(
      { dispositivoNoLocal, captura: capturaDoEstado(localizacao.estado), endereco },
      valor,
    );
    setDispositivoNoLocal(proximo.dispositivoNoLocal);
    setEndereco(proximo.endereco);
    if (!valor) {
      localizacao.descartar();
      sugestao.descartar();
    }
    setErros((atuais) => semErroDoCampo(atuais, "dispositivo"));
  }

  function aoCapturar(): void {
    if (localizacao.estado.situacao === "capturando" || dispositivoNoLocal !== true) return;
    setEndereco(revisarAposNovaCaptura);
    sugestao.descartar();
    localizacao.capturar();
  }

  function aoDescartarLocalizacao(): void {
    localizacao.descartar();
    sugestao.descartar();
  }

  function aplicarTranscricao(texto: string, modo: ModoDeAplicacao): ResultadoDaAplicacao {
    const resultado = combinarDescricao(descricao, texto, modo);
    if (resultado.ok) {
      setDescricao(resultado.descricao);
      setErros((atuais) => semErroDoCampo(atuais, "descricao"));
    }
    return resultado;
  }

  async function aoEnviar(evento: FormEvent<HTMLFormElement>): Promise<void> {
    evento.preventDefault();
    if (envioEmAndamento.current) {
      return;
    }

    const rascunho: RascunhoLocalizacao = {
      dispositivoNoLocal,
      captura: capturaDoEstado(localizacao.estado),
      endereco,
    };
    const projecao = projetarLocalizacao(rascunho);
    const invalidosNoCliente = errosPorCampo(
      validarRegistro({ descricao, telefoneContato: telefone, localizacao: localizacaoInformada(rascunho) }),
    );
    const invalidos = projecao.ok ? invalidosNoCliente : comPendencias(invalidosNoCliente, projecao.pendencias);
    if (!projecao.ok || Object.keys(invalidos).length > 0) {
      setErros(invalidos);
      setMensagem({ tipo: "validacao", texto: TEXTO_VALIDACAO });
      focarPrimeiroInvalido(invalidos);
      return;
    }

    const payload: RegistroOcorrenciaPayload = {
      descricao,
      telefoneContato: telefone,
      localizacao: projecao.localizacao,
    };

    envioEmAndamento.current = true;
    sugestao.invalidar();
    localizacao.cancelarCapturaPendente();
    setErros({});
    setEnviando(true);
    setMensagem({ tipo: "enviando", texto: TEXTO_ENVIANDO });

    const controlador = new AbortController();
    const temporizador = setTimeout(() => controlador.abort(), TEMPO_LIMITE_CLIENTE_MS);

    try {
      const resposta = await fetch(ROTA_BFF, {
        method: "POST",
        headers: { "Content-Type": "application/json", Accept: "application/json" },
        body: JSON.stringify(payload),
        cache: "no-store",
        credentials: "omit",
        signal: controlador.signal,
      });
      const desfecho = await interpretarResposta(resposta);

      if (desfecho.tipo === "confirmado") {
        setDescricao("");
        setTelefone("");
        setEndereco(ENDERECO_VAZIO);
        setDispositivoNoLocal(undefined);
        localizacao.descartar();
        sugestao.descartar();
        setRegistrosConfirmados((total) => total + 1);
        setMensagem({ tipo: "sucesso", texto: TEXTO_SUCESSO, identificador: desfecho.identificador });
      } else if (desfecho.tipo === "campos") {
        setErros(desfecho.erros);
        setMensagem({ tipo: "validacao", texto: TEXTO_VALIDACAO });
        focoAposEnvio.current = desfecho.erros;
      } else {
        setMensagem(desfecho.mensagem);
      }
    } catch {
      setMensagem({ tipo: "incerto", texto: TEXTO_INCERTO });
    } finally {
      clearTimeout(temporizador);
      envioEmAndamento.current = false;
      setEnviando(false);
    }
  }

  return (
    <form className={estilos.formulario} onSubmit={aoEnviar} noValidate aria-busy={enviando}>
      <div className={estilos.secao}>
        <div className={estilos.campo}>
          <label htmlFor={`${base}-descricao`} className={estilos.rotulo}>
            <IconePublico nome="descricao" className={estilos.icone} />
            <span>
              O que aconteceu?<Obrigatorio />
            </span>
          </label>
          <textarea
            id={`${base}-descricao`}
            name="descricao"
            ref={descricaoRef}
            rows={2}
            placeholder="Descreva o que aconteceu..."
            value={descricao}
            onChange={aoAlterar("descricao", setDescricao)}
            readOnly={enviando}
            required
            aria-required="true"
            aria-invalid={erros.descricao !== undefined}
            aria-describedby={descreverCampo(base, "descricao", erros.descricao !== undefined)}
          />
          <p id={`${base}-descricao-dica`} className={estilos.dica}>
            Até {FORMATO_LIMITE.format(TAMANHO_MAXIMO_DESCRICAO)} caracteres.
          </p>
          {erros.descricao !== undefined ? (
            <p id={`${base}-descricao-erro`} className={estilos.erroCampo}>
              <span aria-hidden="true">⚠ </span>
              {erros.descricao.mensagem}
            </p>
          ) : null}
        </div>

        <RelatoPorAudio
          key={registrosConfirmados}
          descricaoAtual={descricao}
          aoAplicar={aplicarTranscricao}
          aplicacaoBloqueada={enviando}
        />
      </div>

      <div className={estilos.secao}>
        <div className={estilos.campo}>
          <label htmlFor={`${base}-telefone`} className={estilos.rotulo}>
            <IconePublico nome="telefone" className={estilos.icone} />
            <span>
              Telefone de contato<Obrigatorio />
            </span>
          </label>
          <input
            id={`${base}-telefone`}
            name="telefoneContato"
            ref={telefoneRef}
            type="tel"
            inputMode="tel"
            autoComplete="tel"
            spellCheck={false}
            placeholder="+5500000000000"
            value={telefone}
            onChange={aoAlterar("telefone", setTelefone)}
            readOnly={enviando}
            required
            aria-required="true"
            aria-invalid={erros.telefone !== undefined}
            aria-describedby={descreverCampo(base, "telefone", erros.telefone !== undefined)}
          />
          <p id={`${base}-telefone-dica`} className={estilos.dica}>
            {FORMATO_TELEFONE}
          </p>
          {erros.telefone !== undefined ? (
            <p id={`${base}-telefone-erro`} className={estilos.erroCampo}>
              <span aria-hidden="true">⚠ </span>
              {erros.telefone.mensagem}
            </p>
          ) : null}
        </div>
      </div>

      <div className={estilos.secao}>
        <h2 className={estilos.tituloSecao}>
          <IconePublico nome="localizacao" className={estilos.icone} />
          Local da ocorrência
        </h2>
        <div className={estilos.campo}>
          <label htmlFor={`${base}-endereco`}>
            Endereço{enderecoObrigatorio ? <Obrigatorio /> : null}
          </label>
          <input
            id={`${base}-endereco`}
            name="enderecoInformado"
            ref={enderecoRef}
            type="text"
            autoComplete="off"
            placeholder="Rua, número, bairro e cidade."
            value={endereco.texto}
            onChange={aoAlterar("endereco", aoEditarEndereco)}
            readOnly={enviando}
            required={enderecoObrigatorio}
            aria-required={enderecoObrigatorio}
            aria-invalid={erros.endereco !== undefined}
            aria-describedby={`${descreverCampo(base, "endereco", erros.endereco !== undefined)} ${base}-endereco-confirmacao`}
          />
          <p id={`${base}-endereco-dica`} className={estilos.dica}>
            {enderecoObrigatorio ? "Obrigatório sem GPS." : "Opcional com GPS."}
          </p>
          {erros.endereco !== undefined ? (
            <p id={`${base}-endereco-erro`} className={estilos.erroCampo}>
              <span aria-hidden="true">⚠ </span>
              {erros.endereco.mensagem}
            </p>
          ) : null}
          <div className={estilos.acoes}>
            <button
              ref={botaoConfirmarRef}
              type="button"
              className={`${estilos.botaoSecundario} ${estilos.botaoDestaque} ${estilos.botaoLargo}`}
              disabled={enviando}
              aria-describedby={erros.endereco !== undefined ? `${base}-endereco-erro` : undefined}
              onClick={aoConfirmarEndereco}
            >
              <IconePublico nome="confirmacao" className={estilos.icone} />
              {endereco.confirmacao === "confirmado" ? "Endereço confirmado" : "Confirmar endereço"}
            </button>
            {endereco.proveniencia.tipo === "sugestao" ? (
              <button
                type="button"
                className={estilos.botaoSecundario}
                disabled={enviando}
                onClick={aoInformarOutroEndereco}
              >
                Informar outro endereço
              </button>
            ) : null}
          </div>
          <p
            id={`${base}-endereco-confirmacao`}
            className={`${estilos.confirmacao} ${estiloDaConfirmacao(endereco)}`}
            aria-live="polite"
          >
            {textoDaConfirmacao(endereco)}
          </p>
        </div>

        <LocalizacaoAtual
          estado={localizacao.estado}
          desabilitado={enviando}
          dispositivoNoLocal={dispositivoNoLocal}
          erroDaDeclaracao={erros.dispositivo?.mensagem}
          refDaDeclaracao={declaracaoRef}
          sugestao={sugestao.estado}
          substituiEnderecoDigitado={
            sugestao.estado.situacao === "disponivel" &&
            enderecoPreenchido(endereco) &&
            endereco.texto !== sugestao.estado.endereco
          }
          aoDeclarar={aoDeclarar}
          aoCapturar={aoCapturar}
          aoDescartar={aoDescartarLocalizacao}
          aoAplicarSugestao={aoAplicarSugestao}
          aoIgnorarSugestao={sugestao.descartar}
        />
      </div>

      <div className={estilos.envio}>
        <button type="submit" className={estilos.botao} ref={botaoEnviarRef} disabled={enviando}>
          <IconePublico nome="envio" className={estilos.icone} />
          {enviando ? "Enviando…" : "Enviar ocorrência"}
        </button>

        <div role="status" aria-live="polite" aria-atomic="true" className={estilos.regiaoStatus}>
          {mensagem !== null ? (
            <div className={`${estilos.mensagem} ${estilos[mensagem.tipo]}`}>
              <p>
                <strong>{ROTULOS[mensagem.tipo]}</strong> {mensagem.texto}
              </p>
              {mensagem.tipo === "sucesso" ? (
                <p>
                  Identificador do registro: <code translate="no">{mensagem.identificador}</code>
                </p>
              ) : null}
            </div>
          ) : null}
        </div>
      </div>
    </form>
  );
}

function Obrigatorio() {
  return (
    <span aria-hidden="true" className={estilos.obrigatorio}>
      {" *"}
    </span>
  );
}

const ROTULOS: Record<Mensagem["tipo"], string> = {
  enviando: "Enviando.",
  sucesso: "Sucesso.",
  validacao: "Atenção.",
  erro: "Erro.",
  incerto: "Resultado incerto.",
};
