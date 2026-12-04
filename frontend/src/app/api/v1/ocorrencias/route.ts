import { lerAmbienteIngressoCidadao } from "../../../../lib/ingresso-cidadao";
import { criarRegistroOcorrenciaHandler } from "../../../../lib/ocorrencias/registro-handler";

export const POST = criarRegistroOcorrenciaHandler({
  obterOrigem: () => process.env.BACKEND_API_ORIGIN,
  timeoutMs: 10_000,
  obterAmbienteIngresso: lerAmbienteIngressoCidadao,
});
