package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@TestConfiguration(proxyBeanMethods = false)
class SegurancaVariantesDePoliticaTestConfiguration {

    static final String PREFIXO = "/__test__/variante/";
    static final String CLIENT_SEM_EXIGENCIA_DE_ACR = "cliente-loa1-teste";
    static final String PROPRIEDADE_NIVEL_BASE_SINTETICO = "teste.variantes.nivel-acr-base";

    private final Environment ambiente;

    SegurancaVariantesDePoliticaTestConfiguration(Environment ambiente) {
        this.ambiente = ambiente;
    }

    private SegurancaJwtProperties politicaBase(SegurancaJwtProperties operacional) {
        Integer nivel = ambiente.getProperty(PROPRIEDADE_NIVEL_BASE_SINTETICO, Integer.class);
        if (nivel == null) {
            return operacional;
        }
        return new SegurancaJwtProperties(
                operacional.issuerUri(), operacional.jwkSetUri(), operacional.audiences(),
                operacional.authorizedParty(), nivel, operacional.clockSkew());
    }

    @Bean
    @Order(-2)
    SecurityFilterChain varianteControle(
            HttpSecurity http, SegurancaJwtProperties operacional, SegurancaJwksProperties jwks,
            JwtAuthenticationConverter conversor) {
        SegurancaJwtProperties base = politicaBase(operacional);
        return cadeia(http, "controle", base, jwks, conversor, Clock.systemUTC());
    }

    @Bean
    @Order(-2)
    SecurityFilterChain varianteIssuerIncorreto(
            HttpSecurity http, SegurancaJwtProperties operacional, SegurancaJwksProperties jwks,
            JwtAuthenticationConverter conversor) {
        SegurancaJwtProperties base = politicaBase(operacional);
        SegurancaJwtProperties politica = new SegurancaJwtProperties(
                base.issuerUri() + "-outro", base.jwkSetUri(), base.audiences(), base.authorizedParty(),
                base.minimumAcr(), base.clockSkew());
        return cadeia(http, "issuer-incorreto", politica, jwks, conversor, Clock.systemUTC());
    }

    @Bean
    @Order(-2)
    SecurityFilterChain varianteAudienciaIncorreta(
            HttpSecurity http, SegurancaJwtProperties operacional, SegurancaJwksProperties jwks,
            JwtAuthenticationConverter conversor) {
        SegurancaJwtProperties base = politicaBase(operacional);
        SegurancaJwtProperties politica = new SegurancaJwtProperties(
                base.issuerUri(), base.jwkSetUri(), List.of("outra-api"), base.authorizedParty(),
                base.minimumAcr(), base.clockSkew());
        return cadeia(http, "audiencia-incorreta", politica, jwks, conversor, Clock.systemUTC());
    }

    @Bean
    @Order(-2)
    SecurityFilterChain varianteAzpIncorreto(
            HttpSecurity http, SegurancaJwtProperties operacional, SegurancaJwksProperties jwks,
            JwtAuthenticationConverter conversor) {
        SegurancaJwtProperties base = politicaBase(operacional);
        SegurancaJwtProperties politica = new SegurancaJwtProperties(
                base.issuerUri(), base.jwkSetUri(), base.audiences(), "outro-client",
                base.minimumAcr(), base.clockSkew());
        return cadeia(http, "azp-incorreto", politica, jwks, conversor, Clock.systemUTC());
    }

    @Bean
    @Order(-2)
    SecurityFilterChain varianteAcrMinimoMaior(
            HttpSecurity http, SegurancaJwtProperties operacional, SegurancaJwksProperties jwks,
            JwtAuthenticationConverter conversor) {
        SegurancaJwtProperties base = politicaBase(operacional);
        SegurancaJwtProperties politica = new SegurancaJwtProperties(
                base.issuerUri(), base.jwkSetUri(), base.audiences(), base.authorizedParty(),
                base.minimumAcr() + 1, base.clockSkew());
        return cadeia(http, "acr-minimo-maior", politica, jwks, conversor, Clock.systemUTC());
    }

    @Bean
    @Order(-2)
    SecurityFilterChain varianteClienteSemExigenciaDeAcrComPoliticaBase(
            HttpSecurity http, SegurancaJwtProperties operacional, SegurancaJwksProperties jwks,
            JwtAuthenticationConverter conversor) {
        SegurancaJwtProperties base = politicaBase(operacional);
        SegurancaJwtProperties politica = new SegurancaJwtProperties(
                base.issuerUri(), base.jwkSetUri(), base.audiences(), CLIENT_SEM_EXIGENCIA_DE_ACR,
                base.minimumAcr(), base.clockSkew());
        return cadeia(http, "cliente-sem-exigencia-de-acr-politica-base", politica, jwks, conversor,
                Clock.systemUTC());
    }

    @Bean
    @Order(-2)
    SecurityFilterChain varianteClienteSemExigenciaDeAcrComNivelMinimoUm(
            HttpSecurity http, SegurancaJwtProperties operacional, SegurancaJwksProperties jwks,
            JwtAuthenticationConverter conversor) {
        SegurancaJwtProperties base = politicaBase(operacional);
        SegurancaJwtProperties politica = new SegurancaJwtProperties(
                base.issuerUri(), base.jwkSetUri(), base.audiences(), CLIENT_SEM_EXIGENCIA_DE_ACR,
                1, base.clockSkew());
        return cadeia(http, "cliente-sem-exigencia-de-acr-nivel-minimo-um", politica, jwks, conversor,
                Clock.systemUTC());
    }

    @Bean
    @Order(-2)
    SecurityFilterChain varianteRelogioAdiantado(
            HttpSecurity http, SegurancaJwtProperties operacional, SegurancaJwksProperties jwks,
            JwtAuthenticationConverter conversor) {
        SegurancaJwtProperties base = politicaBase(operacional);
        Clock relogio = Clock.offset(Clock.systemUTC(), Duration.ofMinutes(10));
        return cadeia(http, "token-expirado", base, jwks, conversor, relogio);
    }

    private static SecurityFilterChain cadeia(
            HttpSecurity http, String nome, SegurancaJwtProperties politica, SegurancaJwksProperties jwks,
            JwtAuthenticationConverter conversor, Clock relogio) {
        JwtDecoder decoder = new SegurancaJwtConfiguration().jwtDecoder(
                politica, jwks, SegurancaJwtConfiguration.validadorDeAccessToken(politica, relogio));
        return SegurancaHttpConfiguration.comResourceServer(http, decoder, conversor)
                .securityMatcher(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, PREFIXO + nome))
                .authorizeHttpRequests(autorizacao -> autorizacao
                        .anyRequest().access(PoliticasDeAcesso.acessoConsultaOcorrencias()))
                .build();
    }

    @RestController
    static class VarianteDePoliticaDeTesteController {

        @PostMapping(PREFIXO + "{nome}")
        ResponseEntity<Void> acessar(@PathVariable String nome) {
            return ResponseEntity.noContent().build();
        }
    }
}
