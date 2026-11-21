package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.io.IOException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.request.async.DeferredResultProcessingInterceptor;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.servlet.HandlerInterceptor;

final class ReceptorDeAudio implements AutoCloseable, HandlerInterceptor {

    private static final long SEM_TIMEOUT_DO_CONTAINER = 0L;
    private static final String NOME_DA_THREAD = "transcricao-prazo-de-envio";
    private static final String ATRIBUTO_RECEBIMENTO = ReceptorDeAudio.class.getName() + ".RECEBIMENTO";

    private final Duration prazo;
    private final LongSupplier relogioMonotonico;
    private final ScheduledThreadPoolExecutor agendador;

    ReceptorDeAudio(Duration prazo) {
        this(prazo, System::nanoTime);
    }

    ReceptorDeAudio(Duration prazo, LongSupplier relogioMonotonico) {
        this.prazo = Objects.requireNonNull(prazo, "Prazo de envio não pode ser nulo");
        this.relogioMonotonico = Objects.requireNonNull(relogioMonotonico, "Relógio monotônico não pode ser nulo");
        this.agendador = new ScheduledThreadPoolExecutor(1, tarefa -> {
            Thread thread = new Thread(tarefa, NOME_DA_THREAD);
            thread.setDaemon(true);
            return thread;
        });
        this.agendador.setRemoveOnCancelPolicy(true);
    }

    <T> DeferredResult<T> receber(
            HttpServletRequest request, AdmissaoTranscricao.Vaga vaga, Function<byte[], T> processamento) {
        long vencimentoEmNanos = relogioMonotonico.getAsLong() + prazo.toNanos();
        DeferredResult<T> resultado = new DeferredResult<>(SEM_TIMEOUT_DO_CONTAINER);
        RecebimentoDeAudio<T> recebimento = new RecebimentoDeAudio<>(
                vaga, resultado, processamento, relogioMonotonico, vencimentoEmNanos);
        try {
            long restanteEmNanos = Math.max(0L, vencimentoEmNanos - relogioMonotonico.getAsLong());
            recebimento.agendarExpiracao(
                    agendador.schedule(recebimento::expirar, restanteEmNanos, TimeUnit.NANOSECONDS));
            resultado.onCompletion(recebimento::encerrarSeAindaRecebendo);
            WebAsyncUtils.getAsyncManager(request).registerDeferredResultInterceptor(
                    RecebimentoDeAudio.class, iniciarLeituraAposOInicioAssincrono(request, recebimento));
            request.setAttribute(ATRIBUTO_RECEBIMENTO, recebimento);
        } catch (RuntimeException falha) {
            recebimento.encerrarSeAindaRecebendo();
            throw falha;
        }
        return resultado;
    }

    @Override
    public void afterCompletion(
            HttpServletRequest request, HttpServletResponse response, Object handler, Exception falha) {
        if (request.getAttribute(ATRIBUTO_RECEBIMENTO) instanceof RecebimentoDeAudio<?> recebimento) {
            recebimento.encerrarSeAindaRecebendo();
        }
    }

    @Override
    public void close() {
        agendador.shutdownNow();
    }

    private static DeferredResultProcessingInterceptor iniciarLeituraAposOInicioAssincrono(
            HttpServletRequest request, RecebimentoDeAudio<?> recebimento) {
        return new DeferredResultProcessingInterceptor() {
            @Override
            public <S> void preProcess(NativeWebRequest requisicao, DeferredResult<S> resultado) {
                try {
                    recebimento.iniciarLeitura(request.getInputStream());
                } catch (IOException falha) {
                    recebimento.onError(falha);
                }
            }
        };
    }
}
