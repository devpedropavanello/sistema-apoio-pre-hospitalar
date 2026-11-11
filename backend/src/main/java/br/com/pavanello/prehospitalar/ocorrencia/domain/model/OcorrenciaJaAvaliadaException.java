package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.util.Objects;

public class OcorrenciaJaAvaliadaException extends RuntimeException {

    private final OcorrenciaId ocorrenciaId;

    public OcorrenciaJaAvaliadaException(OcorrenciaId ocorrenciaId) {
        super("Ocorrência já avaliada");
        this.ocorrenciaId = Objects.requireNonNull(ocorrenciaId, "Identificador da ocorrência não pode ser nulo");
    }

    public OcorrenciaId getOcorrenciaId() {
        return ocorrenciaId;
    }
}
