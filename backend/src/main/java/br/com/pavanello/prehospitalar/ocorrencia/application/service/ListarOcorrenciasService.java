package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.util.Objects;

import org.springframework.transaction.annotation.Transactional;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ListarOcorrenciasUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaConsultaRepository;

public class ListarOcorrenciasService implements ListarOcorrenciasUseCase {

    private final OcorrenciaConsultaRepository consultaRepository;

    public ListarOcorrenciasService(OcorrenciaConsultaRepository consultaRepository) {
        this.consultaRepository = Objects.requireNonNull(
                consultaRepository,
                "Repositório de consulta de ocorrências não pode ser nulo");
    }

    @Override
    @Transactional(readOnly = true)
    public PaginaOcorrenciasResult listar(PaginacaoOcorrencias paginacao) {
        Objects.requireNonNull(paginacao, "Paginação da consulta de ocorrências não pode ser nula");

        return consultaRepository.listar(paginacao);
    }
}
