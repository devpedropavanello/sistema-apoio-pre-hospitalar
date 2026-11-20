package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.time.Duration;
import java.util.Optional;

final class TranscricaoNaoAdmitidaException extends RuntimeException {

    enum Motivo {
        CONCORRENCIA_EXCEDIDA,
        QUOTA_POR_MINUTO_EXCEDIDA,
        QUOTA_DIARIA_EXCEDIDA
    }

    private final Motivo motivo;
    private final Duration retryAfter;

    TranscricaoNaoAdmitidaException(Motivo motivo, Duration retryAfter) {
        super("Transcrição não admitida: " + motivo, null, false, false);
        this.motivo = motivo;
        this.retryAfter = retryAfter;
    }

    Motivo motivo() {
        return motivo;
    }

    Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }
}
