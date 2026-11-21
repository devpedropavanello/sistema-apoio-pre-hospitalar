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
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.ForwardingSource;
import okio.Okio;
import okio.Source;
import okio.Timeout;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    @Test
    void limitadorParaNoPrimeiroByteExcedenteSemConsumirACaudaDisponivel() {
        int tamanhoTotal = 64 * 1024;
        int bytesPorEntrega = 25;
        OrigemControlada origem = new OrigemControlada(tamanhoTotal, bytesPorEntrega);
        OkHttpClient cliente = new OkHttpClient.Builder()
                .retryOnConnectionFailure(false)
                .addInterceptor(new LimitadorDeRespostaHttp(LIMITE))
                .addInterceptor(cadeia -> new Response.Builder()
                        .request(cadeia.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(new ResponseBody() {

                            @Override
                            public MediaType contentType() {
                                return MediaType.get("application/json; charset=UTF-8");
                            }

                            @Override
                            public long contentLength() {
                                return -1;
                            }

                            @Override
                            public BufferedSource source() {
                                return Okio.buffer(origem);
                            }
                        })
                        .build())
                .build();

        IOException erro = assertThrows(IOException.class, () -> cliente.newCall(requisicao()).execute());

        assertAll(
                () -> assertEquals(0, (LIMITE + 1) % bytesPorEntrega),
                () -> assertInstanceOf(LimitadorDeRespostaHttp.LimiteExcedidoException.class, erro),
                () -> assertEquals(LIMITE + 1, origem.bytesEntregues(), "a origem deve entregar apenas até a sentinela"),
                () -> assertFalse(origem.leituraAposASentinela(), "nenhuma leitura pode ocorrer depois da sentinela"),
                () -> assertEquals(tamanhoTotal - (LIMITE + 1), origem.bytesRestantes(), "a cauda deve permanecer disponível"),
                () -> assertTrue(origem.fechada(), "a origem deve ser fechada antes do encerramento do teste"));
    }

    private static final class OrigemControlada implements Source {

        private final byte[] conteudo;
        private final int bytesPorEntrega;
        private int posicao;
        private boolean leituraAposASentinela;
        private boolean fechada;

        OrigemControlada(int tamanho, int bytesPorEntrega) {
            this.conteudo = new byte[tamanho];
            Arrays.fill(conteudo, (byte) ' ');
            this.bytesPorEntrega = bytesPorEntrega;
        }

        long bytesEntregues() {
            return posicao;
        }

        long bytesRestantes() {
            return conteudo.length - posicao;
        }

        boolean leituraAposASentinela() {
            return leituraAposASentinela;
        }

        boolean fechada() {
            return fechada;
        }

        @Override
        public long read(Buffer destino, long bytes) {
            if (posicao > LIMITE) {
                leituraAposASentinela = true;
            }
            if (posicao >= conteudo.length) {
                return -1;
            }
            int entrega = (int) Math.min(Math.min(bytes, bytesPorEntrega), conteudo.length - posicao);
            destino.write(conteudo, posicao, entrega);
            posicao += entrega;
            return entrega;
        }

        @Override
        public Timeout timeout() {
            return Timeout.NONE;
        }

        @Override
        public void close() {
            fechada = true;
        }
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
