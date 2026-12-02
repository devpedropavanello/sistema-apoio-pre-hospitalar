package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository;

import java.time.Instant;
import java.util.UUID;

public record RegistroIdempotenciaProjecao(
        int versaoHash,
        String hashComando,
        UUID ocorrenciaId,
        Instant registradaEm
) {
}
