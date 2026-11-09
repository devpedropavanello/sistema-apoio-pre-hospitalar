import { consultaOcorrenciasProfissional } from "../../../../lib/autenticacao/producao";
import { respostaMetodoNaoPermitido } from "../../../../lib/autenticacao/respostas";

export const dynamic = "force-dynamic";

export const GET = consultaOcorrenciasProfissional;

export const HEAD = () => respostaMetodoNaoPermitido("GET");
