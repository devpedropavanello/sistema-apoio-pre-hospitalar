package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception;

import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

public class IdentidadeAvaliacaoInvalidaException extends InvalidBearerTokenException {

    private static final String DESCRICAO = "Identidade autenticada incompatível com a autoria da avaliação";

    public IdentidadeAvaliacaoInvalidaException() {
        super(DESCRICAO);
    }

    public IdentidadeAvaliacaoInvalidaException(Throwable causa) {
        super(DESCRICAO, causa);
    }
}
