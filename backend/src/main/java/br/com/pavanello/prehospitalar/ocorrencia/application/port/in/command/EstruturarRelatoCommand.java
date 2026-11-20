package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoEntradaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;

public record EstruturarRelatoCommand(String descricao) {

    public static final int TAMANHO_MAXIMO_DESCRICAO = Ocorrencia.TAMANHO_MAXIMO_DESCRICAO;

    public EstruturarRelatoCommand {
        descricao = normalizar(descricao);
    }

    private static String normalizar(String valor) {
        if (valor == null) {
            throw rejeicao(EstruturacaoRelatoEntradaInvalidaException.OBRIGATORIO);
        }
        String normalizado = valor.strip();
        if (normalizado.isEmpty()) {
            throw rejeicao(EstruturacaoRelatoEntradaInvalidaException.OBRIGATORIO);
        }
        if (normalizado.codePointCount(0, normalizado.length()) > TAMANHO_MAXIMO_DESCRICAO) {
            throw rejeicao(EstruturacaoRelatoEntradaInvalidaException.TAMANHO_EXCEDIDO);
        }
        if (possuiCaractereInvalido(normalizado)) {
            throw rejeicao(EstruturacaoRelatoEntradaInvalidaException.FORMATO_INVALIDO);
        }
        return normalizado;
    }

    private static boolean possuiCaractereInvalido(String texto) {
        return texto.codePoints().anyMatch(
                pontoDeCodigo -> pontoDeCodigo == 0
                        || (pontoDeCodigo >= Character.MIN_SURROGATE && pontoDeCodigo <= Character.MAX_SURROGATE));
    }

    private static EstruturacaoRelatoEntradaInvalidaException rejeicao(String codigo) {
        return new EstruturacaoRelatoEntradaInvalidaException(
                EstruturacaoRelatoEntradaInvalidaException.CAMPO_DESCRICAO, codigo);
    }
}
