package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

import java.time.Instant;
import java.util.UUID;

public record OcorrenciaResumoProjecao(
        UUID id,
        StatusOcorrencia status,
        Instant registradaEm
) {
}
