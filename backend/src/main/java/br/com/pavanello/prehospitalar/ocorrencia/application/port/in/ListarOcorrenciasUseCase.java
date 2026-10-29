package br.com.pavanello.prehospitalar.ocorrencia.application.port.in;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;

public interface ListarOcorrenciasUseCase {

    PaginaOcorrenciasResult listar(PaginacaoOcorrencias paginacao);
}
