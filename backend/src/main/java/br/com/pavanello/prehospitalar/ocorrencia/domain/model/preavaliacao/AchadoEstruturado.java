package br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao;

import java.util.List;
import java.util.Objects;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;

public record AchadoEstruturado(CodigoAchado codigo, EstadoAchado estado, List<EvidenciaRef> evidencias) {

    public static final String CAMPO_CODIGO = "codigo";
    public static final String CAMPO_ESTADO = "estado";
    public static final String CAMPO_EVIDENCIAS = "evidencias";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String COMBINACAO_INVALIDA = "COMBINACAO_INVALIDA";

    public AchadoEstruturado {
        if (codigo == null) {
            throw new OcorrenciaInvalidaException(CAMPO_CODIGO, OBRIGATORIO);
        }
        if (estado == null) {
            throw new OcorrenciaInvalidaException(CAMPO_ESTADO, OBRIGATORIO);
        }
        if (evidencias == null || evidencias.stream().anyMatch(Objects::isNull)) {
            throw new OcorrenciaInvalidaException(CAMPO_EVIDENCIAS, OBRIGATORIO);
        }
        evidencias = List.copyOf(evidencias);
        if (estado == EstadoAchado.NAO_INFORMADO) {
            if (!evidencias.isEmpty()) {
                throw new OcorrenciaInvalidaException(CAMPO_EVIDENCIAS, COMBINACAO_INVALIDA);
            }
        } else if (evidencias.isEmpty()) {
            throw new OcorrenciaInvalidaException(CAMPO_EVIDENCIAS, OBRIGATORIO);
        }
    }
}
