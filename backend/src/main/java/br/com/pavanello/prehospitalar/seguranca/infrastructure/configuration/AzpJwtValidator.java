package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

public class AzpJwtValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error AZP_INVALIDO = new OAuth2Error(
            "invalid_token", "O token não foi emitido para o client autorizado.", null);

    private final String azpEsperado;

    public AzpJwtValidator(String azpEsperado) {
        this.azpEsperado = azpEsperado;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        if (jwt.getClaims().get("azp") instanceof String azp && azpEsperado.equals(azp)) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(AZP_INVALIDO);
    }
}
