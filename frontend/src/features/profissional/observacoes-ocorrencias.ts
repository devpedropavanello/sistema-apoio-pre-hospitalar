import { useSyncExternalStore } from "react";

export type ObservacoesDaGeracao = {
  avaliadas: ReadonlySet<string>;
  acessoNegado: ReadonlySet<string>;
};

export type ArmazemObservacoes = {
  obter: () => ObservacoesDaGeracao;
  assinar: (ouvinte: () => void) => () => void;
  registrarAvaliada: (id: string) => void;
  registrarAcessoNegado: (id: string) => void;
};

export function criarArmazemObservacoes(): ArmazemObservacoes {
  let atual: ObservacoesDaGeracao = { avaliadas: new Set(), acessoNegado: new Set() };
  const ouvintes = new Set<() => void>();

  function publicar(proximo: ObservacoesDaGeracao): void {
    atual = proximo;
    ouvintes.forEach((ouvinte) => ouvinte());
  }

  return {
    obter: () => atual,
    assinar(ouvinte) {
      ouvintes.add(ouvinte);
      return () => {
        ouvintes.delete(ouvinte);
      };
    },
    registrarAvaliada(id) {
      if (!atual.avaliadas.has(id)) {
        publicar({ ...atual, avaliadas: new Set(atual.avaliadas).add(id) });
      }
    },
    registrarAcessoNegado(id) {
      if (!atual.acessoNegado.has(id)) {
        publicar({ ...atual, acessoNegado: new Set(atual.acessoNegado).add(id) });
      }
    },
  };
}

export function useObservacoes(armazem: ArmazemObservacoes): ObservacoesDaGeracao {
  return useSyncExternalStore(armazem.assinar, armazem.obter, armazem.obter);
}
