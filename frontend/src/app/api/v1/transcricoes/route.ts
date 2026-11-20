import { criarTranscricaoHandler } from "../../../../lib/transcricao/transcricao-handler";

export const POST = criarTranscricaoHandler({
  habilitada: () => process.env.BFF_TRANSCRICAO_ENABLED === "true",
  obterOrigem: () => process.env.BACKEND_API_ORIGIN,
  obterOrigensPermitidas: () => process.env.BFF_TRANSCRICAO_ALLOWED_ORIGINS,
  timeoutMs: 30_000,
});
