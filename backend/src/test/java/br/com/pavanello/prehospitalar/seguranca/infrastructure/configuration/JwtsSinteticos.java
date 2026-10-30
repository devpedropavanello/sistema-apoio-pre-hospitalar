package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.security.oauth2.jwt.Jwt;

final class JwtsSinteticos {

    static final Instant AGORA = Instant.parse("2026-10-20T15:00:00Z");
    static final String ISSUER = "https://emissor.teste.invalid/realms/sintetico";
    static final String AUDIENCIA = "api-sintetica";
    static final String AZP = "cliente-sintetico";
    static final String CLIENT_DA_API = "pre-hospitalar-api";

    private JwtsSinteticos() {
    }

    static Jwt.Builder valido() {
        return Jwt.withTokenValue("token-sintetico")
                .header("alg", "RS256")
                .header("typ", "JWT")
                .issuer(ISSUER)
                .subject("sujeito-sintetico")
                .audience(List.of(AUDIENCIA))
                .claim("azp", AZP)
                .claim("typ", "Bearer")
                .claim("acr", "1")
                .issuedAt(AGORA.minusSeconds(10))
                .expiresAt(AGORA.plusSeconds(290));
    }

    static Jwt.Builder validoSem(String claim) {
        return valido().claims(claims -> claims.remove(claim));
    }

    static Jwt.Builder validoComPapeis(Object... papeis) {
        return valido().claim("resource_access", Map.of(CLIENT_DA_API, Map.of("roles", List.of(papeis))));
    }
}
