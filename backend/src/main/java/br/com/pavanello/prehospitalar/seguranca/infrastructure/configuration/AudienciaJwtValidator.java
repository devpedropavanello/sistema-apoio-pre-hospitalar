package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.util.List;
import java.util.Set;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

public class AudienciaJwtValidator implements OAuth2TokenValidator<Jwt> {

    private static final OAuth2Error AUDIENCIA_INVALIDA = new OAuth2Error(
            "invalid_token", "O token não possui a audiência esperada.", null);

    private final Set<String> audienciasEsperadas;

    public AudienciaJwtValidator(List<String> audienciasEsperadas) {
        this.audienciasEsperadas = Set.copyOf(audienciasEsperadas);
    }

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        List<String> audiencias = jwt.getAudience();
        if (audiencias != null && audiencias.stream().anyMatch(audienciasEsperadas::contains)) {
            return OAuth2TokenValidatorResult.success();
        }
        return OAuth2TokenValidatorResult.failure(AUDIENCIA_INVALIDA);
    }
}
