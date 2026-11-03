package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

public class EmissaoJwtValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error EMISSAO_INVALIDA = new OAuth2Error(
            "invalid_token", "O token possui instante de emissão inválido.", null);

    private final Duration tolerancia;
    private final Clock relogio;

    public EmissaoJwtValidator(Duration tolerancia, Clock relogio) {
        this.tolerancia = tolerancia;
        this.relogio = relogio;
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        if (jwt.getClaims().get("iat") instanceof Instant emitidoEm
                && jwt.getClaims().get("exp") instanceof Instant expiraEm
                && emitidoEm.isBefore(expiraEm)
                && !emitidoEm.isAfter(relogio.instant().plus(tolerancia))) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(EMISSAO_INVALIDA);
    }
}
