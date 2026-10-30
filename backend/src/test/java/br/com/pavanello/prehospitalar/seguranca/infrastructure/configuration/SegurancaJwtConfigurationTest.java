package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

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
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.ContextConsumer;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SegurancaJwtConfigurationTest {

    private static final String ISSUER = "https://emissor.teste.invalid/realms/sintetico";
    private static final String JWKS = "https://emissor.teste.invalid/realms/sintetico/protocol/openid-connect/certs";
    private static final String SEGREDO_SINTETICO = "segredo-sintetico-somente-para-teste-0123456789";

    private final ApplicationContextRunner executor = new ApplicationContextRunner()
            .withUserConfiguration(SegurancaJwtConfiguration.class);

    @Test
    void iniciaComConfiguracaoValidaSemQualquerProvedorDisponivel() {
        executarComConfiguracaoValida(contexto -> {
            assertNull(contexto.getStartupFailure());
            assertInstanceOf(NimbusJwtDecoder.class, contexto.getBean(JwtDecoder.class));
            assertEquals(List.of("api-sintetica"), contexto.getBean(SegurancaJwtProperties.class).audiences());
        });
    }

    @Test
    void associaMultiplasAudienciasSeparadasPorVirgula() {
        executor.withPropertyValues(
                        "app.security.jwt.issuer-uri=" + ISSUER,
                        "app.security.jwt.jwk-set-uri=" + JWKS,
                        "app.security.jwt.audiences=api-a,api-b")
                .run(contexto -> assertEquals(
                        List.of("api-a", "api-b"),
                        contexto.getBean(SegurancaJwtProperties.class).audiences()));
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
                Arguments.of("sem issuer-uri", new String[] {jwks, audiences}),
                Arguments.of("sem jwk-set-uri", new String[] {issuer, audiences}),
                Arguments.of("sem audiences", new String[] {issuer, jwks}),
                Arguments.of("issuer-uri vazio", new String[] {"app.security.jwt.issuer-uri=", jwks, audiences}),
                Arguments.of("jwk-set-uri vazio", new String[] {issuer, "app.security.jwt.jwk-set-uri=", audiences}),
                Arguments.of("audiences vazio", new String[] {issuer, jwks, "app.security.jwt.audiences="}),
                Arguments.of("issuer-uri HTTP fora do loopback", new String[] {
                        "app.security.jwt.issuer-uri=http://emissor.teste.invalid/realms/sintetico", jwks, audiences}),
                Arguments.of("jwk-set-uri HTTP fora do loopback", new String[] {
                        issuer, "app.security.jwt.jwk-set-uri=http://emissor.teste.invalid/certs", audiences})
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
    void configuracaoDeProducaoNaoPossuiValorPadraoParaPropriedadesJwt() {
        YamlPropertiesFactoryBean fabrica = new YamlPropertiesFactoryBean();
        fabrica.setResources(new ClassPathResource("application.yaml"));
        Properties propriedades = fabrica.getObject();

        assertEquals("${OIDC_ISSUER_URI}", propriedades.getProperty("app.security.jwt.issuer-uri"));
        assertEquals("${OIDC_JWK_SET_URI}", propriedades.getProperty("app.security.jwt.jwk-set-uri"));
        assertEquals("${OIDC_AUDIENCES}", propriedades.getProperty("app.security.jwt.audiences"));
    }

    private void executarComConfiguracaoValida(ContextConsumer<AssertableApplicationContext> consumidor) {
        executor.withPropertyValues(
                        "app.security.jwt.issuer-uri=" + ISSUER,
                        "app.security.jwt.jwk-set-uri=" + JWKS,
                        "app.security.jwt.audiences=api-sintetica")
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
