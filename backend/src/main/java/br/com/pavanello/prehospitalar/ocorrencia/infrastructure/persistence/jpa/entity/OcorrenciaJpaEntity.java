package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemCoordenadas;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemEndereco;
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
            updatable = false,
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

    @Column(name = "avaliacao_observacoes", updatable = false, columnDefinition = "TEXT")
    private String avaliacaoObservacoes;

    @Column(name = "avaliada_em", updatable = false, secondPrecision = 6)
    private Instant avaliadaEm;

    @Column(name = "avaliador_issuer", updatable = false, columnDefinition = "TEXT")
    private String avaliadorIssuer;

    @Column(name = "avaliador_subject", updatable = false, columnDefinition = "TEXT")
    private String avaliadorSubject;

    @Column(name = "avaliador_papel", updatable = false, columnDefinition = "TEXT")
    private String avaliadorPapel;

    @Column(name = "precisao_metros", updatable = false)
    private Double precisaoMetros;

    @Enumerated(EnumType.STRING)
    @Column(name = "origem_coordenadas", updatable = false, length = 16)
    private OrigemCoordenadas origemCoordenadas;

    @Enumerated(EnumType.STRING)
    @Column(name = "origem_endereco", updatable = false, length = 24)
    private OrigemEndereco origemEndereco;

    @Column(name = "endereco_confirmado", updatable = false)
    private Boolean enderecoConfirmado;

    @Column(name = "dispositivo_no_local", updatable = false)
    private Boolean dispositivoNoLocal;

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

    public OcorrenciaJpaEntity(
            UUID id,
            String descricao,
            String telefoneContato,
            Double latitude,
            Double longitude,
            String enderecoInformado,
            StatusOcorrencia status,
            Instant registradaEm,
            String avaliacaoObservacoes,
            Instant avaliadaEm,
            String avaliadorIssuer,
            String avaliadorSubject,
            String avaliadorPapel
    ) {
        this(id, descricao, telefoneContato, latitude, longitude, enderecoInformado, status, registradaEm);
        this.avaliacaoObservacoes = avaliacaoObservacoes;
        this.avaliadaEm = avaliadaEm;
        this.avaliadorIssuer = avaliadorIssuer;
        this.avaliadorSubject = avaliadorSubject;
        this.avaliadorPapel = avaliadorPapel;
    }

    public OcorrenciaJpaEntity(
            UUID id,
            String descricao,
            String telefoneContato,
            Double latitude,
            Double longitude,
            String enderecoInformado,
            StatusOcorrencia status,
            Instant registradaEm,
            String avaliacaoObservacoes,
            Instant avaliadaEm,
            String avaliadorIssuer,
            String avaliadorSubject,
            String avaliadorPapel,
            Double precisaoMetros,
            OrigemCoordenadas origemCoordenadas,
            OrigemEndereco origemEndereco,
            Boolean enderecoConfirmado,
            Boolean dispositivoNoLocal
    ) {
        this(id, descricao, telefoneContato, latitude, longitude, enderecoInformado, status, registradaEm,
                avaliacaoObservacoes, avaliadaEm, avaliadorIssuer, avaliadorSubject, avaliadorPapel);
        this.precisaoMetros = precisaoMetros;
        this.origemCoordenadas = origemCoordenadas;
        this.origemEndereco = origemEndereco;
        this.enderecoConfirmado = enderecoConfirmado;
        this.dispositivoNoLocal = dispositivoNoLocal;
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

    public String getAvaliacaoObservacoes() {
        return avaliacaoObservacoes;
    }

    public Instant getAvaliadaEm() {
        return avaliadaEm;
    }

    public String getAvaliadorIssuer() {
        return avaliadorIssuer;
    }

    public String getAvaliadorSubject() {
        return avaliadorSubject;
    }

    public String getAvaliadorPapel() {
        return avaliadorPapel;
    }

    public Double getPrecisaoMetros() {
        return precisaoMetros;
    }

    public OrigemCoordenadas getOrigemCoordenadas() {
        return origemCoordenadas;
    }

    public OrigemEndereco getOrigemEndereco() {
        return origemEndereco;
    }

    public Boolean getEnderecoConfirmado() {
        return enderecoConfirmado;
    }

    public Boolean getDispositivoNoLocal() {
        return dispositivoNoLocal;
    }
}
