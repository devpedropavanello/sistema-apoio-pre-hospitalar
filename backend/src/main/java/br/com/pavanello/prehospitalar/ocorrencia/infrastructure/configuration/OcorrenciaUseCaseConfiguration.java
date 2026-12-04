package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.AvaliarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ListarOcorrenciasUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaConsultaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.RegistroIdempotenteRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.AvaliarOcorrenciaService;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.ConsultarOcorrenciaService;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.ListarOcorrenciasService;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.RegistrarOcorrenciaService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class OcorrenciaUseCaseConfiguration {

    @Bean
    RegistrarOcorrenciaUseCase registrarOcorrenciaUseCase(
            OcorrenciaRepository repository,
            RegistroIdempotenteRepository registroIdempotenteRepository,
            Clock clock
    ) {
        return new RegistrarOcorrenciaService(
                repository,
                registroIdempotenteRepository,
                clock
        );
    }

    @Bean
    ConsultarOcorrenciaUseCase consultarOcorrenciaUseCase(
            OcorrenciaConsultaRepository consultaRepository
    ) {
        return new ConsultarOcorrenciaService(consultaRepository);
    }

    @Bean
    ListarOcorrenciasUseCase listarOcorrenciasUseCase(
            OcorrenciaConsultaRepository consultaRepository
    ) {
        return new ListarOcorrenciasService(consultaRepository);
    }

    @Bean
    AvaliarOcorrenciaUseCase avaliarOcorrenciaUseCase(
            OcorrenciaRepository repository,
            Clock clock
    ) {
        return new AvaliarOcorrenciaService(
                repository,
                clock
        );
    }
}
