package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.util.List;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.MotivoPendencia;

public record PendenciaExtracao(AlvoPendencia alvo, MotivoPendencia motivo, List<TrechoEvidencia> evidencias) {

    public static final String CAMPO_ALVO = "alvo";
    public static final String CAMPO_MOTIVO = "motivo";
    public static final String CAMPO_EVIDENCIAS = "evidencias";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String COMBINACAO_INVALIDA = "COMBINACAO_INVALIDA";
    public static final String TAMANHO_EXCEDIDO = ListaDeEvidencias.TAMANHO_EXCEDIDO;
    public static final String FORMATO_INVALIDO = ListaDeEvidencias.FORMATO_INVALIDO;

    public PendenciaExtracao {
        if (alvo == null) {
            throw new OcorrenciaInvalidaException(CAMPO_ALVO, OBRIGATORIO);
        }
        if (motivo == null) {
            throw new OcorrenciaInvalidaException(CAMPO_MOTIVO, OBRIGATORIO);
        }
        if (motivo != MotivoPendencia.AMBIGUIDADE && motivo != MotivoPendencia.CONFLITO) {
            throw new OcorrenciaInvalidaException(CAMPO_MOTIVO, COMBINACAO_INVALIDA);
        }
        if (motivo == MotivoPendencia.CONFLITO && alvo.tipo() != AlvoPendencia.TipoAlvo.ACHADO) {
            throw new OcorrenciaInvalidaException(CAMPO_ALVO, COMBINACAO_INVALIDA);
        }
        int maximo = motivo == MotivoPendencia.CONFLITO
                ? LimitesEstruturacaoRelato.MAX_EVIDENCIAS_CONFLITO
                : LimitesEstruturacaoRelato.MAX_CITACOES_POR_ITEM;
        evidencias = ListaDeEvidencias.validar(CAMPO_EVIDENCIAS, evidencias, maximo);
        if (evidencias.isEmpty()) {
            throw new OcorrenciaInvalidaException(CAMPO_EVIDENCIAS, OBRIGATORIO);
        }
    }
}
