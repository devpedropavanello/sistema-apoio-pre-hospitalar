package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.util.Objects;
import java.util.UUID;

public record OcorrenciaId(UUID value) {

    public OcorrenciaId {
        Objects.requireNonNull(value, "Identificador da ocorrência não pode ser nulo");
    }

    public static OcorrenciaId generate() {
        return new OcorrenciaId(UUID.randomUUID());
    }
}
