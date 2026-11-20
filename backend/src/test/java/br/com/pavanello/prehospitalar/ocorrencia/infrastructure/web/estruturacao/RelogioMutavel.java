package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

final class RelogioMutavel extends Clock {

    private volatile Instant instante;

    RelogioMutavel(Instant inicial) {
        this.instante = inicial;
    }

    void avancar(Duration duracao) {
        instante = instante.plus(duracao);
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return instante;
    }
}
