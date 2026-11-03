import { createServer, type IncomingHttpHeaders, type IncomingMessage, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";

export type RequisicaoRecebida = {
  metodo: string;
  caminho: string;
  headers: IncomingHttpHeaders;
  corpo: string;
};

export type ComportamentoUpstream = (
  requisicao: RequisicaoRecebida,
  resposta: ServerResponse,
  original: IncomingMessage,
) => void;

export type UpstreamDescartavel = {
  origem: string;
  requisicoes: RequisicaoRecebida[];
  fechar: () => Promise<void>;
};

/** Servidor HTTP local e descartável (loopback, porta efêmera) que simula o backend. */
export async function iniciarUpstream(comportamento: ComportamentoUpstream): Promise<UpstreamDescartavel> {
  const requisicoes: RequisicaoRecebida[] = [];
  const servidor = createServer((original, resposta) => {
    const pedacos: Buffer[] = [];
    original.on("data", (pedaco: Buffer) => pedacos.push(pedaco));
    original.on("end", () => {
      const recebida: RequisicaoRecebida = {
        metodo: original.method ?? "",
        caminho: original.url ?? "",
        headers: original.headers,
        corpo: Buffer.concat(pedacos).toString("utf8"),
      };
      requisicoes.push(recebida);
      comportamento(recebida, resposta, original);
    });
  });

  await new Promise<void>((resolver) => servidor.listen(0, "127.0.0.1", resolver));
  const { port } = servidor.address() as AddressInfo;

  return {
    origem: `http://127.0.0.1:${port}`,
    requisicoes,
    fechar: () =>
      new Promise<void>((resolver) => {
        servidor.closeAllConnections();
        servidor.close(() => resolver());
      }),
  };
}

/** Origem local em que nada escuta: a conexão é recusada. */
export async function origemSemServidor(): Promise<string> {
  const upstream = await iniciarUpstream((_requisicao, resposta) => resposta.end());
  const origem = upstream.origem;
  await upstream.fechar();
  return origem;
}

export function responderJson(
  resposta: ServerResponse,
  status: number,
  corpo: unknown,
  tipo = "application/json",
): void {
  const texto = typeof corpo === "string" ? corpo : JSON.stringify(corpo);
  resposta.writeHead(status, { "Content-Type": tipo });
  resposta.end(texto);
}
