package br.com.pavanello.prehospitalar.ocorrencia.application.port.out;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;

import java.util.Optional;

public interface OcorrenciaRepository {

    void save(Ocorrencia ocorrencia);

    Optional<Ocorrencia> buscarPorId(OcorrenciaId id);

    boolean atualizarAvaliacaoSeRecebida(Ocorrencia ocorrenciaAvaliada);
}
