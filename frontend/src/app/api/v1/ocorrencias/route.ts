import { criarRegistroOcorrenciaHandler } from "../../../../lib/ocorrencias/registro-handler";

export const POST = criarRegistroOcorrenciaHandler({
  obterOrigem: () => process.env.BACKEND_API_ORIGIN,
  timeoutMs: 10_000,
});
