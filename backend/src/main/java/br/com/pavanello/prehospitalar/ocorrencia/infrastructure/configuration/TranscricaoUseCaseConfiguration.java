package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.TranscreverAudioUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoTranscricao;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.TranscreverAudioService;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao.TranscricaoHttpProperties;

@Configuration(proxyBeanMethods = false)
public class TranscricaoUseCaseConfiguration {

    @Bean
    @ConditionalOnProperty(prefix = TranscricaoHttpProperties.PREFIXO, name = "enabled", havingValue = "true")
    TranscreverAudioUseCase transcreverAudioUseCase(ObjectProvider<ServicoTranscricao> servicoTranscricao) {
        ServicoTranscricao servico = servicoTranscricao.getIfAvailable();
        if (servico == null) {
            throw new IllegalStateException(
                    "A propriedade " + TranscricaoHttpProperties.PREFIXO + ".enabled=true exige um provedor de "
                            + "transcrição configurado (app.transcricao.groq.enabled=true)");
        }
        return new TranscreverAudioService(servico);
    }
}
