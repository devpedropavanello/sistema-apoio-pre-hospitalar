package br.com.pavanello.prehospitalar.ocorrencia.application.port.out;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;

public interface OcorrenciaRepository {

    void save(Ocorrencia ocorrencia);
}
