package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ExtracaoRelatoInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.LimitesEstruturacaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TrechoEvidencia;

final class LocalizadorDeCitacoes {

    private final String texto;

    LocalizadorDeCitacoes(String texto) {
        this.texto = texto;
    }

    TrechoEvidencia localizar(String campo, String citacao) {
        if (citacao == null) {
            throw invalida(campo, ExtracaoRelatoInvalidaException.OBRIGATORIO);
        }
        String normalizada = citacao.strip();
        if (normalizada.isEmpty()) {
            throw invalida(campo, ExtracaoRelatoInvalidaException.CITACAO_VAZIA);
        }
        if (possuiCaractereInvalido(normalizada)) {
            throw invalida(campo, ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
        }
        int pontosDeCodigo = normalizada.codePointCount(0, normalizada.length());
        if (pontosDeCodigo > LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_CITACAO) {
            throw invalida(campo, ExtracaoRelatoInvalidaException.TAMANHO_EXCEDIDO);
        }
        int primeira = texto.indexOf(normalizada);
        if (primeira < 0) {
            throw invalida(campo, ExtracaoRelatoInvalidaException.CITACAO_INEXISTENTE);
        }
        if (texto.indexOf(normalizada, primeira + 1) >= 0) {
            throw invalida(campo, ExtracaoRelatoInvalidaException.CITACAO_AMBIGUA);
        }
        int inicio = texto.codePointCount(0, primeira);
        return new TrechoEvidencia(inicio, inicio + pontosDeCodigo, normalizada);
    }

    private static boolean possuiCaractereInvalido(String citacao) {
        return citacao.codePoints().anyMatch(
                pontoDeCodigo -> pontoDeCodigo == 0
                        || (pontoDeCodigo >= Character.MIN_SURROGATE && pontoDeCodigo <= Character.MAX_SURROGATE));
    }

    private static ExtracaoRelatoInvalidaException invalida(String campo, String codigo) {
        return new ExtracaoRelatoInvalidaException(campo, codigo);
    }
}
