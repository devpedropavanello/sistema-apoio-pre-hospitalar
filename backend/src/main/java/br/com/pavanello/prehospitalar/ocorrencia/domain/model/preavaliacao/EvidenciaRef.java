package br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao;

import java.util.UUID;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;

public record EvidenciaRef(UUID fonte, int revisao) {

    public static final String CAMPO_FONTE = "fonte";
    public static final String CAMPO_REVISAO = "revisao";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";

    public EvidenciaRef {
        if (fonte == null) {
            throw new OcorrenciaInvalidaException(CAMPO_FONTE, OBRIGATORIO);
        }
        if (revisao <= 0) {
            throw new OcorrenciaInvalidaException(CAMPO_REVISAO, FORMATO_INVALIDO);
        }
    }
}
