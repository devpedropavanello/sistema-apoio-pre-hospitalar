package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.time.Instant;
import java.util.Objects;

public final class AvaliacaoOcorrencia {

    public static final int TAMANHO_MAXIMO_OBSERVACOES = 4000;

    public static final String CAMPO_OBSERVACOES = "observacoes";
    public static final String CAMPO_AUTOR = "autor";
    public static final String CAMPO_AVALIADA_EM = "avaliadaEm";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String TAMANHO_EXCEDIDO = "TAMANHO_EXCEDIDO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";

    private final String observacoes;
    private final AutorAvaliacao autor;
    private final Instant avaliadaEm;

    private AvaliacaoOcorrencia(String observacoes, AutorAvaliacao autor, Instant avaliadaEm) {
        this.observacoes = normalizarObservacoes(observacoes);
        this.autor = obrigatorio(CAMPO_AUTOR, autor);
        this.avaliadaEm = obrigatorio(CAMPO_AVALIADA_EM, avaliadaEm);
    }

    public static AvaliacaoOcorrencia create(String observacoes, AutorAvaliacao autor, Instant avaliadaEm) {
        return new AvaliacaoOcorrencia(observacoes, autor, avaliadaEm);
    }

    public String observacoes() {
        return observacoes;
    }

    public AutorAvaliacao autor() {
        return autor;
    }

    public Instant avaliadaEm() {
        return avaliadaEm;
    }

    private static <T> T obrigatorio(String campo, T valor) {
        if (valor == null) {
            throw new OcorrenciaInvalidaException(campo, OBRIGATORIO);
        }
        return valor;
    }

    private static String normalizarObservacoes(String valor) {
        String normalizado = obrigatorio(CAMPO_OBSERVACOES, valor).strip();
        if (normalizado.isEmpty()) {
            throw new OcorrenciaInvalidaException(CAMPO_OBSERVACOES, OBRIGATORIO);
        }
        if (normalizado.codePointCount(0, normalizado.length()) > TAMANHO_MAXIMO_OBSERVACOES) {
            throw new OcorrenciaInvalidaException(CAMPO_OBSERVACOES, TAMANHO_EXCEDIDO);
        }
        if (normalizado.indexOf('\0') >= 0 || possuiSurrogateIsolado(normalizado)) {
            throw new OcorrenciaInvalidaException(CAMPO_OBSERVACOES, FORMATO_INVALIDO);
        }
        return normalizado;
    }

    private static boolean possuiSurrogateIsolado(String valor) {
        for (int i = 0; i < valor.length(); i++) {
            char c = valor.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 == valor.length() || !Character.isLowSurrogate(valor.charAt(i + 1))) {
                    return true;
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean equals(Object objeto) {
        if (this == objeto) {
            return true;
        }
        if (!(objeto instanceof AvaliacaoOcorrencia outra)) {
            return false;
        }
        return observacoes.equals(outra.observacoes)
                && autor.equals(outra.autor)
                && avaliadaEm.equals(outra.avaliadaEm);
    }

    @Override
    public int hashCode() {
        return Objects.hash(observacoes, autor, avaliadaEm);
    }
}
