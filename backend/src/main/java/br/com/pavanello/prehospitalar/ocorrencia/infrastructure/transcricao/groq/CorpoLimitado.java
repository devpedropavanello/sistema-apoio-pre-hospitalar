package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

final class CorpoLimitado implements BodySubscriber<byte[]> {

    static final class LimiteExcedidoException extends IOException {

        LimiteExcedidoException() {
            super("Corpo da resposta excede o limite permitido");
        }
    }

    private static final byte[] VAZIO = new byte[0];

    private final int limite;
    private final boolean reter;
    private final CompletableFuture<byte[]> resultado = new CompletableFuture<>();
    private final ByteArrayOutputStream acumulado = new ByteArrayOutputStream();

    private Flow.Subscription assinatura;
    private long total;
    private boolean encerrado;

    private CorpoLimitado(int limite, boolean reter) {
        this.limite = limite;
        this.reter = reter;
    }

    static CorpoLimitado retendoAte(int limite) {
        return new CorpoLimitado(limite, true);
    }

    static CorpoLimitado descartandoAte(int limite) {
        return new CorpoLimitado(limite, false);
    }

    @Override
    public void onSubscribe(Flow.Subscription novaAssinatura) {
        assinatura = novaAssinatura;
        novaAssinatura.request(1);
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
        if (encerrado) {
            return;
        }
        for (ByteBuffer buffer : buffers) {
            total += buffer.remaining();
            if (total > limite) {
                encerrarPorExcesso();
                return;
            }
            if (reter) {
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                acumulado.writeBytes(bytes);
            } else {
                buffer.position(buffer.limit());
            }
        }
        assinatura.request(1);
    }

    @Override
    public void onError(Throwable erro) {
        encerrado = true;
        resultado.completeExceptionally(erro);
    }

    @Override
    public void onComplete() {
        if (!encerrado) {
            encerrado = true;
            resultado.complete(reter ? acumulado.toByteArray() : VAZIO);
        }
    }

    @Override
    public CompletionStage<byte[]> getBody() {
        return resultado;
    }

    private void encerrarPorExcesso() {
        encerrado = true;
        assinatura.cancel();
        if (reter) {
            resultado.completeExceptionally(new LimiteExcedidoException());
        } else {
            resultado.complete(VAZIO);
        }
    }
}
