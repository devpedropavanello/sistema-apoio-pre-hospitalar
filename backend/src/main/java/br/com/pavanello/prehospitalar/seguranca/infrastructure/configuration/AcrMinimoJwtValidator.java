package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.util.regex.Pattern;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

public class AcrMinimoJwtValidator implements OAuth2TokenValidator<Jwt> {

    private static final Pattern NIVEL_NUMERICO = Pattern.compile("[0-9]{1,9}");

    private static final OAuth2Error ACR_INSUFICIENTE = new OAuth2Error(
            "invalid_token", "O token não atende o nível mínimo de autenticação.", null);

    private final int nivelMinimo;

    public AcrMinimoJwtValidator(int nivelMinimo) {
        this.nivelMinimo = nivelMinimo;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        if (jwt.getClaims().get("acr") instanceof String acr
                && NIVEL_NUMERICO.matcher(acr).matches()
                && Integer.parseInt(acr) >= nivelMinimo) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(ACR_INSUFICIENTE);
    }
}
