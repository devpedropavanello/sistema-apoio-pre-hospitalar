package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.util.Objects;

public final class RelatoEstruturado {

    public static final String CAMPO_QUEIXA_PRINCIPAL = "queixaPrincipal";

    public static final String OBRIGATORIO = "OBRIGATORIO";

    private final InformacaoRelatada queixaPrincipal;

    private RelatoEstruturado(InformacaoRelatada queixaPrincipal) {
        if (queixaPrincipal == null) {
            throw new OcorrenciaInvalidaException(CAMPO_QUEIXA_PRINCIPAL, OBRIGATORIO);
        }
        this.queixaPrincipal = queixaPrincipal;
    }

    public static RelatoEstruturado create(InformacaoRelatada queixaPrincipal) {
        return new RelatoEstruturado(queixaPrincipal);
    }

    public InformacaoRelatada queixaPrincipal() {
        return queixaPrincipal;
    }

    @Override
    public boolean equals(Object objeto) {
        if (this == objeto) {
            return true;
        }
        if (!(objeto instanceof RelatoEstruturado outro)) {
            return false;
        }
        return queixaPrincipal.equals(outro.queixaPrincipal);
    }

    @Override
    public int hashCode() {
        return Objects.hash(queixaPrincipal);
    }
}
