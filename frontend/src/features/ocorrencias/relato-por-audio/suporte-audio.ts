import { validarFormatoDeAudio } from "../../../lib/transcricao/formato-audio";

export const LIMITE_DURACAO_MS = 60_000;
export const LIMITE_TAMANHO_BYTES = 2_097_152;

const FORMATOS_CANDIDATOS: readonly string[] = [
  "audio/webm;codecs=opus",
  "audio/mp4;codecs=mp4a.40.2",
  "audio/mp4",
  "audio/ogg;codecs=opus",
];

export type MotivoIndisponivel = "contexto-inseguro" | "api-indisponivel" | "formato-incompativel";
export type SuporteDeAudio = "disponivel" | MotivoIndisponivel;
export type FalhaDePermissao =
  | "permissao-negada"
  | "microfone-inexistente"
  | "dispositivo-ocupado"
  | "desconhecida";

function gravadorDisponivel(): typeof MediaRecorder | undefined {
  const gravador = (globalThis as { MediaRecorder?: typeof MediaRecorder }).MediaRecorder;
  return typeof gravador === "function" && typeof gravador.isTypeSupported === "function" ? gravador : undefined;
}

export function escolherFormatoDeGravacao(): string | undefined {
  const gravador = gravadorDisponivel();
  if (gravador === undefined) {
    return undefined;
  }
  return FORMATOS_CANDIDATOS.find((formato) => {
    try {
      return validarFormatoDeAudio(formato) !== undefined && gravador.isTypeSupported(formato);
    } catch {
      return false;
    }
  });
}

export function avaliarSuporte(): SuporteDeAudio {
  if (typeof window === "undefined" || typeof navigator === "undefined") {
    return "api-indisponivel";
  }
  if (window.isSecureContext === false) {
    return "contexto-inseguro";
  }
  const dispositivos = (navigator as { mediaDevices?: { getUserMedia?: unknown } }).mediaDevices;
  if (
    typeof dispositivos?.getUserMedia !== "function" ||
    gravadorDisponivel() === undefined ||
    typeof URL.createObjectURL !== "function" ||
    typeof URL.revokeObjectURL !== "function"
  ) {
    return "api-indisponivel";
  }
  return escolherFormatoDeGravacao() === undefined ? "formato-incompativel" : "disponivel";
}

export function classificarFalhaDePermissao(erro: unknown): FalhaDePermissao {
  const nome = (erro as { name?: unknown } | null | undefined)?.name;
  switch (nome) {
    case "NotAllowedError":
    case "SecurityError":
      return "permissao-negada";
    case "NotFoundError":
    case "OverconstrainedError":
      return "microfone-inexistente";
    case "NotReadableError":
    case "AbortError":
      return "dispositivo-ocupado";
    default:
      return "desconhecida";
  }
}
