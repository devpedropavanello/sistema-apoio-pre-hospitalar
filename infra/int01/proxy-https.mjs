import { readFileSync } from "node:fs";
import { request as requestHttp } from "node:http";
import { createServer } from "node:https";
import { parseArgs } from "node:util";

const { values } = parseArgs({
  options: {
    cert: { type: "string" },
    key: { type: "string" },
    "listen-port": { type: "string" },
    "upstream-port": { type: "string" },
  },
});

function porta(nome) {
  const valor = Number(values[nome]);
  if (!Number.isInteger(valor) || valor < 1024 || valor > 65535) {
    throw new Error(`--${nome} deve ser uma porta entre 1024 e 65535`);
  }
  return valor;
}

if (!values.cert || !values.key) {
  throw new Error("--cert e --key são obrigatórios");
}

const TEMPO_LIMITE_ORIGEM_MS = 30_000;

const escuta = porta("listen-port");
const upstream = porta("upstream-port");

function alvoLocalValido(alvo) {
  if (typeof alvo !== "string" || alvo[0] !== "/" || alvo[1] === "/") return false;
  return !alvo.split("?", 1)[0].includes("\\");
}

const servidor = createServer(
  { key: readFileSync(values.key), cert: readFileSync(values.cert) },
  (entrada, saida) => {
    if (!alvoLocalValido(entrada.url)) {
      entrada.resume();
      saida.writeHead(400, { "content-type": "text/plain; charset=utf-8" });
      saida.end("Requisição inválida");
      return;
    }
    const cabecalhos = { ...entrada.headers, "x-forwarded-proto": "https" };
    delete cabecalhos["x-forwarded-host"];
    delete cabecalhos["x-forwarded-for"];
    let esgotado = false;
    const encaminhada = requestHttp(
      { host: "127.0.0.1", port: upstream, method: entrada.method, path: entrada.url, headers: cabecalhos },
      (resposta) => {
        resposta.on("error", () => saida.destroy());
        resposta.on("close", () => {
          if (!resposta.complete) saida.destroy();
        });
        saida.writeHead(resposta.statusCode ?? 502, resposta.headers);
        resposta.pipe(saida);
      },
    );
    encaminhada.setTimeout(TEMPO_LIMITE_ORIGEM_MS, () => {
      esgotado = true;
      encaminhada.destroy(new Error("Tempo limite da origem excedido"));
    });
    encaminhada.on("error", () => {
      if (saida.destroyed) return;
      if (saida.headersSent) {
        saida.destroy();
        return;
      }
      saida.writeHead(esgotado ? 504 : 502, { "content-type": "text/plain; charset=utf-8" });
      saida.end(esgotado ? "Tempo limite da origem excedido" : "Origem indisponível");
    });
    entrada.on("error", () => encaminhada.destroy());
    saida.on("error", () => encaminhada.destroy());
    saida.on("close", () => {
      if (!saida.writableFinished) encaminhada.destroy();
    });
    entrada.pipe(encaminhada);
  },
);

servidor.listen(escuta, "127.0.0.1");
