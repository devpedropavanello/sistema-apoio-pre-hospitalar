package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.validation.Validator;
import org.springframework.web.client.RestOperations;
import org.springframework.web.client.RestTemplate;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({SegurancaJwtProperties.class, SegurancaJwksProperties.class})
public class SegurancaJwtConfiguration {

    private static final String CLIENT_DA_API = "pre-hospitalar-api";

    @Bean(EnableConfigurationProperties.VALIDATOR_BEAN_NAME)
    static Validator validadorDePropriedadesOperacionais() {
        return new PisoDeAcrOperacionalValidator();
    }

    @Bean
    JwtDecoder jwtDecoder(
            SegurancaJwtProperties propriedades,
            SegurancaJwksProperties timeoutsDoJwks,
            OAuth2TokenValidator<Jwt> validadorDeAccessToken) {
        NimbusJwtDecoder decodificador = NimbusJwtDecoder.withJwkSetUri(propriedades.jwkSetUri())
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .restOperations(clienteDoJwks(timeoutsDoJwks))
                .build();
        decodificador.setJwtValidator(validadorDeAccessToken);
        return decodificador;
    }

    static RestOperations clienteDoJwks(SegurancaJwksProperties timeoutsDoJwks) {
        SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
        fabrica.setConnectTimeout(timeoutsDoJwks.jwkSetConnectTimeout());
        fabrica.setReadTimeout(timeoutsDoJwks.jwkSetReadTimeout());
        return new RestTemplate(fabrica);
    }

    @Bean
    JwtAuthenticationConverter conversorDeAutenticacaoJwt() {
        JwtAuthenticationConverter conversor = new JwtAuthenticationConverter();
        conversor.setJwtGrantedAuthoritiesConverter(new PapeisClientKeycloakConverter(CLIENT_DA_API));
        return conversor;
    }

    @Bean
    OAuth2TokenValidator<Jwt> validadorDeAccessToken(SegurancaJwtProperties propriedades) {
        return validadorDeAccessToken(propriedades, Clock.systemUTC());
    }

    static OAuth2TokenValidator<Jwt> validadorDeAccessToken(SegurancaJwtProperties propriedades, Clock relogio) {
        JwtTimestampValidator validadorDeTempo = new JwtTimestampValidator(propriedades.clockSkew());
        validadorDeTempo.setClock(relogio);
        validadorDeTempo.setAllowEmptyExpiryClaim(false);

        return new DelegatingOAuth2TokenValidator<>(
                validadorDeTempo,
                new JwtIssuerValidator(propriedades.issuerUri()),
                new AudienciaJwtValidator(propriedades.audiences()),
                new SujeitoJwtValidator(),
                new EmissaoJwtValidator(propriedades.clockSkew(), relogio),
                new AzpJwtValidator(propriedades.authorizedParty()),
                new TipoAccessTokenJwtValidator(),
                new AcrMinimoJwtValidator(propriedades.minimumAcr()));
    }
}
