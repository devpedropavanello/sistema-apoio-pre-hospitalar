package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.stream.Stream;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ContextConsumer;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestOperations;
import org.springframework.web.client.RestTemplate;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SegurancaJwtConfigurationTest {

    private static final String ISSUER = "https://emissor.teste.invalid/realms/sintetico";
    private static final String JWKS = "https://emissor.teste.invalid/realms/sintetico/protocol/openid-connect/certs";
    private static final String AZP = "app.security.jwt.authorized-party=cliente-sintetico";
    private static final String ACR = "app.security.jwt.minimum-acr=2";
    private static final String SEGREDO_SINTETICO = "segredo-sintetico-somente-para-teste-0123456789";

    private final ApplicationContextRunner executor = new ApplicationContextRunner()
            .withUserConfiguration(SegurancaJwtConfiguration.class);

    @Test
    void iniciaComConfiguracaoValidaSemQualquerProvedorDisponivel() {
        executarComConfiguracaoValida(contexto -> {
            assertNull(contexto.getStartupFailure());
            assertInstanceOf(NimbusJwtDecoder.class, contexto.getBean(JwtDecoder.class));
            assertEquals(List.of("api-sintetica"), contexto.getBean(SegurancaJwtProperties.class).audiences());
            assertEquals(Duration.ofSeconds(60), contexto.getBean(SegurancaJwtProperties.class).clockSkew());
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void decodificadorUtilizaOValidadorCompostoExpostoComoBean() {
        executarComConfiguracaoValida(contexto -> {
            OAuth2TokenValidator<Jwt> validador =
                    (OAuth2TokenValidator<Jwt>) contexto.getBean("validadorDeAccessToken");

            assertSame(validador, ReflectionTestUtils.getField(contexto.getBean(JwtDecoder.class), "jwtValidator"));
            assertFalse(validador.validate(JwtsSinteticos.valido()
                    .issuer(ISSUER)
                    .claim("azp", "cliente-sintetico")
                    .claim("acr", "2")
                    .issuedAt(Instant.now().minusSeconds(10))
                    .expiresAt(Instant.now().plusSeconds(290))
                    .build()).hasErrors());
            assertTrue(validador.validate(JwtsSinteticos.validoSem("exp").build()).hasErrors());
        });
    }

    @Test
    void associaAsPropriedadesDeClaimsComToleranciaTemporalExplicita() {
        executor.withPropertyValues(
                        "app.security.jwt.issuer-uri=" + ISSUER,
                        "app.security.jwt.jwk-set-uri=" + JWKS,
                        "app.security.jwt.audiences=api-sintetica",
                        "app.security.jwt.authorized-party=cliente-sintetico",
                        "app.security.jwt.minimum-acr=2",
                        "app.security.jwt.clock-skew=30s")
                .run(contexto -> {
                    SegurancaJwtProperties propriedades = contexto.getBean(SegurancaJwtProperties.class);
                    assertEquals("cliente-sintetico", propriedades.authorizedParty());
                    assertEquals(2, propriedades.minimumAcr());
                    assertEquals(Duration.ofSeconds(30), propriedades.clockSkew());
                });
    }

    @Test
    void associaMultiplasAudienciasSeparadasPorVirgula() {
        executor.withPropertyValues(
                        "app.security.jwt.issuer-uri=" + ISSUER,
                        "app.security.jwt.jwk-set-uri=" + JWKS,
                        "app.security.jwt.audiences=api-a,api-b",
                        AZP, ACR)
                .run(contexto -> assertEquals(
                        List.of("api-a", "api-b"),
                        contexto.getBean(SegurancaJwtProperties.class).audiences()));
    }

    @ParameterizedTest(name = "minimum-acr operacional abaixo do piso: {0}")
    @ValueSource(strings = {"1", "0", "-1", "alto", "2.5", "99999999999"})
    void falhaNaInicializacaoQuandoMinimumAcrOperacionalEstaAbaixoDoPiso(String valor) {
        executor.withPropertyValues(
                        "app.security.jwt.issuer-uri=" + ISSUER,
                        "app.security.jwt.jwk-set-uri=" + JWKS,
                        "app.security.jwt.audiences=api-sintetica",
                        AZP,
                        "app.security.jwt.minimum-acr=" + valor)
                .run(contexto -> {
                    assertNotNull(contexto.getStartupFailure());
                    assertTrue(causas(contexto.getStartupFailure()).contains("minimum-acr")
                            || causas(contexto.getStartupFailure()).contains("minimumAcr"),
                            causas(contexto.getStartupFailure()));
                });
    }

    @ParameterizedTest(name = "minimum-acr operacional aceito: {0}")
    @ValueSource(ints = {2, 3})
    void iniciaQuandoMinimumAcrOperacionalAtendeOPiso(int valor) {
        executor.withPropertyValues(
                        "app.security.jwt.issuer-uri=" + ISSUER,
                        "app.security.jwt.jwk-set-uri=" + JWKS,
                        "app.security.jwt.audiences=api-sintetica",
                        AZP,
                        "app.security.jwt.minimum-acr=" + valor)
                .run(contexto -> {
                    assertNull(contexto.getStartupFailure());
                    assertEquals(valor, contexto.getBean(SegurancaJwtProperties.class).minimumAcr());
                });
    }

    @Test
    void mensagemDeFalhaComMinimumAcrUmIndicaAPropriedadeEOPiso() {
        executor.withPropertyValues(
                        "app.security.jwt.issuer-uri=" + ISSUER,
                        "app.security.jwt.jwk-set-uri=" + JWKS,
                        "app.security.jwt.audiences=api-sintetica",
                        AZP,
                        "app.security.jwt.minimum-acr=1")
                .run(contexto -> {
                    assertNotNull(contexto.getStartupFailure());
                    assertTrue(causas(contexto.getStartupFailure())
                            .contains("app.security.jwt.minimum-acr"), causas(contexto.getStartupFailure()));
                    assertTrue(causas(contexto.getStartupFailure()).contains("maior ou igual a 2"),
                            causas(contexto.getStartupFailure()));
                });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("configuracoesInvalidas")
    void falhaNaInicializacaoComConfiguracaoInvalida(String nome, String[] propriedades) {
        executor.withPropertyValues(propriedades).run(contexto -> {
            assertNotNull(contexto.getStartupFailure());
            assertTrue(causas(contexto.getStartupFailure()).contains("app.security.jwt"),
                    causas(contexto.getStartupFailure()));
        });
    }

    static Stream<Arguments> configuracoesInvalidas() {
        String issuer = "app.security.jwt.issuer-uri=" + ISSUER;
        String jwks = "app.security.jwt.jwk-set-uri=" + JWKS;
        String audiences = "app.security.jwt.audiences=api-sintetica";
        return Stream.of(
                Arguments.of("sem nenhuma propriedade", new String[] {}),
                Arguments.of("sem issuer-uri", new String[] {jwks, audiences, AZP, ACR}),
                Arguments.of("sem jwk-set-uri", new String[] {issuer, audiences, AZP, ACR}),
                Arguments.of("sem audiences", new String[] {issuer, jwks, AZP, ACR}),
                Arguments.of("sem authorized-party", new String[] {issuer, jwks, audiences, ACR}),
                Arguments.of("sem minimum-acr", new String[] {issuer, jwks, audiences, AZP}),
                Arguments.of("issuer-uri vazio",
                        new String[] {"app.security.jwt.issuer-uri=", jwks, audiences, AZP, ACR}),
                Arguments.of("jwk-set-uri vazio",
                        new String[] {issuer, "app.security.jwt.jwk-set-uri=", audiences, AZP, ACR}),
                Arguments.of("audiences vazio",
                        new String[] {issuer, jwks, "app.security.jwt.audiences=", AZP, ACR}),
                Arguments.of("authorized-party vazio",
                        new String[] {issuer, jwks, audiences, "app.security.jwt.authorized-party=", ACR}),
                Arguments.of("minimum-acr zero",
                        new String[] {issuer, jwks, audiences, AZP, "app.security.jwt.minimum-acr=0"}),
                Arguments.of("minimum-acr não numérico",
                        new String[] {issuer, jwks, audiences, AZP, "app.security.jwt.minimum-acr=alto"}),
                Arguments.of("clock-skew negativo",
                        new String[] {issuer, jwks, audiences, AZP, ACR, "app.security.jwt.clock-skew=-1s"}),
                Arguments.of("clock-skew acima do limite",
                        new String[] {issuer, jwks, audiences, AZP, ACR, "app.security.jwt.clock-skew=6m"}),
                Arguments.of("issuer-uri HTTP fora do loopback", new String[] {
                        "app.security.jwt.issuer-uri=http://emissor.teste.invalid/realms/sintetico",
                        jwks, audiences, AZP, ACR}),
                Arguments.of("jwk-set-uri HTTP fora do loopback", new String[] {
                        issuer, "app.security.jwt.jwk-set-uri=http://emissor.teste.invalid/certs",
                        audiences, AZP, ACR})
        );
    }

    @Test
    void decodificadorRejeitaTokenAssinadoComAlgoritmoDiferenteDeRs256SemConsultarOProvedor() throws Exception {
        SignedJWT hs256 = new SignedJWT(
                new JWSHeader(JWSAlgorithm.HS256),
                new JWTClaimsSet.Builder()
                        .issuer(ISSUER)
                        .audience("api-sintetica")
                        .subject("sujeito-sintetico")
                        .expirationTime(new Date(System.currentTimeMillis() + 60_000))
                        .build());
        hs256.sign(new MACSigner(SEGREDO_SINTETICO));
        String token = hs256.serialize();

        executarComConfiguracaoValida(contexto ->
                assertThrows(BadJwtException.class, () -> contexto.getBean(JwtDecoder.class).decode(token)));
    }

    @Test
    void decodificadorRejeitaTokenSemAssinatura() {
        String token = new PlainJWT(new JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience("api-sintetica")
                .subject("sujeito-sintetico")
                .expirationTime(new Date(System.currentTimeMillis() + 60_000))
                .build()).serialize();

        executarComConfiguracaoValida(contexto ->
                assertThrows(BadJwtException.class, () -> contexto.getBean(JwtDecoder.class).decode(token)));
    }

    @Test
    void associaTimeoutsDoJwksComPadroesConservadoresQuandoNaoConfigurados() {
        executarComConfiguracaoValida(contexto -> {
            SegurancaJwksProperties timeouts = contexto.getBean(SegurancaJwksProperties.class);

            assertEquals(Duration.ofSeconds(2), timeouts.jwkSetConnectTimeout());
            assertEquals(Duration.ofSeconds(3), timeouts.jwkSetReadTimeout());
        });
    }

    @Test
    void associaTimeoutsDoJwksConfiguradosExplicitamente() {
        executor.withPropertyValues(
                        "app.security.jwt.issuer-uri=" + ISSUER,
                        "app.security.jwt.jwk-set-uri=" + JWKS,
                        "app.security.jwt.audiences=api-sintetica",
                        AZP, ACR,
                        "app.security.jwt.jwk-set-connect-timeout=500ms",
                        "app.security.jwt.jwk-set-read-timeout=1500ms")
                .run(contexto -> {
                    SegurancaJwksProperties timeouts = contexto.getBean(SegurancaJwksProperties.class);

                    assertEquals(Duration.ofMillis(500), timeouts.jwkSetConnectTimeout());
                    assertEquals(Duration.ofMillis(1500), timeouts.jwkSetReadTimeout());
                });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("timeoutsDoJwksInvalidos")
    void falhaNaInicializacaoComTimeoutDoJwksInvalido(String nome, String propriedade) {
        executor.withPropertyValues(
                        "app.security.jwt.issuer-uri=" + ISSUER,
                        "app.security.jwt.jwk-set-uri=" + JWKS,
                        "app.security.jwt.audiences=api-sintetica",
                        AZP, ACR, propriedade)
                .run(contexto -> {
                    assertNotNull(contexto.getStartupFailure());
                    assertTrue(causas(contexto.getStartupFailure()).contains("app.security.jwt.jwk-set-"),
                            causas(contexto.getStartupFailure()));
                });
    }

    static Stream<Arguments> timeoutsDoJwksInvalidos() {
        return Stream.of(
                Arguments.of("connect-timeout zero", "app.security.jwt.jwk-set-connect-timeout=0s"),
                Arguments.of("connect-timeout negativo", "app.security.jwt.jwk-set-connect-timeout=-1s"),
                Arguments.of("connect-timeout acima do limite", "app.security.jwt.jwk-set-connect-timeout=11s"),
                Arguments.of("read-timeout zero", "app.security.jwt.jwk-set-read-timeout=0s"),
                Arguments.of("read-timeout negativo", "app.security.jwt.jwk-set-read-timeout=-1s"),
                Arguments.of("read-timeout acima do limite", "app.security.jwt.jwk-set-read-timeout=11s")
        );
    }

    @Test
    void clienteDoJwksAplicaOsTimeoutsFinitosConfigurados() {
        RestOperations cliente = SegurancaJwtConfiguration.clienteDoJwks(
                new SegurancaJwksProperties(Duration.ofMillis(700), Duration.ofMillis(900)));

        RestTemplate template = assertInstanceOf(RestTemplate.class, cliente);
        SimpleClientHttpRequestFactory fabrica =
                assertInstanceOf(SimpleClientHttpRequestFactory.class, template.getRequestFactory());
        assertEquals(700, ReflectionTestUtils.getField(fabrica, "connectTimeout"));
        assertEquals(900, ReflectionTestUtils.getField(fabrica, "readTimeout"));
    }

    @Test
    void configuracaoDeProducaoNaoPossuiValorPadraoParaPropriedadesJwt() {
        YamlPropertiesFactoryBean fabrica = new YamlPropertiesFactoryBean();
        fabrica.setResources(new ClassPathResource("application.yaml"));
        Properties propriedades = fabrica.getObject();

        assertEquals("${OIDC_ISSUER_URI}", propriedades.getProperty("app.security.jwt.issuer-uri"));
        assertEquals("${OIDC_JWK_SET_URI}", propriedades.getProperty("app.security.jwt.jwk-set-uri"));
        assertEquals("${OIDC_AUDIENCES}", propriedades.getProperty("app.security.jwt.audiences"));
        assertEquals("${OIDC_AUTHORIZED_PARTY}", propriedades.getProperty("app.security.jwt.authorized-party"));
        assertEquals("${OIDC_MINIMUM_ACR}", propriedades.getProperty("app.security.jwt.minimum-acr"));
        assertEquals("${OIDC_CLOCK_SKEW:60s}", propriedades.getProperty("app.security.jwt.clock-skew"));
        assertEquals("${OIDC_JWK_SET_CONNECT_TIMEOUT:2s}",
                propriedades.getProperty("app.security.jwt.jwk-set-connect-timeout"));
        assertEquals("${OIDC_JWK_SET_READ_TIMEOUT:3s}",
                propriedades.getProperty("app.security.jwt.jwk-set-read-timeout"));
    }

    private void executarComConfiguracaoValida(ContextConsumer<AssertableApplicationContext> consumidor) {
        executor.withPropertyValues(
                        "app.security.jwt.issuer-uri=" + ISSUER,
                        "app.security.jwt.jwk-set-uri=" + JWKS,
                        "app.security.jwt.audiences=api-sintetica",
                        AZP, ACR)
                .run(consumidor);
    }

    private static String causas(Throwable erro) {
        StringBuilder mensagens = new StringBuilder();
        for (Throwable atual = erro; atual != null; atual = atual.getCause()) {
            mensagens.append(atual.getMessage()).append(" | ");
        }
        return mensagens.toString();
    }
}
