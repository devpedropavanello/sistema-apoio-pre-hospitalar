import { createServer, type IncomingHttpHeaders, type IncomingMessage, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";

export type RequisicaoBinaria = {
  metodo: string;
  caminho: string;
  headers: IncomingHttpHeaders;
  corpo: Buffer;
};

export type ComportamentoBinario = (
  requisicao: RequisicaoBinaria,
  resposta: ServerResponse,
  original: IncomingMessage,
) => void | Promise<void>;

export type UpstreamBinario = {
  origem: string;
  requisicoes: RequisicaoBinaria[];
  recebidasIniciadas: () => number;
  cancelamentosObservados: () => number;
  aguardarCancelamento: () => Promise<void>;
  fechar: () => Promise<void>;
};

export type OpcoesUpstreamBinario = {
  aoIniciar?: (original: IncomingMessage, resposta: ServerResponse) => void;
};

export async function iniciarUpstreamBinario(
  comportamento: ComportamentoBinario,
  opcoes: OpcoesUpstreamBinario = {},
): Promise<UpstreamBinario> {
  const requisicoes: RequisicaoBinaria[] = [];
  let iniciadas = 0;
  let cancelamentos = 0;
  let notificarCancelamento: () => void = () => undefined;
  const cancelamento = new Promise<void>((resolver) => {
    notificarCancelamento = resolver;
  });

  const servidor = createServer((original, resposta) => {
    iniciadas++;
    resposta.on("close", () => {
      if (!resposta.writableFinished) {
        cancelamentos++;
        notificarCancelamento();
      }
    });
    opcoes.aoIniciar?.(original, resposta);
    const pedacos: Buffer[] = [];
    original.on("data", (pedaco: Buffer) => pedacos.push(pedaco));
    original.on("error", () => undefined);
    original.on("end", () => {
      const recebida: RequisicaoBinaria = {
        metodo: original.method ?? "",
        caminho: original.url ?? "",
        headers: original.headers,
        corpo: Buffer.concat(pedacos),
      };
      requisicoes.push(recebida);
      void Promise.resolve(comportamento(recebida, resposta, original)).catch(() => undefined);
    });
  });

  await new Promise<void>((resolver) => servidor.listen(0, "127.0.0.1", resolver));
  const { port } = servidor.address() as AddressInfo;

  return {
    origem: `http://127.0.0.1:${port}`,
    requisicoes,
    recebidasIniciadas: () => iniciadas,
    cancelamentosObservados: () => cancelamentos,
    aguardarCancelamento: () => cancelamento,
    fechar: () =>
      new Promise<void>((resolver) => {
        servidor.closeAllConnections();
        servidor.close(() => resolver());
      }),
  };
}

export function portao(): { aberto: Promise<void>; abrir: () => void } {
  let abrir: () => void = () => undefined;
  const aberto = new Promise<void>((resolver) => {
    abrir = resolver;
  });
  return { aberto, abrir };
}
