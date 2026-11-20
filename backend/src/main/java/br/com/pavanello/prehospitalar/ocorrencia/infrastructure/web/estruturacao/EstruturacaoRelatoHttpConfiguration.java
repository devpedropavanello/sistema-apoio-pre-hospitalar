package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EstruturacaoRelatoHttpProperties.class)
public class EstruturacaoRelatoHttpConfiguration {

    @Bean
    AdmissaoEstruturacaoRelato admissaoEstruturacaoRelato(EstruturacaoRelatoHttpProperties propriedades, Clock clock) {
        return new AdmissaoEstruturacaoRelato(propriedades, clock);
    }
}
