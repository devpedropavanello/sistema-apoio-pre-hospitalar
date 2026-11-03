package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcrMinimoJwtValidatorTest {

    private final AcrMinimoJwtValidator validador = new AcrMinimoJwtValidator(2);

    @ParameterizedTest(name = "acr {0} atende o mínimo 2")
    @ValueSource(strings = {"2", "3", "10", "002"})
    void aceitaNivelIgualOuSuperiorAoMinimo(String acr) {
        assertFalse(validador.validate(JwtsSinteticos.valido().claim("acr", acr).build()).hasErrors());
    }

    @ParameterizedTest(name = "acr {0} não atende o mínimo 2")
    @ValueSource(strings = {"0", "1", "001"})
    void rejeitaNivelInferiorAoMinimo(String acr) {
        OAuth2TokenValidatorResult resultado = validador.validate(
                JwtsSinteticos.valido().claim("acr", acr).build());

        assertTrue(resultado.hasErrors());
        assertEquals("invalid_token", resultado.getErrors().iterator().next().getErrorCode());
    }

    @Test
    void rejeitaTokenSemAcr() {
        assertTrue(validador.validate(JwtsSinteticos.validoSem("acr").build()).hasErrors());
    }

    @ParameterizedTest(name = "acr malformado: {0}")
    @MethodSource("acrMalformados")
    void rejeitaAcrQueNaoSejaNivelNumericoEmTexto(String nome, Object valor) {
        assertTrue(validador.validate(JwtsSinteticos.valido().claim("acr", valor).build()).hasErrors());
    }

    static Stream<Arguments> acrMalformados() {
        return Stream.of(
                Arguments.of("nome de nível", "mfa"),
                Arguments.of("vazio", ""),
                Arguments.of("com espaço", " 2"),
                Arguments.of("com sinal", "+2"),
                Arguments.of("negativo", "-1"),
                Arguments.of("decimal", "2.0"),
                Arguments.of("estouro de inteiro", "99999999999999999999"),
                Arguments.of("número em vez de texto", 2),
                Arguments.of("lista", List.of("2"))
        );
    }
}
