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

class AzpJwtValidatorTest {

    private final AzpJwtValidator validador = new AzpJwtValidator(JwtsSinteticos.AZP);

    @Test
    void aceitaTokenEmitidoParaOClientAutorizado() {
        assertFalse(validador.validate(JwtsSinteticos.valido().build()).hasErrors());
    }

    @Test
    void rejeitaTokenSemAzpSemRevelarOValorEsperado() {
        OAuth2TokenValidatorResult resultado = validador.validate(JwtsSinteticos.validoSem("azp").build());

        assertTrue(resultado.hasErrors());
        assertEquals("invalid_token", resultado.getErrors().iterator().next().getErrorCode());
        assertFalse(resultado.getErrors().iterator().next().getDescription().contains(JwtsSinteticos.AZP));
    }

    @ParameterizedTest(name = "azp inválido: {0}")
    @MethodSource("azpInvalidos")
    void rejeitaAzpDiferenteOuMalformado(String nome, Object valor) {
        assertTrue(validador.validate(JwtsSinteticos.valido().claim("azp", valor).build()).hasErrors());
    }

    static Stream<Arguments> azpInvalidos() {
        return Stream.of(
                Arguments.of("outro client", "outro-cliente"),
                Arguments.of("caixa diferente", "CLIENTE-SINTETICO"),
                Arguments.of("com espaço", " cliente-sintetico"),
                Arguments.of("prefixo do esperado", "cliente"),
                Arguments.of("vazio", ""),
                Arguments.of("lista com o esperado", List.of("cliente-sintetico")),
                Arguments.of("número", 7)
        );
    }
}
