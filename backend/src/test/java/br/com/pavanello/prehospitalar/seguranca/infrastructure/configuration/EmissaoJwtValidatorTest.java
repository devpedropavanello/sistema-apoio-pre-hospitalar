package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmissaoJwtValidatorTest {

    private static final Instant AGORA = JwtsSinteticos.AGORA;

    private final EmissaoJwtValidator validador = new EmissaoJwtValidator(
            Duration.ofSeconds(60), Clock.fixed(AGORA, ZoneOffset.UTC));

    @Test
    void aceitaEmissaoPassadaAnteriorAExpiracao() {
        assertFalse(validador.validate(JwtsSinteticos.valido().build()).hasErrors());
    }

    @Test
    void aceitaEmissaoNoInstanteAtual() {
        assertFalse(validador.validate(JwtsSinteticos.valido().issuedAt(AGORA).build()).hasErrors());
    }

    @Test
    void rejeitaTokenSemIat() {
        OAuth2TokenValidatorResult resultado = validador.validate(JwtsSinteticos.validoSem("iat").build());

        assertTrue(resultado.hasErrors());
        assertEquals("invalid_token", resultado.getErrors().iterator().next().getErrorCode());
    }

    @ParameterizedTest(name = "iat com tipo inadequado: {0}")
    @MethodSource("iatsComTipoInadequado")
    void rejeitaIatQueNaoSejaInstante(String nome, Object valor) {
        assertTrue(validador.validate(comClaimBruta("iat", valor)).hasErrors());
    }

    @ParameterizedTest(name = "exp com tipo inadequado: {0}")
    @MethodSource("iatsComTipoInadequado")
    void rejeitaExpQueNaoSejaInstanteAoVerificarACoerencia(String nome, Object valor) {
        assertTrue(validador.validate(comClaimBruta("exp", valor)).hasErrors());
    }

    static Stream<Arguments> iatsComTipoInadequado() {
        return Stream.of(
                Arguments.of("texto", "2026-10-20T14:59:50Z"),
                Arguments.of("número bruto", 1_792_508_390L),
                Arguments.of("lista", List.of(1)),
                Arguments.of("vazio", "")
        );
    }

    @Test
    void aceitaEmissaoFuturaDentroDaToleranciaTemporal() {
        assertFalse(validador.validate(comEmissao(AGORA.plusSeconds(60))).hasErrors());
    }

    @Test
    void rejeitaEmissaoFuturaAlemDaToleranciaTemporal() {
        assertTrue(validador.validate(comEmissao(AGORA.plusSeconds(61))).hasErrors());
    }

    @Test
    void rejeitaEmissaoIgualAExpiracao() {
        assertTrue(validador.validate(comClaimsBrutas(AGORA.minusSeconds(5), AGORA.minusSeconds(5))).hasErrors());
    }

    @Test
    void rejeitaEmissaoPosteriorAExpiracao() {
        assertTrue(validador.validate(comClaimsBrutas(AGORA.minusSeconds(1), AGORA.minusSeconds(100))).hasErrors());
    }

    @Test
    void rejeitaTokenValidoNoTempoMasSemExpiracaoPorNaoPoderVerificarACoerencia() {
        assertTrue(validador.validate(JwtsSinteticos.validoSem("exp").build()).hasErrors());
    }

    private static Jwt comEmissao(Instant emissao) {
        return JwtsSinteticos.valido().issuedAt(emissao).expiresAt(emissao.plusSeconds(300)).build();
    }

    private static Jwt comClaimsBrutas(Instant iat, Instant exp) {
        Jwt base = JwtsSinteticos.valido().build();
        Map<String, Object> claims = new HashMap<>(base.getClaims());
        claims.put("iat", iat);
        claims.put("exp", exp);
        return new Jwt(base.getTokenValue(), base.getIssuedAt(), base.getExpiresAt(), base.getHeaders(), claims);
    }

    private static Jwt comClaimBruta(String claim, Object valor) {
        Jwt base = JwtsSinteticos.valido().build();
        Map<String, Object> claims = new HashMap<>(base.getClaims());
        claims.put(claim, valor);
        return new Jwt(base.getTokenValue(), base.getIssuedAt(), base.getExpiresAt(), base.getHeaders(), claims);
    }
}
