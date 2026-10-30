package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

public class TipoAccessTokenJwtValidator implements OAuth2TokenValidator<Jwt> {

    private static final String TIPO_JOSE_ESPERADO = "JWT";
    private static final String TIPO_PAYLOAD_ESPERADO = "Bearer";

    private static final OAuth2Error TIPO_INVALIDO = new OAuth2Error(
            "invalid_token", "O token não é um access token aceito.", null);

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        boolean tipoJoseValido = jwt.getHeaders().get("typ") instanceof String tipoJose
                && TIPO_JOSE_ESPERADO.equalsIgnoreCase(tipoJose);
        boolean tipoPayloadValido = jwt.getClaims().get("typ") instanceof String tipoPayload
                && TIPO_PAYLOAD_ESPERADO.equals(tipoPayload);

        if (tipoJoseValido && tipoPayloadValido) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(TIPO_INVALIDO);
    }
}
