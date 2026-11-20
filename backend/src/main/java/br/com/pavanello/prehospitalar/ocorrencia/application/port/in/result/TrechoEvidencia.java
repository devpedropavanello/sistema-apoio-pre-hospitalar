package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;

public record TrechoEvidencia(int inicio, int fim, String trecho) {

    public static final Comparator<TrechoEvidencia> ORDEM_NO_TEXTO = Comparator
            .comparingInt(TrechoEvidencia::inicio)
            .thenComparingInt(TrechoEvidencia::fim);

    public static final String CAMPO_INICIO = "inicio";
    public static final String CAMPO_FIM = "fim";
    public static final String CAMPO_TRECHO = "trecho";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";
    public static final String TAMANHO_EXCEDIDO = "TAMANHO_EXCEDIDO";

    public TrechoEvidencia {
        if (trecho == null || trecho.isBlank()) {
            throw new OcorrenciaInvalidaException(CAMPO_TRECHO, OBRIGATORIO);
        }
        if (!trecho.equals(trecho.strip()) || possuiCaractereInvalido(trecho)) {
            throw new OcorrenciaInvalidaException(CAMPO_TRECHO, FORMATO_INVALIDO);
        }
        int pontosDeCodigo = trecho.codePointCount(0, trecho.length());
        if (pontosDeCodigo > LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_CITACAO) {
            throw new OcorrenciaInvalidaException(CAMPO_TRECHO, TAMANHO_EXCEDIDO);
        }
        if (inicio < 0) {
            throw new OcorrenciaInvalidaException(CAMPO_INICIO, FORMATO_INVALIDO);
        }
        if (fim <= inicio) {
            throw new OcorrenciaInvalidaException(CAMPO_FIM, FORMATO_INVALIDO);
        }
        if (fim > LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_DESCRICAO) {
            throw new OcorrenciaInvalidaException(CAMPO_FIM, TAMANHO_EXCEDIDO);
        }
        if (fim - inicio != pontosDeCodigo) {
            throw new OcorrenciaInvalidaException(CAMPO_FIM, FORMATO_INVALIDO);
        }
    }

    private static boolean possuiCaractereInvalido(String texto) {
        return texto.codePoints().anyMatch(
                pontoDeCodigo -> pontoDeCodigo == 0
                        || (pontoDeCodigo >= Character.MIN_SURROGATE && pontoDeCodigo <= Character.MAX_SURROGATE));
    }

    public static List<TrechoEvidencia> ordenadasSemRepeticao(Collection<TrechoEvidencia> evidencias) {
        return evidencias.stream().distinct().sorted(ORDEM_NO_TEXTO).toList();
    }
}
