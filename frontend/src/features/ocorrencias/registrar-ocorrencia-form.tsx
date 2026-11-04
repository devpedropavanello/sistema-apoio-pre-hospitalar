"use client";

import { useId, useRef, useState, type ChangeEvent, type FormEvent } from "react";

import type {
  ErroValidacao,
  LocalizacaoRegistro,
  RegistroOcorrenciaPayload,
} from "../../lib/ocorrencias/tipos";
import {
  TAMANHO_MAXIMO_DESCRICAO,
  TAMANHO_MAXIMO_ENDERECO,
  removerEspacosComoJava,
  validarRegistro,
} from "../../lib/ocorrencias/validacao";
import { LocalizacaoAtual } from "./localizacao-atual";
import estilos from "./registrar-ocorrencia-form.module.css";
import { useLocalizacaoAtual, type Coordenadas } from "./use-localizacao-atual";

/** Rota relativa do BFF (Route Handler do Next.js); o navegador nunca chama o backend diretamente. */
const ROTA_BFF = "/api/v1/ocorrencias";
/** Acima do tempo limite do BFF (10 s), para que a resposta do servidor chegue antes, quando houver. */
const TEMPO_LIMITE_CLIENTE_MS = 15_000;

type Campo = "descricao" | "telefone" | "endereco";
type ErroDoCampo = { codigo: string; mensagem: string };
type ErrosPorCampo = Partial<Record<Campo, ErroDoCampo>>;

const ORDEM_DOS_CAMPOS: readonly Campo[] = ["descricao", "telefone", "endereco"];

type Mensagem =
  | { tipo: "enviando"; texto: string }
  | { tipo: "sucesso"; texto: string; identificador: string }
  | { tipo: "validacao" | "erro" | "incerto"; texto: string };

const TEXTO_ENVIANDO = "Enviando o registro…";
const TEXTO_VALIDACAO = "Corrija os campos destacados antes de enviar.";
const TEXTO_SUCESSO =
  "Registro recebido pelo protótipo acadêmico. Este protótipo não é uma central operacional: o registro não aciona o SAMU nem qualquer serviço de emergência.";
const TEXTO_INCERTO =
  "Não foi possível confirmar o registro. A ocorrência pode ter sido registrada. Um novo envio pode criar um registro duplicado; seus dados continuam preenchidos.";

const FORMATO_TELEFONE =
  "Use o formato internacional (E.164): sinal de +, código do país e número, somente com dígitos, sem espaços, parênteses ou hífens. Exemplo: +5500000000000.";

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
      return "O telefone deve estar no formato internacional (E.164), como +5500000000000.";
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
      return "O endereço informado é inválido.";
  }
}

/** Traduz o nome do campo do contrato HTTP para o controle correspondente deste formulário. */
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
      return "endereco";
    default:
      return undefined;
  }
}

function erroDoCampo(campo: Campo, codigo: string): ErroDoCampo {
  return { codigo, mensagem: mensagemDoCampo(campo, codigo) };
}

/** Erros do endereço que só existem enquanto não há coordenadas selecionadas. */
const ERROS_DE_LOCALIZACAO_AUSENTE: ReadonlySet<string> = new Set(["OBRIGATORIO", "LOCALIZACAO_INSUFICIENTE"]);
/** Erros do endereço que descrevem as coordenadas selecionadas (rejeitadas pela validação ou pelo backend). */
const ERROS_DE_COORDENADAS: ReadonlySet<string> = new Set(["FORA_DO_INTERVALO", "COORDENADAS_INCOMPLETAS"]);

/**
 * Descarta apenas os erros de localização que ficaram obsoletos com a mudança da seleção de coordenadas.
 * Ao selecionar coordenadas, a ausência de localização e a rejeição de coordenadas anteriores deixam de valer;
 * ao removê-las, deixa de valer a rejeição das coordenadas removidas. Erros reais do endereço (tamanho,
 * formato) e dos demais campos permanecem.
 */
