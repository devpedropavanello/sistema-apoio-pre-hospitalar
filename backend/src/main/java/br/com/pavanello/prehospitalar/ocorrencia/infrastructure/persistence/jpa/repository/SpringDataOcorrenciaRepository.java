package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository;

import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

public interface SpringDataOcorrenciaRepository
        extends JpaRepository<OcorrenciaJpaEntity, UUID> {

    Page<OcorrenciaResumoProjecao> findAllBy(Pageable pageable);

    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(
            value = """
                    UPDATE ocorrencias
                       SET status = 'AVALIADA',
                           avaliacao_observacoes = :observacoes,
                           avaliada_em = :avaliadaEm,
                           avaliador_issuer = :issuer,
                           avaliador_subject = :subject,
                           avaliador_papel = 'REGULADOR'
                     WHERE id = :id
                       AND status = 'RECEBIDA'
                    """,
            nativeQuery = true
    )
    int atualizarAvaliacaoSeRecebida(
            @Param("id") UUID id,
            @Param("observacoes") String observacoes,
            @Param("avaliadaEm") Instant avaliadaEm,
            @Param("issuer") String issuer,
            @Param("subject") String subject
    );
}
