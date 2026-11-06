import "server-only";

import { criarConsultaOcorrenciasProfissionalHandler } from "../ocorrencias/consulta-profissional-handler";
import { obterConfiguracaoProfissional, type ConfiguracaoProfissional } from "./configuracao";
import { criarHandlersAutenticacaoProfissional } from "./handlers";
import { criarProvedorOidc, type ProvedorOidc } from "./oidc";
import { criarRenovadorTokens } from "./renovacao";
import { obterServicoSessoes } from "./sessao";

const TIMEOUT_CONSULTA_OCORRENCIAS_MS = 10_000;

let provedorEmUso: { chave: string; provedor: ProvedorOidc } | undefined;

function obterProvedor(configuracao: ConfiguracaoProfissional): ProvedorOidc {
  const chave = [configuracao.issuer, configuracao.clientId, configuracao.clientSecret].join("\n");
  if (provedorEmUso?.chave !== chave) {
    provedorEmUso = { chave, provedor: criarProvedorOidc(configuracao) };
  }
  return provedorEmUso.provedor;
}

const obterConfiguracao = () => obterConfiguracaoProfissional();
const servico = obterServicoSessoes();

export const handlersAutenticacaoProfissional = criarHandlersAutenticacaoProfissional({
  obterConfiguracao,
  obterProvedor,
  servico,
});

export const consultaOcorrenciasProfissional = criarConsultaOcorrenciasProfissionalHandler({
  servico,
  renovador: criarRenovadorTokens({ servico, obterConfiguracao, obterProvedor }),
  obterOrigem: () => process.env.BACKEND_API_ORIGIN,
  timeoutMs: TIMEOUT_CONSULTA_OCORRENCIAS_MS,
});
