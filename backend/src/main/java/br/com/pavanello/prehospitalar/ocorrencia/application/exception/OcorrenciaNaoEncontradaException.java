package br.com.pavanello.prehospitalar.ocorrencia.application.exception;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;

/**
 * Indica somente que o mecanismo de leitura não possui a ocorrência solicitada.
 * Falhas de infraestrutura não devem ser convertidas nesta exceção.
 */
public class OcorrenciaNaoEncontradaException extends RuntimeException {

    private final OcorrenciaId ocorrenciaId;

    public OcorrenciaNaoEncontradaException(OcorrenciaId ocorrenciaId) {
        super("Ocorrência não encontrada: " + ocorrenciaId.value());
        this.ocorrenciaId = ocorrenciaId;
    }

    public OcorrenciaId getOcorrenciaId() {
        return ocorrenciaId;
    }
}
