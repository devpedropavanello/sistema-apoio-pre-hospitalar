import { respostaMetodoNaoPermitido } from "../../../../../lib/autenticacao/respostas";
import { handlersAutenticacaoProfissional } from "../../../../../lib/autenticacao/producao";

export const dynamic = "force-dynamic";

export const POST = handlersAutenticacaoProfissional.logout;

export const GET = () => respostaMetodoNaoPermitido("POST");

export const HEAD = () => respostaMetodoNaoPermitido("POST");
