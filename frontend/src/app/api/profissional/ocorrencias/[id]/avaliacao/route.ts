import { avaliacaoOcorrenciaProfissional } from "../../../../../../lib/autenticacao/producao";
import { respostaMetodoNaoPermitido } from "../../../../../../lib/autenticacao/respostas";

export const dynamic = "force-dynamic";

export const POST = avaliacaoOcorrenciaProfissional;

export const GET = () => respostaMetodoNaoPermitido("POST");

export const HEAD = () => respostaMetodoNaoPermitido("POST");

export const OPTIONS = () => respostaMetodoNaoPermitido("POST");

export const PUT = () => respostaMetodoNaoPermitido("POST");

export const PATCH = () => respostaMetodoNaoPermitido("POST");

export const DELETE = () => respostaMetodoNaoPermitido("POST");
