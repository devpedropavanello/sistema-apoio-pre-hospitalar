package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import java.util.stream.Stream;

import javax.sql.DataSource;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.filter.OncePerRequestFilter;
import org.testcontainers.postgresql.PostgreSQLContainer;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoEstruturacaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini.GeminiEstruturacaoAdapter;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.estruturacao.gemini.enabled=true",
                "app.estruturacao.gemini.api-key=chave-ficticia-gemini-0001",
                "app.estruturacao.gemini.model=" + GeminiSimuladoLocal.MODELO_FICTICIO,
                "app.estruturacao.gemini.timeout=2s",
                "app.estruturacao.http.max-concurrent=1",
                "app.estruturacao.http.max-per-minute=60",
                "app.estruturacao.http.max-per-day=1000"
        })
@Import({TestcontainersConfiguration.class, EstruturacaoRelatoProtegidaIntegrationTest.ObservacaoDeComposicao.class})
class EstruturacaoRelatoProtegidaIntegrationTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String CHAVE_DO_FORNECEDOR = "chave-ficticia-gemini-0001";
    private static final String TELEFONE = "+5511999990001";
    private static final String ENDERECO = "Rua Sintética SENTINELA-ENDERECO, 100";
    private static final String DESCRICAO_A =
            "Homem caiu da moto 🚑 e está sangrando muito da perna. Disse que não tem falta de ar.";
    private static final String DESCRICAO_B = "Mulher com dor de cabeça forte SENTINELA-OUTRA-OCORRENCIA.";
    private static final String CANDIDATO_A = """
            {"queixaPrincipal":{"estado":"INFORMADO","citacoes":["caiu da moto"]},
             "achados":[
              {"codigo":"SANGRAMENTO","estado":"AFIRMADO","citacoes":["sangrando muito da perna"]},
              {"codigo":"DIFICULDADE_RESPIRATORIA","estado":"NEGADO_EXPLICITAMENTE","citacoes":["não tem falta de ar"]}],
             "ambiguidades":[]}""";
    private static final String INSERT = """
            INSERT INTO ocorrencias
                (id, descricao, telefone_contato, latitude, longitude, endereco_informado, status, registrada_em)
            VALUES (?, ?, ?, ?::double precision, ?::double precision, ?::text, 'RECEBIDA', ?::timestamptz)
            """;

    private static final ChaveRsaSintetica CONFIAVEL = ChaveRsaSintetica.gerar("chave-confiavel-estruturacao-it");
    private static final JwksServidorDeTeste JWKS = JwksServidorDeTeste.iniciar();
    private static final GeminiSimuladoLocal GEMINI = GeminiSimuladoLocal.iniciar();
    private static final JsonMapper MAPEADOR = JsonMapper.builder().build();

    static final class Observador {

        final AtomicInteger consultas = new AtomicInteger();
        final List<String> chamadasAoFornecedor = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger leiturasDoCorpo = new AtomicInteger();
        final AtomicInteger processamentoMultipart = new AtomicInteger();
        volatile IntSupplier conexoesAtivas = () -> -1;

        void reiniciar() {
            consultas.set(0);
            chamadasAoFornecedor.clear();
            leiturasDoCorpo.set(0);
            processamentoMultipart.set(0);
        }
    }

    private static final Observador OBSERVADOR = new Observador();

    @TestConfiguration(proxyBeanMethods = false)
    static class ObservacaoDeComposicao {

        @Bean
        FilterRegistrationBean<ObservadorDeLeituraDoCorpo> observadorDeLeituraDoCorpo() {
            FilterRegistrationBean<ObservadorDeLeituraDoCorpo> registro =
                    new FilterRegistrationBean<>(new ObservadorDeLeituraDoCorpo());
            registro.addUrlPatterns("/api/v1/ocorrencias/*");
            registro.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registro;
        }

        @Bean
        static BeanPostProcessor observadorDeComposicao() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String nome) throws BeansException {
                    if (bean instanceof ConsultarOcorrenciaUseCase consulta) {
                        return (ConsultarOcorrenciaUseCase) id -> {
                            OBSERVADOR.consultas.incrementAndGet();
                            return consulta.consultar(id);
                        };
                    }
                    if (bean instanceof GeminiEstruturacaoAdapter adaptador) {
                        return new FornecedorObservado(adaptador);
                    }
                    return bean;
                }
            };
        }
    }

    static final class ObservadorDeLeituraDoCorpo extends OncePerRequestFilter {

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            chain.doFilter(new RequisicaoObservada(request), response);
        }
    }

    static final class RequisicaoObservada extends HttpServletRequestWrapper {

        RequisicaoObservada(HttpServletRequest request) {
            super(request);
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            OBSERVADOR.leiturasDoCorpo.incrementAndGet();
            return super.getInputStream();
        }

        @Override
        public java.io.BufferedReader getReader() throws IOException {
            OBSERVADOR.leiturasDoCorpo.incrementAndGet();
            return super.getReader();
        }

        @Override
        public Collection<Part> getParts() throws IOException, ServletException {
            OBSERVADOR.leiturasDoCorpo.incrementAndGet();
            OBSERVADOR.processamentoMultipart.incrementAndGet();
            return super.getParts();
        }

        @Override
        public Part getPart(String name) throws IOException, ServletException {
            OBSERVADOR.leiturasDoCorpo.incrementAndGet();
            OBSERVADOR.processamentoMultipart.incrementAndGet();
            return super.getPart(name);
        }

        @Override
        public String getParameter(String name) {
            OBSERVADOR.leiturasDoCorpo.incrementAndGet();
            return super.getParameter(name);
        }

        @Override
        public Map<String, String[]> getParameterMap() {
            OBSERVADOR.leiturasDoCorpo.incrementAndGet();
            return super.getParameterMap();
        }

        @Override
        public java.util.Enumeration<String> getParameterNames() {
            OBSERVADOR.leiturasDoCorpo.incrementAndGet();
            return super.getParameterNames();
        }

        @Override
        public String[] getParameterValues(String name) {
            OBSERVADOR.leiturasDoCorpo.incrementAndGet();
            return super.getParameterValues(name);
        }
    }

    static final class FornecedorObservado implements ServicoEstruturacaoRelato, AutoCloseable {

        private final GeminiEstruturacaoAdapter delegado;

        FornecedorObservado(GeminiEstruturacaoAdapter delegado) {
            this.delegado = delegado;
        }

        @Override
        public ExtracaoRelato extrair(String descricao) {
            OBSERVADOR.chamadasAoFornecedor.add(
                    "transacaoAtiva=" + TransactionSynchronizationManager.isActualTransactionActive()
                            + ";conexoesAtivas=" + OBSERVADOR.conexoesAtivas.getAsInt());
            return delegado.extrair(descricao);
        }

        @Override
        public void close() {
            delegado.close();
        }
    }

    @LocalServerPort
    private int porta;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    private HttpClient cliente;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry registro) {
        JWKS.registrarUriEm(registro);
        registro.add("app.estruturacao.gemini.endpoint", () -> GEMINI.endpoint().toString());
    }

    @AfterAll
    static void encerrarServidores() {
        JWKS.close();
        GEMINI.close();
    }

    @BeforeEach
    void prepararAmbienteIsolado() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        TestcontainersConfiguration.verificarDataSource(container, dataSource);
        assertEquals(LOOPBACK, GEMINI.endpoint().getHost());
        jdbc.update("DELETE FROM ocorrencias");
        JWKS.restaurar();
        JWKS.publicar(CONFIAVEL.publica());
        GEMINI.reiniciar();
        OBSERVADOR.reiniciar();
        OBSERVADOR.conexoesAtivas = () -> dataSource instanceof HikariDataSource hikari
                ? hikari.getHikariPoolMXBean().getActiveConnections()
                : -1;
        cliente = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    @AfterEach
    void limparBancoDescartavel() {
        cliente.close();
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        jdbc.update("DELETE FROM ocorrencias");
    }

    @Test
    void cadeiaCompletaDevolveOContratoV1ComPosicoesUnicodeEEnviaSomenteADescricaoAoFornecedor() throws Exception {
        UUID idA = inserir(DESCRICAO_A);
        UUID idB = inserir(DESCRICAO_B);
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));

        HttpResponse<String> resposta = estruturar(idA, tokenCom("REGULADOR"));

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertTrue(resposta.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        String corpo = resposta.body();
        assertEquals(Set.of("tipoContrato", "versaoContrato", "processadoEm", "queixaPrincipal", "achados",
                "pendencias"), JsonPath.<Map<String, Object>>read(corpo, "$").keySet());
        assertEquals("ESTRUTURACAO_RELATO", JsonPath.<String>read(corpo, "$.tipoContrato"));
        assertEquals(1, JsonPath.<Integer>read(corpo, "$.versaoContrato"));
        assertTrue(JsonPath.<String>read(corpo, "$.processadoEm")
                .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,6})?Z"));
        assertEquals("INFORMADO", JsonPath.<String>read(corpo, "$.queixaPrincipal.estado"));
        assertEquals("caiu da moto", JsonPath.<String>read(corpo, "$.queixaPrincipal.valor"));
        assertEquals(6, JsonPath.<Integer>read(corpo, "$.queixaPrincipal.evidencias[0].inicio"));
        assertEquals(18, JsonPath.<Integer>read(corpo, "$.queixaPrincipal.evidencias[0].fim"));
        assertEquals(List.of("SANGRAMENTO", "DIFICULDADE_RESPIRATORIA", "ALTERACAO_RESPONSIVIDADE"),
                JsonPath.<List<String>>read(corpo, "$.achados[*].codigo"));
        assertEquals(List.of("AFIRMADO", "NEGADO_EXPLICITAMENTE", "NAO_INFORMADO"),
                JsonPath.<List<String>>read(corpo, "$.achados[*].estado"));
        assertEquals(28, JsonPath.<List<Integer>>read(corpo,
                "$.achados[?(@.codigo=='SANGRAMENTO')].evidencias[0].inicio").get(0));
        assertEquals(52, JsonPath.<List<Integer>>read(corpo,
                "$.achados[?(@.codigo=='SANGRAMENTO')].evidencias[0].fim").get(0));
        assertEquals(64, JsonPath.<List<Integer>>read(corpo,
                "$.achados[?(@.estado=='NEGADO_EXPLICITAMENTE')].evidencias[0].inicio").get(0));
        assertEquals(List.of(), JsonPath.<List<Object>>read(corpo, "$.pendencias"));
        assertFalse(corpo.contains(TELEFONE));
        assertFalse(corpo.contains("SENTINELA-ENDERECO"));
        assertFalse(corpo.contains(idA.toString()));
        assertFalse(corpo.contains(idB.toString()));
        assertFalse(corpo.contains(CHAVE_DO_FORNECEDOR));
        assertFalse(corpo.contains(DESCRICAO_A));
        assertFalse(corpo.toLowerCase().contains("gravidade"));
        assertFalse(corpo.toLowerCase().contains("diagnostico"));
        assertFalse(corpo.toLowerCase().contains("candidates"));

        assertEquals(1, GEMINI.requisicoes().size());
        GeminiSimuladoLocal.RequisicaoRecebida enviada = GEMINI.requisicoes().get(0);
        assertEquals("POST", enviada.metodo());
        assertTrue(enviada.caminho().startsWith(GeminiSimuladoLocal.CAMINHO_ESPERADO), enviada.caminho());
        assertEquals(CHAVE_DO_FORNECEDOR, enviada.cabecalho("x-goog-api-key"));
        var partes = MAPEADOR.readTree(enviada.corpo()).get("contents").get(0).get("parts");
        assertEquals(2, partes.size());
        assertEquals(DESCRICAO_A, partes.get(1).get("text").stringValue());
        for (String proibido : List.of(TELEFONE, "SENTINELA-ENDERECO", idA.toString(), idB.toString(),
                "SENTINELA-OUTRA-OCORRENCIA", "RECEBIDA", "REGULADOR", "sujeito-sintetico", "-23.55", "-46.63")) {
            assertFalse(enviada.corpo().contains(proibido), proibido);
        }
        assertEquals(1, OBSERVADOR.consultas.get());
    }

    @Test
    void estruturaOcorrenciaAvaliadaUsandoSomenteASuaDescricaoENaoMisturaComOutraOcorrencia() throws Exception {
        UUID idA = inserir(DESCRICAO_A);
        UUID idB = inserir(DESCRICAO_B);
        HttpResponse<String> avaliacao = enviar("POST", "/api/v1/ocorrencias/" + idB + "/avaliacao",
                tokenCom("REGULADOR"), "{\"observacoes\":\"Avaliação manual sintética.\"}");
        assertEquals(200, avaliacao.statusCode(), avaliacao.body());
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(
                "{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"dor de cabeça forte\"]},"
                        + "\"achados\":[],\"ambiguidades\":[]}"));

        HttpResponse<String> resposta = estruturar(idB, tokenCom("REGULADOR"));

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals("dor de cabeça forte", JsonPath.<String>read(resposta.body(), "$.queixaPrincipal.valor"));
        assertEquals(1, GEMINI.requisicoes().size());
        assertTrue(GEMINI.requisicoes().get(0).corpo().contains("SENTINELA-OUTRA-OCORRENCIA"));
        assertFalse(GEMINI.requisicoes().get(0).corpo().contains("caiu da moto"));
        assertEquals("AVALIADA", jdbc.queryForObject("SELECT status FROM ocorrencias WHERE id = ?", String.class, idB));
        assertEquals("RECEBIDA", jdbc.queryForObject("SELECT status FROM ocorrencias WHERE id = ?", String.class, idA));
    }

    @Test
    void oFornecedorEInvocadoForaDeTransacaoESemConexaoDeBancoOcupada() throws Exception {
        UUID id = inserir(DESCRICAO_A);
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));

        assertEquals(200, estruturar(id, tokenCom("REGULADOR")).statusCode());

        assertEquals(List.of("transacaoAtiva=false;conexoesAtivas=0"), OBSERVADOR.chamadasAoFornecedor);
    }

    @Test
    void naoPersisteEstruturacaoNemModificaNenhumaOcorrencia() throws Exception {
        UUID idA = inserir(DESCRICAO_A);
        UUID idB = inserir(DESCRICAO_B);
        enviar("POST", "/api/v1/ocorrencias/" + idB + "/avaliacao", tokenCom("REGULADOR"),
                "{\"observacoes\":\"Avaliação manual sintética.\"}");
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));
        List<Map<String, Object>> antes = instantaneoDasOcorrencias();
        List<String> tabelasAntes = tabelas();

        assertEquals(200, estruturar(idA, tokenCom("REGULADOR")).statusCode());
        assertEquals(200, estruturar(idA, tokenCom("CENTRAL", "REGULADOR")).statusCode());
        GEMINI.comportar(GeminiSimuladoLocal.responderJson(500, "{}"));
        assertEquals(503, estruturar(idB, tokenCom("REGULADOR")).statusCode());

        assertEquals(antes, instantaneoDasOcorrencias());
        assertEquals(tabelasAntes, tabelas());
    }

    @Test
    void somenteReguladorExecutaENenhumaRejeicaoDeSegurancaConsultaOBancoNemAcionaOFornecedor() throws Exception {
        UUID id = inserir(DESCRICAO_A);
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));

        assertEquals(401, estruturar(id, null).statusCode());
        assertEquals(401, estruturar(id, "a.b.c").statusCode());
        assertEquals(403, estruturar(id, tokenCom("CENTRAL")).statusCode());
        assertEquals(403, estruturar(id, tokenCom()).statusCode());
        assertEquals(403, estruturar(id, tokenCom("MEDICO")).statusCode());
        HttpResponse<String> outroClient = estruturar(id, JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidas()
                .claim("resource_access", Map.of("outro-client", Map.of("roles", List.of("REGULADOR"))))));
        assertEquals(403, outroClient.statusCode());
        assertEquals(401, estruturar(id, JwtsAssinados.rs256(CONFIAVEL,
                JwtsAssinados.claimsValidasComPapeis("REGULADOR").claim("acr", "1"))).statusCode());
        assertEquals("no-store", outroClient.headers().firstValue("Cache-Control").orElseThrow());

        assertEquals(0, OBSERVADOR.consultas.get());
        assertEquals(0, GEMINI.requisicoes().size());
        assertTrue(OBSERVADOR.chamadasAoFornecedor.isEmpty());

        assertEquals(200, estruturar(id, tokenCom("REGULADOR")).statusCode());
        assertEquals(1, OBSERVADOR.consultas.get());
        assertEquals(1, GEMINI.requisicoes().size());
    }

    @Test
    void ocorrenciaInexistenteRecebe404SemAcionarOFornecedor() throws Exception {
        HttpResponse<String> resposta = estruturar(UUID.randomUUID(), tokenCom("REGULADOR"));

        assertEquals(404, resposta.statusCode(), resposta.body());
        assertEquals("OCORRENCIA_NAO_ENCONTRADA", JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertEquals(0, GEMINI.requisicoes().size());
    }

    @Test
    void identificadorInvalidoRecebe400AntesDaConsulta() throws Exception {
        HttpResponse<String> resposta = enviar("POST", "/api/v1/ocorrencias/abc/estruturacao-relato",
                tokenCom("REGULADOR"), null);

        assertEquals(400, resposta.statusCode(), resposta.body());
        assertEquals("PARAMETRO_INVALIDO", JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertEquals(0, OBSERVADOR.consultas.get());
    }

    @Test
    void acceptIncompativelRecebe406SemConsultarNemAcionarOFornecedor() throws Exception {
        UUID id = inserir(DESCRICAO_A);

        HttpResponse<String> resposta = cliente.send(HttpRequest.newBuilder(uri(id))
                .header("Authorization", "Bearer " + tokenCom("REGULADOR"))
                .header("Accept", "text/plain")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        assertEquals(406, resposta.statusCode(), resposta.body());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(0, GEMINI.requisicoes().size());
    }

    @Test
    void corpoComContentLengthRecebe400SemConsultarNemAcionarOFornecedor() throws Exception {
        UUID id = inserir(DESCRICAO_A);

        HttpResponse<String> resposta = enviar("POST", "/api/v1/ocorrencias/" + id + "/estruturacao-relato",
                tokenCom("REGULADOR"), "{\"descricao\":\"SENTINELA-CLIENTE\"}");

        assertEquals(400, resposta.statusCode(), resposta.body());
        assertEquals("CORPO_NAO_PERMITIDO", JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertFalse(resposta.body().contains("SENTINELA-CLIENTE"));
        assertEquals(0, OBSERVADOR.consultas.get());
        assertEquals(0, GEMINI.requisicoes().size());
    }

    @Test
    void corpoChunkedRecebe400SemMaterializarNemAcionarOFornecedor() throws Exception {
        UUID id = inserir(DESCRICAO_A);
        byte[] corpo = "x".repeat(64 * 1024).getBytes(StandardCharsets.UTF_8);

        HttpResponse<String> resposta = cliente.send(HttpRequest.newBuilder(uri(id))
                .header("Authorization", "Bearer " + tokenCom("REGULADOR"))
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(corpo)))
                .build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        assertEquals(400, resposta.statusCode(), resposta.body());
        assertEquals("CORPO_NAO_PERMITIDO", JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertEquals(0, OBSERVADOR.consultas.get());
        assertEquals(0, GEMINI.requisicoes().size());
    }

    @Test
    void corpoChunkedVazioEAceito() throws Exception {
        UUID id = inserir(DESCRICAO_A);
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));

        HttpResponse<String> resposta = cliente.send(HttpRequest.newBuilder(uri(id))
                .header("Authorization", "Bearer " + tokenCom("REGULADOR"))
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[0])))
                .build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals(1, GEMINI.requisicoes().size());
    }

    private static final String LIMITE_MULTIPART = "limite-sintetico-0001";
    private static final String SENTINELA_MULTIPART = "SENTINELA-MULTIPART";

    static Stream<Arguments> corposMultipart() {
        byte[] arquivo = multipart(parteDeArquivo("anexo", "nota.txt", "text/plain", SENTINELA_MULTIPART));
        byte[] campo = multipart(parteDeCampo("descricao", SENTINELA_MULTIPART));
        byte[] varias = multipart(
                parteDeCampo("descricao", SENTINELA_MULTIPART),
                parteDeArquivo("anexo", "nota.txt", "text/plain", SENTINELA_MULTIPART),
                parteDeArquivo("outro", "binario.bin", "application/octet-stream", "\u0000\u0001\u0002"));
        String formData = "multipart/form-data; boundary=" + LIMITE_MULTIPART;
        String misto = "Multipart/Form-Data; boundary=" + LIMITE_MULTIPART;
        return Stream.of(
                Arguments.of("arquivo pequeno com Content-Length", formData, arquivo, false),
                Arguments.of("campo de formulário com Content-Length", formData, campo, false),
                Arguments.of("várias partes com Content-Length", formData, varias, false),
                Arguments.of("tipo em caixa mista com Content-Length", misto, campo, false),
                Arguments.of("arquivo pequeno chunked", formData, arquivo, true),
                Arguments.of("campo de formulário chunked", formData, campo, true),
                Arguments.of("várias partes chunked", formData, varias, true),
                Arguments.of("tipo em caixa mista chunked", misto, campo, true),
                Arguments.of("tipo multipart/mixed chunked", "multipart/mixed; boundary=" + LIMITE_MULTIPART, campo, true),
                Arguments.of("corpo vazio declarado como multipart", formData, new byte[0], false),
                Arguments.of("multipart sem boundary", "multipart/form-data", campo, true)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposMultipart")
    void multipartRecebe400AntesDoProcessamentoDePartesSemConsultarNemQuotaNemFornecedor(
            String nome, String contentType, byte[] corpo, boolean chunked) throws Exception {
        UUID id = inserir(DESCRICAO_A);
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));

        HttpResponse<String> resposta = enviarCorpo(id, tokenCom("REGULADOR"), contentType, corpo, chunked);

        assertEquals(400, resposta.statusCode(), resposta.body());
        assertEquals("CORPO_NAO_PERMITIDO", JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertTrue(resposta.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
        assertEquals(List.of("no-store"), resposta.headers().allValues("Cache-Control"));
        assertFalse(resposta.body().contains(SENTINELA_MULTIPART));
        assertEquals(0, OBSERVADOR.processamentoMultipart.get(), "partes multipart foram processadas");
        assertEquals(0, OBSERVADOR.consultas.get());
        assertEquals(0, GEMINI.requisicoes().size());
        assertTrue(OBSERVADOR.chamadasAoFornecedor.isEmpty());

        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));
        assertEquals(200, estruturar(id, tokenCom("REGULADOR")).statusCode());
    }

    @Test
    void rejeicaoDeMultipartNaoConsomeQuotaDeAdmissao() throws Exception {
        UUID id = inserir(DESCRICAO_A);
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));
        byte[] corpo = multipart(parteDeCampo("descricao", SENTINELA_MULTIPART));
        String formData = "multipart/form-data; boundary=" + LIMITE_MULTIPART;

        for (int i = 0; i < 80; i++) {
            assertEquals(400, enviarCorpo(id, tokenCom("REGULADOR"), formData, corpo, true).statusCode());
        }

        assertEquals(0, OBSERVADOR.consultas.get());
        assertEquals(0, GEMINI.requisicoes().size());
        assertEquals(200, estruturar(id, tokenCom("REGULADOR")).statusCode());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposNaoMultipart")
    void corpoNaoMultipartNaoVazioRecebe400SemProcessarPartesNemConsultarNemFornecedor(
            String nome, String contentType, byte[] corpo, boolean chunked) throws Exception {
        UUID id = inserir(DESCRICAO_A);
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));

        HttpResponse<String> resposta = enviarCorpo(id, tokenCom("REGULADOR"), contentType, corpo, chunked);

        assertEquals(400, resposta.statusCode(), resposta.body());
        assertEquals("CORPO_NAO_PERMITIDO", JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertEquals(List.of("no-store"), resposta.headers().allValues("Cache-Control"));
        assertEquals(0, OBSERVADOR.processamentoMultipart.get());
        assertEquals(0, OBSERVADOR.consultas.get());
        assertEquals(0, GEMINI.requisicoes().size());
    }

    static Stream<Arguments> corposNaoMultipart() {
        byte[] bytes = "x".repeat(4096).getBytes(StandardCharsets.UTF_8);
        byte[] json = "{\"descricao\":\"SENTINELA-CLIENTE\"}".getBytes(StandardCharsets.UTF_8);
        byte[] formulario = "descricao=SENTINELA-CLIENTE".getBytes(StandardCharsets.UTF_8);
        return Stream.of(
                Arguments.of("octet-stream com Content-Length", "application/octet-stream", bytes, false),
                Arguments.of("octet-stream chunked", "application/octet-stream", bytes, true),
                Arguments.of("JSON com Content-Length", "application/json", json, false),
                Arguments.of("JSON chunked", "application/json", json, true),
                Arguments.of("formulário urlencoded com Content-Length", "application/x-www-form-urlencoded", formulario, false),
                Arguments.of("formulário urlencoded chunked", "application/x-www-form-urlencoded", formulario, true),
                Arguments.of("um único byte chunked sem Content-Type", null, new byte[] {'x'}, true),
                Arguments.of("um único byte com Content-Length sem Content-Type", null, new byte[] {'x'}, false)
        );
    }

    @Test
    void corpoChunkedVazioComTiposComunsContinuaAceito() throws Exception {
        UUID id = inserir(DESCRICAO_A);
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));

        for (String contentType : new String[] {null, "application/json", "application/octet-stream"}) {
            assertEquals(200, enviarCorpo(id, tokenCom("REGULADOR"), contentType, new byte[0], true).statusCode(),
                    String.valueOf(contentType));
        }

        assertEquals(3, GEMINI.requisicoes().size());
    }

    @Test
    void postSemCorpoSeguePeloFluxoNormalSemLerOCorpo() throws Exception {
        UUID id = inserir(DESCRICAO_A);
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));

        assertEquals(200, estruturar(id, tokenCom("REGULADOR")).statusCode());

        assertEquals(0, OBSERVADOR.processamentoMultipart.get());
        assertEquals(1, GEMINI.requisicoes().size());
    }

    @Test
    void multipartNaoAutorizadoRecebe401Ou403SemQueQualquerComponenteLeiaOCorpo() throws Exception {
        UUID id = inserir(DESCRICAO_A);
        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));
        byte[] corpo = multipart(parteDeArquivo("anexo", "nota.txt", "text/plain", SENTINELA_MULTIPART));
        String formData = "multipart/form-data; boundary=" + LIMITE_MULTIPART;

        for (boolean chunked : new boolean[] {false, true}) {
            assertEquals(401, enviarCorpo(id, null, formData, corpo, chunked).statusCode());
            assertEquals(401, enviarCorpo(id, "a.b.c", formData, corpo, chunked).statusCode());
            assertEquals(403, enviarCorpo(id, tokenCom("CENTRAL"), formData, corpo, chunked).statusCode());
            assertEquals(403, enviarCorpo(id, tokenCom(), formData, corpo, chunked).statusCode());
            assertEquals(401, enviarCorpo(id, JwtsAssinados.rs256(CONFIAVEL,
                    JwtsAssinados.claimsValidasComPapeis("REGULADOR").claim("acr", "1")), formData, corpo, chunked)
                    .statusCode());
            assertEquals(403, enviarCorpo(id, JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidas()
                    .claim("resource_access", Map.of("outro-client", Map.of("roles", List.of("REGULADOR"))))),
                    formData, corpo, chunked).statusCode());
        }

        assertEquals(0, OBSERVADOR.leiturasDoCorpo.get(), "o corpo de requisição não autorizada foi lido");
        assertEquals(0, OBSERVADOR.consultas.get());
        assertEquals(0, GEMINI.requisicoes().size());
    }

    @Test
    void metodoECaminhoVizinhosNaoSaoAbrangidosNemAutorizadosComMultipart() throws Exception {
        UUID id = inserir(DESCRICAO_A);
        byte[] corpo = multipart(parteDeCampo("descricao", SENTINELA_MULTIPART));
        String formData = "multipart/form-data; boundary=" + LIMITE_MULTIPART;
        String token = tokenCom("REGULADOR");

        HttpResponse<String> avaliacao = cliente.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + porta
                        + "/api/v1/ocorrencias/" + id + "/avaliacao"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", formData)
                .POST(HttpRequest.BodyPublishers.ofByteArray(corpo)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        HttpResponse<String> sufixo = cliente.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + porta
                        + "/api/v1/ocorrencias/" + id + "/estruturacao-relato/x"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", formData)
                .POST(HttpRequest.BodyPublishers.ofByteArray(corpo)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        assertTrue(avaliacao.statusCode() >= 400);
        assertFalse(avaliacao.body().contains("CORPO_NAO_PERMITIDO"), avaliacao.body());
        assertTrue(sufixo.statusCode() >= 400);
        assertFalse(sufixo.body().contains("CORPO_NAO_PERMITIDO"), sufixo.body());
        assertEquals(0, GEMINI.requisicoes().size());
    }

    private static byte[] parteDeCampo(String nome, String valor) {
        return ("--" + LIMITE_MULTIPART + "\r\nContent-Disposition: form-data; name=\"" + nome + "\"\r\n\r\n" + valor
                + "\r\n").getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] parteDeArquivo(String nome, String arquivo, String tipo, String conteudo) {
        return ("--" + LIMITE_MULTIPART + "\r\nContent-Disposition: form-data; name=\"" + nome + "\"; filename=\""
                + arquivo + "\"\r\nContent-Type: " + tipo + "\r\n\r\n" + conteudo + "\r\n")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] multipart(byte[]... partes) {
        java.io.ByteArrayOutputStream saida = new java.io.ByteArrayOutputStream();
        for (byte[] parte : partes) {
            saida.writeBytes(parte);
        }
        saida.writeBytes(("--" + LIMITE_MULTIPART + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return saida.toByteArray();
    }

    private HttpResponse<String> enviarCorpo(UUID id, String token, String contentType, byte[] corpo, boolean chunked)
            throws IOException, InterruptedException {
        HttpRequest.Builder construtor = HttpRequest.newBuilder(uri(id)).timeout(Duration.ofSeconds(20));
        if (token != null) {
            construtor.header("Authorization", "Bearer " + token);
        }
        if (contentType != null) {
            construtor.header("Content-Type", contentType);
        }
        construtor.POST(chunked
                ? HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(corpo))
                : HttpRequest.BodyPublishers.ofByteArray(corpo));
        return cliente.send(construtor.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("falhasDoFornecedor")
    void falhasDoFornecedorNaoGeramResultadoFicticioNemRetentativaELiberamAVaga(
            String nome, GeminiSimuladoLocal.Comportamento comportamento, int statusEsperado, String codigoEsperado)
            throws Exception {
        UUID id = inserir(DESCRICAO_A);
        List<Map<String, Object>> antes = instantaneoDasOcorrencias();
        GEMINI.comportar(comportamento);

        HttpResponse<String> resposta = estruturar(id, tokenCom("REGULADOR"));

        assertEquals(statusEsperado, resposta.statusCode(), resposta.body());
        assertTrue(resposta.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(codigoEsperado, JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertTrue(Set.of("type", "title", "status", "detail", "instance", "campo", "codigo")
                .containsAll(JsonPath.<Map<String, Object>>read(resposta.body(), "$").keySet()));
        for (String proibido : List.of("tipoContrato", "queixaPrincipal", "achados", DESCRICAO_A, CHAVE_DO_FORNECEDOR,
                "caiu da moto", "SENTINELA-SDK", TELEFONE, "candidates")) {
            assertFalse(resposta.body().contains(proibido), proibido);
        }
        assertEquals(1, GEMINI.requisicoes().size());
        assertEquals(antes, instantaneoDasOcorrencias());

        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));
        assertEquals(200, estruturar(id, tokenCom("REGULADOR")).statusCode());
    }

    static Stream<Arguments> falhasDoFornecedor() {
        String corpoEnorme = "{\"candidates\":[{\"x\":\"" + "a".repeat(300 * 1024) + "\"}]}";
        return Stream.of(
                Arguments.of("candidato com citação inexistente",
                        GeminiSimuladoLocal.responderCandidato(
                                "{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"texto que não existe SENTINELA-SDK\"]},"
                                        + "\"achados\":[],\"ambiguidades\":[]}"),
                        502, "EXTRACAO_INVALIDA"),
                Arguments.of("candidato malformado",
                        GeminiSimuladoLocal.responderCandidato("{\"queixaPrincipal\": SENTINELA-SDK"),
                        502, "EXTRACAO_INVALIDA"),
                Arguments.of("campo desconhecido no candidato",
                        GeminiSimuladoLocal.responderCandidato(
                                "{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},"
                                        + "\"achados\":[],\"ambiguidades\":[],\"gravidade\":\"ALTA\"}"),
                        502, "EXTRACAO_INVALIDA"),
                Arguments.of("resposta bloqueada",
                        GeminiSimuladoLocal.responderJson(200, GeminiSimuladoLocal.envelope("SAFETY", "{}")),
                        502, "EXTRACAO_INVALIDA"),
                Arguments.of("resposta incompleta",
                        GeminiSimuladoLocal.responderJson(200, GeminiSimuladoLocal.envelope("MAX_TOKENS", "{")),
                        502, "EXTRACAO_INVALIDA"),
                Arguments.of("HTTP 429 do fornecedor",
                        GeminiSimuladoLocal.responderJson(429, "{\"error\":{\"message\":\"SENTINELA-SDK\"}}"),
                        503, "ESTRUTURACAO_INDISPONIVEL"),
                Arguments.of("HTTP 500 do fornecedor",
                        GeminiSimuladoLocal.responderJson(500, "{\"error\":{\"message\":\"SENTINELA-SDK\"}}"),
                        503, "ESTRUTURACAO_INDISPONIVEL"),
                Arguments.of("HTTP 503 do fornecedor",
                        GeminiSimuladoLocal.responderJson(503, "{\"error\":{\"message\":\"SENTINELA-SDK\"}}"),
                        503, "ESTRUTURACAO_INDISPONIVEL"),
                Arguments.of("HTTP 401 do fornecedor",
                        GeminiSimuladoLocal.responderJson(401, "{\"error\":{\"message\":\"SENTINELA-SDK\"}}"),
                        503, "ESTRUTURACAO_INDISPONIVEL"),
                Arguments.of("envelope não interpretável",
                        GeminiSimuladoLocal.responderJson(200, "isto não é JSON SENTINELA-SDK"),
                        503, "ESTRUTURACAO_INDISPONIVEL"),
                Arguments.of("resposta HTTP acima do limite",
                        GeminiSimuladoLocal.responderJson(200, corpoEnorme),
                        503, "ESTRUTURACAO_INDISPONIVEL"),
                Arguments.of("conexão encerrada sem resposta",
                        GeminiSimuladoLocal.encerrarConexaoSemResponder(),
                        503, "ESTRUTURACAO_INDISPONIVEL"),
                Arguments.of("tempo esgotado",
                        (GeminiSimuladoLocal.Comportamento) troca -> Thread.sleep(6_000),
                        503, "ESTRUTURACAO_INDISPONIVEL")
        );
    }

    @Test
    void oFornecedorOcupadoNaoEnfileiraASegundaRequisicaoQueRecebe429SemSegundaChamada() throws Exception {
        UUID id = inserir(DESCRICAO_A);
        CountDownLatch emExecucao = new CountDownLatch(1);
        CountDownLatch liberar = new CountDownLatch(1);
        GEMINI.comportar(troca -> {
            emExecucao.countDown();
            liberar.await(15, TimeUnit.SECONDS);
            GeminiSimuladoLocal.responderCandidato(CANDIDATO_A).tratar(troca);
        });
        String token = tokenCom("REGULADOR");

        CompletableFuture<HttpResponse<String>> primeira = cliente.sendAsync(
                HttpRequest.newBuilder(uri(id)).header("Authorization", "Bearer " + token)
                        .timeout(Duration.ofSeconds(20)).POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertTrue(emExecucao.await(10, TimeUnit.SECONDS));

        HttpResponse<String> segunda = estruturar(id, token);

        assertEquals(429, segunda.statusCode(), segunda.body());
        assertEquals("CONCORRENCIA_EXCEDIDA", JsonPath.<String>read(segunda.body(), "$.codigo"));
        assertEquals("no-store", segunda.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(segunda.headers().firstValue("Retry-After").isEmpty());
        assertEquals(1, GEMINI.requisicoes().size());

        liberar.countDown();
        assertEquals(200, primeira.get(15, TimeUnit.SECONDS).statusCode());

        GEMINI.comportar(GeminiSimuladoLocal.responderCandidato(CANDIDATO_A));
        assertEquals(200, estruturar(id, token).statusCode());
        assertEquals(2, GEMINI.requisicoes().size());
    }

    @Test
    void registroPublicoPermaneceFuncionalEIndependenteDaIndisponibilidadeDoFornecedor() throws Exception {
        GEMINI.comportar(GeminiSimuladoLocal.responderJson(503, "{}"));

        HttpResponse<String> registro = enviarSemToken("POST", "/api/v1/ocorrencias",
                "{\"descricao\":\"Queda de bicicleta sintética.\",\"telefoneContato\":\"+5500000000000\","
                        + "\"localizacao\":{\"enderecoInformado\":\"Local fictício\"}}");

        assertEquals(201, registro.statusCode(), registro.body());
        String id = JsonPath.read(registro.body(), "$.id");
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM ocorrencias WHERE id = ?::uuid", Long.class, id));
        assertEquals(0, GEMINI.requisicoes().size());
        assertEquals(503, estruturar(UUID.fromString(id), tokenCom("REGULADOR")).statusCode());
        assertEquals(1, GEMINI.requisicoes().size());
        assertEquals("Queda de bicicleta sintética.",
                jdbc.queryForObject("SELECT descricao FROM ocorrencias WHERE id = ?::uuid", String.class, id));
    }

    @Test
    void naoExisteAcessoAnonimoNemMetodoAlternativoNaRota() throws Exception {
        UUID id = inserir(DESCRICAO_A);
        String caminho = "/api/v1/ocorrencias/" + id + "/estruturacao-relato";

        assertEquals(401, enviarSemToken("POST", caminho, null).statusCode());
        assertEquals(401, enviarSemToken("GET", caminho, null).statusCode());
        assertTrue(enviar("GET", caminho, tokenCom("REGULADOR"), null).statusCode() >= 400);
        assertTrue(enviar("PUT", caminho, tokenCom("REGULADOR"), null).statusCode() >= 400);
        assertTrue(enviar("POST", caminho + "/", tokenCom("REGULADOR"), null).statusCode() >= 400);
        assertEquals(0, GEMINI.requisicoes().size());
        assertEquals(0, OBSERVADOR.consultas.get());
    }

    private URI uri(UUID id) {
        return URI.create("http://" + LOOPBACK + ":" + porta + "/api/v1/ocorrencias/" + id + "/estruturacao-relato");
    }

    private UUID inserir(String descricao) {
        UUID id = UUID.randomUUID();
        jdbc.update(INSERT, id, descricao, TELEFONE, -23.55, -46.63, ENDERECO, "2026-10-20T15:00:00.120000Z");
        return id;
    }

    private List<Map<String, Object>> instantaneoDasOcorrencias() {
        return jdbc.queryForList("SELECT xmin::text AS versao_da_linha, * FROM ocorrencias ORDER BY id");
    }

    private List<String> tabelas() {
        return jdbc.queryForList("SELECT table_name FROM information_schema.tables "
                + "WHERE table_schema = 'public' ORDER BY table_name", String.class);
    }

    private static String tokenCom(String... papeis) {
        return JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis(papeis));
    }

    private HttpResponse<String> estruturar(UUID id, String token) throws IOException, InterruptedException {
        return enviar("POST", "/api/v1/ocorrencias/" + id + "/estruturacao-relato", token, null);
    }

    private HttpResponse<String> enviarSemToken(String metodo, String caminho, String corpo)
            throws IOException, InterruptedException {
        return enviar(metodo, caminho, null, corpo);
    }

    private HttpResponse<String> enviar(String metodo, String caminho, String token, String corpo)
            throws IOException, InterruptedException {
        HttpRequest.Builder construtor = HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + porta + caminho))
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "application/json");
        if (token != null) {
            construtor.header("Authorization", "Bearer " + token);
        }
        if (corpo != null) {
            construtor.header("Content-Type", "application/json");
        }
        construtor.method(metodo, corpo == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(corpo, StandardCharsets.UTF_8));
        return cliente.send(construtor.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
