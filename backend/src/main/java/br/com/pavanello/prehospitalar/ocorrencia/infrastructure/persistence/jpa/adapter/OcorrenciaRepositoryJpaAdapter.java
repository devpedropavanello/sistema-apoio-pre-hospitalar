package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.OcorrenciaJpaMapper;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;

import java.util.Objects;
import java.util.Optional;

public final class OcorrenciaRepositoryJpaAdapter
        implements OcorrenciaRepository {

    private final SpringDataOcorrenciaRepository repository;
    private final OcorrenciaJpaMapper mapper;

    public OcorrenciaRepositoryJpaAdapter(
            SpringDataOcorrenciaRepository repository,
            OcorrenciaJpaMapper mapper
    ) {
        this.repository = Objects.requireNonNull(
                repository,
                "Repositório Spring Data de ocorrências não pode ser nulo"
        );
        this.mapper = Objects.requireNonNull(
                mapper,
                "Mapper JPA de ocorrências não pode ser nulo"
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
}
