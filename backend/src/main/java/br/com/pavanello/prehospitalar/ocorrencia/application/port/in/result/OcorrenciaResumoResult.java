package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.time.Instant;
import java.util.Objects;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

public record OcorrenciaResumoResult(
        OcorrenciaId id,
        StatusOcorrencia status,
        Instant registradaEm) {

    public OcorrenciaResumoResult {
        Objects.requireNonNull(id, "Identificador da ocorrência não pode ser nulo");
        Objects.requireNonNull(status, "Status da ocorrência não pode ser nulo");
        Objects.requireNonNull(registradaEm, "Instante de registro da ocorrência não pode ser nulo");
    }
}
