package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

public class SujeitoJwtValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error SUJEITO_INVALIDO = new OAuth2Error(
            "invalid_token", "O token não possui sujeito válido.", null);

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        if (jwt.getClaims().get("sub") instanceof String sujeito && !sujeito.isBlank()) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(SUJEITO_INVALIDO);
    }
}
