package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GeminiEstruturacaoProperties.class)
public class GeminiEstruturacaoConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = GeminiEstruturacaoProperties.PREFIXO, name = "enabled", havingValue = "true")
    GeminiEstruturacaoAdapter servicoEstruturacaoRelatoGemini(GeminiEstruturacaoProperties propriedades) {
        return new GeminiEstruturacaoAdapter(propriedades);
    }
}
