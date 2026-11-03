import { criarRegistroOcorrenciaHandler } from "../../../../lib/ocorrencias/registro-handler";

/**
 * BFF público de registro de ocorrências: navegador → Next.js → Spring Boot.
 * A origem do backend vem de BACKEND_API_ORIGIN (somente servidor, sem NEXT_PUBLIC_).
 */
export const POST = criarRegistroOcorrenciaHandler({
  obterOrigem: () => process.env.BACKEND_API_ORIGIN,
  timeoutMs: 10_000,
});
