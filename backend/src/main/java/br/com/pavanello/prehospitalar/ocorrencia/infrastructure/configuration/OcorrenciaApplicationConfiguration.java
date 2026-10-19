package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class OcorrenciaApplicationConfiguration {

    @Bean
    Clock ocorrenciaClock() {
        return Clock.systemUTC();
    }
}
