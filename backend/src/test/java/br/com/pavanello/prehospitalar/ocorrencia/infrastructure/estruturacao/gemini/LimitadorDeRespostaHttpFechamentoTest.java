package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.ForwardingSource;
import okio.Okio;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LimitadorDeRespostaHttpFechamentoTest {

    private static final long LIMITE = 1024;
    private static final byte[] CORPO_VALIDO = "{\"valor\":\"dor forte\"}".getBytes(StandardCharsets.UTF_8);

    private GeminiServidorDeTeste servidor;
    private CorpoInstrumentado corpo;

    @BeforeEach
    void iniciarServidor() {
        servidor = new GeminiServidorDeTeste();
        corpo = new CorpoInstrumentado();
    }

    @AfterEach
    void encerrar() {
        servidor.close();
    }

    private OkHttpClient cliente() {
        return new OkHttpClient.Builder()
                .retryOnConnectionFailure(false)
                .addInterceptor(new LimitadorDeRespostaHttp(LIMITE))
                .addInterceptor(corpo)
                .build();
    }

    private Request requisicao() {
        return new Request.Builder().url(servidor.endpoint().toString() + "/recurso").build();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
        "application/json; charset=ISO-8859-1",
        "application/json; charset=UTF-16",
        "application/json; charset=windows-1252",
        "application/json; charset=nome-inexistente"})
    void charsetIncompativelOuDesconhecidoFechaOCorpoAdquiridoSemLerNenhumByte(String tipoDeConteudo) {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, tipoDeConteudo, CORPO_VALIDO));

        IOException erro = assertThrows(IOException.class, () -> cliente().newCall(requisicao()).execute());

        assertAll(
                () -> assertInstanceOf(LimitadorDeRespostaHttp.CorpoNaoUtf8Exception.class, erro),
                () -> assertTrue(corpo.fechado(), "o corpo original deve ser fechado imediatamente"),
                () -> assertEquals(0, corpo.bytesLidos(), "nenhum byte deve ser lido antes da rejeição"),
                () -> assertEquals(1, servidor.quantidadeDeRequisicoes()));
    }

    @Test
    void respostaUtf8ValidaEhPreservadaEOCorpoOriginalFicaFechado() throws IOException {
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, "application/json; charset=UTF-8", CORPO_VALIDO));

        try (Response resposta = cliente().newCall(requisicao()).execute()) {
            assertAll(
                    () -> assertEquals(200, resposta.code()),
                    () -> assertEquals(new String(CORPO_VALIDO, StandardCharsets.UTF_8), resposta.body().string()),
                    () -> assertTrue(corpo.fechado()),
                    () -> assertEquals(CORPO_VALIDO.length, corpo.bytesLidos()));
        }
    }

    @Test
    void utf8MalformadoFechaOCorpoOriginal() {
        byte[] malformado = {'{', (byte) 0x80, '}'};
        servidor.comportar(GeminiServidorDeTeste.responderBytes(200, "application/json; charset=UTF-8", malformado));

        IOException erro = assertThrows(IOException.class, () -> cliente().newCall(requisicao()).execute());

        assertAll(
                () -> assertInstanceOf(LimitadorDeRespostaHttp.CorpoNaoUtf8Exception.class, erro),
                () -> assertTrue(corpo.fechado()));
    }

    @Test
    void corpoAcimaDoLimiteSemContentLengthFechaOCorpoOriginal() {
        byte[] excedente = new byte[(int) LIMITE + 1];
        Arrays.fill(excedente, (byte) ' ');
        servidor.comportar(GeminiServidorDeTeste.responderBytesEmBlocos("application/json; charset=UTF-8", excedente, 100));

        IOException erro = assertThrows(IOException.class, () -> cliente().newCall(requisicao()).execute());

        assertAll(
                () -> assertInstanceOf(LimitadorDeRespostaHttp.LimiteExcedidoException.class, erro),
                () -> assertTrue(corpo.fechado()));
    }

    private static final class CorpoInstrumentado implements Interceptor {

        private final AtomicBoolean fechado = new AtomicBoolean();
        private final AtomicLong bytesLidos = new AtomicLong();

        boolean fechado() {
            return fechado.get();
        }

        long bytesLidos() {
            return bytesLidos.get();
        }

        @Override
        public Response intercept(Chain cadeia) throws IOException {
            Response resposta = cadeia.proceed(cadeia.request());
            ResponseBody original = resposta.body();
            BufferedSource instrumentada = Okio.buffer(new ForwardingSource(original.source()) {

                @Override
                public long read(Buffer destino, long bytes) throws IOException {
                    long lido = super.read(destino, bytes);
                    if (lido > 0) {
                        bytesLidos.addAndGet(lido);
                    }
                    return lido;
                }

                @Override
                public void close() throws IOException {
                    fechado.set(true);
                    super.close();
                }
            });
            ResponseBody substituto = new ResponseBody() {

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
                    return instrumentada;
                }

                @Override
                public void close() {
                    fechado.set(true);
                    original.close();
                }
            };
            return resposta.newBuilder().body(substituto).build();
        }
    }
}