function sincronizarErrosComLocalizacao(atuais: ErrosPorCampo, haCoordenadas: boolean): ErrosPorCampo {
  const codigo = atuais.endereco?.codigo;
  if (codigo === undefined) return atuais;
  const obsoleto = ERROS_DE_COORDENADAS.has(codigo) || (haCoordenadas && ERROS_DE_LOCALIZACAO_AUSENTE.has(codigo));
  if (!obsoleto) return atuais;
  const restantes = { ...atuais };
  delete restantes.endereco;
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
/** Apenas a estrutura do instante; a validação de calendário é responsabilidade do BFF. */
const INSTANTE_ISO = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?(Z|[+-]\d{2}:\d{2})$/;

/** Só uma confirmação completa (UUID, status RECEBIDA e instante) autoriza indicar sucesso. */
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

/** Interpreta a resposta do BFF sem presumir um formato único de corpo. */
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
      // Somente o BFF, antes de qualquer envio, informa que o serviço não está configurado.
      if (resposta.status === 503 && ehObjeto(corpo) && corpo.codigo === "SERVICO_NAO_CONFIGURADO") {
        return {
          tipo: "mensagem",
          mensagem: {
            tipo: "erro",
            texto: "O serviço de registro está indisponível no momento. O registro não foi enviado; tente novamente mais tarde.",
          },
        };
      }
      // Qualquer outra falha (502, 504, 503 genérico, 500...) pode ter ocorrido depois do envio, ou
      // ter sido emitida por um intermediário: o desfecho não é conhecido, com ou sem `registroIncerto`.
      return { tipo: "mensagem", mensagem: { tipo: "incerto", texto: TEXTO_INCERTO } };
  }
}

function montarLocalizacao(endereco: string, coordenadas: Coordenadas | undefined): LocalizacaoRegistro {
  if (coordenadas === undefined) {
    return { enderecoInformado: endereco };
  }
  const { latitude, longitude } = coordenadas;
  return removerEspacosComoJava(endereco) === ""
    ? { latitude, longitude }
    : { enderecoInformado: endereco, latitude, longitude };
}

function descreverCampo(base: string, campo: Campo, temErro: boolean): string {
  return temErro ? `${base}-${campo}-dica ${base}-${campo}-erro` : `${base}-${campo}-dica`;
}

