package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TipoAccessTokenJwtValidatorTest {

    private final TipoAccessTokenJwtValidator validador = new TipoAccessTokenJwtValidator();

    @Test
    void aceitaPerfilDeAccessTokenDoKeycloak() {
        assertFalse(validador.validate(JwtsSinteticos.valido().build()).hasErrors());
    }

    @Test
    void aceitaTipoJoseEmCaixaDiferente() {
        assertFalse(validador.validate(JwtsSinteticos.valido().header("typ", "jwt").build()).hasErrors());
    }

    @Test
    void rejeitaIdTokenMesmoComTipoJoseJwt() {
        OAuth2TokenValidatorResult resultado = validador.validate(
                JwtsSinteticos.valido().claim("typ", "ID").build());

        assertTrue(resultado.hasErrors());
        assertEquals("invalid_token", resultado.getErrors().iterator().next().getErrorCode());
    }

    @ParameterizedTest(name = "claim typ inválida: {0}")
    @MethodSource("tiposDePayloadInvalidos")
    void rejeitaClaimTypDeCargaUtilQueNaoSejaBearer(String nome, Object valor) {
        assertTrue(validador.validate(JwtsSinteticos.valido().claim("typ", valor).build()).hasErrors());
    }

    static Stream<Arguments> tiposDePayloadInvalidos() {
        return Stream.of(
                Arguments.of("ID token", "ID"),
                Arguments.of("refresh token", "Refresh"),
                Arguments.of("offline token", "Offline"),
                Arguments.of("logout token", "Logout"),
                Arguments.of("JWT no lugar de Bearer", "JWT"),
                Arguments.of("caixa diferente", "bearer"),
                Arguments.of("vazio", ""),
                Arguments.of("lista", List.of("Bearer")),
                Arguments.of("número", 1)
        );
    }

    @Test
    void rejeitaTokenSemClaimTypNaCargaUtil() {
        assertTrue(validador.validate(JwtsSinteticos.validoSem("typ").build()).hasErrors());
    }

    @ParameterizedTest(name = "typ JOSE inválido: {0}")
    @MethodSource("tiposJoseInvalidos")
    void rejeitaTipoJoseDiferenteDeJwtMesmoComPayloadBearer(String nome, Object valor) {
        assertTrue(validador.validate(JwtsSinteticos.valido().header("typ", valor).build()).hasErrors());
    }

    static Stream<Arguments> tiposJoseInvalidos() {
        return Stream.of(
                Arguments.of("Bearer no cabeçalho", "Bearer"),
                Arguments.of("logout+jwt", "logout+jwt"),
                Arguments.of("vazio", ""),
                Arguments.of("lista", List.of("JWT")),
                Arguments.of("número", 1)
        );
    }

    @Test
    void rejeitaTokenSemTipoJoseNoCabecalhoMesmoComPayloadBearer() {
        assertTrue(validador.validate(
                JwtsSinteticos.valido().headers(cabecalhos -> cabecalhos.remove("typ")).build()).hasErrors());
    }
}
