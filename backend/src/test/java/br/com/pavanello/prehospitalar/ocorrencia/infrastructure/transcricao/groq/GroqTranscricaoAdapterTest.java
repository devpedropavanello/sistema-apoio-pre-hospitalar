package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.TranscricaoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoTranscricao;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq.FalhaTranscricaoGroq.Categoria;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq.GroqServidorDeTeste.RequisicaoRecebida;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq.GroqServidorDeTeste.Resposta;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq.MultipartRecebido.Parte;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroqTranscricaoAdapterTest {

    private static final String CHAVE = "chave-ficticia-de-teste-0001";
    private static final String SEGREDO_DO_FORNECEDOR = "segredo-do-fornecedor-xyz";
    private static final String MODELO = "whisper-large-v3-turbo";
    private static final String WEBM = "audio/webm";
    private static final String TEXTO = "  Homem caiu da moto, está consciente.\n";
    private static final int LIMITE_DA_RESPOSTA = 64 * 1024;
    private static final Duration CONEXAO = Duration.ofSeconds(1);
    private static final Duration PRAZO = Duration.ofSeconds(5);
    private static final Duration PRAZO_CURTO = Duration.ofMillis(400);
    private static final long TETO_DE_ESPERA_EM_MILISSEGUNDOS = 2_500;
    private static final Set<String> CABECALHOS_PERMITIDOS = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    static {
        CABECALHOS_PERMITIDOS.addAll(
                List.of("Host", "Authorization", "Content-Type", "Content-Length", "Accept", "User-Agent"));
    }

    private GroqServidorDeTeste servidor;
    private GroqTranscricaoAdapter adapter;

    @BeforeEach
    void iniciar() {
        servidor = GroqServidorDeTeste.iniciar();
        servidor.responder(Resposta.json(200, jsonComTexto(TEXTO)));
        adapter = criarAdapter(servidor.endpoint(), CONEXAO, PRAZO);
    }

    @AfterEach
    void encerrar() {
        adapter.close();
        servidor.close();
    }

    private void usar(URI endpoint, Duration conexao, Duration prazo) {
        adapter.close();
        adapter = criarAdapter(endpoint, conexao, prazo);
    }

    private static GroqTranscricaoAdapter criarAdapter(URI endpoint, Duration conexao, Duration prazo) {
        return new GroqTranscricaoAdapter(
                new GroqTranscricaoProperties(true, CHAVE, MODELO, endpoint, conexao, prazo));
    }

    private static String jsonComTexto(String texto) {
        return "{\"text\":\"" + texto.replace("\n", "\\n") + "\"}";
    }

    private static String jsonComTamanho(int tamanho) {
        String base = "{\"text\":\"ok\"}";
        return base + " ".repeat(tamanho - base.length());
    }

    private static byte[] audio() {
        byte[] padrao = new byte[3000];
        for (int i = 0; i < padrao.length; i++) {
            padrao[i] = (byte) (i * 31 + 7);
        }
        byte[] armadilha = "\r\n--delimitador-falso\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\nx\r\n"
                .getBytes(StandardCharsets.ISO_8859_1);
        byte[] resultado = Arrays.copyOf(padrao, padrao.length + armadilha.length);
        System.arraycopy(armadilha, 0, resultado, padrao.length, armadilha.length);
        return resultado;
    }

    private RequisicaoRecebida unicaRequisicao() {
        List<RequisicaoRecebida> recebidas = servidor.requisicoes();
        assertEquals(1, recebidas.size());
        return recebidas.get(0);
    }

    private MultipartRecebido multipartDa(RequisicaoRecebida requisicao) {
        return MultipartRecebido.ler(requisicao.cabecalho("Content-Type"), requisicao.corpo());
    }

    private FalhaTranscricaoGroq falhaAoTranscrever() {
        TranscricaoIndisponivelException erro = assertThrows(
                TranscricaoIndisponivelException.class,
                () -> adapter.transcrever(audio(), WEBM));
        assertSemSegredos(erro);
        return assertInstanceOf(FalhaTranscricaoGroq.class, erro.getCause());
    }

    private static void assertSemSegredos(Throwable erro) {
        for (Throwable atual = erro; atual != null; atual = atual.getCause()) {
            String descricao = String.valueOf(atual.getMessage()) + " " + atual;
            assertAll(
                    () -> assertFalse(descricao.contains(CHAVE), descricao),
                    () -> assertFalse(descricao.contains(SEGREDO_DO_FORNECEDOR), descricao),
                    () -> assertFalse(descricao.contains("Bearer"), descricao),
                    () -> assertFalse(descricao.contains("Homem caiu"), descricao));
        }
    }

    private static Resposta erroDoFornecedor(int status) {
        return Resposta.json(status, "{\"error\":{\"message\":\"" + SEGREDO_DO_FORNECEDOR + " Bearer " + CHAVE + "\"}}")
                .com("X-Segredo", SEGREDO_DO_FORNECEDOR);
    }

    @Test
    void implementaAPortaDeSaidaDeTranscricao() {
        assertInstanceOf(ServicoTranscricao.class, adapter);
    }

    @Test
    void retornaOTextoDoCampoTextSemAlteraLo() {
        String texto = adapter.transcrever(audio(), WEBM);

        assertEquals(TEXTO, texto);
    }

    @Test
    void enviaUmaUnicaRequisicaoPostParaOEndpointConfigurado() {
        adapter.transcrever(audio(), WEBM);

        RequisicaoRecebida requisicao = unicaRequisicao();
        assertAll(
                () -> assertEquals("POST", requisicao.metodo()),
                () -> assertEquals(GroqServidorDeTeste.CAMINHO, requisicao.caminho()));
    }

    @Test
    void enviaMultipartComExatamenteOsCamposEsperadosEOModeloFixo() {
        adapter.transcrever(audio(), WEBM);

        MultipartRecebido multipart = multipartDa(unicaRequisicao());
        assertAll(
                () -> assertEquals(
                        Set.of("file", "model", "language", "response_format", "temperature"),
                        Set.copyOf(multipart.nomes())),
                () -> assertEquals(5, multipart.partes().size()),
                () -> assertEquals("whisper-large-v3-turbo", multipart.parte("model").texto()),
                () -> assertEquals("pt", multipart.parte("language").texto()),
                () -> assertEquals("json", multipart.parte("response_format").texto()),
                () -> assertEquals("0", multipart.parte("temperature").texto()));
    }

    @ParameterizedTest
    @CsvSource({
            "audio/webm, audio.webm",
            "audio/mp4, audio.mp4",
            "audio/ogg, audio.ogg"
    })
    void enviaOAudioIntegroComNomeTecnicoFixoEContentTypeCoerente(String formato, String nomeEsperado) {
        byte[] original = audio();

        adapter.transcrever(original, formato);

        Parte arquivo = multipartDa(unicaRequisicao()).parte("file");
        assertAll(
                () -> assertEquals(nomeEsperado, arquivo.nomeDoArquivo()),
                () -> assertEquals(formato, arquivo.contentType()),
                () -> assertArrayEquals(original, arquivo.conteudo()));
    }

    @Test
    void naoAlteraOArrayRecebido() {
        byte[] original = audio();
        byte[] copia = original.clone();

        adapter.transcrever(original, WEBM);

        assertArrayEquals(copia, original);
    }

    @Test
    void enviaContentTypeMultipartComBoundaryEAceitaJson() {
        adapter.transcrever(audio(), WEBM);

        RequisicaoRecebida requisicao = unicaRequisicao();
        assertAll(
                () -> assertTrue(requisicao.cabecalho("Content-Type").startsWith("multipart/form-data; boundary=")),
                () -> assertEquals("application/json", requisicao.cabecalho("Accept")),
                () -> assertEquals(
                        String.valueOf(requisicao.corpo().length), requisicao.cabecalho("Content-Length")));
    }

    @Test
    void autenticaComBearerDaChaveConfigurada() {
        adapter.transcrever(audio(), WEBM);

        assertEquals("Bearer " + CHAVE, unicaRequisicao().cabecalho("Authorization"));
    }

    @Test
    void naoEnviaCookiesNemCabecalhosAlemDosNecessarios() {
        adapter.transcrever(audio(), WEBM);

        Set<String> recebidos = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        recebidos.addAll(unicaRequisicao().cabecalhos().keySet());
        assertTrue(CABECALHOS_PERMITIDOS.containsAll(recebidos), recebidos.toString());
    }

    @Test
    void naoReenviaCookieDefinidoPeloFornecedor() {
        servidor.responder(Resposta.json(200, jsonComTexto(TEXTO)).com("Set-Cookie", "sessao=abc123; Path=/"));

        adapter.transcrever(audio(), WEBM);
        adapter.transcrever(audio(), WEBM);

        List<RequisicaoRecebida> recebidas = servidor.requisicoes();
        assertAll(
                () -> assertEquals(2, recebidas.size()),
                () -> assertNull(recebidas.get(1).cabecalho("Cookie")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "application/json",
            "application/json; charset=utf-8",
            "application/json;charset=UTF-8",
            "Application/JSON"
    })
    void aceitaContentTypeJsonDaResposta(String contentType) {
        servidor.responder(new Resposta(200, Map.of("Content-Type", contentType),
                jsonComTexto("Texto com acentuação: ação").getBytes(StandardCharsets.UTF_8)));

        assertEquals("Texto com acentuação: ação", adapter.transcrever(audio(), WEBM));
    }

    @Test
    void devolveTextoVazioSemJulgarSuaUtilidade() {
        servidor.responder(Resposta.json(200, "{\"text\":\"\"}"));

        assertEquals("", adapter.transcrever(audio(), WEBM));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"text\":null}",
            "{\"text\":123}",
            "{\"text\":true}",
            "{\"text\":{\"a\":1}}",
            "{\"text\":[\"x\"]}",
            "{\"texto\":\"x\"}",
            "[]",
            "\"texto solto\"",
            "null",
            "{\"text\":\"incompleto\"",
            "isto nao e json",
            ""
    })
    void rejeitaCorpoSemCampoTextTextual(String corpo) {
        servidor.responder(Resposta.json(200, corpo));

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertEquals(Categoria.RESPOSTA_INVALIDA, falha.categoria()),
                () -> assertEquals(1, servidor.requisicoes().size()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"text/html", "text/plain", "application/xml"})
    void rejeitaContentTypeIncompativelDaResposta(String contentType) {
        servidor.responder(new Resposta(200, Map.of("Content-Type", contentType),
                jsonComTexto(TEXTO).getBytes(StandardCharsets.UTF_8)));

        assertEquals(Categoria.RESPOSTA_INVALIDA, falhaAoTranscrever().categoria());
    }

    @Test
    void rejeitaRespostaSemContentType() {
        servidor.responder(new Resposta(200, Map.of(), jsonComTexto(TEXTO).getBytes(StandardCharsets.UTF_8)));

        assertEquals(Categoria.RESPOSTA_INVALIDA, falhaAoTranscrever().categoria());
    }

    @Test
    void aceitaRespostaNoLimiteExatoDeSessentaEQuatroKibibytes() {
        servidor.responder(Resposta.json(200, jsonComTamanho(LIMITE_DA_RESPOSTA)));

        assertEquals("ok", adapter.transcrever(audio(), WEBM));
    }

    @Test
    void rejeitaRespostaComTamanhoDeclaradoAcimaDoLimite() {
        servidor.responder(Resposta.json(200, jsonComTamanho(LIMITE_DA_RESPOSTA + 1)));

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertEquals(Categoria.RESPOSTA_EXCESSIVA, falha.categoria());
    }

    @Test
    void interrompeALeituraDeRespostaSemTamanhoDeclaradoQueExcedeOLimite() {
        long totalOferecido = 64L * 1024 * 1024;
        AtomicLong enviados = new AtomicLong();
        servidor.responder(GroqServidorDeTeste.corpoEmPartesSemTamanhoDeclarado(
                "application/json", totalOferecido, enviados));

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertEquals(Categoria.RESPOSTA_EXCESSIVA, falha.categoria()),
                () -> assertTrue(enviados.get() < totalOferecido / 2, "enviados: " + enviados.get()));
    }

    @ParameterizedTest
    @CsvSource({
            "400, REQUISICAO_REJEITADA",
            "404, REQUISICAO_REJEITADA",
            "413, REQUISICAO_REJEITADA",
            "422, REQUISICAO_REJEITADA",
            "401, CREDENCIAL_REJEITADA",
            "403, CREDENCIAL_REJEITADA",
            "429, LIMITE_EXCEDIDO",
            "500, FORNECEDOR_INDISPONIVEL",
            "502, FORNECEDOR_INDISPONIVEL",
            "503, FORNECEDOR_INDISPONIVEL",
            "504, FORNECEDOR_INDISPONIVEL"
    })
    void classificaErrosDoFornecedorSemRepetirNemVazarDetalhes(int status, Categoria esperada) {
        servidor.responder(erroDoFornecedor(status));

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertEquals(esperada, falha.categoria()),
                () -> assertEquals(1, servidor.requisicoes().size()));
    }

    @ParameterizedTest
    @CsvSource({"201", "202", "204"})
    void tratamComoInvalidaQualquerRespostaDeSucessoDiferenteDe200(int status) {
        servidor.responder(Resposta.json(status, jsonComTexto(TEXTO)));

        assertEquals(Categoria.RESPOSTA_INVALIDA, falhaAoTranscrever().categoria());
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 302, 303, 307, 308})
    void naoSegueRedirecionamentoNemReenviaCredencialParaOutroDestino(int status) {
        try (GroqServidorDeTeste alvo = GroqServidorDeTeste.iniciar()) {
            alvo.responder(Resposta.json(200, jsonComTexto(TEXTO)));
            servidor.responder(Resposta.vazia(status).com("Location", alvo.endpoint().toString()));

            FalhaTranscricaoGroq falha = falhaAoTranscrever();

            assertAll(
                    () -> assertEquals(Categoria.REDIRECIONAMENTO_NAO_AUTORIZADO, falha.categoria()),
                    () -> assertEquals(1, servidor.requisicoes().size()),
                    () -> assertTrue(alvo.requisicoes().isEmpty()));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "7, 7",
            "0, 0",
            "86400, 3600",
            "99999999999999999999, 3600"
    })
    void interpretaRetryAfterEmSegundosLimitandoOValor(String cabecalho, long segundosEsperados) {
        servidor.responder(erroDoFornecedor(429).com("Retry-After", cabecalho));

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertEquals(Categoria.LIMITE_EXCEDIDO, falha.categoria()),
                () -> assertEquals(Optional.of(Duration.ofSeconds(segundosEsperados)), falha.retryAfter()),
                () -> assertEquals(1, servidor.requisicoes().size()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "-5", "1.5", "Wed, 21 Oct 2015 07:28:00 GMT", "7 segundos"})
    void ignoraRetryAfterQueNaoSejaInteiroNaoNegativo(String cabecalho) {
        servidor.responder(erroDoFornecedor(429).com("Retry-After", cabecalho));

        assertEquals(Optional.empty(), falhaAoTranscrever().retryAfter());
    }

    @Test
    void naoAssumeRetryAfterQuandoOFornecedorNaoInformar() {
        servidor.responder(erroDoFornecedor(429));

        assertEquals(Optional.empty(), falhaAoTranscrever().retryAfter());
    }

    @Test
    void interpretaRetryAfterTambemNaIndisponibilidadeDoFornecedor() {
        servidor.responder(erroDoFornecedor(503).com("Retry-After", "5"));

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertEquals(Categoria.FORNECEDOR_INDISPONIVEL, falha.categoria()),
                () -> assertEquals(Optional.of(Duration.ofSeconds(5)), falha.retryAfter()));
    }

    @Test
    void esgotaOPrazoQuandoOFornecedorNaoResponde() {
        usar(servidor.endpoint(), CONEXAO, PRAZO_CURTO);
        servidor.responder(troca -> {
            sleep(5_000);
            GroqServidorDeTeste.escrever(Resposta.json(200, jsonComTexto(TEXTO))).tratar(troca);
        });

        long inicio = System.nanoTime();
        FalhaTranscricaoGroq falha = falhaAoTranscrever();
        long decorrido = milissegundosDesde(inicio);

        assertAll(
                () -> assertEquals(Categoria.TEMPO_ESGOTADO, falha.categoria()),
                () -> assertTrue(decorrido < TETO_DE_ESPERA_EM_MILISSEGUNDOS, "decorrido: " + decorrido),
                () -> assertEquals(1, servidor.requisicoes().size()));
    }

    @Test
    void oPrazoTotalTambemCobreALeituraLentaDoCorpo() {
        usar(servidor.endpoint(), CONEXAO, PRAZO_CURTO);
        servidor.responder(troca -> {
            troca.getResponseHeaders().add("Content-Type", "application/json");
            troca.sendResponseHeaders(200, 0);
            try (OutputStream saida = troca.getResponseBody()) {
                saida.write('{');
                saida.flush();
                for (int i = 0; i < 100; i++) {
                    sleep(100);
                    saida.write(' ');
                    saida.flush();
                }
            }
        });

        long inicio = System.nanoTime();
        FalhaTranscricaoGroq falha = falhaAoTranscrever();
        long decorrido = milissegundosDesde(inicio);

        assertAll(
                () -> assertEquals(Categoria.TEMPO_ESGOTADO, falha.categoria()),
                () -> assertTrue(decorrido < TETO_DE_ESPERA_EM_MILISSEGUNDOS, "decorrido: " + decorrido),
                () -> assertEquals(1, servidor.requisicoes().size()));
    }

    @Test
    void classificaConexaoRecusadaComoFalhaDeConexaoSemRepetir() throws IOException {
        URI fechado = enderecoSemServico();
        usar(fechado, CONEXAO, PRAZO);

        assertEquals(Categoria.CONEXAO, falhaAoTranscrever().categoria());
    }

    @Test
    void classificaFalhaDeTlsComoFalhaDeConexaoSemEnviarCredencialEmTextoPuro() {
        URI tlsContraServidorSemTls = URI.create("https://127.0.0.1:" + servidor.endpoint().getPort()
                + GroqServidorDeTeste.CAMINHO);
        usar(tlsContraServidorSemTls, CONEXAO, PRAZO);

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertEquals(Categoria.CONEXAO, falha.categoria()),
                () -> assertTrue(servidor.requisicoes().isEmpty()));
    }

    @Test
    void classificaConexaoEncerradaAntesDaRespostaSemRepetir() {
        servidor.responder(troca -> troca.close());

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertEquals(Categoria.CONEXAO, falha.categoria()),
                () -> assertEquals(1, servidor.requisicoes().size()));
    }

    @Test
    void classificaConexaoEncerradaNoMeioDoCorpoSemRepetir() {
        servidor.responder(troca -> {
            troca.getResponseHeaders().add("Content-Type", "application/json");
            troca.sendResponseHeaders(200, 1000);
            troca.getResponseBody().write("{\"text\":".getBytes(StandardCharsets.UTF_8));
            troca.getResponseBody().flush();
            troca.close();
        });

        FalhaTranscricaoGroq falha = falhaAoTranscrever();

        assertAll(
                () -> assertEquals(Categoria.CONEXAO, falha.categoria()),
                () -> assertEquals(1, servidor.requisicoes().size()));
    }

    @Test
    void preservaAInterrupcaoDaThreadEClassificaComoIndisponivel() throws InterruptedException {
        servidor.responder(troca -> sleep(5_000));
        AtomicReference<Throwable> erro = new AtomicReference<>();
        AtomicBoolean interrompidaAoSair = new AtomicBoolean();
        Thread chamador = new Thread(() -> {
            try {
                adapter.transcrever(audio(), WEBM);
            } catch (Throwable falha) {
                erro.set(falha);
            }
            interrompidaAoSair.set(Thread.currentThread().isInterrupted());
        }, "chamador-interrompido");
        chamador.start();
        aguardarRequisicaoNoServidor();

        chamador.interrupt();
        chamador.join(3_000);

        assertAll(
                () -> assertFalse(chamador.isAlive()),
                () -> assertTrue(interrompidaAoSair.get()),
                () -> assertInstanceOf(TranscricaoIndisponivelException.class, erro.get()),
                () -> assertEquals(
                        Categoria.INTERROMPIDA,
                        assertInstanceOf(FalhaTranscricaoGroq.class, erro.get().getCause()).categoria()));
    }

    @Test
    void naoMascaraErroDeProgramacaoComoIndisponibilidade() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class, () -> adapter.transcrever(null, WEBM)),
                () -> assertThrows(IllegalArgumentException.class, () -> adapter.transcrever(new byte[0], WEBM)),
                () -> assertThrows(IllegalArgumentException.class, () -> adapter.transcrever(audio(), null)),
                () -> assertThrows(IllegalArgumentException.class, () -> adapter.transcrever(audio(), "audio/wav")),
                () -> assertThrows(IllegalArgumentException.class, () -> adapter.transcrever(audio(), "AUDIO/WEBM")),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> adapter.transcrever(audio(), "audio/webm;codecs=opus")),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> adapter.transcrever(new byte[TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES + 1], WEBM)),
                () -> assertTrue(servidor.requisicoes().isEmpty()));
    }

    @Test
    void aceitaOTamanhoMaximoDoCasoDeUso() {
        adapter.transcrever(new byte[TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES], WEBM);

        Parte arquivo = multipartDa(unicaRequisicao()).parte("file");
        assertEquals(TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES, arquivo.conteudo().length);
    }

    @Test
    void naoVazaChaveNemCorpoDeErroNemTextoNasExcecoes() {
        servidor.responder(erroDoFornecedor(401));

        TranscricaoIndisponivelException erro = assertThrows(
                TranscricaoIndisponivelException.class, () -> adapter.transcrever(audio(), WEBM));

        assertSemSegredos(erro);
        assertEquals("Serviço de transcrição indisponível", erro.getMessage());
    }

    private void aguardarRequisicaoNoServidor() throws InterruptedException {
        long limite = System.nanoTime() + Duration.ofSeconds(3).toNanos();
        while (servidor.requisicoes().isEmpty() && System.nanoTime() < limite) {
            Thread.sleep(10);
        }
        assertFalse(servidor.requisicoes().isEmpty());
    }

    private static URI enderecoSemServico() throws IOException {
        try (ServerSocket reserva = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return URI.create("http://127.0.0.1:" + reserva.getLocalPort() + GroqServidorDeTeste.CAMINHO);
        }
    }

    private static long milissegundosDesde(long inicio) {
        return Duration.ofNanos(System.nanoTime() - inicio).toMillis();
    }

    private static void sleep(long milissegundos) {
        try {
            Thread.sleep(milissegundos);
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
        }
    }
}
