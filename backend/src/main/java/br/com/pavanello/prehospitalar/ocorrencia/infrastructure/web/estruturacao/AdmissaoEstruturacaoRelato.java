package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao.EstruturacaoRelatoNaoAdmitidaException.Motivo;

final class AdmissaoEstruturacaoRelato {

    private static final Duration JANELA_DO_MINUTO = Duration.ofMinutes(1);
    private static final Duration JANELA_DO_DIA = Duration.ofDays(1);
    private static final long NANOS_POR_SEGUNDO = 1_000_000_000L;

    static final class Vaga implements AutoCloseable {

        private final Semaphore vagas;
        private final AtomicBoolean liberada = new AtomicBoolean();

        private Vaga(Semaphore vagas) {
            this.vagas = vagas;
        }

        @Override
        public void close() {
            if (liberada.compareAndSet(false, true)) {
                vagas.release();
            }
        }
    }

    private final Semaphore vagas;
    private final Clock relogio;
    private final int maximoPorMinuto;
    private final int maximoPorDia;
    private final Object trava = new Object();
    private final ArrayDeque<Instant> janelaDoMinuto = new ArrayDeque<>();
    private final ArrayDeque<Instant> janelaDoDia = new ArrayDeque<>();

    AdmissaoEstruturacaoRelato(EstruturacaoRelatoHttpProperties propriedades, Clock relogio) {
        this.vagas = new Semaphore(propriedades.maxConcurrent());
        this.maximoPorMinuto = propriedades.maxPerMinute();
        this.maximoPorDia = propriedades.maxPerDay();
        this.relogio = Objects.requireNonNull(relogio, "Relógio não pode ser nulo");
    }

    Vaga admitir() {
        if (!vagas.tryAcquire()) {
            throw new EstruturacaoRelatoNaoAdmitidaException(Motivo.CONCORRENCIA_EXCEDIDA, null);
        }
        boolean admitida = false;
        try {
            registrarNasQuotas();
            admitida = true;
            return new Vaga(vagas);
        } finally {
            if (!admitida) {
                vagas.release();
            }
        }
    }

    private void registrarNasQuotas() {
        synchronized (trava) {
            Instant agora = relogio.instant();
            descartarExpirados(janelaDoMinuto, agora, JANELA_DO_MINUTO);
            descartarExpirados(janelaDoDia, agora, JANELA_DO_DIA);

            Duration esperaDoMinuto = esperaAteLiberar(janelaDoMinuto, maximoPorMinuto, agora, JANELA_DO_MINUTO);
            Duration esperaDoDia = esperaAteLiberar(janelaDoDia, maximoPorDia, agora, JANELA_DO_DIA);
            if (esperaDoMinuto != null || esperaDoDia != null) {
                boolean diaDecide = esperaDoDia != null
                        && (esperaDoMinuto == null || esperaDoDia.compareTo(esperaDoMinuto) >= 0);
                throw new EstruturacaoRelatoNaoAdmitidaException(
                        diaDecide ? Motivo.QUOTA_DIARIA_EXCEDIDA : Motivo.QUOTA_POR_MINUTO_EXCEDIDA,
                        arredondarParaSegundosInteiros(diaDecide ? esperaDoDia : esperaDoMinuto));
            }
            janelaDoMinuto.addLast(agora);
            janelaDoDia.addLast(agora);
        }
    }

    private static void descartarExpirados(ArrayDeque<Instant> janela, Instant agora, Duration duracao) {
        while (!janela.isEmpty() && !janela.peekFirst().plus(duracao).isAfter(agora)) {
            janela.removeFirst();
        }
    }

    private static Duration esperaAteLiberar(
            ArrayDeque<Instant> janela, int maximo, Instant agora, Duration duracao) {
        if (janela.size() < maximo) {
            return null;
        }
        return Duration.between(agora, janela.peekFirst().plus(duracao));
    }

    private static Duration arredondarParaSegundosInteiros(Duration espera) {
        long segundos = (espera.toNanos() + NANOS_POR_SEGUNDO - 1) / NANOS_POR_SEGUNDO;
        return Duration.ofSeconds(Math.max(1, segundos));
    }
}
