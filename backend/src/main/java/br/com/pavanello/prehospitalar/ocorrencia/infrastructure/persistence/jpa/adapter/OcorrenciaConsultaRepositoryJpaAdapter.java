package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaConsultaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.OcorrenciaJpaMapper;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.OcorrenciaResumoProjecao;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.Objects;
import java.util.Optional;

public final class OcorrenciaConsultaRepositoryJpaAdapter
        implements OcorrenciaConsultaRepository {

    private static final Sort ORDENACAO = Sort.by(
            Sort.Order.desc("registradaEm"),
            Sort.Order.desc("id")
    );

    private final SpringDataOcorrenciaRepository repository;
    private final OcorrenciaJpaMapper mapper;

    public OcorrenciaConsultaRepositoryJpaAdapter(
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
    public Optional<OcorrenciaDetalheResult> buscarPorId(OcorrenciaId id) {
        OcorrenciaId idValidado = Objects.requireNonNull(
                id,
                "Identificador da ocorrência não pode ser nulo"
        );

        return repository.findById(idValidado.value())
                .map(mapper::toDetalhe);
    }

    /**
     * A ordenação é fixa e determinística: o desempate por identificador evita que ocorrências com o mesmo
     * instante troquem de página entre consultas. O limite e o deslocamento são aplicados pelo banco.
     */
    @Override
    public PaginaOcorrenciasResult listar(PaginacaoOcorrencias paginacao) {
        PaginacaoOcorrencias paginacaoValidada = Objects.requireNonNull(
                paginacao,
                "Paginação da consulta de ocorrências não pode ser nula"
        );

        Page<OcorrenciaResumoProjecao> pagina = repository.findAllBy(
                PageRequest.of(paginacaoValidada.page(), paginacaoValidada.size(), ORDENACAO)
        );

        return new PaginaOcorrenciasResult(
                pagina.getContent().stream().map(mapper::toResumo).toList(),
                paginacaoValidada.page(),
                paginacaoValidada.size(),
                pagina.getTotalElements()
        );
    }
}
