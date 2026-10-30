package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SegurancaJwtProperties.class)
public class SegurancaJwtConfiguration {

    @Bean
    JwtDecoder jwtDecoder(SegurancaJwtProperties propriedades) {
        NimbusJwtDecoder decodificador = NimbusJwtDecoder.withJwkSetUri(propriedades.jwkSetUri())
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decodificador.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(propriedades.issuerUri()),
                new AudienciaJwtValidator(propriedades.audiences())));
        return decodificador;
    }
}
