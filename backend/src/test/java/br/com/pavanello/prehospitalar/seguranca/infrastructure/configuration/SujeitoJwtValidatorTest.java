package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SujeitoJwtValidatorTest {

    private final SujeitoJwtValidator validador = new SujeitoJwtValidator();

    @Test
    void aceitaTokenComSujeitoNaoVazio() {
        assertFalse(validador.validate(JwtsSinteticos.valido().build()).hasErrors());
    }

    @Test
    void rejeitaTokenSemSujeito() {
        OAuth2TokenValidatorResult resultado = validador.validate(JwtsSinteticos.validoSem("sub").build());

        assertTrue(resultado.hasErrors());
        assertEquals("invalid_token", resultado.getErrors().iterator().next().getErrorCode());
    }

    @ParameterizedTest(name = "sujeito inválido: {0}")
    @MethodSource("sujeitosInvalidos")
    void rejeitaSujeitoVazioOuQueNaoSejaTexto(String nome, Object valor) {
        assertTrue(validador.validate(JwtsSinteticos.valido().claim("sub", valor).build()).hasErrors());
    }

    static Stream<Arguments> sujeitosInvalidos() {
        return Stream.of(
                Arguments.of("vazio", ""),
                Arguments.of("somente espaços", "   "),
                Arguments.of("número", 42),
                Arguments.of("lista", java.util.List.of("a")),
                Arguments.of("objeto", java.util.Map.of("a", "b"))
        );
    }
}
