package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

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

import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao.EstruturacaoRelatoNaoAdmitidaException.Motivo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdmissaoEstruturacaoRelatoTest {

    private static final Instant INICIO = Instant.parse("2026-11-01T12:00:00Z");
    private static final Duration UM_MINUTO = Duration.ofMinutes(1);
    private static final Duration UM_DIA = Duration.ofDays(1);

    private RelogioMutavel relogio;

    @BeforeEach
    void iniciarRelogio() {
        relogio = new RelogioMutavel(INICIO);
    }

    private AdmissaoEstruturacaoRelato admissao(int simultaneas, int porMinuto, int porDia) {
        return new AdmissaoEstruturacaoRelato(
                new EstruturacaoRelatoHttpProperties(simultaneas, porMinuto, porDia), relogio);
    }

    private static EstruturacaoRelatoNaoAdmitidaException rejeicaoDe(AdmissaoEstruturacaoRelato admissao) {
        return assertThrows(EstruturacaoRelatoNaoAdmitidaException.class, admissao::admitir);
    }

    @Test
    void rejeitaASegundaAdmissaoSimultaneaDoLimiteInicialSemEnfileirarENaoInformaRetryAfter() {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 3, 20);

        try (var primeira = admissao.admitir()) {
            EstruturacaoRelatoNaoAdmitidaException falha = rejeicaoDe(admissao);

            assertEquals(Motivo.CONCORRENCIA_EXCEDIDA, falha.motivo());
            assertTrue(falha.retryAfter().isEmpty());
        }
    }

    @Test
    void liberaAVagaAoFecharEFecharDuasVezesNaoLiberaDuasVezes() {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 20, 1000);

        var vaga = admissao.admitir();
        vaga.close();
        vaga.close();

        try (var primeira = admissao.admitir()) {
            assertEquals(Motivo.CONCORRENCIA_EXCEDIDA, rejeicaoDe(admissao).motivo());
        }
    }

    @Test
    void liberaAVagaQuandoOTrechoProtegidoLancaExcecaoEContabilizaATentativaAdmitida() {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 2, 20);

        assertThrows(IllegalStateException.class, () -> {
            try (var vaga = admissao.admitir()) {
                throw new IllegalStateException("falha externa sintética");
            }
        });

        admissao.admitir().close();
        assertEquals(Motivo.QUOTA_POR_MINUTO_EXCEDIDA, rejeicaoDe(admissao).motivo());
    }

    @Test
    void permiteTresPorMinutoERejeitaAQuartaComRetryAfterCalculado() {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 3, 20);

        for (int i = 0; i < 3; i++) {
            admissao.admitir().close();
        }
        EstruturacaoRelatoNaoAdmitidaException falha = rejeicaoDe(admissao);

        assertEquals(Motivo.QUOTA_POR_MINUTO_EXCEDIDA, falha.motivo());
        assertEquals(UM_MINUTO, falha.retryAfter().orElseThrow());
    }

    @Test
    void retryAfterDiminuiComOTempoEArredondaParaCima() {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 1, 20);
        admissao.admitir().close();

        relogio.avancar(Duration.ofSeconds(30));
        assertEquals(Duration.ofSeconds(30), rejeicaoDe(admissao).retryAfter().orElseThrow());

        relogio.avancar(Duration.ofMillis(500));
        assertEquals(Duration.ofSeconds(30), rejeicaoDe(admissao).retryAfter().orElseThrow());
    }

    @Test
    void readmiteExatamenteQuandoAJanelaDeUmMinutoExpira() {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 3, 20);
        for (int i = 0; i < 3; i++) {
            admissao.admitir().close();
        }

        relogio.avancar(UM_MINUTO.minusMillis(1));
        assertEquals(Motivo.QUOTA_POR_MINUTO_EXCEDIDA, rejeicaoDe(admissao).motivo());

        relogio.avancar(Duration.ofMillis(1));
        admissao.admitir().close();
    }

    @Test
    void respeitaAQuotaDeVinteEm24HorasERetomaExatamenteNaBorda() {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 3, 20);

        for (int i = 0; i < 20; i++) {
            admissao.admitir().close();
            if ((i + 1) % 3 == 0) {
                relogio.avancar(Duration.ofSeconds(61));
            }
        }
        EstruturacaoRelatoNaoAdmitidaException falha = rejeicaoDe(admissao);

        assertEquals(Motivo.QUOTA_DIARIA_EXCEDIDA, falha.motivo());
        assertEquals(Duration.between(relogio.instant(), INICIO.plus(UM_DIA)), falha.retryAfter().orElseThrow());

        relogio.avancar(falha.retryAfter().orElseThrow().minusMillis(1));
        assertEquals(Motivo.QUOTA_DIARIA_EXCEDIDA, rejeicaoDe(admissao).motivo());

        relogio.avancar(Duration.ofMillis(1));
        admissao.admitir().close();
    }

    @Test
    void usaOMaiorRetryAfterQuandoAsDuasQuotasEstaoEsgotadas() {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 1, 1);
        admissao.admitir().close();
        relogio.avancar(Duration.ofSeconds(10));

        EstruturacaoRelatoNaoAdmitidaException falha = rejeicaoDe(admissao);

        assertEquals(Motivo.QUOTA_DIARIA_EXCEDIDA, falha.motivo());
        assertEquals(UM_DIA.minusSeconds(10), falha.retryAfter().orElseThrow());
    }

    @Test
    void rejeicaoPorConcorrenciaNaoConsomeQuota() {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 2, 20);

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
        AdmissaoEstruturacaoRelato admissao = admissao(1, 1, 20);
        admissao.admitir().close();

        assertEquals(Motivo.QUOTA_POR_MINUTO_EXCEDIDA, rejeicaoDe(admissao).motivo());
        assertEquals(Motivo.QUOTA_POR_MINUTO_EXCEDIDA, rejeicaoDe(admissao).motivo());

        relogio.avancar(UM_MINUTO);
        try (var vaga = admissao.admitir()) {
            assertEquals(Motivo.CONCORRENCIA_EXCEDIDA, rejeicaoDe(admissao).motivo());
        }
    }

    @Test
    void rejeicoesPorQuotaNaoEstendemAJanela() {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 1, 20);
        admissao.admitir().close();

        for (int i = 0; i < 10; i++) {
            relogio.avancar(Duration.ofSeconds(5));
            rejeicaoDe(admissao);
        }
        relogio.avancar(Duration.ofSeconds(10));

        admissao.admitir().close();
    }

    @Test
    void sobConcorrenciaAdmiteExatamenteUmaChamadaSimultanea() throws Exception {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 60, 1000);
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
                    } catch (EstruturacaoRelatoNaoAdmitidaException falha) {
                        rejeitadas.incrementAndGet();
                        resolvidas.countDown();
                    }
                    return null;
                });
            }
            largada.countDown();

            assertTrue(resolvidas.await(10, TimeUnit.SECONDS));
            assertEquals(1, admitidas.get());
            assertEquals(49, rejeitadas.get());
            liberar.countDown();
        }

        admissao.admitir().close();
    }

    @Test
    void sobConcorrenciaAQuotaPorMinutoAdmiteExatamenteTres() throws Exception {
        AdmissaoEstruturacaoRelato admissao = admissao(5, 3, 20);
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
                    } catch (EstruturacaoRelatoNaoAdmitidaException falha) {
                        rejeitadas.incrementAndGet();
                    }
                    return null;
                });
            }
            largada.countDown();
        }

        assertEquals(3, admitidas.get());
        assertEquals(37, rejeitadas.get());
    }

    @Test
    void mantemEstruturasEmMemoriaLimitadasAosTetosConfigurados() throws Exception {
        AdmissaoEstruturacaoRelato admissao = admissao(1, 3, 20);
        int maiorJanelaDoMinuto = 0;
        int maiorJanelaDoDia = 0;

        for (int i = 0; i < 5_000; i++) {
            try {
                admissao.admitir().close();
            } catch (EstruturacaoRelatoNaoAdmitidaException falha) {
                assertTrue(falha.retryAfter().isPresent());
            }
            relogio.avancar(Duration.ofSeconds(11));
            maiorJanelaDoMinuto = Math.max(maiorJanelaDoMinuto, tamanhoDe(admissao, "janelaDoMinuto"));
            maiorJanelaDoDia = Math.max(maiorJanelaDoDia, tamanhoDe(admissao, "janelaDoDia"));
        }

        assertTrue(maiorJanelaDoMinuto <= 3, "janela do minuto: " + maiorJanelaDoMinuto);
        assertTrue(maiorJanelaDoDia <= 20, "janela do dia: " + maiorJanelaDoDia);
        assertTrue(maiorJanelaDoDia > 0);
    }

    private static int tamanhoDe(AdmissaoEstruturacaoRelato admissao, String campo) throws Exception {
        Field janela = AdmissaoEstruturacaoRelato.class.getDeclaredField(campo);
        janela.setAccessible(true);
        return ((Collection<?>) janela.get(admissao)).size();
    }
}
