const JANELA_DO_MINUTO_MS = 60_000;
const JANELA_DO_DIA_MS = 86_400_000;

export type OpcoesAdmissaoTranscricao = {
  maxConcorrentes: number;
  maxPorMinuto: number;
  maxPorDia: number;
  agora: () => number;
};

export type ResultadoAdmissao =
  | { admitida: true; liberar: () => void }
  | { admitida: false; motivo: "CONCORRENCIA_EXCEDIDA" }
  | { admitida: false; motivo: "QUOTA_EXCEDIDA"; retryAfterSegundos: number };

export type AdmissaoTranscricao = {
  admitir: () => ResultadoAdmissao;
  instantesRetidos: () => { minuto: number; dia: number };
};

function descartarExpirados(janela: number[], agora: number, duracaoMs: number): void {
  let expirados = 0;
  while (expirados < janela.length && (janela[expirados] ?? 0) + duracaoMs <= agora) {
    expirados++;
  }
  janela.splice(0, expirados);
}

function esperaAteLiberar(janela: number[], maximo: number, agora: number, duracaoMs: number): number | undefined {
  const maisAntigo = janela[0];
  return janela.length < maximo || maisAntigo === undefined ? undefined : maisAntigo + duracaoMs - agora;
}

export function criarAdmissaoTranscricao(opcoes: OpcoesAdmissaoTranscricao): AdmissaoTranscricao {
  const janelaDoMinuto: number[] = [];
  const janelaDoDia: number[] = [];
  let emAndamento = 0;

  return {
    admitir(): ResultadoAdmissao {
      if (emAndamento >= opcoes.maxConcorrentes) {
        return { admitida: false, motivo: "CONCORRENCIA_EXCEDIDA" };
      }
      const agora = opcoes.agora();
      descartarExpirados(janelaDoMinuto, agora, JANELA_DO_MINUTO_MS);
      descartarExpirados(janelaDoDia, agora, JANELA_DO_DIA_MS);
      const esperaMinuto = esperaAteLiberar(janelaDoMinuto, opcoes.maxPorMinuto, agora, JANELA_DO_MINUTO_MS);
      const esperaDia = esperaAteLiberar(janelaDoDia, opcoes.maxPorDia, agora, JANELA_DO_DIA_MS);
      if (esperaMinuto !== undefined || esperaDia !== undefined) {
        const espera = Math.max(esperaMinuto ?? 0, esperaDia ?? 0);
        return { admitida: false, motivo: "QUOTA_EXCEDIDA", retryAfterSegundos: Math.max(1, Math.ceil(espera / 1000)) };
      }
      janelaDoMinuto.push(agora);
      janelaDoDia.push(agora);
      emAndamento++;
      let liberada = false;
      return {
        admitida: true,
        liberar: () => {
          if (!liberada) {
            liberada = true;
            emAndamento--;
          }
        },
      };
    },
    instantesRetidos: () => ({ minuto: janelaDoMinuto.length, dia: janelaDoDia.length }),
  };
}
