package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class RegistroPublicoIndependenteDoJwksIntegrationTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String ROTA = "/api/v1/ocorrencias";
    private static final String ROTA_DE_TESTE = "/__test__/acesso-profissional";
    private static final String DESCRICAO = "Descrição sintética para o registro público";
    private static final String TELEFONE = "+5511999990001";
    private static final String CORPO = "{\"descricao\":\"" + DESCRICAO + "\",\"telefoneContato\":\"" + TELEFONE
            + "\",\"localizacao\":{\"enderecoInformado\":\"Rua Sintética, 200\"}}";

    private static final ChaveRsaSintetica CONFIAVEL = ChaveRsaSintetica.gerar("chave-confiavel");
    private static final ChaveRsaSintetica IMPOSTORA = ChaveRsaSintetica.gerar("chave-impostora");

    private static final JwksServidorDeTeste JWKS = JwksServidorDeTeste.iniciar();

    @LocalServerPort
    private int porta;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> idsRastreados = new ArrayList<>();

    private HttpClient cliente;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry registro) {
        JWKS.registrarUriEm(registro);
        registro.add("app.security.jwt.jwk-set-connect-timeout", () -> "400ms");
        registro.add("app.security.jwt.jwk-set-read-timeout", () -> "400ms");
    }

    @AfterAll
    static void encerrarJwks() {
        JWKS.close();
    }

    @BeforeEach
    void comprovarBancoDescartavelEPrepararJwks() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        TestcontainersConfiguration.verificarDataSource(container, dataSource);
        JWKS.restaurar();
        JWKS.publicar(CONFIAVEL.publica());
        cliente = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterEach
    void removerSomenteRegistrosRastreadosPeloTeste() {
        cliente.close();
        for (UUID id : idsRastreados) {
            jdbc.update("DELETE FROM ocorrencias WHERE id = ?", id);
        }
        idsRastreados.clear();
    }

    @Test
    void contextoIniciaSemNenhumaRequisicaoAoJwks() {
        assertEquals(0, JWKS.totalDeRequisicoes());
    }

    @Test
    void postSemTokenPersisteSemConsultarOJwks() throws Exception {
        HttpResponse<String> resposta = postarRegistro(null);

        assertRegistroCriado(resposta);
        assertEquals(0, JWKS.totalDeRequisicoes());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("credenciaisBearer")
    void postPersisteSemConsultarOJwksMesmoComQualquerBearer(String nome, String token) throws Exception {
        HttpResponse<String> resposta = postarRegistro("Bearer " + token);

        assertRegistroCriado(resposta);
        assertEquals(0, JWKS.totalDeRequisicoes());
    }

    static Stream<Arguments> credenciaisBearer() {
        Date expirado = Date.from(java.time.Instant.now().minusSeconds(3600));
        return Stream.of(
                Arguments.of("token desconhecido", "token-desconhecido"),
                Arguments.of("malformado", "a.b.c"),
                Arguments.of("assinado por chave não confiável",
                        JwtsAssinados.rs256(IMPOSTORA, JwtsAssinados.claimsValidasComPapeis("CENTRAL"))),
                Arguments.of("válido com papel profissional",
                        JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL"))),
                Arguments.of("assinatura adulterada", JwtsAssinados.comAssinaturaAdulterada(
                        JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL")))),
                Arguments.of("expirado", JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidas()
                        .issueTime(Date.from(java.time.Instant.now().minusSeconds(7200)))
                        .expirationTime(expirado))),
                Arguments.of("alg none", JwtsAssinados.semAssinaturaAlgNone(JwtsAssinados.claimsValidas()))
        );
    }

    @Test
    void postPersisteQuandoOJwksRespondeErroEQuandoOProvedorNaoEstaIniciado() throws Exception {
        JWKS.responderComStatus(500);
        assertRegistroCriado(postarRegistro("Bearer token-desconhecido"));

        JWKS.responderComCorpo("{json-invalido");
        assertRegistroCriado(postarRegistro(null));

        JWKS.derrubar();
        assertRegistroCriado(postarRegistro("Bearer token-desconhecido"));
        assertRegistroCriado(postarRegistro(null));
    }

    @Test
    void postPersisteQuandoOJwksEstaLentoSemEsperarPeloTimeout() throws Exception {
        JWKS.bloquearRespostas();

        assertRegistroCriado(postarRegistro("Bearer token-desconhecido"));
        assertEquals(0, JWKS.totalDeRequisicoes());

        JWKS.liberarRespostas();
    }

    @Test
    void rotaProtegidaComJwksIndisponivelDevolve503GenericoNoServidorReal() throws Exception {
        JWKS.derrubar();
        String token = JwtsAssinados.rs256(
                ChaveRsaSintetica.gerar("chave-fora-do-cache"), JwtsAssinados.claimsValidasComPapeis("CENTRAL"));

        HttpResponse<String> resposta = enviar("GET", ROTA, "Bearer " + token, null);

        assertEquals(503, resposta.statusCode());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(resposta.headers().firstValue("WWW-Authenticate").isEmpty());
        assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
        assertEquals("", resposta.body());
        assertFalse(resposta.headers().map().toString().contains(LOOPBACK + ":" + JWKS.porta()));
    }

    @Test
    void rotasNaoAprovadasPermanecemNegadasMesmoComJwtCriptograficamenteValidoEPapelProfissional() throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL", "REGULADOR"));

        HttpResponse<String> consulta = enviar(
                "GET", ROTA + "/" + UUID.randomUUID() + "/pre-avaliacao", "Bearer " + token, null);
        HttpResponse<String> endpointDeTeste = enviar("POST", ROTA_DE_TESTE, "Bearer " + token, "");

        assertEquals(403, consulta.statusCode());
        assertEquals("", consulta.body());
        assertEquals(403, endpointDeTeste.statusCode());
        assertEquals("", endpointDeTeste.body());
    }

    @Test
    void rotaProtegidaRejeitaTokenDeChaveNaoConfiavelCom401NoServidorReal() throws Exception {
        String token = JwtsAssinados.rs256(IMPOSTORA, JwtsAssinados.claimsValidasComPapeis("CENTRAL"));

        HttpResponse<String> resposta = enviar("GET", ROTA, "Bearer " + token, null);

        assertEquals(401, resposta.statusCode());
        assertEquals("Bearer error=\"invalid_token\"", resposta.headers().firstValue("WWW-Authenticate").orElseThrow());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals("", resposta.body());
    }

    private void assertRegistroCriado(HttpResponse<String> resposta) {
        assertEquals(201, resposta.statusCode(), resposta.body());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(resposta.headers().firstValue("WWW-Authenticate").isEmpty());
        assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
        assertFalse(resposta.body().contains(TELEFONE));
        assertFalse(resposta.body().contains(DESCRICAO));

        UUID id = UUID.fromString(JsonPath.read(resposta.body(), "$.id"));
        idsRastreados.add(id);
        Integer persistidas = jdbc.queryForObject("SELECT COUNT(*) FROM ocorrencias WHERE id = ?", Integer.class, id);
        assertEquals(1, persistidas);
        assertEquals(DESCRICAO, jdbc.queryForObject(
                "SELECT descricao FROM ocorrencias WHERE id = ?", String.class, id));
    }

    private HttpResponse<String> postarRegistro(String authorization) throws IOException, InterruptedException {
        return enviar("POST", ROTA, authorization, CORPO);
    }

    private HttpResponse<String> enviar(String metodo, String caminho, String authorization, String corpo)
            throws IOException, InterruptedException {
        HttpRequest.Builder construtor = HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + porta + caminho))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json");
        if (corpo != null && !corpo.isEmpty()) {
            construtor.header("Content-Type", "application/json");
        }
        if (authorization != null) {
            construtor.header("Authorization", authorization);
        }
        construtor.method(metodo, corpo == null || corpo.isEmpty()
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(corpo, StandardCharsets.UTF_8));
        return cliente.send(construtor.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
