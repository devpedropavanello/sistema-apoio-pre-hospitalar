package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.util.Objects;

public final class AutorAvaliacao {

    public static final int TAMANHO_MAXIMO_SUBJECT = 255;

    public static final String CAMPO_ISSUER = "issuer";
    public static final String CAMPO_SUBJECT = "subject";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String TAMANHO_EXCEDIDO = "TAMANHO_EXCEDIDO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";

    private final String issuer;
    private final String subject;

    private AutorAvaliacao(String issuer, String subject) {
        this.issuer = validarIssuer(issuer);
        this.subject = validarSubject(subject);
    }

    public static AutorAvaliacao create(String issuer, String subject) {
        return new AutorAvaliacao(issuer, subject);
    }

    public String issuer() {
        return issuer;
    }

    public String subject() {
        return subject;
    }

    private static String validarIssuer(String valor) {
        obrigatorio(CAMPO_ISSUER, valor);
        return conteudoValido(CAMPO_ISSUER, valor);
    }

    private static String validarSubject(String valor) {
        obrigatorio(CAMPO_SUBJECT, valor);
        if (valor.codePointCount(0, valor.length()) > TAMANHO_MAXIMO_SUBJECT) {
            throw new OcorrenciaInvalidaException(CAMPO_SUBJECT, TAMANHO_EXCEDIDO);
        }
        return conteudoValido(CAMPO_SUBJECT, valor);
    }

    private static void obrigatorio(String campo, String valor) {
        if (valor == null || valor.isBlank()) {
            throw new OcorrenciaInvalidaException(campo, OBRIGATORIO);
        }
    }

    private static String conteudoValido(String campo, String valor) {
        if (valor.indexOf('\0') >= 0 || possuiSurrogateIsolado(valor)) {
            throw new OcorrenciaInvalidaException(campo, FORMATO_INVALIDO);
        }
        return valor;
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
        if (!(objeto instanceof AutorAvaliacao outro)) {
            return false;
        }
        return issuer.equals(outro.issuer) && subject.equals(outro.subject);
    }

    @Override
    public int hashCode() {
        return Objects.hash(issuer, subject);
    }
}