export function RegistrarOcorrenciaForm() {
  const base = useId();
  const [descricao, setDescricao] = useState("");
  const [telefone, setTelefone] = useState("");
  const [endereco, setEndereco] = useState("");
  const [erros, setErros] = useState<ErrosPorCampo>({});
  const [mensagem, setMensagem] = useState<Mensagem | null>(null);
  const [enviando, setEnviando] = useState(false);
  const localizacao = useLocalizacaoAtual();
  const coordenadas = localizacao.estado.situacao === "obtida" ? localizacao.estado.coordenadas : undefined;
  const enderecoObrigatorio = coordenadas === undefined;

  // Ajuste de estado derivado durante a renderização: quando a seleção de coordenadas muda, os erros de
  // localização obsoletos saem junto. Não revalida o formulário nem envia: só descarta o que deixou de valer.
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

  // Trava síncrona: o estado do React só muda no próximo render e não basta contra envios concorrentes.
  const envioEmAndamento = useRef(false);
  const descricaoRef = useRef<HTMLTextAreaElement>(null);
  const telefoneRef = useRef<HTMLInputElement>(null);
  const enderecoRef = useRef<HTMLInputElement>(null);

  function focarPrimeiroInvalido(invalidos: ErrosPorCampo): void {
    const primeiro = ORDEM_DOS_CAMPOS.find((campo) => invalidos[campo] !== undefined);
    const elementos = { descricao: descricaoRef, telefone: telefoneRef, endereco: enderecoRef };
    if (primeiro !== undefined) {
      elementos[primeiro].current?.focus();
    }
  }

  function aoAlterar(campo: Campo, definir: (valor: string) => void) {
    return (evento: ChangeEvent<HTMLInputElement | HTMLTextAreaElement>) => {
      definir(evento.target.value);
      setErros((atuais) => {
        if (atuais[campo] === undefined) return atuais;
        const restantes = { ...atuais };
        delete restantes[campo];
        return restantes;
      });
    };
  }

  async function aoEnviar(evento: FormEvent<HTMLFormElement>): Promise<void> {
    evento.preventDefault();
    if (envioEmAndamento.current) {
      return;
    }

    // Valores exatamente como digitados: sem trim, máscara ou conversão; o backend normaliza e decide.
    const payload: RegistroOcorrenciaPayload = {
      descricao,
      telefoneContato: telefone,
      localizacao: montarLocalizacao(endereco, coordenadas),
    };

    const invalidos = errosPorCampo(validarRegistro(payload));
    if (Object.keys(invalidos).length > 0) {
      setErros(invalidos);
      setMensagem({ tipo: "validacao", texto: TEXTO_VALIDACAO });
      focarPrimeiroInvalido(invalidos);
      return;
    }

    envioEmAndamento.current = true;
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
        setEndereco("");
        localizacao.descartar();
        setMensagem({ tipo: "sucesso", texto: TEXTO_SUCESSO, identificador: desfecho.identificador });
      } else if (desfecho.tipo === "campos") {
        setErros(desfecho.erros);
        setMensagem({ tipo: "validacao", texto: TEXTO_VALIDACAO });
        focarPrimeiroInvalido(desfecho.erros);
      } else {
        setMensagem(desfecho.mensagem);
      }
    } catch {
      // Sem resposta (rede, tempo esgotado no cliente): o servidor pode ter recebido o registro.
      setMensagem({ tipo: "incerto", texto: TEXTO_INCERTO });
    } finally {
      clearTimeout(temporizador);
      envioEmAndamento.current = false;
      setEnviando(false);
    }
  }

  return (
    <form className={estilos.formulario} onSubmit={aoEnviar} noValidate aria-busy={enviando}>
      <div className={estilos.campo}>
        <label htmlFor={`${base}-descricao`}>Descrição da ocorrência</label>
        <p id={`${base}-descricao-dica`} className={estilos.dica}>
          Descreva o que aconteceu. Máximo de {TAMANHO_MAXIMO_DESCRICAO} caracteres.
        </p>
        <textarea
          id={`${base}-descricao`}
          name="descricao"
          ref={descricaoRef}
          rows={5}
          value={descricao}
          onChange={aoAlterar("descricao", setDescricao)}
          readOnly={enviando}
          required
          aria-required="true"
          aria-invalid={erros.descricao !== undefined}
          aria-describedby={descreverCampo(base, "descricao", erros.descricao !== undefined)}
        />
        {erros.descricao !== undefined ? (
          <p id={`${base}-descricao-erro`} className={estilos.erroCampo}>
            <span aria-hidden="true">⚠ </span>
            {erros.descricao.mensagem}
          </p>
        ) : null}
      </div>

      <div className={estilos.campo}>
        <label htmlFor={`${base}-telefone`}>Telefone de contato</label>
        <p id={`${base}-telefone-dica`} className={estilos.dica}>
          {FORMATO_TELEFONE}
        </p>
        <input
          id={`${base}-telefone`}
          name="telefoneContato"
          ref={telefoneRef}
          type="tel"
          inputMode="tel"
          autoComplete="tel"
          spellCheck={false}
          value={telefone}
          onChange={aoAlterar("telefone", setTelefone)}
          readOnly={enviando}
          required
          aria-required="true"
          aria-invalid={erros.telefone !== undefined}
          aria-describedby={descreverCampo(base, "telefone", erros.telefone !== undefined)}
        />
        {erros.telefone !== undefined ? (
          <p id={`${base}-telefone-erro`} className={estilos.erroCampo}>
            <span aria-hidden="true">⚠ </span>
            {erros.telefone.mensagem}
          </p>
        ) : null}
      </div>

      <div className={estilos.campo}>
        <label htmlFor={`${base}-endereco`}>Endereço da ocorrência</label>
        <p id={`${base}-endereco-dica`} className={estilos.dica}>
          Informe rua, número, bairro e cidade. Máximo de {TAMANHO_MAXIMO_ENDERECO} caracteres.{" "}
          {enderecoObrigatorio
            ? "Obrigatório, a menos que você use a localização atual do dispositivo."
            : "Opcional, pois a localização do dispositivo foi selecionada."}
        </p>
        <input
          id={`${base}-endereco`}
          name="enderecoInformado"
          ref={enderecoRef}
          type="text"
          autoComplete="off"
          value={endereco}
          onChange={aoAlterar("endereco", setEndereco)}
          readOnly={enviando}
          required={enderecoObrigatorio}
          aria-required={enderecoObrigatorio}
          aria-invalid={erros.endereco !== undefined}
          aria-describedby={descreverCampo(base, "endereco", erros.endereco !== undefined)}
        />
        {erros.endereco !== undefined ? (
          <p id={`${base}-endereco-erro`} className={estilos.erroCampo}>
            <span aria-hidden="true">⚠ </span>
            {erros.endereco.mensagem}
          </p>
        ) : null}
      </div>

      <LocalizacaoAtual
        estado={localizacao.estado}
        desabilitado={enviando}
        aoCapturar={localizacao.capturar}
        aoDescartar={localizacao.descartar}
      />

      <button type="submit" className={estilos.botao} disabled={enviando}>
        {enviando ? "Enviando…" : "Registrar ocorrência"}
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
    </form>
  );
}

const ROTULOS: Record<Mensagem["tipo"], string> = {
  enviando: "Enviando.",
  sucesso: "Sucesso.",
  validacao: "Atenção.",
  erro: "Erro.",
  incerto: "Resultado incerto.",
};
