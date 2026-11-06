import { respostaMetodoNaoPermitido } from "../../../../../lib/autenticacao/respostas";
import { handlersAutenticacaoProfissional } from "../../../../../lib/autenticacao/producao";

export const dynamic = "force-dynamic";

export const GET = handlersAutenticacaoProfissional.callback;

export const HEAD = () => respostaMetodoNaoPermitido("GET");
