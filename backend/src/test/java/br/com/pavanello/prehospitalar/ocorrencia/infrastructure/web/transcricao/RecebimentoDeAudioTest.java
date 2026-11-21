package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import jakarta.servlet.ReadListener;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.context.request.async.DeferredResult;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao.TranscricaoNaoAdmitidaException.Motivo;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecebimentoDeAudioTest {

    private static final byte[] AUDIO = AudiosSinteticos.webm(256);
    private static final String TRANSCRITO = "transcrito";
    private static final Duration PRAZO = Duration.ofSeconds(5);

    private AdmissaoTranscricao admissao;
    private DeferredResult<String> resultado;
    private AtomicInteger processamentos;
    private AtomicReference<byte[]> processado;
    private AtomicLong relogioMonotonico;

    @BeforeEach
    void prepararCenario() {
        RelogioMutavel relogio = new RelogioMutavel(Instant.parse("2026-11-01T12:00:00Z"));
        admissao = new AdmissaoTranscricao(
                new TranscricaoHttpProperties(true, 1, 600, 10_000, Duration.ofSeconds(5)), relogio);
        resultado = new DeferredResult<>();
        processamentos = new AtomicInteger();
        processado = new AtomicReference<>();
        relogioMonotonico = new AtomicLong(Long.MAX_VALUE - 1_000);
    }

    private void avancarRelogio(Duration duracao) {
        relogioMonotonico.addAndGet(duracao.toNanos());
    }

    private RecebimentoDeAudio<String> recebimento(Function<byte[], String> processamento) {
        return new RecebimentoDeAudio<>(
                admissao.admitir(),
                resultado,
                processamento,
                relogioMonotonico::get,
                relogioMonotonico.get() + PRAZO.toNanos());
    }

    private RecebimentoDeAudio<String> recebimento() {
        return recebimento(conteudo -> {
            processamentos.incrementAndGet();
            processado.set(conteudo);
            return TRANSCRITO;
        });
    }

    private RecebimentoDeAudio<String> recebimentoComCorpoCompletoLido() throws IOException {
        RecebimentoDeAudio<String> recebimento = recebimento();
        recebimento.iniciarLeitura(FluxoDeCorpoControlado.completo(AUDIO));
        recebimento.onDataAvailable();
        return recebimento;
    }

    private void assertVagaRetida() {
        TranscricaoNaoAdmitidaException falha =
                assertThrows(TranscricaoNaoAdmitidaException.class, admissao::admitir);
        assertEquals(Motivo.CONCORRENCIA_EXCEDIDA, falha.motivo());
    }

    private void assertVagaLiberadaUmaUnicaVez() {
        try (var unica = admissao.admitir()) {
            assertVagaRetida();
        }
    }

    private AudioRejeitadoException rejeicao() {
        return assertInstanceOf(AudioRejeitadoException.class, resultado.getResult());
    }

    @Test
    void entregaOConteudoCompletoRecebidoEmEtapasAoProcessamentoELiberaAVaga() throws IOException {
        RecebimentoDeAudio<String> recebimento = recebimento();
        FluxoDeCorpoControlado fluxo = new FluxoDeCorpoControlado();
        recebimento.iniciarLeitura(fluxo);
        assertSame(recebimento, fluxo.ouvinte());

        fluxo.disponibilizar(Arrays.copyOfRange(AUDIO, 0, 100));
        recebimento.onDataAvailable();
        assertVagaRetida();
        fluxo.disponibilizar(Arrays.copyOfRange(AUDIO, 100, AUDIO.length));
        fluxo.encerrar();
        recebimento.onDataAvailable();
        recebimento.onAllDataRead();

        assertEquals(TRANSCRITO, resultado.getResult());
        assertArrayEquals(AUDIO, processado.get());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void expiracaoDuranteLeituraPendenteRespondeEnvioExpiradoSemProcessarELiberaAVaga() throws IOException {
        RecebimentoDeAudio<String> recebimento = recebimento();
        FluxoDeCorpoControlado fluxo = new FluxoDeCorpoControlado();
        recebimento.iniciarLeitura(fluxo);
        fluxo.disponibilizar(Arrays.copyOfRange(AUDIO, 0, 100));
        recebimento.onDataAvailable();

        recebimento.expirar();

        AudioRejeitadoException falha = rejeicao();
        assertEquals(HttpStatus.REQUEST_TIMEOUT, falha.status());
        assertEquals(AudioRejeitadoException.CODIGO_ENVIO_EXPIRADO, falha.codigo());
        assertVagaLiberadaUmaUnicaVez();

        int leiturasAteAExpiracao = fluxo.leituras();
        fluxo.disponibilizar(Arrays.copyOfRange(AUDIO, 100, AUDIO.length));
        fluxo.encerrar();
        recebimento.onDataAvailable();
        recebimento.onAllDataRead();
        recebimento.onError(new IOException("conexão encerrada"));
        recebimento.expirar();
        recebimento.encerrarSeAindaRecebendo();

        assertEquals(leiturasAteAExpiracao, fluxo.leituras());
        assertEquals(0, processamentos.get());
        assertSame(falha, resultado.getResult());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void aExpiracaoAguardaOCallbackDeLeituraEmAndamentoAntesDeLiberarAVaga() throws Exception {
        RecebimentoDeAudio<String> recebimento = recebimento();
        FluxoDeCorpoControlado fluxo = new FluxoDeCorpoControlado();
        recebimento.iniciarLeitura(fluxo);
        fluxo.disponibilizar(Arrays.copyOfRange(AUDIO, 0, 100));
        CountDownLatch leituraIniciada = new CountDownLatch(1);
        CountDownLatch liberarLeitura = new CountDownLatch(1);
        fluxo.suspenderProximaLeitura(leituraIniciada, liberarLeitura);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<?> leitura = executor.submit(() -> {
                recebimento.onDataAvailable();
                return null;
            });
            assertTrue(leituraIniciada.await(5, TimeUnit.SECONDS));
            Future<?> expiracao = executor.submit(recebimento::expirar);

            assertThrows(TimeoutException.class, () -> expiracao.get(200, TimeUnit.MILLISECONDS));
            assertVagaRetida();
            assertFalse(resultado.hasResult());

            liberarLeitura.countDown();
            leitura.get(5, TimeUnit.SECONDS);
            expiracao.get(5, TimeUnit.SECONDS);
        }

        assertEquals(AudioRejeitadoException.CODIGO_ENVIO_EXPIRADO, rejeicao().codigo());
        assertEquals(0, processamentos.get());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void corridaEntreConclusaoEExpiracaoProduzUmUnicoDesfechoELiberaAVagaUmaVez() throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            for (int rodada = 0; rodada < 300; rodada++) {
                prepararCenario();
                RecebimentoDeAudio<String> recebimento = recebimentoComCorpoCompletoLido();
                CyclicBarrier largada = new CyclicBarrier(2);

                Future<?> conclusao = executor.submit(() -> {
                    largada.await();
                    recebimento.onAllDataRead();
                    return null;
                });
                Future<?> expiracao = executor.submit(() -> {
                    largada.await();
                    recebimento.expirar();
                    return null;
                });
                conclusao.get(5, TimeUnit.SECONDS);
                expiracao.get(5, TimeUnit.SECONDS);

                if (TRANSCRITO.equals(resultado.getResult())) {
                    assertEquals(1, processamentos.get());
                } else {
                    assertEquals(AudioRejeitadoException.CODIGO_ENVIO_EXPIRADO, rejeicao().codigo());
                    assertEquals(0, processamentos.get());
                }
                assertVagaLiberadaUmaUnicaVez();
            }
        }
    }

    @Test
    void conclusaoTardiaComOAgendadorAtrasadoRespondeEnvioExpiradoSemProcessarELiberaAVaga() throws IOException {
        RecebimentoDeAudio<String> recebimento = recebimentoComCorpoCompletoLido();

        avancarRelogio(PRAZO);
        recebimento.onAllDataRead();

        AudioRejeitadoException falha = rejeicao();
        assertEquals(HttpStatus.REQUEST_TIMEOUT, falha.status());
        assertEquals(AudioRejeitadoException.CODIGO_ENVIO_EXPIRADO, falha.codigo());
        assertEquals(0, processamentos.get());
        assertVagaLiberadaUmaUnicaVez();

        recebimento.expirar();
        recebimento.encerrarSeAindaRecebendo();
        assertSame(falha, resultado.getResult());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void conclusaoUmNanossegundoAntesDoVencimentoEAceita() throws IOException {
        RecebimentoDeAudio<String> recebimento = recebimentoComCorpoCompletoLido();

        avancarRelogio(PRAZO.minusNanos(1));
        recebimento.onAllDataRead();

        assertEquals(TRANSCRITO, resultado.getResult());
        assertEquals(1, processamentos.get());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void dadosRecebidosAposOVencimentoSaoDescartadosSemLeituraAdicional() throws IOException {
        RecebimentoDeAudio<String> recebimento = recebimento();
        FluxoDeCorpoControlado fluxo = new FluxoDeCorpoControlado();
        recebimento.iniciarLeitura(fluxo);
        fluxo.disponibilizar(Arrays.copyOfRange(AUDIO, 0, 100));

        avancarRelogio(PRAZO);
        recebimento.onDataAvailable();

        assertEquals(AudioRejeitadoException.CODIGO_ENVIO_EXPIRADO, rejeicao().codigo());
        assertEquals(0, fluxo.leituras());
        assertEquals(0, processamentos.get());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void recepcaoConcluidaNoPrazoNaoEPenalizadaPeloAtrasoDoProcessamentoNemPelaExpiracaoPosterior() throws Exception {
        CountDownLatch emProcessamento = new CountDownLatch(1);
        CountDownLatch liberarProcessamento = new CountDownLatch(1);
        RecebimentoDeAudio<String> recebimento = recebimento(conteudo -> {
            emProcessamento.countDown();
            try {
                liberarProcessamento.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupcao) {
                Thread.currentThread().interrupt();
            }
            return TRANSCRITO;
        });
        recebimento.iniciarLeitura(FluxoDeCorpoControlado.completo(AUDIO));
        recebimento.onDataAvailable();

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<?> conclusao = executor.submit(recebimento::onAllDataRead);
            assertTrue(emProcessamento.await(5, TimeUnit.SECONDS));

            avancarRelogio(PRAZO.multipliedBy(10));
            recebimento.expirar();
            recebimento.onDataAvailable();
            recebimento.onAllDataRead();

            assertVagaRetida();
            assertFalse(resultado.hasResult());
            liberarProcessamento.countDown();
            conclusao.get(5, TimeUnit.SECONDS);
        }

        assertEquals(TRANSCRITO, resultado.getResult());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void conclusaoForaDoPrazoNuncaProcessaMesmoCompetindoComOAgendador() throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            for (int rodada = 0; rodada < 300; rodada++) {
                prepararCenario();
                RecebimentoDeAudio<String> recebimento = recebimentoComCorpoCompletoLido();
                avancarRelogio(PRAZO);
                CyclicBarrier largada = new CyclicBarrier(2);

                Future<?> conclusao = executor.submit(() -> {
                    largada.await();
                    recebimento.onAllDataRead();
                    return null;
                });
                Future<?> expiracao = executor.submit(() -> {
                    largada.await();
                    recebimento.expirar();
                    return null;
                });
                conclusao.get(5, TimeUnit.SECONDS);
                expiracao.get(5, TimeUnit.SECONDS);

                assertEquals(AudioRejeitadoException.CODIGO_ENVIO_EXPIRADO, rejeicao().codigo());
                assertEquals(0, processamentos.get());
                assertVagaLiberadaUmaUnicaVez();
            }
        }
    }

    @Test
    void corridaEntreDesconexaoEExpiracaoProduzUmUnicoDesfechoELiberaAVagaUmaVez() throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            for (int rodada = 0; rodada < 300; rodada++) {
                prepararCenario();
                RecebimentoDeAudio<String> recebimento = recebimento();
                recebimento.iniciarLeitura(new FluxoDeCorpoControlado());
                CyclicBarrier largada = new CyclicBarrier(2);

                Future<?> desconexao = executor.submit(() -> {
                    largada.await();
                    recebimento.onError(new IOException("conexão resetada"));
                    return null;
                });
                Future<?> expiracao = executor.submit(() -> {
                    largada.await();
                    recebimento.expirar();
                    return null;
                });
                desconexao.get(5, TimeUnit.SECONDS);
                expiracao.get(5, TimeUnit.SECONDS);

                String codigo = rejeicao().codigo();
                assertTrue(
                        codigo.equals(AudioRejeitadoException.CODIGO_ENVIO_EXPIRADO)
                                || codigo.equals(AudioRejeitadoException.CODIGO_CORPO_ILEGIVEL),
                        codigo);
                assertEquals(0, processamentos.get());
                assertVagaLiberadaUmaUnicaVez();
            }
        }
    }

    @Test
    void naoLiberaAVagaEnquantoOProcessamentoAdmitidoAindaEstaAtivo() throws Exception {
        CountDownLatch emProcessamento = new CountDownLatch(1);
        CountDownLatch liberarProcessamento = new CountDownLatch(1);
        RecebimentoDeAudio<String> recebimento = recebimento(conteudo -> {
            emProcessamento.countDown();
            try {
                liberarProcessamento.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupcao) {
                Thread.currentThread().interrupt();
            }
            return TRANSCRITO;
        });
        recebimento.iniciarLeitura(FluxoDeCorpoControlado.completo(AUDIO));
        recebimento.onDataAvailable();

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<?> conclusao = executor.submit(recebimento::onAllDataRead);
            assertTrue(emProcessamento.await(5, TimeUnit.SECONDS));

            recebimento.expirar();
            recebimento.encerrarSeAindaRecebendo();
            recebimento.onError(new IOException("conexão encerrada"));

            assertVagaRetida();
            assertFalse(resultado.hasResult());
            liberarProcessamento.countDown();
            conclusao.get(5, TimeUnit.SECONDS);
        }

        assertEquals(TRANSCRITO, resultado.getResult());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void falhaNoProcessamentoEPropagadaELiberaAVaga() throws IOException {
        IllegalStateException erro = new IllegalStateException("falha sintética");
        RecebimentoDeAudio<String> recebimento = recebimento(conteudo -> {
            throw erro;
        });
        recebimento.iniciarLeitura(FluxoDeCorpoControlado.completo(AUDIO));
        recebimento.onDataAvailable();

        recebimento.onAllDataRead();

        assertSame(erro, resultado.getResult());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void corpoVazioRespondeVazioSemProcessarELiberaAVaga() throws IOException {
        RecebimentoDeAudio<String> recebimento = recebimento();
        recebimento.iniciarLeitura(FluxoDeCorpoControlado.completo(new byte[0]));
        recebimento.onDataAvailable();

        recebimento.onAllDataRead();

        AudioInvalidoException falha = assertInstanceOf(AudioInvalidoException.class, resultado.getResult());
        assertEquals(AudioInvalidoException.VAZIO, falha.getCodigo());
        assertEquals(0, processamentos.get());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void excessoDuranteALeituraRespondeTamanhoExcedidoEInterrompeALeitura() throws IOException {
        RecebimentoDeAudio<String> recebimento = recebimento();
        FluxoDeCorpoControlado infinito = new FluxoDeCorpoControlado();
        infinito.gerarSemFim();
        recebimento.iniciarLeitura(infinito);

        recebimento.onDataAvailable();
        int leiturasAteORecusa = infinito.leituras();
        recebimento.onDataAvailable();

        AudioInvalidoException falha = assertInstanceOf(AudioInvalidoException.class, resultado.getResult());
        assertEquals(AudioInvalidoException.TAMANHO_EXCEDIDO, falha.getCodigo());
        assertTrue(infinito.consumidos() <= AudiosSinteticos.LIMITE + 1L);
        assertEquals(leiturasAteORecusa, infinito.leituras());
        assertEquals(0, processamentos.get());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void falhaDeLeituraRespondeCorpoIlegivelELiberaAVaga() throws IOException {
        RecebimentoDeAudio<String> recebimento = recebimento();
        FluxoDeCorpoControlado quebrado = new FluxoDeCorpoControlado();
        quebrado.falharNaProximaLeitura(new IOException("detalhe interno"));
        recebimento.iniciarLeitura(quebrado);

        recebimento.onDataAvailable();

        assertEquals(AudioRejeitadoException.CODIGO_CORPO_ILEGIVEL, rejeicao().codigo());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void desconexaoNotificadaPeloContainerRespondeCorpoIlegivelELiberaAVaga() {
        RecebimentoDeAudio<String> recebimento = recebimento();
        recebimento.iniciarLeitura(new FluxoDeCorpoControlado());

        recebimento.onError(new IOException("conexão resetada"));

        assertEquals(AudioRejeitadoException.CODIGO_CORPO_ILEGIVEL, rejeicao().codigo());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void encerramentoDoCicloAssincronoDuranteARecepcaoLiberaAVagaEImpedeOProcessamento() throws IOException {
        RecebimentoDeAudio<String> recebimento = recebimento();
        FluxoDeCorpoControlado fluxo = FluxoDeCorpoControlado.completo(AUDIO);
        recebimento.iniciarLeitura(fluxo);

        recebimento.encerrarSeAindaRecebendo();
        recebimento.onDataAvailable();
        recebimento.onAllDataRead();

        assertEquals(0, fluxo.leituras());
        assertEquals(0, processamentos.get());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void falhaAoRegistrarOLeitorNaoBloqueanteLiberaAVaga() {
        RecebimentoDeAudio<String> recebimento = recebimento();
        IllegalStateException recusa = new IllegalStateException("leitura não bloqueante indisponível");
        FluxoDeCorpoControlado semSuporte = new FluxoDeCorpoControlado() {
            @Override
            public synchronized void setReadListener(ReadListener ouvinte) {
                throw recusa;
            }
        };

        recebimento.iniciarLeitura(semSuporte);

        assertSame(recusa, resultado.getResult());
        assertVagaLiberadaUmaUnicaVez();
    }

    @Test
    void cancelaOPrazoAoConcluirOuSeForAgendadoAposOEncerramento() throws IOException {
        ScheduledExecutorService agendador = Executors.newSingleThreadScheduledExecutor();
        try {
            RecebimentoDeAudio<String> concluido = recebimentoComCorpoCompletoLido();
            ScheduledFuture<?> prazoDoConcluido = agendador.schedule(concluido::expirar, 1, TimeUnit.HOURS);
            concluido.agendarExpiracao(prazoDoConcluido);
            concluido.onAllDataRead();
            assertTrue(prazoDoConcluido.isCancelled());

            prepararCenario();
            RecebimentoDeAudio<String> encerrado = recebimento();
            encerrado.encerrarSeAindaRecebendo();
            ScheduledFuture<?> prazoTardio = agendador.schedule(encerrado::expirar, 1, TimeUnit.HOURS);
            encerrado.agendarExpiracao(prazoTardio);
            assertTrue(prazoTardio.isCancelled());
        } finally {
            agendador.shutdownNow();
        }
    }
}
