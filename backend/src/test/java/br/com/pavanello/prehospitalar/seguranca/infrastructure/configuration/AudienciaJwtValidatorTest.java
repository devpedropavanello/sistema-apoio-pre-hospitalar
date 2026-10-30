package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AudienciaJwtValidatorTest {

    private final AudienciaJwtValidator validador = new AudienciaJwtValidator(List.of("api-a", "api-b"));

    @Test
    void aceitaTokenComUmaDasAudienciasEsperadas() {
        assertFalse(validador.validate(jwtComAudiencia(List.of("outra", "api-b"))).hasErrors());
    }

    @Test
    void rejeitaTokenComAudienciaDiferente() {
        OAuth2TokenValidatorResult resultado = validador.validate(jwtComAudiencia(List.of("outra")));

        assertTrue(resultado.hasErrors());
        assertEquals("invalid_token", resultado.getErrors().iterator().next().getErrorCode());
        assertFalse(resultado.getErrors().iterator().next().getDescription().contains("outra"));
    }

    @Test
    void rejeitaTokenSemAudiencia() {
        Jwt jwt = Jwt.withTokenValue("token-sintetico")
                .header("alg", "RS256")
                .subject("sujeito-sintetico")
                .issuedAt(Instant.parse("2026-10-20T15:00:00Z"))
                .expiresAt(Instant.parse("2026-10-20T15:05:00Z"))
                .build();

        assertTrue(validador.validate(jwt).hasErrors());
    }

    private static Jwt jwtComAudiencia(List<String> audiencias) {
        return Jwt.withTokenValue("token-sintetico")
                .header("alg", "RS256")
                .subject("sujeito-sintetico")
                .audience(audiencias)
                .issuedAt(Instant.parse("2026-10-20T15:00:00Z"))
                .expiresAt(Instant.parse("2026-10-20T15:05:00Z"))
                .build();
    }
}
