package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaConsultaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.RegistroIdempotenteRepository;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaConsultaRepositoryJpaAdapter;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaRepositoryJpaAdapter;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.RegistroIdempotenteJpaAdapter;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.OcorrenciaJpaMapper;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaIdempotenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import jakarta.persistence.EntityManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class OcorrenciaPersistenceConfiguration {

    @Bean
    OcorrenciaJpaMapper ocorrenciaJpaMapper() {
        return new OcorrenciaJpaMapper();
    }

    @Bean
    OcorrenciaRepository ocorrenciaRepository(
            SpringDataOcorrenciaRepository repository,
            OcorrenciaJpaMapper mapper,
            EntityManager entityManager
    ) {
        return new OcorrenciaRepositoryJpaAdapter(
                repository,
                mapper,
                entityManager
        );
    }

    @Bean
    RegistroIdempotenteRepository registroIdempotenteRepository(
            SpringDataOcorrenciaIdempotenciaRepository repository
    ) {
        return new RegistroIdempotenteJpaAdapter(repository);
    }

    @Bean
    OcorrenciaConsultaRepository ocorrenciaConsultaRepository(
            SpringDataOcorrenciaRepository repository,
            OcorrenciaJpaMapper mapper
    ) {
        return new OcorrenciaConsultaRepositoryJpaAdapter(
                repository,
                mapper
        );
    }
}
