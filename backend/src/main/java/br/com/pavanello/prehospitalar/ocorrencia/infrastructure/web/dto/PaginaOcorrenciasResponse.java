package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import java.util.List;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;

public record PaginaOcorrenciasResponse(
        List<OcorrenciaResumoResponse> itens,
        int page,
        int size,
        long totalElementos,
        long totalPaginas) {

    public static PaginaOcorrenciasResponse fromResult(PaginaOcorrenciasResult result) {
        return new PaginaOcorrenciasResponse(
                result.itens().stream().map(OcorrenciaResumoResponse::fromResult).toList(),
                result.page(),
                result.size(),
                result.totalElementos(),
                result.totalPaginas());
    }
}
