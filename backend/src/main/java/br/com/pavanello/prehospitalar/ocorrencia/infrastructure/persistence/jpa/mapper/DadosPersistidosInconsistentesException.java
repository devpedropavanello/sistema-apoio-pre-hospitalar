package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper;

import java.util.UUID;

public class DadosPersistidosInconsistentesException extends RuntimeException {

    private final UUID ocorrenciaId;

    public DadosPersistidosInconsistentesException(UUID ocorrenciaId, Throwable causa) {
        super("Dados persistidos inconsistentes para a ocorrência " + ocorrenciaId, causa);
        this.ocorrenciaId = ocorrenciaId;
    }

    public UUID getOcorrenciaId() {
        return ocorrenciaId;
    }
}
