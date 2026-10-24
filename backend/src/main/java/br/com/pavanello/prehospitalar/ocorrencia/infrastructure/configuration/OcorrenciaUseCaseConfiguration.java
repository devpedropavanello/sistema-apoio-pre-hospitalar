package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.RegistrarOcorrenciaService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class OcorrenciaUseCaseConfiguration {

    @Bean
    RegistrarOcorrenciaUseCase registrarOcorrenciaUseCase(
            OcorrenciaRepository repository,
            Clock clock
    ) {
        return new RegistrarOcorrenciaService(
                repository,
                clock
        );
    }
}
