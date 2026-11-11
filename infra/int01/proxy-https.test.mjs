import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { createServer as createHttpServer } from "node:http";
import { createServer as createNetServer } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, before, beforeEach, describe, it } from "node:test";
import { connect } from "node:tls";
import { fileURLToPath } from "node:url";

const PROXY = fileURLToPath(new URL("./proxy-https.mjs", import.meta.url));
const LIMITE_RESPOSTA_MS = 5_000;

let diretorio;
let certificado;
let origem;
let portaOrigem;
let portaProxy;
let processoProxy;
let saidaProxy = "";
let recebidas = [];

function portaLivre() {
  return new Promise((resolve, reject) => {
    const servidor = createNetServer();
    servidor.on("error", reject);
    servidor.listen(0, "127.0.0.1", () => {
      const { port } = servidor.address();
      servidor.close(() => resolve(port));
    });
  });
}

function gerarCertificadoDeTeste() {
  const chave = join(diretorio, "chave.pem");
  const cert = join(diretorio, "cert.pem");
  execFileSync(
    "openssl",
    [
      "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1", "-nodes",
      "-keyout", chave, "-out", cert, "-days", "1", "-subj", "/CN=localhost",
      "-addext", "subjectAltName=DNS:localhost,IP:127.0.0.1",
    ],
    { stdio: "ignore" },
  );
  certificado = readFileSync(cert);
  return { chave, cert };
}

function iniciarOrigemSintetica() {
  origem = createHttpServer((entrada, saida) => {
    const corpo = [];
    entrada.on("data", (parte) => corpo.push(parte));
    entrada.on("end", () => {
      recebidas.push({
        metodo: entrada.method,
        url: entrada.url,
        cabecalhos: entrada.headers,
        corpo: Buffer.concat(corpo).toString("utf8"),
      });
      if (entrada.url === "/redirecionar") {
        saida.writeHead(308, { location: "/destino?a=1" });
        saida.end();
        return;
      }
      if (entrada.url === "/cookies") {
        saida.writeHead(200, {
          "content-type": "text/plain",
          "set-cookie": ["sessao=abc; Path=/; HttpOnly; Secure", "csrf=xyz; Path=/; Secure"],
        });
        saida.end("ok");
        return;
      }
      saida.writeHead(200, { "content-type": "text/plain" });
      saida.end(`origem:${entrada.url}`);
    });
  });
  return new Promise((resolve) => {
    origem.listen(0, "127.0.0.1", () => {
      portaOrigem = origem.address().port;
      resolve();
    });
  });
}

function aguardarProntidao() {
  return new Promise((resolve, reject) => {
    let tentativas = 0;
    const tentar = () => {
      if (processoProxy.exitCode !== null) {
        reject(new Error(`proxy encerrou antes de ficar pronto: ${saidaProxy}`));
        return;
      }
      const socket = connect({ host: "127.0.0.1", port: portaProxy, servername: "localhost", ca: certificado });
      socket.on("secureConnect", () => {
        socket.destroy();
        resolve();
      });
      socket.on("error", () => {
        socket.destroy();
        if (++tentativas >= 100) {
          reject(new Error("proxy não ficou pronto a tempo"));
          return;
        }
        setTimeout(tentar, 100);
      });
    };
    tentar();
  });
}

async function iniciarProxy({ chave, cert }) {
  portaProxy = await portaLivre();
  processoProxy = spawn(
    process.execPath,
    [PROXY, "--cert", cert, "--key", chave, "--listen-port", String(portaProxy), "--upstream-port", String(portaOrigem)],
    { stdio: ["ignore", "pipe", "pipe"], env: { PATH: process.env.PATH } },
  );
  processoProxy.stdout.on("data", (parte) => (saidaProxy += parte));
  processoProxy.stderr.on("data", (parte) => (saidaProxy += parte));
  await aguardarProntidao();
}

function encerrarProxy() {
  if (!processoProxy || processoProxy.exitCode !== null) return Promise.resolve();
  return new Promise((resolve) => {
    processoProxy.once("exit", resolve);
    processoProxy.kill("SIGTERM");
  });
}

function enviarBruto(texto) {
  return new Promise((resolve, reject) => {
    const partes = [];
    const socket = connect({ host: "127.0.0.1", port: portaProxy, servername: "localhost", ca: certificado });
    const prazo = setTimeout(() => {
      socket.destroy();
      reject(new Error("tempo limite aguardando resposta do proxy"));
    }, LIMITE_RESPOSTA_MS);
    socket.on("secureConnect", () => socket.write(texto));
    socket.on("data", (parte) => partes.push(parte));
    socket.on("error", (erro) => {
      clearTimeout(prazo);
      reject(erro);
    });
    socket.on("close", () => {
      clearTimeout(prazo);
      resolve(Buffer.concat(partes).toString("utf8"));
    });
  });
}

function requisicao(linha, { cabecalhos = [], corpo = "" } = {}) {
  const extras = corpo ? [`Content-Length: ${Buffer.byteLength(corpo)}`] : [];
  return [linha, "Host: localhost", "Connection: close", ...extras, ...cabecalhos, "", corpo].join("\r\n");
}

function statusDe(resposta) {
  return [...resposta.matchAll(/^HTTP\/1\.1 (\d{3})/gm)].map((encontrado) => Number(encontrado[1]));
}

function cabecalhosDe(resposta) {
  const [cabecalho] = resposta.split("\r\n\r\n");
  return cabecalho.split("\r\n").slice(1);
}

