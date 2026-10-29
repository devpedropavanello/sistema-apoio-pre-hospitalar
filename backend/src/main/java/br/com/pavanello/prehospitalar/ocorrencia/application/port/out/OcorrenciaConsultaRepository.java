package br.com.pavanello.prehospitalar.ocorrencia.application.port.out;

import java.util.Optional;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;

public interface OcorrenciaConsultaRepository {

    Optional<OcorrenciaDetalheResult> buscarPorId(OcorrenciaId id);

    PaginaOcorrenciasResult listar(PaginacaoOcorrencias paginacao);
}
