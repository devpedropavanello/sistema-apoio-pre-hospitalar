package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper;

import java.util.UUID;

/**
 * Indica que uma linha persistida não pode ser representada pelos tipos de leitura sem alterar seus valores.
 * A mensagem identifica somente a ocorrência; não inclui descrição, telefone nem endereço.
 */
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
