package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import java.time.Duration;
import java.util.Optional;

final class EstruturacaoRelatoNaoAdmitidaException extends RuntimeException {

    enum Motivo {
        CONCORRENCIA_EXCEDIDA,
        QUOTA_POR_MINUTO_EXCEDIDA,
        QUOTA_DIARIA_EXCEDIDA
    }

    private final Motivo motivo;
    private final Duration retryAfter;

    EstruturacaoRelatoNaoAdmitidaException(Motivo motivo, Duration retryAfter) {
        super("Estruturação de relato não admitida: " + motivo, null, false, false);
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
