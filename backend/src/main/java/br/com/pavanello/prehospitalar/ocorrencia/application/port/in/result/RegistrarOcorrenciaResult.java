package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.time.Instant;
import java.util.Objects;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

public record RegistrarOcorrenciaResult(
        OcorrenciaId id,
        StatusOcorrencia status,
        Instant registradaEm) {

    public static RegistrarOcorrenciaResult from(Ocorrencia ocorrencia) {
        Objects.requireNonNull(ocorrencia, "Ocorrência não pode ser nula");

        return new RegistrarOcorrenciaResult(
                ocorrencia.id(),
                ocorrencia.status(),
                ocorrencia.registradaEm());
    }
}
