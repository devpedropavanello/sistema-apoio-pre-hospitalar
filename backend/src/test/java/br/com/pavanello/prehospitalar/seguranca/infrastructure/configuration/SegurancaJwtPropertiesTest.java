package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SegurancaJwtPropertiesTest {

    private static final String ISSUER = "https://emissor.teste.invalid/realms/sintetico";
    private static final String JWKS = "https://emissor.teste.invalid/realms/sintetico/protocol/openid-connect/certs";

    @Test
    void aceitaConfiguracaoValidaPreservandoOsValores() {
        SegurancaJwtProperties propriedades = new SegurancaJwtProperties(ISSUER, JWKS, List.of("api-a", "api-b"));

        assertEquals(ISSUER, propriedades.issuerUri());
        assertEquals(JWKS, propriedades.jwkSetUri());
        assertEquals(List.of("api-a", "api-b"), propriedades.audiences());
    }

    @Test
    void aceitaHttpSomenteEmEnderecoDeLoopback() {
        SegurancaJwtProperties propriedades = new SegurancaJwtProperties(
                "http://127.0.0.1:8180/realms/sintetico",
                "http://localhost:8180/realms/sintetico/protocol/openid-connect/certs",
                List.of("api-sintetica"));

        assertEquals("http://127.0.0.1:8180/realms/sintetico", propriedades.issuerUri());
    }

    @Test
    void copiaDefensivamenteAsAudiencias() {
        List<String> origem = new ArrayList<>(List.of("api-sintetica"));

        SegurancaJwtProperties propriedades = new SegurancaJwtProperties(ISSUER, JWKS, origem);
        origem.add("outra");

        assertEquals(List.of("api-sintetica"), propriedades.audiences());
        assertThrows(UnsupportedOperationException.class, () -> propriedades.audiences().add("x"));
    }

    @ParameterizedTest(name = "issuer-uri inválido: {0}")
    @MethodSource("urisInvalidas")
    void rejeitaIssuerUriInvalido(String nome, String uri) {
        assertThrows(IllegalArgumentException.class,
                () -> new SegurancaJwtProperties(uri, JWKS, List.of("api-sintetica")));
    }

    @ParameterizedTest(name = "jwk-set-uri inválido: {0}")
    @MethodSource("urisInvalidas")
    void rejeitaJwkSetUriInvalido(String nome, String uri) {
        assertThrows(IllegalArgumentException.class,
                () -> new SegurancaJwtProperties(ISSUER, uri, List.of("api-sintetica")));
    }

    static Stream<Arguments> urisInvalidas() {
        return Stream.of(
                Arguments.of("nulo", null),
                Arguments.of("vazio", ""),
                Arguments.of("somente espaços", "   "),
                Arguments.of("relativo", "/realms/sintetico"),
                Arguments.of("sem esquema", "emissor.teste.invalid/realms/sintetico"),
                Arguments.of("esquema não HTTP", "ftp://emissor.teste.invalid/realms/sintetico"),
                Arguments.of("sem host", "https:///realms/sintetico"),
                Arguments.of("HTTP fora do loopback", "http://emissor.teste.invalid/realms/sintetico"),
                Arguments.of("com credenciais", "https://usuario:senha@emissor.teste.invalid/realms/sintetico"),
                Arguments.of("com query", "https://emissor.teste.invalid/realms/sintetico?x=1"),
                Arguments.of("com fragmento", "https://emissor.teste.invalid/realms/sintetico#x"),
                Arguments.of("malformado", "https://emissor teste.invalid/realms")
        );
    }

    @ParameterizedTest(name = "audiences inválidas: {0}")
    @MethodSource("audienciasInvalidas")
    void rejeitaAudienciasInvalidas(String nome, List<String> audiencias) {
        assertThrows(IllegalArgumentException.class,
                () -> new SegurancaJwtProperties(ISSUER, JWKS, audiencias));
    }

    static Stream<Arguments> audienciasInvalidas() {
        List<String> comNulo = new ArrayList<>();
        comNulo.add(null);
        return Stream.of(
                Arguments.of("nula", null),
                Arguments.of("vazia", List.of()),
                Arguments.of("elemento vazio", List.of("")),
                Arguments.of("elemento em branco", List.of("api-sintetica", "  ")),
                Arguments.of("elemento nulo", comNulo)
        );
    }
}
