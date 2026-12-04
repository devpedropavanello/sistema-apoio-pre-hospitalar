package br.com.pavanello.prehospitalar.ocorrencia.application.port.out;

import java.time.Instant;
import java.util.Objects;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;

public record RegistroIdempotente(HashComando hash, OcorrenciaId ocorrenciaId, Instant registradaEm) {

    public RegistroIdempotente {
        Objects.requireNonNull(hash, "Hash do comando não pode ser nulo");
        Objects.requireNonNull(ocorrenciaId, "Identificador da ocorrência não pode ser nulo");
        Objects.requireNonNull(registradaEm, "Instante de registro não pode ser nulo");
    }
}
