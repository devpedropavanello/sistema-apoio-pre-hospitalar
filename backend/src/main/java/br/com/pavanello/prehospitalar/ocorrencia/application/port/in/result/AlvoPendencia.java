package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.util.Comparator;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;

public record AlvoPendencia(TipoAlvo tipo, CodigoAchado codigo) {

    public enum TipoAlvo {
        QUEIXA_PRINCIPAL,
        ACHADO
    }

    public static final Comparator<AlvoPendencia> ORDEM_CANONICA = Comparator
            .comparing(AlvoPendencia::tipo)
            .thenComparing(AlvoPendencia::codigo, Comparator.nullsFirst(Comparator.naturalOrder()));

    public static final String CAMPO_TIPO = "tipo";
    public static final String CAMPO_CODIGO = "codigo";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String COMBINACAO_INVALIDA = "COMBINACAO_INVALIDA";

    public AlvoPendencia {
        if (tipo == null) {
            throw new OcorrenciaInvalidaException(CAMPO_TIPO, OBRIGATORIO);
        }
        if (tipo == TipoAlvo.ACHADO && codigo == null) {
            throw new OcorrenciaInvalidaException(CAMPO_CODIGO, OBRIGATORIO);
        }
        if (tipo == TipoAlvo.QUEIXA_PRINCIPAL && codigo != null) {
            throw new OcorrenciaInvalidaException(CAMPO_CODIGO, COMBINACAO_INVALIDA);
        }
    }

    public static AlvoPendencia queixaPrincipal() {
        return new AlvoPendencia(TipoAlvo.QUEIXA_PRINCIPAL, null);
    }

    public static AlvoPendencia achado(CodigoAchado codigo) {
        return new AlvoPendencia(TipoAlvo.ACHADO, codigo);
    }
}
