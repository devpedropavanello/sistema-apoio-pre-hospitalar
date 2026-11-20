import type { ResultadoTranscricao } from "./cliente-transcricao";
import type { MotivoDeFalhaDaSessao } from "./sessao-gravacao";
import type { FalhaDePermissao, MotivoIndisponivel } from "./suporte-audio";

export type MensagemDeErro = {
  readonly mensagem: string;
  readonly podeTentarNovamente: boolean;
};

export const MENSAGENS_INDISPONIVEL: Record<MotivoIndisponivel, string> = {
  "contexto-inseguro":
    "A gravação de áudio exige uma conexão segura (HTTPS). Escreva a descrição manualmente.",
  "api-indisponivel": "Este navegador não oferece gravação de áudio. Escreva a descrição manualmente.",
  "formato-incompativel":
    "Este navegador não grava em um formato aceito pelo serviço de transcrição. Escreva a descrição manualmente.",
};

const MENSAGENS_PERMISSAO: Record<FalhaDePermissao, string> = {
  "permissao-negada":
    "O acesso ao microfone foi negado. Permita o microfone nas configurações do navegador e tente novamente, ou escreva a descrição manualmente.",
  "microfone-inexistente": "Nenhum microfone foi encontrado neste dispositivo. Escreva a descrição manualmente.",
  "dispositivo-ocupado":
    "Não foi possível usar o microfone: ele pode estar em uso por outro aplicativo. Feche-o e tente novamente, ou escreva a descrição manualmente.",
  desconhecida: "Não foi possível acessar o microfone. Tente novamente ou escreva a descrição manualmente.",
};

const MENSAGENS_GRAVACAO: Record<MotivoDeFalhaDaSessao, string> = {
  gravador: "A gravação falhou e foi descartada. Tente gravar novamente ou escreva a descrição manualmente.",
  formato:
    "Este navegador gravou em um formato que o serviço de transcrição não aceita. A gravação foi descartada; escreva a descrição manualmente.",
  vazio: "Nenhum áudio foi capturado. Verifique o microfone e grave novamente.",
  "tamanho-excedido": "A gravação passou do tamanho máximo de 2 MiB e foi descartada. Grave um relato mais curto.",
};

export const AVISO_TRANSCRICAO_CANCELADA =
  "A transcrição foi cancelada neste dispositivo. O serviço pode já ter recebido ou processado o áudio. A descrição não foi alterada.";

const TEMPO_ESGOTADO_LOCAL: MensagemDeErro = {
  mensagem:
    "A transcrição demorou mais que o esperado e foi interrompida neste dispositivo. O serviço pode ter processado o áudio. Tente novamente, se desejar.",
  podeTentarNovamente: true,
};

const RESPOSTA_INESPERADA: MensagemDeErro = {
  mensagem: "O serviço de transcrição respondeu de forma inesperada. Tente novamente em instantes.",
  podeTentarNovamente: true,
};

export function mensagemDePermissao(falha: FalhaDePermissao): MensagemDeErro {
  return { mensagem: MENSAGENS_PERMISSAO[falha], podeTentarNovamente: true };
}

export function mensagemDeGravacao(motivo: MotivoDeFalhaDaSessao): MensagemDeErro {
  return { mensagem: MENSAGENS_GRAVACAO[motivo], podeTentarNovamente: true };
}

export function mensagemDeTempoEsgotado(): MensagemDeErro {
  return TEMPO_ESGOTADO_LOCAL;
}

export function formatarEspera(segundos: number): string {
  if (segundos < 60) {
    return segundos === 1 ? "1 segundo" : `${segundos} segundos`;
  }
  if (segundos < 3_600) {
    const minutos = Math.ceil(segundos / 60);
    return minutos === 1 ? "1 minuto" : `${minutos} minutos`;
  }
  const horas = Math.ceil(segundos / 3_600);
  return horas === 1 ? "1 hora" : `${horas} horas`;
}

function mensagemDoLimite(codigo: string | undefined, esperarSegundos: number | undefined): MensagemDeErro {
  const base =
    codigo === "CONCORRENCIA_EXCEDIDA"
      ? "Há transcrições demais em andamento."
      : codigo === "QUOTA_EXCEDIDA"
        ? "O limite de transcrições foi atingido."
        : "O limite de uso do serviço de transcrição foi atingido.";
  const espera =
    esperarSegundos === undefined
      ? ""
      : ` Aguarde cerca de ${formatarEspera(esperarSegundos)} antes de tentar novamente; esse prazo é uma orientação e não garante que o serviço esteja disponível.`;
  return { mensagem: `${base}${espera}`, podeTentarNovamente: true };
}

function mensagemDoStatus(status: number, codigo: string | undefined, esperarSegundos: number | undefined): MensagemDeErro {
  switch (status) {
    case 400:
      return { mensagem: "O serviço não conseguiu ler o áudio enviado. Grave novamente.", podeTentarNovamente: false };
    case 403:
      return {
        mensagem: "A requisição não foi aceita pelo serviço de transcrição neste ambiente.",
        podeTentarNovamente: false,
      };
    case 408:
      return {
        mensagem: "O envio do áudio não terminou a tempo. Verifique a conexão e tente novamente.",
        podeTentarNovamente: true,
      };
    case 413:
      return {
        mensagem: "O áudio ultrapassa o tamanho máximo de 2 MiB. Grave um relato mais curto.",
        podeTentarNovamente: false,
      };
    case 415:
      return { mensagem: "O formato do áudio não é aceito pelo serviço de transcrição.", podeTentarNovamente: false };
    case 422:
      return {
        mensagem:
          "Não foi possível obter um texto utilizável deste áudio. Grave novamente, falando perto do microfone, ou escreva a descrição manualmente.",
        podeTentarNovamente: false,
      };
    case 429:
      return mensagemDoLimite(codigo, esperarSegundos);
    case 499:
      return { mensagem: "A solicitação foi cancelada. Tente novamente, se desejar.", podeTentarNovamente: true };
    case 502:
      return {
        mensagem:
          "Não foi possível obter a resposta do serviço de transcrição. A solicitação pode ter sido processada; tente novamente em instantes.",
        podeTentarNovamente: true,
      };
    case 503:
      return {
        mensagem: "O serviço de transcrição está indisponível ou não está habilitado neste ambiente.",
        podeTentarNovamente: true,
      };
    case 504:
      return {
        mensagem:
          "O serviço de transcrição não respondeu a tempo. A solicitação pode ter sido processada; tente novamente em instantes.",
        podeTentarNovamente: true,
      };
    default:
      return RESPOSTA_INESPERADA;
  }
}

export function mensagemDeTranscricao(resultado: Exclude<ResultadoTranscricao, { tipo: "texto" }>): MensagemDeErro {
  switch (resultado.tipo) {
    case "erro-http":
      return mensagemDoStatus(resultado.status, resultado.codigo, resultado.esperarSegundos);
    case "falha-de-conexao":
      return {
        mensagem: "Não foi possível enviar o áudio: falha de conexão. Verifique a rede e tente novamente.",
        podeTentarNovamente: true,
      };
    case "audio-invalido":
      return {
        mensagem: "O áudio gravado não pode ser enviado (vazio, grande demais ou em formato não aceito). Grave novamente.",
        podeTentarNovamente: false,
      };
    case "abortada":
    case "resposta-invalida":
      return RESPOSTA_INESPERADA;
  }
}
