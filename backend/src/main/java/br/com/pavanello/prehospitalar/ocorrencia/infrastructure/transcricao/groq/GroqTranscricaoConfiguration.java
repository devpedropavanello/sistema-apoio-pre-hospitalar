package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GroqTranscricaoProperties.class)
public class GroqTranscricaoConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = "app.transcricao.groq", name = "enabled", havingValue = "true")
    GroqTranscricaoAdapter servicoTranscricaoGroq(GroqTranscricaoProperties propriedades) {
        return new GroqTranscricaoAdapter(propriedades);
    }
}
