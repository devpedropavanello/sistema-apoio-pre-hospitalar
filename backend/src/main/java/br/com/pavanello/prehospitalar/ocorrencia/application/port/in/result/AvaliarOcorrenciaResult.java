package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.time.Instant;
import java.util.Objects;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

public record AvaliarOcorrenciaResult(
        OcorrenciaId id,
        StatusOcorrencia status,
        Instant avaliadaEm) {

    public static AvaliarOcorrenciaResult from(Ocorrencia ocorrencia) {
        Objects.requireNonNull(ocorrencia, "Ocorrência não pode ser nula");
        AvaliacaoOcorrencia avaliacao = ocorrencia.avaliacao()
                .filter(presente -> ocorrencia.status() == StatusOcorrencia.AVALIADA)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Resultado de avaliação exige ocorrência avaliada"));

        return new AvaliarOcorrenciaResult(
                ocorrencia.id(),
                ocorrencia.status(),
                avaliacao.avaliadaEm());
    }
}
