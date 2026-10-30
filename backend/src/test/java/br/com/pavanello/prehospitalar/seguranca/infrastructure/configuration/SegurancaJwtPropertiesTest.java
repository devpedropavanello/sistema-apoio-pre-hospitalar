package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SegurancaJwtPropertiesTest {

    private static final String ISSUER = "https://emissor.teste.invalid/realms/sintetico";
    private static final String JWKS = "https://emissor.teste.invalid/realms/sintetico/protocol/openid-connect/certs";
    private static final String AZP = "cliente-sintetico";

    @Test
    void aceitaConfiguracaoValidaPreservandoOsValores() {
        SegurancaJwtProperties propriedades = new SegurancaJwtProperties(
                ISSUER, JWKS, List.of("api-a", "api-b"), AZP, 2, Duration.ofSeconds(30));

        assertEquals(ISSUER, propriedades.issuerUri());
        assertEquals(JWKS, propriedades.jwkSetUri());
        assertEquals(List.of("api-a", "api-b"), propriedades.audiences());
        assertEquals(AZP, propriedades.authorizedParty());
        assertEquals(2, propriedades.minimumAcr());
        assertEquals(Duration.ofSeconds(30), propriedades.clockSkew());
    }

    @Test
    void aceitaHttpSomenteEmEnderecoDeLoopback() {
        SegurancaJwtProperties propriedades = new SegurancaJwtProperties(
                "http://127.0.0.1:8180/realms/sintetico",
                "http://localhost:8180/realms/sintetico/protocol/openid-connect/certs",
                List.of("api-sintetica"), AZP, 1, null);

        assertEquals("http://127.0.0.1:8180/realms/sintetico", propriedades.issuerUri());
    }

    @Test
    void copiaDefensivamenteAsAudiencias() {
        List<String> origem = new ArrayList<>(List.of("api-sintetica"));

        SegurancaJwtProperties propriedades = criar(ISSUER, JWKS, origem);
        origem.add("outra");

        assertEquals(List.of("api-sintetica"), propriedades.audiences());
        assertThrows(UnsupportedOperationException.class, () -> propriedades.audiences().add("x"));
    }

    @ParameterizedTest(name = "issuer-uri inválido: {0}")
    @MethodSource("urisInvalidas")
    void rejeitaIssuerUriInvalido(String nome, String uri) {
        assertThrows(IllegalArgumentException.class, () -> criar(uri, JWKS, List.of("api-sintetica")));
    }

    @ParameterizedTest(name = "jwk-set-uri inválido: {0}")
    @MethodSource("urisInvalidas")
    void rejeitaJwkSetUriInvalido(String nome, String uri) {
        assertThrows(IllegalArgumentException.class, () -> criar(ISSUER, uri, List.of("api-sintetica")));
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
        assertThrows(IllegalArgumentException.class, () -> criar(ISSUER, JWKS, audiencias));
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

    @ParameterizedTest(name = "authorized-party inválido: [{0}]")
    @MethodSource("partesAutorizadasInvalidas")
    void rejeitaAuthorizedPartyInvalido(String valor) {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class,
                () -> new SegurancaJwtProperties(ISSUER, JWKS, List.of("api-sintetica"), valor, 1, null));

        assertEquals("Propriedade app.security.jwt.authorized-party é obrigatória", erro.getMessage());
    }

    static Stream<String> partesAutorizadasInvalidas() {
        return Stream.of(null, "", "   ");
    }

    @Test
    void removeEspacosDoAuthorizedParty() {
        SegurancaJwtProperties propriedades = new SegurancaJwtProperties(
                ISSUER, JWKS, List.of("api-sintetica"), "  cliente-sintetico  ", 1, null);

        assertEquals("cliente-sintetico", propriedades.authorizedParty());
    }

    @ParameterizedTest(name = "minimum-acr inválido: {0}")
    @MethodSource("niveisAcrInvalidos")
    void rejeitaMinimumAcrInvalido(Integer valor) {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class,
                () -> new SegurancaJwtProperties(ISSUER, JWKS, List.of("api-sintetica"), AZP, valor, null));

        assertTrue(erro.getMessage().startsWith("Propriedade app.security.jwt.minimum-acr "), erro.getMessage());
    }

    static Stream<Integer> niveisAcrInvalidos() {
        return Stream.of(null, 0, -1, Integer.MIN_VALUE);
    }

    @Test
    void usaToleranciaTemporalPadraoDeSessentaSegundosQuandoAusente() {
        SegurancaJwtProperties propriedades = new SegurancaJwtProperties(
                ISSUER, JWKS, List.of("api-sintetica"), AZP, 1, null);

        assertEquals(Duration.ofSeconds(60), propriedades.clockSkew());
    }

    @ParameterizedTest(name = "clock-skew válido: {0}")
    @MethodSource("toleranciasValidas")
    void aceitaToleranciaTemporalDentroDosLimites(Duration valor) {
        SegurancaJwtProperties propriedades = new SegurancaJwtProperties(
                ISSUER, JWKS, List.of("api-sintetica"), AZP, 1, valor);

        assertEquals(valor, propriedades.clockSkew());
    }

    static Stream<Duration> toleranciasValidas() {
        return Stream.of(Duration.ZERO, Duration.ofSeconds(1), Duration.ofMinutes(5));
    }

    @ParameterizedTest(name = "clock-skew inválido: {0}")
    @MethodSource("toleranciasInvalidas")
    void rejeitaToleranciaTemporalForaDosLimites(Duration valor) {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class,
                () -> new SegurancaJwtProperties(ISSUER, JWKS, List.of("api-sintetica"), AZP, 1, valor));

        assertTrue(erro.getMessage().startsWith("Propriedade app.security.jwt.clock-skew "), erro.getMessage());
    }

    static Stream<Duration> toleranciasInvalidas() {
        return Stream.of(Duration.ofSeconds(-1), Duration.ofMinutes(5).plusMillis(1), Duration.ofHours(1));
    }

    private static SegurancaJwtProperties criar(String issuer, String jwks, List<String> audiencias) {
        return new SegurancaJwtProperties(issuer, jwks, audiencias, AZP, 1, null);
    }
}
