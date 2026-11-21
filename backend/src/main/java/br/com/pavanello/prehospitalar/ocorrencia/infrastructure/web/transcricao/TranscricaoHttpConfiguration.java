package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.time.Clock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TranscricaoHttpProperties.class)
public class TranscricaoHttpConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = TranscricaoHttpProperties.PREFIXO, name = "enabled", havingValue = "true")
    AdmissaoTranscricao admissaoTranscricao(TranscricaoHttpProperties propriedades, Clock clock) {
        return new AdmissaoTranscricao(propriedades, clock);
    }

    @Bean
    @ConditionalOnProperty(prefix = TranscricaoHttpProperties.PREFIXO, name = "enabled", havingValue = "true")
    ReceptorDeAudio receptorDeAudio(TranscricaoHttpProperties propriedades) {
        return new ReceptorDeAudio(propriedades.uploadTimeout());
    }

    @Bean
    @ConditionalOnProperty(prefix = TranscricaoHttpProperties.PREFIXO, name = "enabled", havingValue = "true")
    WebMvcConfigurer liberacaoDaVagaSemCicloAssincrono(ReceptorDeAudio receptor) {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(receptor);
            }
        };
    }
}
