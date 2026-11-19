package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.util.List;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;

public record QueixaPrincipalExtraida(EstadoQueixaPrincipal estado, String valor, List<TrechoEvidencia> evidencias) {

    public static final String SEPARADOR_DE_TRECHOS = " [...] ";

    public static final String CAMPO_ESTADO = "estado";
    public static final String CAMPO_VALOR = "valor";
    public static final String CAMPO_EVIDENCIAS = "evidencias";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String COMBINACAO_INVALIDA = "COMBINACAO_INVALIDA";
    public static final String TAMANHO_EXCEDIDO = ListaDeEvidencias.TAMANHO_EXCEDIDO;
    public static final String FORMATO_INVALIDO = ListaDeEvidencias.FORMATO_INVALIDO;

    public QueixaPrincipalExtraida {
        if (estado == null) {
            throw new OcorrenciaInvalidaException(CAMPO_ESTADO, OBRIGATORIO);
        }
        evidencias = ListaDeEvidencias.validar(
                CAMPO_EVIDENCIAS, evidencias, LimitesEstruturacaoRelato.MAX_CITACOES_POR_ITEM);
        if (estado == EstadoQueixaPrincipal.NAO_INFORMADO) {
            if (!evidencias.isEmpty()) {
                throw new OcorrenciaInvalidaException(CAMPO_EVIDENCIAS, COMBINACAO_INVALIDA);
            }
        } else if (evidencias.isEmpty()) {
            throw new OcorrenciaInvalidaException(CAMPO_EVIDENCIAS, OBRIGATORIO);
        }
        validarValor(estado, valor, evidencias);
    }

    public static String derivarValor(List<TrechoEvidencia> evidencias) {
        return String.join(SEPARADOR_DE_TRECHOS, evidencias.stream().map(TrechoEvidencia::trecho).toList());
    }

    private static void validarValor(EstadoQueixaPrincipal estado, String valor, List<TrechoEvidencia> evidencias) {
        if (estado != EstadoQueixaPrincipal.INFORMADO) {
            if (valor != null) {
                throw new OcorrenciaInvalidaException(CAMPO_VALOR, COMBINACAO_INVALIDA);
            }
            return;
        }
        if (valor == null) {
            throw new OcorrenciaInvalidaException(CAMPO_VALOR, OBRIGATORIO);
        }
        if (!valor.equals(derivarValor(evidencias))) {
            throw new OcorrenciaInvalidaException(CAMPO_VALOR, COMBINACAO_INVALIDA);
        }
    }
}
