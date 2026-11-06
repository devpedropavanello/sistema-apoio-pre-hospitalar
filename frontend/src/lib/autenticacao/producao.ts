import "server-only";

import { obterConfiguracaoProfissional, type ConfiguracaoProfissional } from "./configuracao";
import { criarHandlersAutenticacaoProfissional } from "./handlers";
import { criarProvedorOidc, type ProvedorOidc } from "./oidc";
import { obterServicoSessoes } from "./sessao";

let provedorEmUso: { chave: string; provedor: ProvedorOidc } | undefined;

function obterProvedor(configuracao: ConfiguracaoProfissional): ProvedorOidc {
  const chave = [configuracao.issuer, configuracao.clientId, configuracao.clientSecret].join("\n");
  if (provedorEmUso?.chave !== chave) {
    provedorEmUso = { chave, provedor: criarProvedorOidc(configuracao) };
  }
  return provedorEmUso.provedor;
}

export const handlersAutenticacaoProfissional = criarHandlersAutenticacaoProfissional({
  obterConfiguracao: () => obterConfiguracaoProfissional(),
  obterProvedor,
  servico: obterServicoSessoes(),
});
