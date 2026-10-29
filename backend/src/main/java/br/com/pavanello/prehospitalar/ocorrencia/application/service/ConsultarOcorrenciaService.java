package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.util.Objects;

import org.springframework.transaction.annotation.Transactional;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.OcorrenciaNaoEncontradaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaConsultaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;

public class ConsultarOcorrenciaService implements ConsultarOcorrenciaUseCase {

    private final OcorrenciaConsultaRepository consultaRepository;

    public ConsultarOcorrenciaService(OcorrenciaConsultaRepository consultaRepository) {
        this.consultaRepository = Objects.requireNonNull(
                consultaRepository,
                "Repositório de consulta de ocorrências não pode ser nulo");
    }

    @Override
    @Transactional(readOnly = true)
    public OcorrenciaDetalheResult consultar(OcorrenciaId id) {
        Objects.requireNonNull(id, "Identificador da ocorrência não pode ser nulo");

        return consultaRepository.buscarPorId(id)
                .orElseThrow(() -> new OcorrenciaNaoEncontradaException(id));
    }
}
