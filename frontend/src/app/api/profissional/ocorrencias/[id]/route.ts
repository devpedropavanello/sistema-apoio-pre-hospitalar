import { detalheOcorrenciaProfissional } from "../../../../../lib/autenticacao/producao";
import { respostaMetodoNaoPermitido } from "../../../../../lib/autenticacao/respostas";

export const dynamic = "force-dynamic";

export const GET = detalheOcorrenciaProfissional;

export const HEAD = () => respostaMetodoNaoPermitido("GET");

export const OPTIONS = () => respostaMetodoNaoPermitido("GET");

export const POST = () => respostaMetodoNaoPermitido("GET");

export const PUT = () => respostaMetodoNaoPermitido("GET");

export const PATCH = () => respostaMetodoNaoPermitido("GET");

export const DELETE = () => respostaMetodoNaoPermitido("GET");
