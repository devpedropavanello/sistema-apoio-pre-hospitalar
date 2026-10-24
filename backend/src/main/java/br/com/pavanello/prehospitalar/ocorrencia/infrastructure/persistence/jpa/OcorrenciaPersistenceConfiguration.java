package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaRepositoryJpaAdapter;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.OcorrenciaJpaMapper;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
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
            OcorrenciaJpaMapper mapper
    ) {
        return new OcorrenciaRepositoryJpaAdapter(
                repository,
                mapper
        );
    }
}
