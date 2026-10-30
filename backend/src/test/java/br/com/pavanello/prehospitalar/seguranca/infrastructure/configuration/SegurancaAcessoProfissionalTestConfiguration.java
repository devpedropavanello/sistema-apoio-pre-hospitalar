package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@TestConfiguration(proxyBeanMethods = false)
class SegurancaAcessoProfissionalTestConfiguration {

    static final String ROTA = "/__test__/acesso-profissional";

    @Bean
    @Order(-1)
    SecurityFilterChain cadeiaDeAcessoProfissionalDeTeste(
            HttpSecurity http, JwtDecoder jwtDecoder, JwtAuthenticationConverter conversor) {
        return SegurancaHttpConfiguration.comResourceServer(http, jwtDecoder, conversor)
                .securityMatcher(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, ROTA))
                .authorizeHttpRequests(autorizacao -> autorizacao
                        .anyRequest().access(PoliticasDeAcesso.acessoConsultaOcorrencias()))
                .build();
    }

    @RestController
    static class AcessoProfissionalDeTesteController {

        @PostMapping(ROTA)
        ResponseEntity<Void> acessar() {
            return ResponseEntity.noContent().build();
        }
    }
}
