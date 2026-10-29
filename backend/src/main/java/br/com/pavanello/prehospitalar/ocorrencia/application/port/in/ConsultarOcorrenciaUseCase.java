package br.com.pavanello.prehospitalar.ocorrencia.application.port.in;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;

public interface ConsultarOcorrenciaUseCase {

    OcorrenciaDetalheResult consultar(OcorrenciaId id);
}
