package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository;

import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface SpringDataOcorrenciaRepository
        extends JpaRepository<OcorrenciaJpaEntity, UUID> {
}