describe("proxy HTTPS: validação do request-target", () => {
  before(async () => {
    diretorio = mkdtempSync(join(tmpdir(), "int01-proxy-teste-"));
    const arquivos = gerarCertificadoDeTeste();
    await iniciarOrigemSintetica();
    await iniciarProxy(arquivos);
  });

  beforeEach(() => {
    recebidas = [];
  });

  after(async () => {
    await encerrarProxy();
    await new Promise((resolve) => (origem ? origem.close(resolve) : resolve()));
    if (diretorio) rmSync(diretorio, { recursive: true, force: true });
  });

  const alvosRejeitados = [
    ["GET", "http://evil.example/x"],
    ["GET", "https://evil.example/x"],
    ["GET", "HTTP://evil.example/x"],
    ["GET", "ftp://evil.example/x"],
    ["GET", "//evil.example/x"],
    ["GET", "//"],
    ["GET", "///evil.example"],
    ["GET", "//evil.example?x=1"],
    ["GET", "/\\evil.example/x"],
    ["GET", "/a/\\evil.example"],
    ["GET", "//\\evil.example"],
    ["GET", "/a\\"],
    ["GET", "/a\\?x=1"],
    ["GET", "*"],
    ["OPTIONS", "*"],
    ["POST", "http://evil.example/x"],
  ];

  for (const [metodo, alvo] of alvosRejeitados) {
    it(`rejeita ${metodo} ${JSON.stringify(alvo)} com 400 sem encaminhar à origem`, async () => {
      const resposta = await enviarBruto(requisicao(`${metodo} ${alvo} HTTP/1.1`));

      assert.deepEqual(statusDe(resposta), [400]);
      assert.match(resposta, /Requisição inválida/);
      assert.equal(resposta.includes("evil.example"), false);
      assert.deepEqual(recebidas, []);
    });
  }

  it("rejeita alvo sem barra inicial com 400 sem encaminhar à origem", async () => {
    const resposta = await enviarBruto(requisicao("GET evil.example/x HTTP/1.1"));

    assert.deepEqual(statusDe(resposta), [400]);
    assert.deepEqual(recebidas, []);
  });

  it("consome o corpo da requisição rejeitada e atende a requisição válida seguinte na mesma conexão", async () => {
    const rejeitada = requisicao("POST http://evil.example/x HTTP/1.1", { corpo: "corpo-rejeitado" }).replace(
      "Connection: close\r\n",
      "",
    );
    const valida = requisicao("GET /valida HTTP/1.1");

    const resposta = await enviarBruto(rejeitada + valida);

    assert.deepEqual(statusDe(resposta), [400, 200]);
    assert.deepEqual(
      recebidas.map(({ metodo, url }) => [metodo, url]),
      [["GET", "/valida"]],
    );
  });

  const alvosLegitimos = [
    "/",
    "/profissional",
    "/a//b",
    "/a/b/",
    "/a%2Fb/c%5Cd",
    "/%2F%2Fevil.example",
    "/api/profissional/auth/callback?code=c%20d&state=s&state=t",
    "/a?proxima=//evil.example/x",
    "/busca?q=a%5Cb&q=%C3%A7",
    "/a?",
  ];

  for (const alvo of alvosLegitimos) {
    it(`encaminha ${JSON.stringify(alvo)} sem alteração`, async () => {
      const resposta = await enviarBruto(requisicao(`GET ${alvo} HTTP/1.1`));

      assert.deepEqual(statusDe(resposta), [200]);
      assert.deepEqual(
        recebidas.map(({ url }) => url),
        [alvo],
      );
      assert.match(resposta, new RegExp(`origem:${alvo.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}`));
    });
  }

  it("encaminha método e corpo de requisição legítima", async () => {
    const resposta = await enviarBruto(requisicao("POST /dados?x=1 HTTP/1.1", { corpo: "conteudo" }));

    assert.deepEqual(statusDe(resposta), [200]);
    assert.deepEqual(
      recebidas.map(({ metodo, url, corpo }) => [metodo, url, corpo]),
      [["POST", "/dados?x=1", "conteudo"]],
    );
  });

  it("preserva o cookie enviado pelo cliente e todos os Set-Cookie da origem", async () => {
    const resposta = await enviarBruto(requisicao("GET /cookies HTTP/1.1", { cabecalhos: ["Cookie: sessao=cliente"] }));

    assert.deepEqual(statusDe(resposta), [200]);
    assert.equal(recebidas[0].cabecalhos.cookie, "sessao=cliente");
    const setCookies = cabecalhosDe(resposta).filter((linha) => /^set-cookie:/i.test(linha));
    assert.equal(setCookies.length, 2);
    assert.match(setCookies[0], /sessao=abc; Path=\/; HttpOnly; Secure/);
    assert.match(setCookies[1], /csrf=xyz; Path=\/; Secure/);
  });

  it("preserva redirecionamento da origem sem segui-lo", async () => {
    const resposta = await enviarBruto(requisicao("GET /redirecionar HTTP/1.1"));

    assert.deepEqual(statusDe(resposta), [308]);
    assert.ok(cabecalhosDe(resposta).some((linha) => /^location: \/destino\?a=1$/i.test(linha)));
    assert.deepEqual(
      recebidas.map(({ url }) => url),
      ["/redirecionar"],
    );
  });

  it("não emite saída própria durante os testes", () => {
    assert.equal(saidaProxy, "");
  });
});
