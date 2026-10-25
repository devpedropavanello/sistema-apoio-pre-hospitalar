package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.util.Objects;
import java.util.Optional;

public final class InformacaoRelatada {

    public static final int TAMANHO_MAXIMO_VALOR = 4000;

    public static final String CAMPO_ESTADO = "estado";
    public static final String CAMPO_VALOR = "valor";
    public static final String CAMPO_ORIGEM = "origem";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String TAMANHO_EXCEDIDO = "TAMANHO_EXCEDIDO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";
    public static final String COMBINACAO_INVALIDA = "COMBINACAO_INVALIDA";

    private final EstadoInformacao estado;
    private final String valor;
    private final OrigemInformacao origem;

    private InformacaoRelatada(EstadoInformacao estado, String valor, OrigemInformacao origem) {
        if (estado == null) {
            throw new OcorrenciaInvalidaException(CAMPO_ESTADO, OBRIGATORIO);
        }
        switch (estado) {
            case INFORMADO -> {
                valor = normalizarValor(valor);
                exigirOrigem(origem);
            }
            case DESCONHECIDO -> {
                exigirAusencia(CAMPO_VALOR, valor);
                exigirOrigem(origem);
            }
            case NAO_INFORMADO -> {
                exigirAusencia(CAMPO_VALOR, valor);
                exigirAusencia(CAMPO_ORIGEM, origem);
            }
        }
        this.estado = estado;
        this.valor = valor;
        this.origem = origem;
    }

    public static InformacaoRelatada create(EstadoInformacao estado, String valor, OrigemInformacao origem) {
        return new InformacaoRelatada(estado, valor, origem);
    }

    public EstadoInformacao estado() {
        return estado;
    }

    public Optional<String> valor() {
        return Optional.ofNullable(valor);
    }

    public Optional<OrigemInformacao> origem() {
        return Optional.ofNullable(origem);
    }

    private static String normalizarValor(String valor) {
        if (valor == null) {
            throw new OcorrenciaInvalidaException(CAMPO_VALOR, OBRIGATORIO);
        }
        String normalizado = valor.strip();
        if (normalizado.isEmpty()) {
            throw new OcorrenciaInvalidaException(CAMPO_VALOR, OBRIGATORIO);
        }
        if (normalizado.codePointCount(0, normalizado.length()) > TAMANHO_MAXIMO_VALOR) {
            throw new OcorrenciaInvalidaException(CAMPO_VALOR, TAMANHO_EXCEDIDO);
        }
        if (normalizado.indexOf('\0') >= 0) {
            throw new OcorrenciaInvalidaException(CAMPO_VALOR, FORMATO_INVALIDO);
        }
        return normalizado;
    }

    private static void exigirOrigem(OrigemInformacao origem) {
        if (origem == null) {
            throw new OcorrenciaInvalidaException(CAMPO_ORIGEM, OBRIGATORIO);
        }
    }

    private static void exigirAusencia(String campo, Object valor) {
        if (valor != null) {
            throw new OcorrenciaInvalidaException(campo, COMBINACAO_INVALIDA);
        }
    }

    @Override
    public boolean equals(Object objeto) {
        if (this == objeto) {
            return true;
        }
        if (!(objeto instanceof InformacaoRelatada outra)) {
            return false;
        }
        return estado == outra.estado
                && Objects.equals(valor, outra.valor)
                && origem == outra.origem;
    }

    @Override
    public int hashCode() {
        return Objects.hash(estado, valor, origem);
    }
}
