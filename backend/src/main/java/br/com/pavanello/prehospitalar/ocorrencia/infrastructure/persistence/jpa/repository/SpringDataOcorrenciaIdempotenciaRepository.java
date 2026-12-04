package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository;

import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaIdempotenciaJpaEntity;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

public interface SpringDataOcorrenciaIdempotenciaRepository
        extends Repository<OcorrenciaIdempotenciaJpaEntity, UUID> {

    @Transactional(propagation = Propagation.MANDATORY)
    @Query(
            value = """
                    SELECT set_config(
                               'lock_timeout',
                               CASE WHEN CAST(s.setting AS bigint) BETWEEN 1 AND :limiteMilissegundos
                                    THEN s.setting
                                    ELSE CAST(:limiteMilissegundos AS text)
                               END,
                               true)
                      FROM pg_settings s
                     WHERE s.name = 'lock_timeout'
                    """,
            nativeQuery = true
    )
    String limitarEsperaPorLockNaTransacao(@Param("limiteMilissegundos") long limiteMilissegundos);

    @Modifying(flushAutomatically = false, clearAutomatically = false)
    @Transactional(propagation = Propagation.MANDATORY)
    @Query(
            value = """
                    INSERT INTO ocorrencia_idempotencias (chave, versao_hash, hash_comando, ocorrencia_id)
                    VALUES (:chave, :versaoHash, :hashComando, :ocorrenciaId)
                    ON CONFLICT (chave) DO NOTHING
                    """,
            nativeQuery = true
    )
    int reservar(
            @Param("chave") UUID chave,
            @Param("versaoHash") int versaoHash,
            @Param("hashComando") String hashComando,
            @Param("ocorrenciaId") UUID ocorrenciaId
    );

    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
            SELECT new br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.RegistroIdempotenciaProjecao(
                       i.versaoHash, i.hashComando, o.id, o.registradaEm)
              FROM OcorrenciaIdempotenciaJpaEntity i
              JOIN OcorrenciaJpaEntity o ON o.id = i.ocorrenciaId
             WHERE i.chave = :chave
            """)
    Optional<RegistroIdempotenciaProjecao> buscarRegistro(@Param("chave") UUID chave);
}
