package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoTranscricao;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq.GroqTranscricaoAdapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.transcricao.http.enabled=true",
                "app.transcricao.http.max-concurrent=2",
                "app.transcricao.http.max-per-minute=600",
                "app.transcricao.http.max-per-day=10000",
                "app.transcricao.groq.enabled=true",
                "app.transcricao.groq.api-key=chave-ficticia-de-teste-0001",
                "app.transcricao.groq.timeout=2s"
        })
@Import(TestcontainersConfiguration.class)
class TranscricaoHttpIntegrationTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String ROTA = "/api/v1/transcricoes";
    private static final String TEXTO = "Homem caiu da moto e está consciente.";
    private static final String SEGREDO_DO_FORNECEDOR = "SEGREDO-FORNECEDOR-9917";
    private static final int LIMITE = AudiosSinteticos.LIMITE;

    private static final GroqSimulado GROQ = GroqSimulado.iniciar();

    @DynamicPropertySource
    static void apontarParaOSimuladorLocal(DynamicPropertyRegistry registro) {
        registro.add("app.transcricao.groq.endpoint", () -> GROQ.endpoint().toString());
    }

    @AfterAll
    static void encerrarSimulador() {
        GROQ.close();
    }

    @LocalServerPort
    private int porta;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private ServicoTranscricao servicoTranscricao;

    @Autowired
    private FilterChainProxy filterChainProxy;

    @Autowired
    private JdbcTemplate jdbc;

    private HttpClient cliente;

    @BeforeEach
    void prepararAmbienteIsolado() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        assertInstanceOf(GroqTranscricaoAdapter.class, servicoTranscricao);
        assertEquals(LOOPBACK, GROQ.endpoint().getHost());
        GROQ.reiniciar();
        GROQ.comportamento(GroqSimulado.respondendo(200, "{\"text\":\"" + TEXTO + "\"}"));
        cliente = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    @AfterEach
    void encerrarCliente() {
        cliente.close();
    }

    private URI uri(String caminho) {
        return URI.create("http://" + LOOPBACK + ":" + porta + caminho);
    }

    private HttpRequest.Builder requisicao(String contentType) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(ROTA)).timeout(Duration.ofSeconds(20));
        if (contentType != null) {
            builder.header("Content-Type", contentType);
        }
        return builder;
    }

    private HttpResponse<String> enviar(String contentType, byte[] corpo) throws Exception {
        return cliente.send(
                requisicao(contentType).POST(BodyPublishers.ofByteArray(corpo)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> enviarEmPartes(String contentType, byte[] corpo) throws Exception {
        return cliente.send(
                requisicao(contentType)
                        .POST(BodyPublishers.fromPublisher(BodyPublishers.ofByteArray(corpo)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void assertSemConteudoSensivel(String corpo) {
        assertFalse(corpo.contains(SEGREDO_DO_FORNECEDOR), corpo);
        assertFalse(corpo.contains(AudiosSinteticos.SENTINELA), corpo);
        assertFalse(corpo.contains("chave-ficticia-de-teste-0001"), corpo);
        assertFalse(corpo.toLowerCase().contains("groq"), corpo);
        assertFalse(corpo.contains("Exception"), corpo);
        assertFalse(corpo.contains("\tat "), corpo);
    }

    @Test
    void transcreveDePontaAPontaComOAdaptadorRealContraOSimuladorLocal() throws Exception {
        byte[] audio = AudiosSinteticos.webm(2_048);

        HttpResponse<String> resposta = enviar("audio/webm;codecs=opus", audio);

        assertEquals(200, resposta.statusCode());
        assertEquals("{\"texto\":\"" + TEXTO + "\"}", resposta.body());
        assertEquals(List.of("no-store"), resposta.headers().allValues("Cache-Control"));
        assertEquals("application/json", resposta.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
        assertEquals(1, GROQ.recebidas().size());
        assertEquals("Bearer chave-ficticia-de-teste-0001", GROQ.recebidas().get(0).cabecalho("Authorization"));
        assertTrue(GROQ.recebidas().get(0).contem(audio));
    }

    @ParameterizedTest
    @CsvSource({
            "audio/webm,WEBM",
            "audio/webm;codecs=opus,WEBM",
            "audio/mp4,MP4",
            "audio/mp4;codecs=mp4a.40.2,MP4",
            "audio/ogg,OGG",
            "audio/ogg;codecs=opus,OGG"
    })
    void aceitaOsTresFormatosPorHttpReal(String contentType, String container) throws Exception {
        byte[] audio = switch (container) {
            case "MP4" -> AudiosSinteticos.mp4(512);
            case "OGG" -> AudiosSinteticos.ogg(512);
            default -> AudiosSinteticos.webm(512);
        };

        HttpResponse<String> resposta = enviar(contentType, audio);

        assertEquals(200, resposta.statusCode(), resposta.body());
        String tipoBase = contentType.split(";")[0];
        byte[] formato = ("Content-Type: " + tipoBase + "\r\n").getBytes(StandardCharsets.US_ASCII);
        assertTrue(GROQ.recebidas().get(0).contem(formato));
    }

    @Test
    void aceitaExatamenteDoisMebibytesComContentLength() throws Exception {
        HttpResponse<String> resposta = enviar("audio/webm", AudiosSinteticos.webm(LIMITE));

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals(1, GROQ.recebidas().size());
    }

    @Test
    void rejeitaUmByteAcimaDoLimiteComContentLengthSemChamarOFornecedor() throws Exception {
        HttpResponse<String> resposta = enviar("audio/webm", AudiosSinteticos.webm(LIMITE + 1));

        assertEquals(413, resposta.statusCode());
        assertTrue(resposta.body().contains("\"codigo\":\"TAMANHO_EXCEDIDO\""), resposta.body());
        assertEquals(List.of("no-store"), resposta.headers().allValues("Cache-Control"));
        assertTrue(GROQ.recebidas().isEmpty());
    }

    @Test
    void aceitaExatamenteDoisMebibytesSemContentLengthComTransferEncodingChunked() throws Exception {
        HttpResponse<String> resposta = enviarEmPartes("audio/webm", AudiosSinteticos.webm(LIMITE));

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals(1, GROQ.recebidas().size());
    }

    @Test
    void rejeitaUmByteAcimaDoLimiteEmRequisicaoChunked() throws Exception {
        HttpResponse<String> resposta = enviarEmPartes("audio/webm", AudiosSinteticos.webm(LIMITE + 1));

        assertEquals(413, resposta.statusCode());
        assertTrue(GROQ.recebidas().isEmpty());
    }

    @Test
    void rejeitaCorpoChunkedMuitoMaiorQueOLimiteSemChamarOFornecedor() throws Exception {
        HttpResponse<String> resposta = enviarEmPartes("audio/webm", AudiosSinteticos.webm(3 * 1024 * 1024));

        assertEquals(413, resposta.statusCode());
        assertSemConteudoSensivel(resposta.body());
        assertTrue(GROQ.recebidas().isEmpty());
    }

    @Test
    void rejeitaContentLengthDeclaradoAcimaDoLimiteAntesDeReceberOCorpo() throws Exception {
        String cabecalhos = "POST " + ROTA + " HTTP/1.1\r\n"
                + "Host: " + LOOPBACK + "\r\n"
                + "Content-Type: audio/webm\r\n"
                + "Content-Length: " + (LIMITE + 1) + "\r\n"
                + "Connection: close\r\n\r\n";

        try (Socket socket = new Socket(InetAddress.getByName(LOOPBACK), porta)) {
            socket.setSoTimeout(3_000);
            OutputStream saida = socket.getOutputStream();
            saida.write(cabecalhos.getBytes(StandardCharsets.US_ASCII));
            saida.flush();

            ByteArrayOutputStream recebido = new ByteArrayOutputStream();
            byte[] buffer = new byte[4_096];
            int lidos = socket.getInputStream().read(buffer);
            assertTrue(lidos > 0, "a resposta deve chegar sem que o corpo declarado seja enviado");
            recebido.write(buffer, 0, lidos);
            socket.setSoTimeout(500);
            try {
                while ((lidos = socket.getInputStream().read(buffer)) > 0) {
                    recebido.write(buffer, 0, lidos);
                }
            } catch (SocketTimeoutException esgotado) {
                assertTrue(recebido.size() > 0);
            }

            String resposta = recebido.toString(StandardCharsets.UTF_8);
            assertTrue(resposta.startsWith("HTTP/1.1 413"), resposta);
            assertTrue(resposta.contains("TAMANHO_EXCEDIDO"), resposta);
            assertTrue(resposta.toLowerCase().contains("cache-control: no-store"), resposta);
        }
        assertTrue(GROQ.recebidas().isEmpty());
    }

    @Test
    void rejeitaCorpoVazioEAusenciaDeContentTypeEFormatoInvalido() throws Exception {
        HttpResponse<String> vazio = enviar("audio/webm", new byte[0]);
        HttpResponse<String> semContentType = enviar(null, AudiosSinteticos.webm(64));
        HttpResponse<String> invalido = enviar("audio/wav", AudiosSinteticos.webm(64));
        HttpResponse<String> incompativel = enviar("audio/webm", AudiosSinteticos.ogg(64));

        assertEquals(400, vazio.statusCode());
        assertEquals(415, semContentType.statusCode());
        assertEquals(415, invalido.statusCode());
        assertEquals(415, incompativel.statusCode());
        assertTrue(incompativel.body().contains("CONTEUDO_INCOMPATIVEL"), incompativel.body());
        assertTrue(GROQ.recebidas().isEmpty());
    }

    @Test
    void transcricaoInutilizavelDevolve422() throws Exception {
        GROQ.comportamento(GroqSimulado.respondendo(200, "{\"text\":\"   \"}"));

        HttpResponse<String> resposta = enviar("audio/webm", AudiosSinteticos.webm(512));

        assertEquals(422, resposta.statusCode());
        assertTrue(resposta.body().contains("TRANSCRICAO_INUTILIZAVEL"), resposta.body());
    }

    @ParameterizedTest
    @CsvSource({"500", "401", "429", "503"})
    void falhaDoFornecedorDevolve503SemRepassarOCorpoExterno(int statusDoFornecedor) throws Exception {
        GROQ.comportamento(GroqSimulado.respondendo(
                statusDoFornecedor, "{\"error\":{\"message\":\"" + SEGREDO_DO_FORNECEDOR + "\"}}"));

        HttpResponse<String> resposta = enviar("audio/webm", AudiosSinteticos.webm(512));

        assertEquals(503, resposta.statusCode());
        assertTrue(resposta.body().contains("TRANSCRICAO_INDISPONIVEL"), resposta.body());
        assertEquals(List.of("no-store"), resposta.headers().allValues("Cache-Control"));
        assertSemConteudoSensivel(resposta.body());
    }

    @Test
    void timeoutDoFornecedorDevolve503ELiberaAVaga() throws Exception {
        CountDownLatch liberar = new CountDownLatch(1);
        GROQ.comportamento(troca -> liberar.await(10, TimeUnit.SECONDS));

        for (int i = 0; i < 3; i++) {
            HttpResponse<String> resposta = enviar("audio/webm", AudiosSinteticos.webm(512));
            assertEquals(503, resposta.statusCode(), resposta.body());
            assertSemConteudoSensivel(resposta.body());
        }
        liberar.countDown();

        GROQ.comportamento(GroqSimulado.respondendo(200, "{\"text\":\"" + TEXTO + "\"}"));
        assertEquals(200, enviar("audio/webm", AudiosSinteticos.webm(512)).statusCode());
    }

    @Test
    void rejeitaATerceiraTranscricaoSimultaneaELiberaAsVagasAoConcluir() throws Exception {
        CountDownLatch emExecucao = new CountDownLatch(2);
        CountDownLatch liberar = new CountDownLatch(1);
        GROQ.comportamento(troca -> {
            emExecucao.countDown();
            liberar.await(10, TimeUnit.SECONDS);
            GroqSimulado.respondendo(200, "{\"text\":\"" + TEXTO + "\"}").tratar(troca);
        });
        HttpRequest requisicao = requisicao("audio/webm")
                .POST(BodyPublishers.ofByteArray(AudiosSinteticos.webm(512)))
                .build();

        CompletableFuture<HttpResponse<String>> primeira =
                cliente.sendAsync(requisicao, HttpResponse.BodyHandlers.ofString());
        CompletableFuture<HttpResponse<String>> segunda =
                cliente.sendAsync(requisicao, HttpResponse.BodyHandlers.ofString());
        assertTrue(emExecucao.await(10, TimeUnit.SECONDS));

        HttpResponse<String> terceira = cliente.send(requisicao, HttpResponse.BodyHandlers.ofString());

        assertEquals(429, terceira.statusCode());
        assertTrue(terceira.body().contains("CONCORRENCIA_EXCEDIDA"), terceira.body());
        assertEquals(List.of("no-store"), terceira.headers().allValues("Cache-Control"));
        assertEquals(2, GROQ.recebidas().size());

        liberar.countDown();
        assertEquals(200, primeira.get(10, TimeUnit.SECONDS).statusCode());
        assertEquals(200, segunda.get(10, TimeUnit.SECONDS).statusCode());
        assertEquals(200, cliente.send(requisicao, HttpResponse.BodyHandlers.ofString()).statusCode());
    }

    @Test
    void ignoraCredenciaisProfissionaisENaoCriaSessaoNemCookie() throws Exception {
        HttpResponse<String> resposta = cliente.send(
                requisicao("audio/webm")
                        .header("Authorization", "Bearer token-profissional-invalido")
                        .header("Cookie", "JSESSIONID=abc")
                        .POST(BodyPublishers.ofByteArray(AudiosSinteticos.webm(256)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(200, resposta.statusCode());
        assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
        assertTrue(resposta.headers().firstValue("WWW-Authenticate").isEmpty());
    }

    @Test
    void mantemProtegidasAsRotasProfissionaisEOutrosMetodosNaRotaDeTranscricao() throws Exception {
        List<HttpRequest> requisicoes = List.of(
                HttpRequest.newBuilder(uri("/api/v1/ocorrencias")).GET().build(),
                HttpRequest.newBuilder(uri("/api/v1/ocorrencias/" + UUID.randomUUID())).GET().build(),
                HttpRequest.newBuilder(uri("/api/v1/ocorrencias/" + UUID.randomUUID() + "/avaliacao"))
                        .header("Content-Type", "application/json")
                        .POST(BodyPublishers.ofString("{\"observacoes\":\"x\"}"))
                        .build(),
                HttpRequest.newBuilder(uri(ROTA)).GET().build(),
                HttpRequest.newBuilder(uri(ROTA + "/outra"))
                        .header("Content-Type", "audio/webm")
                        .POST(BodyPublishers.ofByteArray(AudiosSinteticos.webm(64)))
                        .build());

        for (HttpRequest requisicao : requisicoes) {
            HttpResponse<String> resposta = cliente.send(requisicao, HttpResponse.BodyHandlers.ofString());
            assertEquals(401, resposta.statusCode(), requisicao.method() + " " + requisicao.uri());
        }
        assertTrue(GROQ.recebidas().isEmpty());
    }

    @Test
    void preservaCorsRestritivoNaRotaDeTranscricao() throws Exception {
        HttpResponse<String> preflight = cliente.send(
                HttpRequest.newBuilder(uri(ROTA))
                        .method("OPTIONS", BodyPublishers.noBody())
                        .header("Origin", "https://origem-externa.invalid")
                        .header("Access-Control-Request-Method", "POST")
                        .build(),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(403, preflight.statusCode());
        assertTrue(preflight.headers().firstValue("Access-Control-Allow-Origin").isEmpty());
    }

    @Test
    void acrescentaUmaCadeiaPublicaSemRemoverAsOriginais() {
        assertEquals(4, filterChainProxy.getFilterChains().size());
    }

    @Test
    void naoPersisteAudioNemCriaOcorrencia() throws Exception {
        Long antes = jdbc.queryForObject("SELECT COUNT(*) FROM ocorrencias", Long.class);

        assertEquals(200, enviar("audio/webm", AudiosSinteticos.webm(512)).statusCode());
        assertEquals(415, enviar("audio/webm", AudiosSinteticos.ogg(512)).statusCode());

        assertEquals(antes, jdbc.queryForObject("SELECT COUNT(*) FROM ocorrencias", Long.class));
    }
}
