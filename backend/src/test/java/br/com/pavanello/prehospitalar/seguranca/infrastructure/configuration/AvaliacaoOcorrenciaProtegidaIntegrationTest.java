package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.io.IOException;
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
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AvaliacaoOcorrenciaProtegidaIntegrationTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String ROTA = "/api/v1/ocorrencias";
    private static final String INVALID_TOKEN = "Bearer error=\"invalid_token\"";
    private static final String DESCRICAO = "Descrição sintética: queda de bicicleta.";
    private static final String TELEFONE = "+5511999990000";
    private static final String ENDERECO = "Rua Fictícia, 100";
    private static final String REGISTRADA_EM = "2026-10-20T15:00:00.123456Z";
    private static final String OBSERVACOES = "Avaliação manual registrada pelo profissional.";
    private static final String CLAVE_DE_SOL = "𝄞";
    private static final String CABECALHO_AVALIACAO = "X-Incluir-Avaliacao";
    private static final String INSERT = """
            INSERT INTO ocorrencias
                (id, descricao, telefone_contato, latitude, longitude, endereco_informado, status, registrada_em)
            VALUES (?, ?, ?, ?::double precision, ?::double precision, ?::text, 'RECEBIDA', ?::timestamptz)
            """;
    private static final String SELECT_COMPLETO = """
            SELECT descricao, telefone_contato, latitude, longitude, endereco_informado, status, registrada_em,
                   avaliacao_observacoes, avaliada_em, avaliador_issuer, avaliador_subject, avaliador_papel,
                   CHAR_LENGTH(avaliacao_observacoes) AS tamanho_observacoes
            FROM ocorrencias WHERE id = ?
            """;

    private static final ChaveRsaSintetica CONFIAVEL = ChaveRsaSintetica.gerar("chave-confiavel-avaliacao-int");
    private static final JwksServidorDeTeste JWKS = JwksServidorDeTeste.iniciar();

    @LocalServerPort
    private int porta;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    private HttpClient cliente;

    record Linha(
            String descricao,
            String telefone,
            Double latitude,
            Double longitude,
            String endereco,
            String status,
            Instant registradaEm,
            String observacoes,
            Instant avaliadaEm,
            String issuer,
            String subject,
            String papel,
            Integer tamanhoObservacoes) {
    }

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry registro) {
        JWKS.registrarUriEm(registro);
    }

    @AfterAll
    static void encerrarJwks() {
        JWKS.close();
    }

    @BeforeEach
    void comprovarBancoDescartavelEPrepararCenario() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        TestcontainersConfiguration.verificarDataSource(container, dataSource);
        jdbc.update("DELETE FROM ocorrencias");
        JWKS.restaurar();
        JWKS.publicar(CONFIAVEL.publica());
        cliente = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterEach
    void limparBancoDescartavel() {
        cliente.close();
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        jdbc.update("DELETE FROM ocorrencias");
    }

    @Test
    void reguladorAvaliaOcorrenciaRecebidaPersistindoAutoriaDoTokenEPreservandoOsDadosOriginais() throws Exception {
        UUID id = inserirRecebida();
        Linha antes = lerLinha(id);
        String subject = "sujeito-regulador-" + UUID.randomUUID();
        Instant inicio = Instant.now();

        HttpResponse<String> resposta = avaliar(id, tokenRegulador(subject), corpo("  " + OBSERVACOES + " \n"));

        Instant fim = Instant.now();
        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
        assertEquals(3, JsonPath.<Map<String, Object>>read(resposta.body(), "$").size());
        assertEquals(id.toString(), JsonPath.<String>read(resposta.body(), "$.id"));
        assertEquals("AVALIADA", JsonPath.<String>read(resposta.body(), "$.status"));
        Instant avaliadaEmRespondida = Instant.parse(JsonPath.<String>read(resposta.body(), "$.avaliadaEm"));
        assertFalse(resposta.body().contains(subject));
        assertFalse(resposta.body().contains(OBSERVACOES));
        assertFalse(resposta.body().contains(DESCRICAO));

        Linha depois = lerLinha(id);
        assertAll(
                () -> assertEquals("AVALIADA", depois.status()),
                () -> assertEquals(OBSERVACOES, depois.observacoes()),
                () -> assertEquals(JwtsSinteticos.ISSUER, depois.issuer()),
                () -> assertEquals(subject, depois.subject()),
                () -> assertEquals("REGULADOR", depois.papel()),
                () -> assertEquals(avaliadaEmRespondida, depois.avaliadaEm()),
                () -> assertEquals(0, depois.avaliadaEm().getNano() % 1000),
                () -> assertFalse(depois.avaliadaEm().isBefore(inicio.minusSeconds(1))),
                () -> assertFalse(depois.avaliadaEm().isAfter(fim.plusSeconds(1))),
                () -> assertEquals(antes.descricao(), depois.descricao()),
                () -> assertEquals(antes.telefone(), depois.telefone()),
                () -> assertEquals(antes.latitude(), depois.latitude()),
                () -> assertEquals(antes.longitude(), depois.longitude()),
                () -> assertEquals(antes.endereco(), depois.endereco()),
                () -> assertEquals(antes.registradaEm(), depois.registradaEm()),
                () -> assertEquals(Instant.parse(REGISTRADA_EM), depois.registradaEm()));
    }

    @Test
    void segundaAvaliacaoDevolve409SemSobrescreverAAvaliacaoConfirmada() throws Exception {
        UUID id = inserirRecebida();
        assertEquals(200, avaliar(id, tokenRegulador("primeiro-regulador"), corpo(OBSERVACOES)).statusCode());
        Linha confirmada = lerLinha(id);

        HttpResponse<String> repetida = avaliar(id, tokenRegulador("segundo-regulador"), corpo("Outra observação"));

        assertEquals(409, repetida.statusCode(), repetida.body());
        assertTrue(repetida.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
        assertEquals("OCORRENCIA_JA_AVALIADA", JsonPath.<String>read(repetida.body(), "$.codigo"));
        assertEquals("no-store", repetida.headers().firstValue("Cache-Control").orElseThrow());
        assertFalse(repetida.body().contains("primeiro-regulador"));
        assertFalse(repetida.body().contains(OBSERVACOES));
        assertEquals(confirmada, lerLinha(id));
        assertEquals("primeiro-regulador", lerLinha(id).subject());
    }

    @Test
    void persisteObservacoesNoLimiteDe4000PontosDeCodigoSuplementaresAposNormalizacao() throws Exception {
        UUID id = inserirRecebida();
        String limite = CLAVE_DE_SOL.repeat(4000);

        HttpResponse<String> resposta = avaliar(id, tokenRegulador("sujeito-limite"), corpo("  " + limite + "\n"));

        assertEquals(200, resposta.statusCode(), resposta.body());
        Linha linha = lerLinha(id);
        assertEquals(limite, linha.observacoes());
        assertEquals(4000, linha.tamanhoObservacoes());
    }

    @Test
    void subjectSuplementarNoLimiteEhPersistidoLiteralmente() throws Exception {
        UUID id = inserirRecebida();
        String subject = " " + CLAVE_DE_SOL.repeat(254);

        assertEquals(200, avaliar(id, tokenRegulador(subject), corpo(OBSERVACOES)).statusCode());

        assertEquals(subject, lerLinha(id).subject());
    }

    @Test
    void requisicoesRejeitadasNaoEscrevemNoBanco() throws Exception {
        UUID id = inserirRecebida();
        Linha antes = lerLinha(id);
        String regulador = tokenRegulador("sujeito-sintetico");

        List<HttpResponse<String>> respostas = List.of(
                avaliar(id, null, corpo(OBSERVACOES)),
                avaliar(id, tokenCom("CENTRAL"), corpo(OBSERVACOES)),
                avaliar(id, tokenCom("EQUIPE"), corpo(OBSERVACOES)),
                avaliar(id, tokenCom("HOSPITAL"), corpo(OBSERVACOES)),
                avaliar(id, JwtsAssinados.comAssinaturaAdulterada(regulador), corpo(OBSERVACOES)),
                avaliar(id, JwtsAssinados.rs256(CONFIAVEL,
                        JwtsAssinados.claimsValidasComPapeis("REGULADOR").claim("acr", "1")), corpo(OBSERVACOES)),
                avaliar(id, tokenRegulador("s".repeat(256)), corpo(OBSERVACOES)),
                avaliar(id, regulador, "{\"observacoes\":\"x\",\"subject\":\"impostor\"}"),
                avaliar(id, regulador, "{\"observacoes\":\"x\",\"status\":\"AVALIADA\"}"),
                avaliar(id, regulador, "{\"observacoes\":"),
                avaliar(id, regulador, "{\"observacoes\":123}"),
                avaliar(id, regulador, "{\"observacoes\":\"   \"}"),
                avaliar(id, regulador, "{}"),
                avaliar(id, regulador, corpo(CLAVE_DE_SOL.repeat(4001))),
                avaliar(id, regulador, "{\"observacoes\":\"a\\u0000b\"}"),
                enviar("POST", ROTA + "/nao-e-um-uuid/avaliacao", regulador, corpo(OBSERVACOES)),
                enviar("PUT", ROTA + "/" + id + "/avaliacao", regulador, corpo(OBSERVACOES)),
                enviar("PATCH", ROTA + "/" + id + "/avaliacao", regulador, corpo(OBSERVACOES)),
                enviar("DELETE", ROTA + "/" + id + "/avaliacao", regulador, null),
                enviar("POST", ROTA + "/" + id + "/avaliacao/", regulador, corpo(OBSERVACOES)),
                enviar("POST", ROTA + "/" + id, regulador, corpo(OBSERVACOES)));

        assertEquals(List.of(401, 403, 403, 403, 401, 401, 401, 400, 400, 400, 400, 422, 422, 422, 422, 400,
                        403, 403, 403, 403, 403),
                respostas.stream().map(HttpResponse::statusCode).toList());
        for (HttpResponse<String> resposta : respostas) {
            assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
            assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
            assertFalse(resposta.body().contains("sujeito-sintetico"));
            assertFalse(resposta.body().contains("Exception"));
        }
        assertEquals(antes, lerLinha(id));
        assertEquals(1, contar());
    }

    @Test
    void identidadeIncompativelNoServidorRealDevolve401SanitizadoSemErroInterno() throws Exception {
        UUID id = inserirRecebida();

        HttpResponse<String> resposta = avaliar(id, tokenRegulador("s".repeat(256)), corpo(OBSERVACOES));

        assertEquals(401, resposta.statusCode());
        assertEquals(INVALID_TOKEN, resposta.headers().firstValue("WWW-Authenticate").orElseThrow());
        assertEquals("", resposta.body());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertNull(lerLinha(id).observacoes());
    }

    @Test
    void ocorrenciaInexistenteDevolve404SemCriarRegistro() throws Exception {
        HttpResponse<String> resposta = avaliar(UUID.randomUUID(), tokenRegulador("sujeito"), corpo(OBSERVACOES));

        assertEquals(404, resposta.statusCode(), resposta.body());
        assertEquals("OCORRENCIA_NAO_ENCONTRADA", JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertEquals(0, contar());
    }

    @Test
    void consultasProfissionaisERegistroPublicoContinuamCompativeisAposAvaliacao() throws Exception {
        String corpoRegistro = "{\"descricao\":\"" + DESCRICAO + "\",\"telefoneContato\":\"" + TELEFONE
                + "\",\"localizacao\":{\"enderecoInformado\":\"" + ENDERECO + "\"}}";
        HttpResponse<String> criada = enviar("POST", ROTA, null, corpoRegistro);
        assertEquals(201, criada.statusCode(), criada.body());
        UUID id = UUID.fromString(JsonPath.read(criada.body(), "$.id"));

        assertEquals(200, avaliar(id, tokenRegulador("sujeito-sintetico"), corpo(OBSERVACOES)).statusCode());

        HttpResponse<String> detalhe = enviar("GET", ROTA + "/" + id, tokenCom("CENTRAL"), null);
        HttpResponse<String> listagem = enviar("GET", ROTA, tokenCom("REGULADOR"), null);
        assertEquals(200, detalhe.statusCode(), detalhe.body());
        assertEquals(6, JsonPath.<Map<String, Object>>read(detalhe.body(), "$").size());
        assertEquals("AVALIADA", JsonPath.<String>read(detalhe.body(), "$.status"));
        assertFalse(detalhe.body().contains(OBSERVACOES));
        assertFalse(detalhe.body().contains("sujeito-sintetico"));
        assertEquals(200, listagem.statusCode(), listagem.body());
        assertEquals(3, JsonPath.<Map<String, Object>>read(listagem.body(), "$.itens[0]").size());
        assertEquals("AVALIADA", JsonPath.<String>read(listagem.body(), "$.itens[0].status"));
    }

    @Test
    void centralEReguladorConsultamAvaliacaoPersistidaSomenteQuandoSolicitada() throws Exception {
        UUID id = inserirRecebida();
        String observacoes = "Linha 1 com acentuação\n<b>Linha 2</b> " + CLAVE_DE_SOL;
        assertEquals(200, avaliar(id, tokenRegulador("sujeito-sintetico"), corpo(observacoes)).statusCode());
        Linha persistida = lerLinha(id);

        for (String papel : List.of("CENTRAL", "REGULADOR")) {
            HttpResponse<String> estendida = consultar(id, tokenCom(papel), "true");
            assertEquals(200, estendida.statusCode(), estendida.body());
            assertEquals("no-store", estendida.headers().firstValue("Cache-Control").orElseThrow());
            assertEquals(7, JsonPath.<Map<String, Object>>read(estendida.body(), "$").size());
            assertEquals(2, JsonPath.<Map<String, Object>>read(estendida.body(), "$.avaliacao").size());
            assertEquals("AVALIADA", JsonPath.<String>read(estendida.body(), "$.status"));
            assertEquals(persistida.observacoes(), JsonPath.<String>read(estendida.body(), "$.avaliacao.observacoes"));
            assertEquals(observacoes, JsonPath.<String>read(estendida.body(), "$.avaliacao.observacoes"));
            assertEquals(persistida.avaliadaEm(),
                    Instant.parse(JsonPath.<String>read(estendida.body(), "$.avaliacao.avaliadaEm")));
            assertFalse(estendida.body().contains("sujeito-sintetico"));
            assertFalse(estendida.body().contains(JwtsSinteticos.ISSUER));

            HttpResponse<String> padrao = consultar(id, tokenCom(papel), null);
            assertEquals(200, padrao.statusCode(), padrao.body());
            assertEquals(6, JsonPath.<Map<String, Object>>read(padrao.body(), "$").size());
            assertFalse(padrao.body().contains("avaliacao"));
        }
        assertEquals(persistida, lerLinha(id));
    }

    @Test
    void cabecalhoInvalidoOuRepetidoPreservaARepresentacaoPadrao() throws Exception {
        UUID id = inserirRecebida();
        assertEquals(200, avaliar(id, tokenRegulador("sujeito-sintetico"), corpo(OBSERVACOES)).statusCode());
        String central = tokenCom("CENTRAL");

        List<HttpResponse<String>> respostas = List.of(
                consultar(id, central, "TRUE"),
                consultar(id, central, "false"),
                consultar(id, central, "true, true"),
                consultar(id, central, "true", "true"));

        for (HttpResponse<String> resposta : respostas) {
            assertEquals(200, resposta.statusCode(), resposta.body());
            assertEquals(6, JsonPath.<Map<String, Object>>read(resposta.body(), "$").size());
            assertFalse(resposta.body().contains(OBSERVACOES));
        }
    }

    @Test
    void consultaEstendidaDeOcorrenciaRecebidaNaoApresentaAvaliacao() throws Exception {
        UUID id = inserirRecebida();

        HttpResponse<String> resposta = consultar(id, tokenCom("CENTRAL"), "true");

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals(6, JsonPath.<Map<String, Object>>read(resposta.body(), "$").size());
        assertEquals("RECEBIDA", JsonPath.<String>read(resposta.body(), "$.status"));
        assertFalse(resposta.body().contains("avaliacao"));
    }

    @Test
    void consultaEstendidaSemAutenticacaoContinuaProtegidaECentralContinuaSemAvaliar() throws Exception {
        UUID id = inserirRecebida();
        assertEquals(200, avaliar(id, tokenRegulador("sujeito-sintetico"), corpo(OBSERVACOES)).statusCode());
        Linha confirmada = lerLinha(id);

        HttpResponse<String> anonima = consultar(id, null, "true");
        HttpResponse<String> centralAvaliando = avaliar(id, tokenCom("CENTRAL"), corpo("Outra observação"));
        HttpResponse<String> reguladorRepetindo = avaliar(id, tokenRegulador("outro"), corpo("Outra observação"));

        assertEquals(401, anonima.statusCode());
        assertFalse(anonima.body().contains(OBSERVACOES));
        assertEquals(403, centralAvaliando.statusCode());
        assertEquals(409, reguladorRepetindo.statusCode());
        assertEquals(confirmada, lerLinha(id));
    }

    private HttpResponse<String> consultar(UUID id, String token, String... valoresCabecalho)
            throws IOException, InterruptedException {
        HttpRequest.Builder construtor = HttpRequest.newBuilder(
                        URI.create("http://" + LOOPBACK + ":" + porta + ROTA + "/" + id))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json")
                .GET();
        if (token != null) {
            construtor.header("Authorization", "Bearer " + token);
        }
        if (valoresCabecalho != null) {
            for (String valor : valoresCabecalho) {
                construtor.header(CABECALHO_AVALIACAO, valor);
            }
        }
        return cliente.send(construtor.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private UUID inserirRecebida() {
        UUID id = UUID.randomUUID();
        jdbc.update(INSERT, id, DESCRICAO, TELEFONE, -23.55052, -46.633308, ENDERECO, REGISTRADA_EM);
        return id;
    }

    private long contar() {
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM ocorrencias", Long.class);
        return total == null ? 0 : total;
    }

    private Linha lerLinha(UUID id) throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                container.getJdbcUrl(), container.getUsername(), container.getPassword())) {
            TestcontainersConfiguration.verificarConexao(container, connection);
            try (PreparedStatement statement = connection.prepareStatement(SELECT_COMPLETO)) {
                statement.setObject(1, id);
                try (ResultSet resultado = statement.executeQuery()) {
                    assertTrue(resultado.next());
                    OffsetDateTime avaliadaEm = resultado.getObject("avaliada_em", OffsetDateTime.class);
                    return new Linha(
                            resultado.getString("descricao"),
                            resultado.getString("telefone_contato"),
                            resultado.getObject("latitude", Double.class),
                            resultado.getObject("longitude", Double.class),
                            resultado.getString("endereco_informado"),
                            resultado.getString("status"),
                            resultado.getObject("registrada_em", OffsetDateTime.class).toInstant(),
                            resultado.getString("avaliacao_observacoes"),
                            avaliadaEm == null ? null : avaliadaEm.toInstant(),
                            resultado.getString("avaliador_issuer"),
                            resultado.getString("avaliador_subject"),
                            resultado.getString("avaliador_papel"),
                            resultado.getObject("tamanho_observacoes", Integer.class));
                }
            }
        }
    }

    private static String tokenRegulador(String subject) {
        return JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("REGULADOR").subject(subject));
    }

    private static String tokenCom(String... papeis) {
        return JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis(papeis));
    }

    private static String corpo(String observacoes) {
        return "{\"observacoes\":\"" + observacoes.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n") + "\"}";
    }

    private HttpResponse<String> avaliar(UUID id, String token, String corpo) throws IOException, InterruptedException {
        return enviar("POST", ROTA + "/" + id + "/avaliacao", token, corpo);
    }

    private HttpResponse<String> enviar(String metodo, String caminho, String token, String corpo)
            throws IOException, InterruptedException {
        HttpRequest.Builder construtor = HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + porta + caminho))
                .timeout(Duration.ofSeconds(15))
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
