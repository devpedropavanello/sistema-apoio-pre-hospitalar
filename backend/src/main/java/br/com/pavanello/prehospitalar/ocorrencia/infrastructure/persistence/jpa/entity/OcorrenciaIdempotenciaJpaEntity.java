package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "ocorrencia_idempotencias")
public class OcorrenciaIdempotenciaJpaEntity {

    @Id
    @Column(
            name = "chave",
            nullable = false,
            updatable = false
    )
    private UUID chave;

    @Column(
            name = "versao_hash",
            nullable = false,
            updatable = false
    )
    private int versaoHash;

    @Column(
            name = "hash_comando",
            nullable = false,
            updatable = false,
            length = 64
    )
    private String hashComando;

    @Column(
            name = "ocorrencia_id",
            nullable = false,
            updatable = false
    )
    private UUID ocorrenciaId;

    protected OcorrenciaIdempotenciaJpaEntity() {
    }
}
