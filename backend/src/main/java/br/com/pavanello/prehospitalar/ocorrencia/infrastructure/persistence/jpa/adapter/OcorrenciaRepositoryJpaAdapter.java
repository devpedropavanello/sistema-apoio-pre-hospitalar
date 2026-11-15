package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.OcorrenciaJpaMapper;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import jakarta.persistence.EntityManager;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class OcorrenciaRepositoryJpaAdapter
        implements OcorrenciaRepository {

    private static final int NANOSSEGUNDOS_POR_MICROSSEGUNDO = 1_000;

    private final SpringDataOcorrenciaRepository repository;
    private final OcorrenciaJpaMapper mapper;
    private final EntityManager entityManager;

    public OcorrenciaRepositoryJpaAdapter(
            SpringDataOcorrenciaRepository repository,
            OcorrenciaJpaMapper mapper,
            EntityManager entityManager
    ) {
        this.repository = Objects.requireNonNull(
                repository,
                "Repositório Spring Data de ocorrências não pode ser nulo"
        );
        this.mapper = Objects.requireNonNull(
                mapper,
                "Mapper JPA de ocorrências não pode ser nulo"
        );
        this.entityManager = Objects.requireNonNull(
                entityManager,
                "EntityManager de ocorrências não pode ser nulo"
        );
    }

    @Override
    public void save(Ocorrencia ocorrencia) {
        Ocorrencia ocorrenciaValidada = Objects.requireNonNull(
                ocorrencia,
                "Ocorrência não pode ser nula"
        );

        repository.save(
                mapper.toNewEntity(ocorrenciaValidada)
        );
    }

    @Override
    public Optional<Ocorrencia> buscarPorId(OcorrenciaId id) {
        OcorrenciaId idValidado = Objects.requireNonNull(
                id,
                "Identificador da ocorrência não pode ser nulo"
        );

        return repository.findById(idValidado.value())
                .map(mapper::toDomain);
    }

    @Override
    public boolean atualizarAvaliacaoSeRecebida(Ocorrencia ocorrenciaAvaliada) {
        Ocorrencia ocorrenciaValidada = Objects.requireNonNull(
                ocorrenciaAvaliada,
                "Ocorrência avaliada não pode ser nula"
        );
        AvaliacaoOcorrencia avaliacao = ocorrenciaValidada.avaliacao()
                .filter(presente -> ocorrenciaValidada.status() == StatusOcorrencia.AVALIADA)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Somente ocorrência avaliada pode ter a avaliação persistida"
                ));
        if (avaliacao.avaliadaEm().getNano() % NANOSSEGUNDOS_POR_MICROSSEGUNDO != 0) {
            throw new IllegalArgumentException(
                    "Instante da avaliação excede a precisão de microssegundos suportada pela persistência"
            );
        }

        UUID id = ocorrenciaValidada.id().value();
        int linhasAfetadas = repository.atualizarAvaliacaoSeRecebida(
                id,
                avaliacao.observacoes(),
                avaliacao.avaliadaEm(),
                avaliacao.autor().issuer(),
                avaliacao.autor().subject()
        );
        entityManager.detach(entityManager.getReference(OcorrenciaJpaEntity.class, id));

        return switch (linhasAfetadas) {
            case 0 -> false;
            case 1 -> true;
            default -> throw new IllegalStateException(
                    "Atualização condicional da avaliação afetou quantidade inesperada de linhas: " + linhasAfetadas
            );
        };
    }
}
