package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.ConnectException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class RegistrarOcorrenciaHttpIntegrationTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String ROTA = "/api/v1/ocorrencias";

    private static final Instant INSTANTE_FIXO = Instant.parse("2026-10-20T15:00:00.123456789Z");
    private static final Instant REGISTRADA_EM_ESPERADA = Instant.parse("2026-10-20T15:00:00.123456Z");

    private static final String DESCRICAO = "Descrição sintética da ocorrência";
    private static final String TELEFONE = "+5511999990000";
    private static final String ENDERECO = "Rua Sintética, 100";
    private static final String ESCAPE_JSON_DE_NUL = "\\" + "u0000";

    private static final String SELECT_POR_ID = """
            SELECT id, descricao, telefone_contato, latitude, longitude, endereco_informado, status,
                   registrada_em, TO_CHAR(registrada_em AT TIME ZONE 'UTC', 'US') AS microssegundos
            FROM ocorrencias WHERE id = ?
            """;
    private static final String DELETE_POR_ID = "DELETE FROM ocorrencias WHERE id = ?";

    @TestBean(name = "ocorrenciaClock", methodName = "clockDeTeste", enforceOverride = true)
    private Clock ocorrenciaClock;

    @LocalServerPort
    private int porta;

    @Autowired
    private ServerProperties serverProperties;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    private final List<UUID> idsRastreados = new ArrayList<>();

    private HttpClient cliente;

    static Clock clockDeTeste() {
        return Clock.fixed(INSTANTE_FIXO, ZoneOffset.UTC);
    }

    @BeforeEach
    void comprovarBancoDescartavelEServidorLocalAntesDeQualquerEscrita() throws Exception {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        TestcontainersConfiguration.verificarDataSource(container, dataSource);
        TestcontainersConfiguration.verificarDataSource(container, flyway.getConfiguration().getDataSource());
        assertEquals("4", flyway.info().current().getVersion().getVersion());
        assertTrue(flyway.validateWithResult().validationSuccessful);

        assertEquals(InetAddress.getByName(LOOPBACK), serverProperties.getAddress());
        assertTrue(porta > 0);
        assertNotEquals(8080, porta);

        cliente = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterEach
    void removerSomenteRegistrosRastreadosPeloTeste() throws SQLException {
        if (cliente != null) {
            cliente.close();
        }
        if (idsRastreados.isEmpty()) {
            return;
        }
        try (Connection connection = abrirConexaoIndependente()) {
            connection.setAutoCommit(false);
            int removidos = 0;
            try (PreparedStatement statement = connection.prepareStatement(DELETE_POR_ID)) {
                for (UUID id : idsRastreados) {
                    statement.setObject(1, id);
                    removidos += statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException erro) {
                connection.rollback();
                throw erro;
            }
            assertTrue(removidos <= idsRastreados.size());
        }
        idsRastreados.clear();
    }

    @Test
    void servidorHttpEscutaSomenteNoLoopback() throws Exception {
        List<InetAddress> enderecosNaoLoopback = Collections.list(NetworkInterface.getNetworkInterfaces()).stream()
                .flatMap(interfaceDeRede -> Collections.list(interfaceDeRede.getInetAddresses()).stream())
                .filter(endereco -> endereco instanceof Inet4Address && !endereco.isLoopbackAddress())
                .toList();
        Assumptions.assumeFalse(enderecosNaoLoopback.isEmpty(),
                "Sem endereço IPv4 não loopback para comprovar o isolamento");

        for (InetAddress endereco : enderecosNaoLoopback) {
            try (Socket socket = new Socket()) {
                assertThrows(ConnectException.class,
                        () -> socket.connect(new InetSocketAddress(endereco, porta), 2000),
                        "O servidor aceitou conexão em " + endereco.getHostAddress());
            }
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByName(LOOPBACK), porta), 2000);
            assertTrue(socket.isConnected());
        }
    }

    @Test
    void registraOcorrenciaPeloHttpEConfirmaAPersistenciaEmConexaoIndependente() throws Exception {
        String corpo = corpo(
                "\"  " + DESCRICAO + "  \"",
                "\" " + TELEFONE + " \"",
                "{\"latitude\":-23.55052,\"longitude\":-46.633308,\"enderecoInformado\":\"  " + ENDERECO + "  \"}");

        HttpResponse<String> resposta = postar(corpo);

        assertEquals(201, resposta.statusCode());
        assertTrue(resposta.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(resposta.headers().firstValue("Location").isEmpty());

        String json = resposta.body();
        UUID id = UUID.fromString(JsonPath.read(json, "$.id"));
        assertEquals(3, JsonPath.<Map<String, Object>>read(json, "$").size());
        assertEquals("RECEBIDA", JsonPath.<String>read(json, "$.status"));
        assertEquals(REGISTRADA_EM_ESPERADA, Instant.parse(JsonPath.read(json, "$.registradaEm")));
        assertFalse(json.contains(TELEFONE));
        assertFalse(json.contains(DESCRICAO));
        assertFalse(json.contains(ENDERECO));
        assertFalse(json.contains("latitude"));

        LinhaBanco linha = lerLinha(id);
        assertNotNull(linha);
        assertEquals(id, linha.id());
        assertEquals(DESCRICAO, linha.descricao());
        assertEquals(TELEFONE, linha.telefoneContato());
        assertEquals(ENDERECO, linha.enderecoInformado());
        assertEquals(-23.55052, linha.latitude());
        assertEquals(-46.633308, linha.longitude());
        assertEquals("RECEBIDA", linha.status());
        assertEquals(REGISTRADA_EM_ESPERADA, linha.registradaEm());
        assertEquals("123456", linha.microssegundos());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("modalidadesDeLocalizacao")
    void persisteCadaModalidadeDeLocalizacaoPeloFluxoHttpCompleto(
            String nome, String localizacaoJson, Double latitude, Double longitude, String endereco)
            throws Exception {
        HttpResponse<String> resposta = postar(corpo("\"" + DESCRICAO + "\"", "\"" + TELEFONE + "\"", localizacaoJson));

        assertEquals(201, resposta.statusCode());
        UUID id = UUID.fromString(JsonPath.read(resposta.body(), "$.id"));

        LinhaBanco linha = lerLinha(id);
        assertNotNull(linha);
        assertEquals(latitude, linha.latitude());
        assertEquals(longitude, linha.longitude());
        assertEquals(endereco, linha.enderecoInformado());
        assertEquals(DESCRICAO, linha.descricao());
        assertEquals(TELEFONE, linha.telefoneContato());
        assertEquals("RECEBIDA", linha.status());
        assertEquals(REGISTRADA_EM_ESPERADA, linha.registradaEm());
    }

    static Stream<Arguments> modalidadesDeLocalizacao() {
        return Stream.of(
                Arguments.of("somente endereço",
                        "{\"enderecoInformado\":\"" + ENDERECO + "\"}", null, null, ENDERECO),
                Arguments.of("somente coordenadas",
                        "{\"latitude\":-23.55052,\"longitude\":-46.633308}", -23.55052, -46.633308, null),
                Arguments.of("endereço e coordenadas",
                        "{\"latitude\":10.5,\"longitude\":-20.5,\"enderecoInformado\":\"" + ENDERECO + "\"}",
                        10.5, -20.5, ENDERECO),
                Arguments.of("coordenadas iguais a zero",
                        "{\"latitude\":0,\"longitude\":0.0}", 0.0, 0.0, null)
        );
    }

    @Test
    void registraComMetadadosDeLocalizacaoPreservandoFalsoEZeroNoPostgresql() throws Exception {
        HttpResponse<String> resposta = postar(corpo("\"" + DESCRICAO + "\"", "\"" + TELEFONE + "\"",
                "{\"latitude\":0,\"longitude\":0,\"precisaoMetros\":0,\"origemCoordenadas\":\"DISPOSITIVO\","
                        + "\"dispositivoNoLocal\":true,\"enderecoInformado\":\"" + ENDERECO + "\","
                        + "\"origemEndereco\":\"SUGESTAO_CORRIGIDA\",\"enderecoConfirmado\":false}"));

        assertEquals(201, resposta.statusCode());
        assertEquals(3, JsonPath.<Map<String, Object>>read(resposta.body(), "$").size());
        UUID id = UUID.fromString(JsonPath.read(resposta.body(), "$.id"));
        assertEquals(List.of("0|DISPOSITIVO|SUGESTAO_CORRIGIDA|false|true|0|0"), lerMetadados(id));
    }

    @Test
    void registraOutroLocalSemPersistirPosicaoDoDispositivo() throws Exception {
        HttpResponse<String> resposta = postar(corpo("\"" + DESCRICAO + "\"", "\"" + TELEFONE + "\"",
                "{\"enderecoInformado\":\"" + ENDERECO + "\",\"origemEndereco\":\"MANUAL\","
                        + "\"dispositivoNoLocal\":false}"));

        assertEquals(201, resposta.statusCode());
        UUID id = UUID.fromString(JsonPath.read(resposta.body(), "$.id"));
        assertEquals(List.of("null|null|MANUAL|null|false|null|null"), lerMetadados(id));
    }

    @Test
    void registroLegadoNaoGravaMetadadosNemInfereConfirmacao() throws Exception {
        HttpResponse<String> resposta = postar(corpo("\"" + DESCRICAO + "\"", "\"" + TELEFONE + "\"",
                "{\"latitude\":-23.55052,\"longitude\":-46.633308,\"enderecoInformado\":\"" + ENDERECO + "\"}"));

        assertEquals(201, resposta.statusCode());
        UUID id = UUID.fromString(JsonPath.read(resposta.body(), "$.id"));
        assertEquals(List.of("null|null|null|null|null|-23.55052|-46.633308"), lerMetadados(id));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("metadadosIncompativeis")
    void rejeitaMetadadosIncompativeisCom422SemGravar(
            String nome, String localizacaoJson, String campo, String codigo) throws Exception {
        long totalAntes = contarTodas();

        HttpResponse<String> resposta = postar(corpo(
                "\"" + DESCRICAO + "\"", "\"" + TELEFONE + "\"", localizacaoJson));

        assertProblema(resposta, 422, campo, codigo);
        assertEquals(totalAntes, contarTodas());
    }

    static Stream<Arguments> metadadosIncompativeis() {
        return Stream.of(
                Arguments.of("precisão negativa",
                        "{\"latitude\":1,\"longitude\":2,\"precisaoMetros\":-1,"
                                + "\"origemCoordenadas\":\"DISPOSITIVO\",\"dispositivoNoLocal\":true}",
                        "precisaoMetros", "FORA_DO_INTERVALO"),
                Arguments.of("precisão sem origem",
                        "{\"latitude\":1,\"longitude\":2,\"precisaoMetros\":5}",
                        "precisaoMetros", "METADADOS_INCOMPATIVEIS"),
                Arguments.of("origem das coordenadas sem coordenadas",
                        "{\"enderecoInformado\":\"" + ENDERECO + "\",\"origemCoordenadas\":\"DISPOSITIVO\","
                                + "\"dispositivoNoLocal\":true}",
                        "origemCoordenadas", "METADADOS_INCOMPATIVEIS"),
                Arguments.of("dispositivo em outro local com coordenadas",
                        "{\"latitude\":1,\"longitude\":2,\"enderecoInformado\":\"" + ENDERECO + "\","
                                + "\"dispositivoNoLocal\":false}",
                        "dispositivoNoLocal", "METADADOS_INCOMPATIVEIS"),
                Arguments.of("confirmação sem endereço",
                        "{\"latitude\":1,\"longitude\":2,\"enderecoConfirmado\":false}",
                        "enderecoConfirmado", "METADADOS_INCOMPATIVEIS"),
                Arguments.of("origem do endereço sem endereço",
                        "{\"latitude\":1,\"longitude\":2,\"origemEndereco\":\"MANUAL\"}",
                        "origemEndereco", "METADADOS_INCOMPATIVEIS")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("metadadosMalformados")
    void rejeitaMetadadosMalformadosCom400SemGravar(String nome, String localizacaoJson) throws Exception {
        long totalAntes = contarTodas();

        HttpResponse<String> resposta = postar(corpo(
                "\"" + DESCRICAO + "\"", "\"" + TELEFONE + "\"", localizacaoJson));

        assertEquals(400, resposta.statusCode());
        assertEquals("CORPO_INVALIDO", JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertEquals(totalAntes, contarTodas());
    }

    static Stream<Arguments> metadadosMalformados() {
        String base = "\"enderecoInformado\":\"" + ENDERECO + "\"";
        return Stream.of(
                Arguments.of("enum desconhecido", "{" + base + ",\"origemEndereco\":\"AUTOMATICO\"}"),
                Arguments.of("ordinal de enum", "{" + base + ",\"origemEndereco\":0}"),
                Arguments.of("booleano textual", "{" + base + ",\"enderecoConfirmado\":\"true\"}"),
                Arguments.of("número em booleano", "{" + base + ",\"dispositivoNoLocal\":1}"),
                Arguments.of("precisão textual", "{\"latitude\":1,\"longitude\":2,\"precisaoMetros\":\"5\"}"),
                Arguments.of("campo de metadado desconhecido", "{" + base + ",\"precisaoKm\":1}"),
                Arguments.of("ordinal textual em origemEndereco", "{" + base + ",\"origemEndereco\":\"1\"}"),
                Arguments.of("origemEndereco com espaços nas bordas", "{" + base + ",\"origemEndereco\":\" MANUAL \"}"),
                Arguments.of("ordinal textual em origemCoordenadas",
                        "{\"latitude\":1,\"longitude\":2,\"dispositivoNoLocal\":true,\"origemCoordenadas\":\"0\"}"),
                Arguments.of("origemCoordenadas com espaços nas bordas",
                        "{\"latitude\":1,\"longitude\":2,\"dispositivoNoLocal\":true,"
                                + "\"origemCoordenadas\":\" DISPOSITIVO \"}")
        );
    }

    @Test
    void rejeitaDescricaoComNulCom422SemGravar() throws Exception {
        long totalAntes = contarTodas();

        HttpResponse<String> resposta = postar(corpo(
                "\"Texto antes" + ESCAPE_JSON_DE_NUL + "texto depois\"",
                "\"" + TELEFONE + "\"",
                "{\"enderecoInformado\":\"" + ENDERECO + "\"}"));

        assertProblema(resposta, 422, "descricao", "FORMATO_INVALIDO");
        assertFalse(resposta.body().contains("Texto antes"));
        assertEquals(totalAntes, contarTodas());
    }

    @Test
    void rejeitaEnderecoComNulCom422SemGravar() throws Exception {
        long totalAntes = contarTodas();

        HttpResponse<String> resposta = postar(corpo(
                "\"" + DESCRICAO + "\"",
                "\"" + TELEFONE + "\"",
                "{\"latitude\":-23.55052,\"longitude\":-46.633308,\"enderecoInformado\":\"Rua"
                        + ESCAPE_JSON_DE_NUL + "Sintética\"}"));

        assertProblema(resposta, 422, "enderecoInformado", "FORMATO_INVALIDO");
        assertFalse(resposta.body().contains("Sintética"));
        assertEquals(totalAntes, contarTodas());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("coordenadasIncompletas")
    void rejeitaCoordenadasIncompletasCom422SemGravar(String nome, String localizacaoJson) throws Exception {
        long totalAntes = contarTodas();

        HttpResponse<String> resposta = postar(corpo(
                "\"" + DESCRICAO + "\"", "\"" + TELEFONE + "\"", localizacaoJson));

        assertProblema(resposta, 422, "localizacao", "COORDENADAS_INCOMPLETAS");
        assertEquals(totalAntes, contarTodas());
    }

    static Stream<Arguments> coordenadasIncompletas() {
        return Stream.of(
                Arguments.of("somente latitude", "{\"latitude\":1.5,\"enderecoInformado\":\"" + ENDERECO + "\"}"),
                Arguments.of("somente longitude", "{\"longitude\":1.5}")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposIlegiveis")
    void rejeitaLeituraInvalidaCom400SemGravarENemVazarOConteudo(String nome, String corpoJson) throws Exception {
        long totalAntes = contarTodas();

        HttpResponse<String> resposta = postar(corpoJson);

        assertEquals(400, resposta.statusCode());
        assertTrue(resposta.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals("CORPO_INVALIDO", JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertFalse(resposta.body().contains(TELEFONE));
        assertFalse(resposta.body().contains(DESCRICAO));
        assertEquals(totalAntes, contarTodas());
    }

    static Stream<Arguments> corposIlegiveis() {
        String descricao = "\"" + DESCRICAO + "\"";
        String telefone = "\"" + TELEFONE + "\"";
        String localizacao = "{\"enderecoInformado\":\"" + ENDERECO + "\"}";
        return Stream.of(
                Arguments.of("campo desconhecido na raiz",
                        "{\"descricao\":" + descricao + ",\"telefoneContato\":" + telefone
                                + ",\"localizacao\":" + localizacao + ",\"status\":\"RECEBIDA\"}"),
                Arguments.of("campo desconhecido na localização",
                        corpo(descricao, telefone, "{\"enderecoInformado\":\"" + ENDERECO + "\",\"pais\":\"BR\"}")),
                Arguments.of("número em descricao", corpo("123", telefone, localizacao)),
                Arguments.of("string em latitude",
                        corpo(descricao, telefone, "{\"latitude\":\"1.5\",\"longitude\":2.5}")),
                Arguments.of("string NaN em longitude",
                        corpo(descricao, telefone, "{\"latitude\":1.5,\"longitude\":\"NaN\"}")),
                Arguments.of("JSON malformado", "{\"descricao\":")
        );
    }

    @Test
    void postComBearerInvalidoPersisteSemConsultarOProvedorDeIdentidadeIndisponivel() throws Exception {
        HttpRequest requisicao = HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + porta + ROTA))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer token.invalido.sintetico")
                .POST(HttpRequest.BodyPublishers.ofString(
                        corpo("\"" + DESCRICAO + "\"", "\"" + TELEFONE + "\"",
                                "{\"enderecoInformado\":\"" + ENDERECO + "\"}"),
                        StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> resposta = cliente.send(
                requisicao, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        rastrearSeCriada(resposta);

        assertEquals(201, resposta.statusCode());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
        assertTrue(resposta.headers().firstValue("WWW-Authenticate").isEmpty());
        LinhaBanco linha = lerLinha(UUID.fromString(JsonPath.read(resposta.body(), "$.id")));
        assertNotNull(linha);
        assertEquals(DESCRICAO, linha.descricao());
        assertEquals("RECEBIDA", linha.status());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("requisicoesNegadasPeloHttpReal")
    void negaRequisicoesNaoPermitidasSemTocarNoBancoNemCriarSessao(
            String nome, String metodo, String caminho, String authorization) throws Exception {
        long totalAntes = contarTodas();
        HttpRequest.Builder construtor = HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + porta + caminho))
                .timeout(Duration.ofSeconds(15))
                .method(metodo, HttpRequest.BodyPublishers.noBody());
        if (authorization != null) {
            construtor.header("Authorization", authorization);
        }

        HttpResponse<String> resposta = cliente.send(
                construtor.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

        assertEquals(401, resposta.statusCode());
        if (caminho.startsWith("/.well-known/")) {
            assertTrue(resposta.headers().firstValue("WWW-Authenticate").isEmpty());
        } else {
            String desafio = resposta.headers().firstValue("WWW-Authenticate").orElseThrow();
            assertTrue(desafio.startsWith("Bearer"));
            assertFalse(desafio.contains("resource_metadata"));
            assertFalse(desafio.contains(".well-known"));
        }
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
        assertTrue(resposta.headers().firstValue("Location").isEmpty());
        assertEquals("", resposta.body());
        assertEquals(totalAntes, contarTodas());
    }

    static Stream<Arguments> requisicoesNegadasPeloHttpReal() {
        return Stream.of(
                Arguments.of("GET sem credencial", "GET", ROTA, null),
                Arguments.of("PUT sem credencial", "PUT", ROTA, null),
                Arguments.of("DELETE sem credencial", "DELETE", ROTA, null),
                Arguments.of("GET com Bearer inválido", "GET", ROTA, "Bearer token.invalido.sintetico"),
                Arguments.of("GET por identificador", "GET", ROTA + "/" + UUID.randomUUID(), null),
                Arguments.of("metadados OAuth", "GET", "/.well-known/oauth-protected-resource", null),
                Arguments.of("login", "GET", "/login", null),
                Arguments.of("actuator", "GET", "/actuator/health", null)
        );
    }

    private HttpResponse<String> postar(String corpoJson) throws IOException, InterruptedException {
        HttpRequest requisicao = HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + porta + ROTA))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(corpoJson, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> resposta = cliente.send(
                requisicao, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        rastrearSeCriada(resposta);
        return resposta;
    }

    private void rastrearSeCriada(HttpResponse<String> resposta) {
        if (resposta.statusCode() == 201) {
            idsRastreados.add(UUID.fromString(JsonPath.read(resposta.body(), "$.id")));
        }
    }

    private static void assertProblema(HttpResponse<String> resposta, int status, String campo, String codigo) {
        assertEquals(status, resposta.statusCode());
        assertTrue(resposta.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(status, JsonPath.<Integer>read(resposta.body(), "$.status"));
        assertEquals(campo, JsonPath.<String>read(resposta.body(), "$.campo"));
        assertEquals(codigo, JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertEquals(ROTA, JsonPath.<String>read(resposta.body(), "$.instance"));
        assertFalse(resposta.body().contains("\"id\""));
        assertFalse(resposta.body().contains(TELEFONE));
        assertFalse(resposta.body().contains("Exception"));
        assertFalse(resposta.body().contains("br.com.pavanello"));
    }

    private static String corpo(String descricaoJson, String telefoneJson, String localizacaoJson) {
        return "{\"descricao\":" + descricaoJson
                + ",\"telefoneContato\":" + telefoneJson
                + ",\"localizacao\":" + localizacaoJson + "}";
    }

    private LinhaBanco lerLinha(UUID id) throws SQLException {
        try (Connection connection = abrirConexaoIndependente();
             PreparedStatement statement = connection.prepareStatement(SELECT_POR_ID)) {
            statement.setObject(1, id);
            try (ResultSet resultado = statement.executeQuery()) {
                if (!resultado.next()) {
                    return null;
                }
                LinhaBanco linha = new LinhaBanco(
                        resultado.getObject("id", UUID.class),
                        resultado.getString("descricao"),
                        resultado.getString("telefone_contato"),
                        decimalOuNulo(resultado, "latitude"),
                        decimalOuNulo(resultado, "longitude"),
                        resultado.getString("endereco_informado"),
                        resultado.getString("status"),
                        resultado.getObject("registrada_em", OffsetDateTime.class).toInstant(),
                        resultado.getString("microssegundos")
                );
                assertFalse(resultado.next());
                return linha;
            }
        }
    }

    private static Double decimalOuNulo(ResultSet resultado, String coluna) throws SQLException {
        double valor = resultado.getDouble(coluna);
        return resultado.wasNull() ? null : valor;
    }

    private List<String> lerMetadados(UUID id) throws SQLException {
        try (Connection connection = abrirConexaoIndependente();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT COALESCE(precisao_metros::text, 'null') || '|' || COALESCE(origem_coordenadas, 'null')
                            || '|' || COALESCE(origem_endereco, 'null') || '|'
                            || COALESCE(endereco_confirmado::text, 'null') || '|'
                            || COALESCE(dispositivo_no_local::text, 'null') || '|'
                            || COALESCE(latitude::text, 'null') || '|' || COALESCE(longitude::text, 'null')
                     FROM ocorrencias WHERE id = ?
                     """)) {
            statement.setObject(1, id);
            List<String> linhas = new ArrayList<>();
            try (ResultSet resultado = statement.executeQuery()) {
                while (resultado.next()) {
                    linhas.add(resultado.getString(1));
                }
            }
            return linhas;
        }
    }

    private long contarTodas() throws SQLException {
        try (Connection connection = abrirConexaoIndependente();
             PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM ocorrencias");
             ResultSet resultado = statement.executeQuery()) {
            assertTrue(resultado.next());
            return resultado.getLong(1);
        }
    }

    private Connection abrirConexaoIndependente() throws SQLException {
        Connection connection = DriverManager.getConnection(
                container.getJdbcUrl(), container.getUsername(), container.getPassword());
        try {
            TestcontainersConfiguration.verificarConexao(container, connection);
        } catch (RuntimeException erro) {
            connection.close();
            throw erro;
        }
        return connection;
    }

    record LinhaBanco(
            UUID id,
            String descricao,
            String telefoneContato,
            Double latitude,
            Double longitude,
            String enderecoInformado,
            String status,
            Instant registradaEm,
            String microssegundos
    ) {
    }
}
