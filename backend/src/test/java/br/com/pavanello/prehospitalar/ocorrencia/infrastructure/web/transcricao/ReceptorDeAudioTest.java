package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.request.async.WebAsyncManager;
import org.springframework.web.context.request.async.WebAsyncUtils;

import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao.TranscricaoNaoAdmitidaException.Motivo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReceptorDeAudioTest {

    private static final Duration PRAZO = Duration.ofSeconds(5);
    private static final String TRANSCRITO = "transcrito";

    private final AtomicLong relogioMonotonico = new AtomicLong(Long.MAX_VALUE - 1_000);
    private final AtomicInteger processamentos = new AtomicInteger();
    private final FluxoDeCorpoControlado fluxo = new FluxoDeCorpoControlado();

    private AdmissaoTranscricao admissao;
    private ReceptorDeAudio receptor;
    private DeferredResult<String> resultado;

    @BeforeEach
    void prepararCenario() throws Exception {
        admissao = new AdmissaoTranscricao(
                new TranscricaoHttpProperties(true, 1, 600, 10_000, PRAZO),
                new RelogioMutavel(Instant.parse("2026-11-01T12:00:00Z")));
        receptor = new ReceptorDeAudio(PRAZO, relogioMonotonico::get);

        MockHttpServletRequest requisicao = new MockHttpServletRequest();
        requisicao.setAsyncSupported(true);
        HttpServletRequest comCorpoControlado = new HttpServletRequestWrapper(requisicao) {
            @Override
            public ServletInputStream getInputStream() {
                return fluxo;
            }
        };
        MockHttpServletResponse resposta = new MockHttpServletResponse();
        WebAsyncManager gerenciador = WebAsyncUtils.getAsyncManager(requisicao);
        gerenciador.setAsyncWebRequest(WebAsyncUtils.createAsyncWebRequest(requisicao, resposta));

        resultado = receptor.receber(comCorpoControlado, admissao.admitir(), conteudo -> {
            processamentos.incrementAndGet();
            return TRANSCRITO;
        });
        gerenciador.startDeferredResultProcessing(resultado);
    }

    @AfterEach
    void encerrarReceptor() {
        receptor.close();
    }

    private void concluirEnvio() throws IOException {
        fluxo.disponibilizar(AudiosSinteticos.webm(256));
        fluxo.encerrar();
        fluxo.ouvinte().onDataAvailable();
        fluxo.ouvinte().onAllDataRead();
    }

    private void assertVagaLiberada() {
        admissao.admitir().close();
    }

    @Test
    void oPrazoContaAPartirDaAdmissaoEORejeitaConclusaoQuandoOAgendadorAindaNaoExecutou() throws IOException {
        relogioMonotonico.addAndGet(PRAZO.toNanos());

        concluirEnvio();

        AudioRejeitadoException falha = assertInstanceOf(AudioRejeitadoException.class, resultado.getResult());
        assertEquals(HttpStatus.REQUEST_TIMEOUT, falha.status());
        assertEquals(0, processamentos.get());
        assertVagaLiberada();
    }

    @Test
    void conclusaoDentroDoPrazoEAceitaEProcessada() throws IOException {
        relogioMonotonico.addAndGet(PRAZO.minusMillis(1).toNanos());

        concluirEnvio();

        assertEquals(TRANSCRITO, resultado.getResult());
        assertEquals(1, processamentos.get());
        assertVagaLiberada();
    }

    @Test
    void mantemAVagaOcupadaEnquantoAguardaOCorpo() {
        assertFalse(resultado.hasResult());
        TranscricaoNaoAdmitidaException falha =
                assertThrows(TranscricaoNaoAdmitidaException.class, admissao::admitir);
        assertEquals(Motivo.CONCORRENCIA_EXCEDIDA, falha.motivo());
    }
}
