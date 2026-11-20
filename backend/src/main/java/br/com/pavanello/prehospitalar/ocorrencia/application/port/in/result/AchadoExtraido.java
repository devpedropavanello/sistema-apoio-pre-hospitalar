package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.util.List;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;

public record AchadoExtraido(CodigoAchado codigo, EstadoAchado estado, List<TrechoEvidencia> evidencias) {

    public static final String CAMPO_CODIGO = "codigo";
    public static final String CAMPO_ESTADO = "estado";
    public static final String CAMPO_EVIDENCIAS = "evidencias";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String COMBINACAO_INVALIDA = "COMBINACAO_INVALIDA";
    public static final String TAMANHO_EXCEDIDO = ListaDeEvidencias.TAMANHO_EXCEDIDO;
    public static final String FORMATO_INVALIDO = ListaDeEvidencias.FORMATO_INVALIDO;

    public AchadoExtraido {
        if (codigo == null) {
            throw new OcorrenciaInvalidaException(CAMPO_CODIGO, OBRIGATORIO);
        }
        if (estado == null) {
            throw new OcorrenciaInvalidaException(CAMPO_ESTADO, OBRIGATORIO);
        }
        evidencias = ListaDeEvidencias.validar(
                CAMPO_EVIDENCIAS, evidencias, LimitesEstruturacaoRelato.MAX_CITACOES_POR_ITEM);
        if (estado == EstadoAchado.NAO_INFORMADO) {
            if (!evidencias.isEmpty()) {
                throw new OcorrenciaInvalidaException(CAMPO_EVIDENCIAS, COMBINACAO_INVALIDA);
            }
        } else if (evidencias.isEmpty()) {
            throw new OcorrenciaInvalidaException(CAMPO_EVIDENCIAS, OBRIGATORIO);
        }
    }
}
