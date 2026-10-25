package br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao;

import java.util.List;
import java.util.Objects;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;

public record PendenciaDados(MotivoPendencia motivo, List<EvidenciaRef> evidencias) {

    public static final String CAMPO_MOTIVO = "motivo";
    public static final String CAMPO_EVIDENCIAS = "evidencias";

    public static final String OBRIGATORIO = "OBRIGATORIO";

    public PendenciaDados {
        if (motivo == null) {
            throw new OcorrenciaInvalidaException(CAMPO_MOTIVO, OBRIGATORIO);
        }
        if (evidencias == null || evidencias.stream().anyMatch(Objects::isNull)) {
            throw new OcorrenciaInvalidaException(CAMPO_EVIDENCIAS, OBRIGATORIO);
        }
        evidencias = List.copyOf(evidencias);
    }
}
