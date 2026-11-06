import { spawn } from "node:child_process";
import { existsSync, readdirSync, statSync } from "node:fs";
import { createServer } from "node:net";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

export const RAIZ = fileURLToPath(new URL("../../..", import.meta.url));

const ENTRADAS_DO_BUILD = ["src", "public", "next.config.ts", "package.json", "package-lock.json", "tsconfig.json"];
const LIMITE_PRONTIDAO_MS = 60_000;
const LIMITE_SAIDA_DIAGNOSTICO = 4096;

export type ServidorNext = {
  base: string;
  encerrar: () => Promise<void>;
};

function modificacaoMaisRecente(caminho: string): number {
  if (!existsSync(caminho)) {
    return 0;
  }
  const estado = statSync(caminho);
  if (!estado.isDirectory()) {
    return estado.mtimeMs;
  }
  return readdirSync(caminho).reduce(
    (maior, nome) => Math.max(maior, modificacaoMaisRecente(join(caminho, nome))),
    estado.mtimeMs,
  );
}

export function exigirBuildAtualizado(): void {
  const buildId = join(RAIZ, ".next", "BUILD_ID");
  if (!existsSync(buildId)) {
    throw new Error("Build de produção ausente. Execute `npm run test:http`, que gera o build antes da suíte HTTP.");
  }
  const geradoEm = statSync(buildId).mtimeMs;
  const fontes = Math.max(...ENTRADAS_DO_BUILD.map((entrada) => modificacaoMaisRecente(join(RAIZ, entrada))));
  if (fontes > geradoEm) {
    throw new Error("Build de produção anterior às fontes atuais. Execute `npm run test:http` para gerar um build atualizado.");
  }
}

function portaLivre(): Promise<number> {
  return new Promise((resolver, rejeitar) => {
    const temporario = createServer();
    temporario.once("error", rejeitar);
    temporario.listen(0, "127.0.0.1", () => {
      const endereco = temporario.address();
      const porta = typeof endereco === "object" && endereco !== null ? endereco.port : 0;
      temporario.close(() => resolver(porta));
    });
  });
}

export async function iniciarServidorNext(ambiente: Record<string, string>): Promise<ServidorNext> {
  exigirBuildAtualizado();
  const porta = await portaLivre();
  const base = `http://127.0.0.1:${porta}`;
  const processo = spawn(
    process.execPath,
    ["node_modules/next/dist/bin/next", "start", "--hostname", "127.0.0.1", "--port", String(porta)],
    {
      cwd: RAIZ,
      stdio: ["ignore", "ignore", "pipe"],
      env: {
        PATH: process.env.PATH,
        NODE_ENV: "production",
        NEXT_TELEMETRY_DISABLED: "1",
        ...ambiente,
      },
    },
  );
  let diagnostico = "";
  processo.stderr?.on("data", (pedaco: Buffer) => {
    diagnostico = (diagnostico + pedaco.toString("utf8")).slice(-LIMITE_SAIDA_DIAGNOSTICO);
  });
  const encerrado = new Promise<void>((resolver) => processo.once("exit", () => resolver()));

  async function encerrar(): Promise<void> {
    if (processo.exitCode === null && processo.signalCode === null) {
      processo.kill("SIGTERM");
    }
    await encerrado;
  }

  const limite = Date.now() + LIMITE_PRONTIDAO_MS;
  while (Date.now() < limite) {
    if (processo.exitCode !== null || processo.signalCode !== null) {
      throw new Error(`O servidor Next isolado encerrou antes de ficar pronto.\n${diagnostico}`);
    }
    try {
      await fetch(`${base}/api/profissional/auth/sessao`, { method: "OPTIONS" });
      return { base, encerrar };
    } catch {
      await new Promise((resolver) => setTimeout(resolver, 200));
    }
  }
  await encerrar();
  throw new Error(`O servidor Next isolado não ficou pronto a tempo.\n${diagnostico}`);
}
