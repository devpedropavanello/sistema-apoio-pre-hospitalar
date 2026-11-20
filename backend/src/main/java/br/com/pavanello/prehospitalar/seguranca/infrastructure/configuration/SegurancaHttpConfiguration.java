package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@Import(SegurancaJwtConfiguration.class)
public class SegurancaHttpConfiguration {

    private static final String ROTA_REGISTRO_PUBLICO = "/api/v1/ocorrencias";
    private static final String ROTA_CONSULTA_LISTAGEM = "/api/v1/ocorrencias";
    private static final String ROTA_CONSULTA_DETALHE = "/api/v1/ocorrencias/{id}";
    private static final String ROTA_AVALIACAO = "/api/v1/ocorrencias/{id}/avaliacao";
    private static final String ROTA_ESTRUTURACAO_RELATO = "/api/v1/ocorrencias/{id}/estruturacao-relato";
    private static final String ROTA_TRANSCRICAO_PUBLICA = "/api/v1/transcricoes";
    private static final String ROTA_METADADOS_BLOQUEADOS = "/.well-known/**";

    @Bean
    @Order(0)
    SecurityFilterChain cadeiaDeMetadadosBloqueados(HttpSecurity http) {
        return comPoliticaBase(http)
                .securityMatcher(PathPatternRequestMatcher.withDefaults().matcher(ROTA_METADADOS_BLOQUEADOS))
                .authorizeHttpRequests(autorizacao -> autorizacao.anyRequest().denyAll())
                .exceptionHandling(excecoes -> excecoes
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .build();
    }

    @Bean
    @Order(1)
    SecurityFilterChain cadeiaDeRegistroPublico(HttpSecurity http) {
        return comPoliticaBase(http)
                .securityMatcher(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, ROTA_REGISTRO_PUBLICO))
                .authorizeHttpRequests(autorizacao -> autorizacao.anyRequest().permitAll())
                .build();
    }

    @Bean
    @Order(1)
    @ConditionalOnProperty(prefix = "app.transcricao.http", name = "enabled", havingValue = "true")
    SecurityFilterChain cadeiaDeTranscricaoPublica(HttpSecurity http) {
        return comPoliticaBase(http)
                .securityMatcher(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, ROTA_TRANSCRICAO_PUBLICA))
                .authorizeHttpRequests(autorizacao -> autorizacao.anyRequest().permitAll())
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain cadeiaProtegidaComResourceServer(
            HttpSecurity http, JwtDecoder jwtDecoder, JwtAuthenticationConverter conversor) {
        PathPatternRequestMatcher.Builder rotas = PathPatternRequestMatcher.withDefaults();

        return comResourceServer(http, jwtDecoder, conversor)
                .authorizeHttpRequests(autorizacao -> autorizacao
                        .requestMatchers(rotas.matcher(HttpMethod.GET, ROTA_CONSULTA_LISTAGEM))
                        .access(PoliticasDeAcesso.acessoConsultaOcorrencias())
                        .requestMatchers(rotas.matcher(HttpMethod.GET, ROTA_CONSULTA_DETALHE))
                        .access(PoliticasDeAcesso.acessoConsultaOcorrencias())
                        .requestMatchers(rotas.matcher(HttpMethod.POST, ROTA_AVALIACAO))
                        .access(PoliticasDeAcesso.acessoAvaliacaoOcorrencias())
                        .requestMatchers(rotas.matcher(HttpMethod.POST, ROTA_ESTRUTURACAO_RELATO))
                        .access(PoliticasDeAcesso.acessoEstruturacaoRelato())
                        .anyRequest().denyAll())
                .addFilterAfter(
                        new RejeicaoDeCorpoDeRequisicaoFilter(rotas.matcher(HttpMethod.POST, ROTA_ESTRUTURACAO_RELATO)),
                        AuthorizationFilter.class)
                .build();
    }

    static HttpSecurity comResourceServer(
            HttpSecurity http, JwtDecoder jwtDecoder, JwtAuthenticationConverter conversor) {
        DefaultBearerTokenResolver resolvedorSomenteDoHeader = new DefaultBearerTokenResolver();
        resolvedorSomenteDoHeader.setAllowUriQueryParameter(false);
        resolvedorSomenteDoHeader.setAllowFormEncodedBodyParameter(false);

        return comPoliticaBase(http)
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .bearerTokenResolver(resolvedorSomenteDoHeader)
                        .authenticationEntryPoint(new BearerEntryPointSemDetalhes())
                        .jwt(jwt -> jwt
                                .authenticationManager(new GerenciadorDeAutenticacaoJwt(jwtDecoder, conversor))));
    }

    private static HttpSecurity comPoliticaBase(HttpSecurity http) {
        return http
                .cors(cors -> cors.configurationSource(corsRestritivo()))
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sessao -> sessao.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .headers(cabecalhos -> cabecalhos
                        .cacheControl(HeadersConfigurer.CacheControlConfig::disable)
                        .addHeaderWriter(new StaticHeadersWriter("Cache-Control", "no-store")));
    }

    private static CorsConfigurationSource corsRestritivo() {
        UrlBasedCorsConfigurationSource fonte = new UrlBasedCorsConfigurationSource();
        fonte.registerCorsConfiguration("/**", new CorsConfiguration());
        return fonte;
    }
}
