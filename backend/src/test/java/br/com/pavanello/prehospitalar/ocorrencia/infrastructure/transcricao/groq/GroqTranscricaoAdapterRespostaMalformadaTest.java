package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.TranscricaoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq.FalhaTranscricaoGroq.Categoria;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq.GroqServidorDeTeste.Resposta;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroqTranscricaoAdapterRespostaMalformadaTest {

    private static final String MARCADOR = "AUDITMARCADORSINTETICO";
    private static final String CHAVE = "chave-ficticia-de-teste-0001";
    private static final String MODELO = "whisper-large-v3-turbo";
    private static final String WEBM = "audio/webm";
    private static final Duration CONEXAO = Duration.ofSeconds(1);
    private static final Duration PRAZO = Duration.ofSeconds(5);
    private static final Duration PRAZO_CURTO = Duration.ofMillis(600);
    private static final Duration PRAZO_PARA_ENCERRAR_CONEXAO = Duration.ofSeconds(2);
    private static final Duration PRAZO_DE_ESPERA_DE_TESTE = Duration.ofSeconds(10);
    private static final int REPETICOES = 4;

    private GroqServidorDeTeste servidorHttp;
    private ServidorBrutoDeTeste servidorBruto;
    private GroqTranscricaoAdapter adapter;

    @AfterEach
    void encerrar() {
        if (adapter != null) {
            adapter.close();
        }
        if (servidorHttp != null) {
            servidorHttp.close();
        }
        if (servidorBruto != null) {
            servidorBruto.close();
        }
    }

    private void usar(URI endpoint) {
        usar(endpoint, PRAZO);
    }

    private void usar(URI endpoint, Duration prazo) {
        adapter = new GroqTranscricaoAdapter(
                new GroqTranscricaoProperties(true, CHAVE, MODELO, endpoint, CONEXAO, prazo));
    }

    private static byte[] audio() {
        return new byte[] {1, 2, 3, 4, 5, 6, 7, 8};
    }

    private static byte[] respostaValida(String texto) {
        String corpo = "{\"text\":\"" + texto + "\"}";
        return ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + corpo.length()
                + "\r\n\r\n" + corpo).getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String rastroCompleto(Throwable erro) {
        StringWriter escritor = new StringWriter();
        erro.printStackTrace(new PrintWriter(escritor));
        return escritor.toString();
    }

    private static void assertSemConteudoExterno(Throwable erro) {
        for (Throwable atual = erro; atual != null; atual = atual.getCause()) {
            Throwable avaliada = atual;
            assertAll(
                    () -> assertFalse(String.valueOf(avaliada.getMessage()).contains(MARCADOR), avaliada.toString()),
                    () -> assertFalse(avaliada.toString().contains(MARCADOR), avaliada.toString()),
                    () -> assertFalse(avaliada instanceof NumberFormatException, avaliada.toString()),
                    () -> assertEquals(0, avaliada.getSuppressed().length, avaliada.toString()));
        }
        assertFalse(rastroCompleto(erro).contains(MARCADOR));
    }

    private FalhaTranscricaoGroq falhaAoTranscrever() {
        TranscricaoIndisponivelException erro = assertThrows(
                TranscricaoIndisponivelException.class, () -> adapter.transcrever(audio(), WEBM));
        assertSemConteudoExterno(erro);
        FalhaTranscricaoGroq falha = assertInstanceOf(FalhaTranscricaoGroq.class, erro.getCause());
        assertNull(falha.getCause());
        return falha;
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"text\": " + MARCADOR + "}",
            MARCADOR + "tokenDesconhecido",
            "{\"text\":\"ok\",\"" + MARCADOR + "\":1,\"" + MARCADOR + "\":2}",
            "{\"text\":\"" + MARCADOR + "truncado",
            "{\"text\":\"ok\"} " + MARCADOR,
            "{\"text\":\"" + MARCADOR + "\\q\"}",
            "{\"" + MARCADOR + "\":}"
    })
    void naoExpoeConteudoDaRespostaJsonInvalidaEmNenhumaCausa(String corpo) {
        servidorHttp = GroqServidorDeTeste.iniciar();
        servidorHttp.responder(Resposta.json(200, corpo));
        usar(servidorHttp.endpoint());

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertEquals(Categoria.RESPOSTA_INVALIDA, falha.categoria()),
                () -> assertEquals(1, servidorHttp.requisicoes().size()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "AUDITMARCADORSINTETICO",
            "1, 2",
            "99999999999999999999",
            "0x10",
            "+5",
            "5 AUDITMARCADORSINTETICO"
    })
    void classificaContentLengthInvalidoSemExporOValorEEncerraAConexao(String valor) {
        servidorBruto = ServidorBrutoDeTeste.respondendoSempre(
                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + valor
                        + "\r\n\r\n{\"text\":\"ok\"}");
        usar(servidorBruto.endpoint());

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertEquals(Categoria.RESPOSTA_INVALIDA, falha.categoria()),
                () -> assertEquals(1, servidorBruto.requisicoesRecebidas()),
                () -> assertEquals(1, servidorBruto.conexoesAceitas()),
                () -> assertTrue(
                        servidorBruto.aguardarEncerramentoPeloCliente(1, PRAZO_PARA_ENCERRAR_CONEXAO),
                        "conexão ainda aberta após o prazo de encerramento"));
    }

    @Test
    void contentLengthNegativoEsgotaOPrazoSemExporOValorEEncerraAConexao() {
        servidorBruto = ServidorBrutoDeTeste.respondendoSempre(
                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: -1\r\n\r\n{}");
        usar(servidorBruto.endpoint(), PRAZO_CURTO);

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertEquals(Categoria.TEMPO_ESGOTADO, falha.categoria()),
                () -> assertEquals(1, servidorBruto.requisicoesRecebidas()),
                () -> assertTrue(
                        servidorBruto.aguardarEncerramentoPeloCliente(1, PRAZO_PARA_ENCERRAR_CONEXAO),
                        "conexão ainda aberta após o prazo de encerramento"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "HTTP/1.1 ABC OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}",
            "AUDITMARCADORSINTETICO\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nAUDITMARCADORSINTETICO\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\nZZ"
                    + MARCADOR + "\r\n{}\r\n0\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n"
                    + "Content-Length: 7\r\n\r\n{}"
    })
    void classificaFramingHttpMalformadoSemExporConteudoEEncerraAConexao(String respostaBruta) {
        servidorBruto = ServidorBrutoDeTeste.respondendoSempre(respostaBruta);
        usar(servidorBruto.endpoint());

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertTrue(
                        falha.categoria() == Categoria.RESPOSTA_INVALIDA || falha.categoria() == Categoria.CONEXAO,
                        falha.categoria().name()),
                () -> assertEquals(1, servidorBruto.requisicoesRecebidas()),
                () -> assertEquals(1, servidorBruto.conexoesAceitas()),
                () -> assertTrue(
                        servidorBruto.aguardarEncerramentoPeloCliente(1, PRAZO_PARA_ENCERRAR_CONEXAO),
                        "conexão ainda aberta após o prazo de encerramento"));
    }

    @Test
    void repeticaoDeRespostasInvalidasNaoAcumulaConexoesAbertas() {
        servidorBruto = ServidorBrutoDeTeste.respondendoSempre(
                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + MARCADOR
                        + "\r\n\r\n{\"text\":\"ok\"}");
        usar(servidorBruto.endpoint());

        for (int i = 1; i <= REPETICOES; i++) {
            assertEquals(Categoria.RESPOSTA_INVALIDA, falhaAoTranscrever().categoria());
            int ordem = i;
            assertTrue(
                    servidorBruto.aguardarEncerramentoPeloCliente(1, PRAZO_PARA_ENCERRAR_CONEXAO),
                    "conexão da repetição " + ordem + " ainda aberta");
        }

        assertAll(
                () -> assertEquals(REPETICOES, servidorBruto.requisicoesRecebidas()),
                () -> assertEquals(REPETICOES, servidorBruto.conexoesAceitas()));
    }

    @Test
    void respostaInvalidaNaoInterferePedidoValidoConcorrente() throws Exception {
        CountDownLatch pedidoLentoRecebido = new CountDownLatch(1);
        CountDownLatch liberarPedidoLento = new CountDownLatch(1);
        byte[] valida = respostaValida("lento");
        byte[] invalida = ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + MARCADOR
                + "\r\n\r\n{}").getBytes(StandardCharsets.ISO_8859_1);
        servidorBruto = ServidorBrutoDeTeste.iniciar((ordem, saida) -> {
            if (ordem == 1) {
                pedidoLentoRecebido.countDown();
                liberarPedidoLento.await();
                saida.write(valida);
            } else {
                saida.write(invalida);
            }
            saida.flush();
        });
        usar(servidorBruto.endpoint());

        CompletableFuture<String> pedidoLento = CompletableFuture.supplyAsync(
                () -> adapter.transcrever(audio(), WEBM));
        assertTrue(pedidoLentoRecebido.await(PRAZO_DE_ESPERA_DE_TESTE.toMillis(), TimeUnit.MILLISECONDS));

        for (int i = 0; i < REPETICOES; i++) {
            assertEquals(Categoria.RESPOSTA_INVALIDA, falhaAoTranscrever().categoria());
        }
        assertFalse(pedidoLento.isDone());
        liberarPedidoLento.countDown();

        assertEquals("lento", pedidoLento.get(PRAZO_DE_ESPERA_DE_TESTE.toMillis(), TimeUnit.MILLISECONDS));
    }

    @Test
    void adapterContinuaUtilizavelAposRespostaInvalida() {
        byte[] invalida = ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + MARCADOR
                + "\r\n\r\n{}").getBytes(StandardCharsets.ISO_8859_1);
        byte[] valida = respostaValida("valido");
        servidorBruto = ServidorBrutoDeTeste.iniciar((ordem, saida) -> {
            saida.write(ordem == 1 ? invalida : valida);
            saida.flush();
        });
        usar(servidorBruto.endpoint());

        assertEquals(Categoria.RESPOSTA_INVALIDA, falhaAoTranscrever().categoria());

        assertEquals("valido", adapter.transcrever(audio(), WEBM));
    }

    @Test
    void interrupcaoDoChamadorEncerraAConexaoDaRequisicao() throws Exception {
        CountDownLatch pedidoRecebido = new CountDownLatch(1);
        servidorBruto = ServidorBrutoDeTeste.iniciar((ordem, saida) -> {
            pedidoRecebido.countDown();
            new CountDownLatch(1).await();
        });
        usar(servidorBruto.endpoint());
        AtomicReference<Throwable> erro = new AtomicReference<>();
        Thread chamador = new Thread(() -> {
            try {
                adapter.transcrever(audio(), WEBM);
            } catch (Throwable falha) {
                erro.set(falha);
            }
        }, "chamador-interrompido");
        chamador.start();
        assertTrue(pedidoRecebido.await(PRAZO_DE_ESPERA_DE_TESTE.toMillis(), TimeUnit.MILLISECONDS));

        chamador.interrupt();
        chamador.join(PRAZO_DE_ESPERA_DE_TESTE.toMillis());

        assertAll(
                () -> assertFalse(chamador.isAlive()),
                () -> assertInstanceOf(TranscricaoIndisponivelException.class, erro.get()),
                () -> assertTrue(
                        servidorBruto.aguardarEncerramentoPeloCliente(1, PRAZO_PARA_ENCERRAR_CONEXAO),
                        "conexão ainda aberta após a interrupção"));
    }

    @Test
    void encerrarOAdaptadorAbortaRequisicaoEmAndamentoERejeitaNovosUsos() throws Exception {
        CountDownLatch pedidoRecebido = new CountDownLatch(1);
        servidorBruto = ServidorBrutoDeTeste.iniciar((ordem, saida) -> {
            pedidoRecebido.countDown();
            new CountDownLatch(1).await();
        });
        usar(servidorBruto.endpoint());
        CompletableFuture<String> emAndamento = CompletableFuture.supplyAsync(
                () -> adapter.transcrever(audio(), WEBM));
        assertTrue(pedidoRecebido.await(PRAZO_DE_ESPERA_DE_TESTE.toMillis(), TimeUnit.MILLISECONDS));

        adapter.close();

        assertAll(
                () -> assertInstanceOf(
                        TranscricaoIndisponivelException.class,
                        assertThrows(
                                java.util.concurrent.ExecutionException.class,
                                () -> emAndamento.get(PRAZO_DE_ESPERA_DE_TESTE.toMillis(), TimeUnit.MILLISECONDS))
                                .getCause()),
                () -> assertTrue(
                        servidorBruto.aguardarEncerramentoPeloCliente(1, PRAZO_PARA_ENCERRAR_CONEXAO),
                        "conexão ainda aberta após o encerramento do adaptador"),
                () -> assertThrows(IllegalStateException.class, () -> adapter.transcrever(audio(), WEBM)));
    }
}
