package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ocorrencias")
public class OcorrenciaJpaEntity implements Persistable<UUID> {

    @Id
    @Column(
            name = "id",
            nullable = false,
            updatable = false
    )
    private UUID id;

    @Column(
            name = "descricao",
            nullable = false,
            columnDefinition = "TEXT"
    )
    private String descricao;

    @Column(
            name = "telefone_contato",
            nullable = false,
            length = 16
    )
    private String telefoneContato;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @Column(
            name = "endereco_informado",
            columnDefinition = "TEXT"
    )
    private String enderecoInformado;

    @Enumerated(EnumType.STRING)
    @Column(
            name = "status",
            nullable = false,
            length = 20
    )
    private StatusOcorrencia status;

    @Column(
            name = "registrada_em",
            nullable = false,
            updatable = false,
            secondPrecision = 6
    )
    private Instant registradaEm;

    @Transient
    private boolean novo = true;

    protected OcorrenciaJpaEntity() {
    }

    public OcorrenciaJpaEntity(
            UUID id,
            String descricao,
            String telefoneContato,
            Double latitude,
            Double longitude,
            String enderecoInformado,
            StatusOcorrencia status,
            Instant registradaEm
    ) {
        this.id = id;
        this.descricao = descricao;
        this.telefoneContato = telefoneContato;
        this.latitude = latitude;
        this.longitude = longitude;
        this.enderecoInformado = enderecoInformado;
        this.status = status;
        this.registradaEm = registradaEm;
    }

    @PostPersist
    @PostLoad
    private void marcarComoPersistida() {
        novo = false;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return novo;
    }

    public String getDescricao() {
        return descricao;
    }

    public String getTelefoneContato() {
        return telefoneContato;
    }

    public Double getLatitude() {
        return latitude;
    }

    public Double getLongitude() {
        return longitude;
    }

    public String getEnderecoInformado() {
        return enderecoInformado;
    }

    public StatusOcorrencia getStatus() {
        return status;
    }

    public Instant getRegistradaEm() {
        return registradaEm;
    }
}
