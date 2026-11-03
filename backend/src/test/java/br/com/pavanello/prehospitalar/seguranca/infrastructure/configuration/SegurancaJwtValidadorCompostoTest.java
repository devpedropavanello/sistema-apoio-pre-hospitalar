package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SegurancaJwtValidadorCompostoTest {

    private static final Instant AGORA = JwtsSinteticos.AGORA;

    private final OAuth2TokenValidator<Jwt> validador = SegurancaJwtConfiguration.validadorDeAccessToken(
            new SegurancaJwtProperties(
                    JwtsSinteticos.ISSUER,
                    JwtsSinteticos.ISSUER + "/protocol/openid-connect/certs",
                    List.of(JwtsSinteticos.AUDIENCIA),
                    JwtsSinteticos.AZP,
                    1,
                    Duration.ofSeconds(60)),
            Clock.fixed(AGORA, ZoneOffset.UTC));

    @Test
    void aceitaAccessTokenCompletoEValido() {
        assertFalse(validador.validate(JwtsSinteticos.valido().build()).hasErrors());
    }

    @Test
    void aceitaTokenSemNbfPoisAClaimNaoEExigida() {
        assertFalse(validador.validate(JwtsSinteticos.validoSem("nbf").build()).hasErrors());
    }

    @Test
    void rejeitaTokenSemExpiracao() {
        assertTrue(validador.validate(JwtsSinteticos.validoSem("exp").build()).hasErrors());
    }

    @Test
    void rejeitaTokenExpiradoAlemDaToleranciaDeSessentaSegundos() {
        Jwt jwt = JwtsSinteticos.valido()
                .issuedAt(AGORA.minusSeconds(400)).expiresAt(AGORA.minusSeconds(61)).build();

        assertTrue(validador.validate(jwt).hasErrors());
    }

    @Test
    void aceitaTokenExpiradoDentroDaToleranciaDeSessentaSegundos() {
        Jwt jwt = JwtsSinteticos.valido()
                .issuedAt(AGORA.minusSeconds(400)).expiresAt(AGORA.minusSeconds(59)).build();

        assertFalse(validador.validate(jwt).hasErrors());
    }

    @Test
    void rejeitaTokenComNbfFuturoAlemDaTolerancia() {
        Jwt jwt = JwtsSinteticos.valido().notBefore(AGORA.plusSeconds(61)).build();

        assertTrue(validador.validate(jwt).hasErrors());
    }

    @Test
    void aceitaTokenComNbfFuturoDentroDaTolerancia() {
        Jwt jwt = JwtsSinteticos.valido().notBefore(AGORA.plusSeconds(59)).build();

        assertFalse(validador.validate(jwt).hasErrors());
    }

    @Test
    void aceitaTokenComNbfPassado() {
        assertFalse(validador.validate(JwtsSinteticos.valido().notBefore(AGORA.minusSeconds(5)).build()).hasErrors());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tokensInvalidos")
    void rejeitaTokenQueViolaAlgumaRegraDaComposicao(String nome, Jwt jwt) {
        assertTrue(validador.validate(jwt).hasErrors());
    }

    static Stream<Arguments> tokensInvalidos() {
        return Stream.of(
                Arguments.of("issuer diferente", JwtsSinteticos.valido().issuer("https://outro.teste.invalid").build()),
                Arguments.of("sem issuer", JwtsSinteticos.validoSem("iss").build()),
                Arguments.of("audience diferente", JwtsSinteticos.valido().audience(List.of("outra")).build()),
                Arguments.of("sem audience", JwtsSinteticos.validoSem("aud").build()),
                Arguments.of("sem sub", JwtsSinteticos.validoSem("sub").build()),
                Arguments.of("sub vazio", JwtsSinteticos.valido().subject("").build()),
                Arguments.of("sem iat", JwtsSinteticos.validoSem("iat").build()),
                Arguments.of("iat futuro", JwtsSinteticos.valido()
                        .issuedAt(AGORA.plusSeconds(120)).expiresAt(AGORA.plusSeconds(420)).build()),
                Arguments.of("sem azp", JwtsSinteticos.validoSem("azp").build()),
                Arguments.of("azp de outro client", JwtsSinteticos.valido().claim("azp", "outro").build()),
                Arguments.of("ID token", JwtsSinteticos.valido().claim("typ", "ID").build()),
                Arguments.of("refresh token", JwtsSinteticos.valido().claim("typ", "Refresh").build()),
                Arguments.of("sem typ no payload", JwtsSinteticos.validoSem("typ").build()),
                Arguments.of("typ JOSE inválido", JwtsSinteticos.valido().header("typ", "Bearer").build()),
                Arguments.of("sem acr", JwtsSinteticos.validoSem("acr").build()),
                Arguments.of("acr abaixo do mínimo", JwtsSinteticos.valido().claim("acr", "0").build())
        );
    }

    @Test
    void exigeNivelMinimoDeAcrConfigurado() {
        OAuth2TokenValidator<Jwt> exigeNivelDois = SegurancaJwtConfiguration.validadorDeAccessToken(
                new SegurancaJwtProperties(
                        JwtsSinteticos.ISSUER,
                        JwtsSinteticos.ISSUER + "/protocol/openid-connect/certs",
                        List.of(JwtsSinteticos.AUDIENCIA),
                        JwtsSinteticos.AZP,
                        2,
                        null),
                Clock.fixed(AGORA, ZoneOffset.UTC));

        assertTrue(exigeNivelDois.validate(JwtsSinteticos.valido().claim("acr", "1").build()).hasErrors());
        assertFalse(exigeNivelDois.validate(JwtsSinteticos.valido().claim("acr", "2").build()).hasErrors());
    }

    @Test
    void respeitaToleranciaTemporalConfigurada() {
        OAuth2TokenValidator<Jwt> semTolerancia = SegurancaJwtConfiguration.validadorDeAccessToken(
                new SegurancaJwtProperties(
                        JwtsSinteticos.ISSUER,
                        JwtsSinteticos.ISSUER + "/protocol/openid-connect/certs",
                        List.of(JwtsSinteticos.AUDIENCIA),
                        JwtsSinteticos.AZP,
                        1,
                        Duration.ZERO),
                Clock.fixed(AGORA, ZoneOffset.UTC));
        Jwt expiradoHaDezSegundos = JwtsSinteticos.valido()
                .issuedAt(AGORA.minusSeconds(310)).expiresAt(AGORA.minusSeconds(10)).build();

        assertTrue(semTolerancia.validate(expiradoHaDezSegundos).hasErrors());
        assertFalse(validador.validate(expiradoHaDezSegundos).hasErrors());
    }
}
