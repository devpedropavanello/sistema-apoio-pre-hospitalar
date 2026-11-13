package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import java.time.Instant;
import java.util.UUID;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AvaliarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

public record AvaliarOcorrenciaResponse(
        UUID id,
        StatusOcorrencia status,
        Instant avaliadaEm) {

    public static AvaliarOcorrenciaResponse fromResult(AvaliarOcorrenciaResult result) {
        return new AvaliarOcorrenciaResponse(
                result.id().value(),
                result.status(),
                result.avaliadaEm());
    }
}
