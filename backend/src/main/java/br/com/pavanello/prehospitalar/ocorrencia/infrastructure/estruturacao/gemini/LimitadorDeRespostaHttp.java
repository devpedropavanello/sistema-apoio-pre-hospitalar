package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.ForwardingSource;
import okio.Okio;

final class LimitadorDeRespostaHttp implements Interceptor {

    private static final int TAMANHO_DO_BLOCO_DE_VALIDACAO = 4096;

    static final class LimiteExcedidoException extends IOException {

        LimiteExcedidoException() {
            super("Corpo da resposta excede o limite permitido");
        }
    }

    static final class CorpoNaoUtf8Exception extends IOException {

        CorpoNaoUtf8Exception() {
            super("Corpo da resposta de sucesso não é UTF-8 válido");
        }
    }

    private final long limite;

    LimitadorDeRespostaHttp(long limite) {
        this.limite = limite;
    }

    @Override
    public Response intercept(Chain cadeia) throws IOException {
        Response resposta = cadeia.proceed(cadeia.request());
        ResponseBody corpo = resposta.body();
        if (corpo == null) {
            return resposta;
        }
        if (corpo.contentLength() > limite) {
            resposta.close();
            throw new LimiteExcedidoException();
        }
        ResponseBody substituto = resposta.isSuccessful() ? lerEValidarUtf8(corpo) : new CorpoLimitado(corpo, limite);
        return resposta.newBuilder().body(substituto).build();
    }

    private ResponseBody lerEValidarUtf8(ResponseBody original) throws IOException {
        MediaType tipo = original.contentType();
        byte[] bytes;
        try (BufferedSource origem = original.source()) {
            exigirCharsetUtf8OuAusente(tipo);
            if (origem.request(limite + 1)) {
                throw new LimiteExcedidoException();
            }
            bytes = origem.readByteArray();
        }
        exigirUtf8Valido(bytes);
        return ResponseBody.create(bytes, tipo);
    }

    private static void exigirCharsetUtf8OuAusente(MediaType tipo) throws CorpoNaoUtf8Exception {
        String declarado = tipo == null ? null : tipo.parameter("charset");
        if (declarado == null) {
            return;
        }
        boolean utf8;
        try {
            utf8 = StandardCharsets.UTF_8.equals(Charset.forName(declarado));
        } catch (IllegalArgumentException erro) {
            utf8 = false;
        }
        if (!utf8) {
            throw new CorpoNaoUtf8Exception();
        }
    }

    private static void exigirUtf8Valido(byte[] bytes) throws CorpoNaoUtf8Exception {
        CharsetDecoder decodificador = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer entrada = ByteBuffer.wrap(bytes);
        CharBuffer saida = CharBuffer.allocate(TAMANHO_DO_BLOCO_DE_VALIDACAO);
        CoderResult resultado;
        do {
            saida.clear();
            resultado = decodificador.decode(entrada, saida, true);
            if (resultado.isError()) {
                throw new CorpoNaoUtf8Exception();
            }
        } while (resultado.isOverflow());
        saida.clear();
        if (decodificador.flush(saida).isError()) {
            throw new CorpoNaoUtf8Exception();
        }
    }

    private static final class CorpoLimitado extends ResponseBody {

        private final ResponseBody original;
        private final BufferedSource origem;

        CorpoLimitado(ResponseBody original, long limite) {
            this.original = original;
            this.origem = Okio.buffer(new ForwardingSource(original.source()) {

                private long lidos;

                @Override
                public long read(Buffer destino, long bytes) throws IOException {
                    long lido = super.read(destino, bytes);
                    if (lido > 0) {
                        lidos += lido;
                        if (lidos > limite) {
                            throw new LimiteExcedidoException();
                        }
                    }
                    return lido;
                }
            });
        }

        @Override
        public MediaType contentType() {
            return original.contentType();
        }

        @Override
        public long contentLength() {
            return original.contentLength();
        }

        @Override
        public BufferedSource source() {
            return origem;
        }
    }
}
