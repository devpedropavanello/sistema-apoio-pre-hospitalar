package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.util.List;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;

public record PaginaOcorrenciasResult(
        List<OcorrenciaResumoResult> itens,
        int page,
        int size,
        long totalElementos) {

    public PaginaOcorrenciasResult {
        itens = List.copyOf(itens);

        if (page < 0) {
            throw new IllegalArgumentException("Página da listagem de ocorrências não pode ser negativa");
        }
        if (size < PaginacaoOcorrencias.SIZE_MINIMO || size > PaginacaoOcorrencias.SIZE_MAXIMO) {
            throw new IllegalArgumentException(
                    "Tamanho da página de ocorrências deve estar entre "
                            + PaginacaoOcorrencias.SIZE_MINIMO + " e " + PaginacaoOcorrencias.SIZE_MAXIMO);
        }
        if (totalElementos < 0) {
            throw new IllegalArgumentException("Total de ocorrências não pode ser negativo");
        }
        if (itens.size() > size) {
            throw new IllegalArgumentException("Página de ocorrências não pode conter mais itens que o tamanho pedido");
        }
    }

    public long totalPaginas() {
        return Math.ceilDiv(totalElementos, size);
    }
}
