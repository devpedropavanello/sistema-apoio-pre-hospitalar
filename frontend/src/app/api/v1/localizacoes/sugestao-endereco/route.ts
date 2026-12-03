import { sugerirEndereco } from "../../../../../lib/localizacao/geocodificador-sintetico";
import { lerAmbienteIngressoCidadao } from "../../../../../lib/ingresso-cidadao";
import { criarSugestaoEnderecoHandler } from "../../../../../lib/localizacao/sugestao-endereco-handler";

export const POST = criarSugestaoEnderecoHandler({
  obterOrigensPermitidas: () => process.env.BFF_LOCALIZACAO_ALLOWED_ORIGINS,
  sugerirEndereco,
  obterAmbienteIngresso: lerAmbienteIngressoCidadao,
});
