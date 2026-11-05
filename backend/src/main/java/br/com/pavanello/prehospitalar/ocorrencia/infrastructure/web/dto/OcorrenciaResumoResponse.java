package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import java.time.Instant;
import java.util.UUID;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaResumoResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

public record OcorrenciaResumoResponse(
        UUID id,
        StatusOcorrencia status,
        Instant registradaEm) {

    public static OcorrenciaResumoResponse fromResult(OcorrenciaResumoResult result) {
        return new OcorrenciaResumoResponse(
                result.id().value(),
                result.status(),
                result.registradaEm());
    }
}
