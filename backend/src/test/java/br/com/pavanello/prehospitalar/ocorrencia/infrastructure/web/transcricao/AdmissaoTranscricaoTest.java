package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao.TranscricaoNaoAdmitidaException.Motivo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdmissaoTranscricaoTest {

    private static final Instant INICIO = Instant.parse("2026-11-01T12:00:00Z");
    private static final Duration UM_MINUTO = Duration.ofMinutes(1);
    private static final Duration UM_DIA = Duration.ofDays(1);

    private RelogioMutavel relogio;

    @BeforeEach
    void iniciarRelogio() {
        relogio = new RelogioMutavel(INICIO);
    }

    private AdmissaoTranscricao admissao(int simultaneas, int porMinuto, int porDia) {
        return new AdmissaoTranscricao(new TranscricaoHttpProperties(true, simultaneas, porMinuto, porDia, Duration.ofSeconds(5)), relogio);
    }

    private static TranscricaoNaoAdmitidaException rejeicaoDe(AdmissaoTranscricao admissao) {
        return assertThrows(TranscricaoNaoAdmitidaException.class, admissao::admitir);
    }

    @Test
    void rejeitaATerceiraAdmissaoSimultaneaSemEnfileirarENaoInformaRetryAfter() {
        AdmissaoTranscricao admissao = admissao(2, 600, 10_000);

        try (var primeira = admissao.admitir(); var segunda = admissao.admitir()) {
            TranscricaoNaoAdmitidaException falha = rejeicaoDe(admissao);

            assertEquals(Motivo.CONCORRENCIA_EXCEDIDA, falha.motivo());
            assertTrue(falha.retryAfter().isEmpty());
        }
    }

    @Test
    void liberaAVagaAoFecharEFecharDuasVezesNaoLiberaDuasVezes() {
        AdmissaoTranscricao admissao = admissao(1, 600, 10_000);

        var vaga = admissao.admitir();
        vaga.close();
        vaga.close();

        try (var primeira = admissao.admitir()) {
            assertEquals(Motivo.CONCORRENCIA_EXCEDIDA, rejeicaoDe(admissao).motivo());
        }
    }

    @Test
    void liberaAVagaQuandoOTrechoProtegidoLancaExcecao() {
        AdmissaoTranscricao admissao = admissao(1, 600, 10_000);

        assertThrows(IllegalStateException.class, () -> {
            try (var vaga = admissao.admitir()) {
                throw new IllegalStateException("falha externa sintética");
            }
        });

        admissao.admitir().close();
    }

    @Test
    void permiteSeisPorMinutoERejeitaASetimaComRetryAfterCalculado() {
        AdmissaoTranscricao admissao = admissao(2, 6, 100);

        for (int i = 0; i < 6; i++) {
            admissao.admitir().close();
        }
        TranscricaoNaoAdmitidaException falha = rejeicaoDe(admissao);

        assertEquals(Motivo.QUOTA_POR_MINUTO_EXCEDIDA, falha.motivo());
        assertEquals(UM_MINUTO, falha.retryAfter().orElseThrow());
    }

    @Test
    void retryAfterDiminuiComOTempoEArredondaParaCima() {
        AdmissaoTranscricao admissao = admissao(2, 1, 100);
        admissao.admitir().close();

        relogio.avancar(Duration.ofSeconds(30));
        assertEquals(Duration.ofSeconds(30), rejeicaoDe(admissao).retryAfter().orElseThrow());

        relogio.avancar(Duration.ofMillis(500));
        assertEquals(Duration.ofSeconds(30), rejeicaoDe(admissao).retryAfter().orElseThrow());
    }

    @Test
    void readmiteQuandoAJanelaDeUmMinutoExpira() {
        AdmissaoTranscricao admissao = admissao(2, 6, 100);
        for (int i = 0; i < 6; i++) {
            admissao.admitir().close();
        }

        relogio.avancar(UM_MINUTO.minusMillis(1));
        assertEquals(Motivo.QUOTA_POR_MINUTO_EXCEDIDA, rejeicaoDe(admissao).motivo());

        relogio.avancar(Duration.ofMillis(1));
        admissao.admitir().close();
    }

    @Test
    void respeitaAQuotaDiariaERetomaDepoisDe24Horas() {
        AdmissaoTranscricao admissao = admissao(2, 6, 100);

        for (int i = 0; i < 100; i++) {
            admissao.admitir().close();
            if ((i + 1) % 6 == 0) {
                relogio.avancar(Duration.ofSeconds(61));
            }
        }
        TranscricaoNaoAdmitidaException falha = rejeicaoDe(admissao);

        assertEquals(Motivo.QUOTA_DIARIA_EXCEDIDA, falha.motivo());
        assertEquals(Duration.between(relogio.instant(), INICIO.plus(UM_DIA)), falha.retryAfter().orElseThrow());

        relogio.avancar(falha.retryAfter().orElseThrow());
        admissao.admitir().close();
    }

    @Test
    void usaOMaiorRetryAfterQuandoAsDuasQuotasEstaoEsgotadas() {
        AdmissaoTranscricao admissao = admissao(2, 1, 1);
        admissao.admitir().close();
        relogio.avancar(Duration.ofSeconds(10));

        TranscricaoNaoAdmitidaException falha = rejeicaoDe(admissao);

        assertEquals(Motivo.QUOTA_DIARIA_EXCEDIDA, falha.motivo());
        assertEquals(UM_DIA.minusSeconds(10), falha.retryAfter().orElseThrow());
    }

    @Test
    void rejeicaoPorConcorrenciaNaoConsomeQuota() {
        AdmissaoTranscricao admissao = admissao(1, 2, 100);

        try (var primeira = admissao.admitir()) {
            for (int i = 0; i < 5; i++) {
                assertEquals(Motivo.CONCORRENCIA_EXCEDIDA, rejeicaoDe(admissao).motivo());
            }
        }

        admissao.admitir().close();
        assertEquals(Motivo.QUOTA_POR_MINUTO_EXCEDIDA, rejeicaoDe(admissao).motivo());
    }

    @Test
    void rejeicaoPorQuotaNaoRetemAVagaSimultanea() {
        AdmissaoTranscricao admissao = admissao(1, 1, 100);
        admissao.admitir().close();

        assertEquals(Motivo.QUOTA_POR_MINUTO_EXCEDIDA, rejeicaoDe(admissao).motivo());
        assertEquals(Motivo.QUOTA_POR_MINUTO_EXCEDIDA, rejeicaoDe(admissao).motivo());

        relogio.avancar(UM_MINUTO);
        try (var vaga = admissao.admitir()) {
            assertEquals(Motivo.CONCORRENCIA_EXCEDIDA, rejeicaoDe(admissao).motivo());
        }
    }

    @Test
    void sobConcorrenciaAdmiteExatamenteOLimiteDeSimultaneas() throws Exception {
        AdmissaoTranscricao admissao = admissao(2, 600, 10_000);
        int tentativas = 50;
        CountDownLatch largada = new CountDownLatch(1);
        CountDownLatch liberar = new CountDownLatch(1);
        CountDownLatch resolvidas = new CountDownLatch(tentativas);
        AtomicInteger admitidas = new AtomicInteger();
        AtomicInteger rejeitadas = new AtomicInteger();

        try (var executor = Executors.newFixedThreadPool(tentativas)) {
            for (int i = 0; i < tentativas; i++) {
                executor.submit(() -> {
                    largada.await();
                    try (var vaga = admissao.admitir()) {
                        admitidas.incrementAndGet();
                        resolvidas.countDown();
                        liberar.await();
                    } catch (TranscricaoNaoAdmitidaException falha) {
                        rejeitadas.incrementAndGet();
                        resolvidas.countDown();
                    }
                    return null;
                });
            }
            largada.countDown();

            assertTrue(resolvidas.await(10, TimeUnit.SECONDS));
            assertEquals(2, admitidas.get());
            assertEquals(48, rejeitadas.get());
            liberar.countDown();
        }

        admissao.admitir().close();
    }

    @Test
    void sobConcorrenciaAQuotaPorMinutoAdmiteExatamenteOLimite() throws Exception {
        AdmissaoTranscricao admissao = admissao(10, 6, 10_000);
        int tentativas = 40;
        CountDownLatch largada = new CountDownLatch(1);
        AtomicInteger admitidas = new AtomicInteger();
        AtomicInteger rejeitadas = new AtomicInteger();

        try (var executor = Executors.newFixedThreadPool(tentativas)) {
            for (int i = 0; i < tentativas; i++) {
                executor.submit(() -> {
                    largada.await();
                    try {
                        admissao.admitir().close();
                        admitidas.incrementAndGet();
                    } catch (TranscricaoNaoAdmitidaException falha) {
                        rejeitadas.incrementAndGet();
                    }
                    return null;
                });
            }
            largada.countDown();
        }

        assertEquals(6, admitidas.get());
        assertEquals(34, rejeitadas.get());
    }

    @Test
    void mantemEstruturasEmMemoriaLimitadasAosTetosConfigurados() throws Exception {
        AdmissaoTranscricao admissao = admissao(2, 6, 100);
        int maiorJanelaDoMinuto = 0;
        int maiorJanelaDoDia = 0;

        for (int i = 0; i < 5_000; i++) {
            try {
                admissao.admitir().close();
            } catch (TranscricaoNaoAdmitidaException falha) {
                assertTrue(falha.retryAfter().isPresent());
            }
            relogio.avancar(Duration.ofSeconds(11));
            maiorJanelaDoMinuto = Math.max(maiorJanelaDoMinuto, tamanhoDe(admissao, "janelaDoMinuto"));
            maiorJanelaDoDia = Math.max(maiorJanelaDoDia, tamanhoDe(admissao, "janelaDoDia"));
        }

        assertTrue(maiorJanelaDoMinuto <= 6, "janela do minuto: " + maiorJanelaDoMinuto);
        assertTrue(maiorJanelaDoDia <= 100, "janela do dia: " + maiorJanelaDoDia);
        assertTrue(maiorJanelaDoDia > 0);
    }

    private static int tamanhoDe(AdmissaoTranscricao admissao, String campo) throws Exception {
        Field janela = AdmissaoTranscricao.class.getDeclaredField(campo);
        janela.setAccessible(true);
        return ((Collection<?>) janela.get(admissao)).size();
    }
}
