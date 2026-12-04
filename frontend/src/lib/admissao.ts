export type OpcoesAdmissao = {
  maxConcorrentes: number;
  maxPorJanela: number;
  janelaMs: number;
  agora: () => number;
  prioridade?: "CONCORRENCIA" | "QUOTA";
};

export type ResultadoAdmissao =
  | { admitida: true; liberar: () => void }
  | { admitida: false; codigo: "CONCORRENCIA_EXCEDIDA" }
  | { admitida: false; codigo: "QUOTA_EXCEDIDA"; retryAfterSegundos: number };

export type Admissao = {
  admitir: () => ResultadoAdmissao;
  instantesRetidos: () => number;
};

const CONCORRENCIA_EXCEDIDA: ResultadoAdmissao = { admitida: false, codigo: "CONCORRENCIA_EXCEDIDA" };

export function criarAdmissao(opcoes: OpcoesAdmissao): Admissao {
  const { maxConcorrentes, maxPorJanela, janelaMs, agora } = opcoes;
  const quotaPrimeiro = opcoes.prioridade === "QUOTA";
  const admissoesNaJanela: number[] = [];
  let emAndamento = 0;

  function verificarQuota(instante: number): ResultadoAdmissao | undefined {
    while (admissoesNaJanela.length > 0 && instante - (admissoesNaJanela[0] ?? instante) >= janelaMs) {
      admissoesNaJanela.shift();
    }
    const maisAntiga = admissoesNaJanela[0];
    if (admissoesNaJanela.length >= maxPorJanela && maisAntiga !== undefined) {
      const esperaMs = maisAntiga + janelaMs - instante;
      return { admitida: false, codigo: "QUOTA_EXCEDIDA", retryAfterSegundos: Math.max(1, Math.ceil(esperaMs / 1000)) };
    }
    return undefined;
  }

  return {
    admitir(): ResultadoAdmissao {
      if (!quotaPrimeiro && emAndamento >= maxConcorrentes) {
        return CONCORRENCIA_EXCEDIDA;
      }
      const instante = agora();
      const recusaPorQuota = verificarQuota(instante);
      if (recusaPorQuota !== undefined) {
        return recusaPorQuota;
      }
      if (quotaPrimeiro && emAndamento >= maxConcorrentes) {
        return CONCORRENCIA_EXCEDIDA;
      }
      admissoesNaJanela.push(instante);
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
    instantesRetidos: () => admissoesNaJanela.length,
  };
}
