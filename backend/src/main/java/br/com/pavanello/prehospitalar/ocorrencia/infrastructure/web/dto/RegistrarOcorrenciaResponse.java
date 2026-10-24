package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import java.time.Instant;
import java.util.UUID;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

public record RegistrarOcorrenciaResponse(
        UUID id,
        StatusOcorrencia status,
        Instant registradaEm) {

    public static RegistrarOcorrenciaResponse fromResult(RegistrarOcorrenciaResult result) {
        return new RegistrarOcorrenciaResponse(
                result.id().value(),
                result.status(),
                result.registradaEm());
    }
}
