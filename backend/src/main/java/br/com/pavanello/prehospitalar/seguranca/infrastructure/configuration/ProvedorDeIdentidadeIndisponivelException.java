package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.springframework.security.core.AuthenticationException;

public class ProvedorDeIdentidadeIndisponivelException extends AuthenticationException {

    public ProvedorDeIdentidadeIndisponivelException(Throwable causa) {
        super("Provedor de identidade indisponível", causa);
    }
}
