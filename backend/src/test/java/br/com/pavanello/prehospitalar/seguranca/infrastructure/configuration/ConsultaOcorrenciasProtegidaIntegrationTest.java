package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import javax.sql.DataSource;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class ConsultaOcorrenciasProtegidaIntegrationTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String ROTA = "/api/v1/ocorrencias";
    private static final String TELEFONE = "+5511999990000";
    private static final String DESCRICAO = "Descrição sintética: queda de bicicleta.";
    private static final String ENDERECO = "Rua Fictícia, 100";
    private static final String INSERT = """
            INSERT INTO ocorrencias
                (id, descricao, telefone_contato, latitude, longitude, endereco_informado, status, registrada_em)
            VALUES (?, ?, ?, ?::double precision, ?::double precision, ?::text, 'RECEBIDA', ?::timestamptz)
            """;

    private static final ChaveRsaSintetica CONFIAVEL = ChaveRsaSintetica.gerar("chave-confiavel");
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
    void listagemSemOcorrenciasDevolve200ComTotaisZerados() throws Exception {
        HttpResponse<String> resposta = get(ROTA, tokenCom("CENTRAL"));

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals(0, JsonPath.<List<Object>>read(resposta.body(), "$.itens").size());
        assertEquals(0, JsonPath.<Integer>read(resposta.body(), "$.totalElementos"));
        assertEquals(0, JsonPath.<Integer>read(resposta.body(), "$.totalPaginas"));
        assertEquals(0, JsonPath.<Integer>read(resposta.body(), "$.page"));
        assertEquals(20, JsonPath.<Integer>read(resposta.body(), "$.size"));
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
    }

    @Test
    void listagemOrdenaPorRegistradaEmEIdDecrescentesEExpoeSomenteOsCamposAprovados() throws Exception {
        UUID maisAntigo = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
        UUID empateMenor = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID empateMaior = UUID.fromString("80000000-0000-0000-0000-000000000000");
        UUID maisRecente = UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff");
        inserir(maisAntigo, "2026-10-20T10:00:00.000001Z", -23.5, -46.6, ENDERECO);
        inserir(empateMenor, "2026-10-20T11:00:00.500000Z", null, null, ENDERECO);
        inserir(empateMaior, "2026-10-20T11:00:00.500000Z", null, null, ENDERECO);
        inserir(maisRecente, "2026-10-20T12:00:00.123456Z", 0.0, 0.0, null);

        HttpResponse<String> resposta = get(ROTA, tokenCom("REGULADOR"));

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals(List.of(maisRecente.toString(), empateMaior.toString(), empateMenor.toString(),
                maisAntigo.toString()), JsonPath.<List<String>>read(resposta.body(), "$.itens[*].id"));
        assertEquals("2026-10-20T12:00:00.123456Z", JsonPath.<String>read(resposta.body(), "$.itens[0].registradaEm"));
        assertEquals("RECEBIDA", JsonPath.<String>read(resposta.body(), "$.itens[0].status"));
        assertEquals(3, JsonPath.<Map<String, Object>>read(resposta.body(), "$.itens[0]").size());
        assertEquals(4, JsonPath.<Integer>read(resposta.body(), "$.totalElementos"));
        assertFalse(resposta.body().contains(DESCRICAO));
        assertFalse(resposta.body().contains(TELEFONE));
        assertFalse(resposta.body().contains(ENDERECO));
        assertFalse(resposta.body().contains("latitude"));
    }

    @Test
    void paginaPercorreTodasAsOcorrenciasSemDuplicarEPaginaAlemDoTotalDevolve200Vazia() throws Exception {
        for (int numero = 1; numero <= 5; numero++) {
            inserir(new UUID(0L, numero), "2026-10-20T10:00:0" + numero + "Z", null, null, ENDERECO);
        }

        HttpResponse<String> primeira = get(ROTA + "?page=0&size=2", tokenCom("CENTRAL"));
        HttpResponse<String> segunda = get(ROTA + "?page=1&size=2", tokenCom("CENTRAL"));
        HttpResponse<String> ultima = get(ROTA + "?page=2&size=2", tokenCom("CENTRAL"));
        HttpResponse<String> alemDoTotal = get(ROTA + "?page=500&size=50", tokenCom("CENTRAL"));

        assertEquals(List.of(new UUID(0L, 5).toString(), new UUID(0L, 4).toString()),
                JsonPath.<List<String>>read(primeira.body(), "$.itens[*].id"));
        assertEquals(List.of(new UUID(0L, 3).toString(), new UUID(0L, 2).toString()),
                JsonPath.<List<String>>read(segunda.body(), "$.itens[*].id"));
        assertEquals(List.of(new UUID(0L, 1).toString()),
                JsonPath.<List<String>>read(ultima.body(), "$.itens[*].id"));
        assertEquals(3, JsonPath.<Integer>read(primeira.body(), "$.totalPaginas"));
        assertEquals(200, alemDoTotal.statusCode(), alemDoTotal.body());
        assertEquals(0, JsonPath.<List<Object>>read(alemDoTotal.body(), "$.itens").size());
        assertEquals(5, JsonPath.<Integer>read(alemDoTotal.body(), "$.totalElementos"));
        assertEquals(500, JsonPath.<Integer>read(alemDoTotal.body(), "$.page"));
        assertEquals(50, JsonPath.<Integer>read(alemDoTotal.body(), "$.size"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("paginacoesInvalidas")
    void paginacaoInvalidaDevolve400ComCampoECodigo(String consulta, String campo, String codigo) throws Exception {
        HttpResponse<String> resposta = get(ROTA + "?" + consulta, tokenCom("CENTRAL"));

        assertEquals(400, resposta.statusCode(), resposta.body());
        assertTrue(resposta.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
        assertEquals(campo, JsonPath.<String>read(resposta.body(), "$.campo"));
        assertEquals(codigo, JsonPath.<String>read(resposta.body(), "$.codigo"));
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
    }

    static Stream<Arguments> paginacoesInvalidas() {
        return Stream.of(
                Arguments.of("size=0", "size", "SIZE_FORA_DO_INTERVALO"),
                Arguments.of("size=51", "size", "SIZE_FORA_DO_INTERVALO"),
                Arguments.of("page=-1", "page", "PAGE_NEGATIVA"),
                Arguments.of("page=1073741824&size=2", "page", "OFFSET_NAO_SUPORTADO"),
                Arguments.of("page=abc", "page", "PARAMETRO_INVALIDO"),
                Arguments.of("size=1.5", "size", "PARAMETRO_INVALIDO")
        );
    }

    @Test
    void detalheDevolveCamposAprovadosPreservandoAcentosEPrecisaoDeMicrossegundos() throws Exception {
        UUID id = UUID.randomUUID();
        inserir(id, "2026-10-20T15:00:00.120000Z", -23.55052, -46.633308, ENDERECO);

        HttpResponse<String> resposta = get(ROTA + "/" + id, tokenCom("CENTRAL"));

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals(6, JsonPath.<Map<String, Object>>read(resposta.body(), "$").size());
        assertEquals(id.toString(), JsonPath.<String>read(resposta.body(), "$.id"));
        assertEquals("RECEBIDA", JsonPath.<String>read(resposta.body(), "$.status"));
        assertEquals(Instant.parse("2026-10-20T15:00:00.120000Z"),
                Instant.parse(JsonPath.<String>read(resposta.body(), "$.registradaEm")));
        assertEquals(DESCRICAO, JsonPath.<String>read(resposta.body(), "$.descricao"));
        assertEquals(TELEFONE, JsonPath.<String>read(resposta.body(), "$.telefoneContato"));
        assertEquals(-23.55052, JsonPath.<Double>read(resposta.body(), "$.localizacao.latitude"));
        assertEquals(-46.633308, JsonPath.<Double>read(resposta.body(), "$.localizacao.longitude"));
        assertEquals(ENDERECO, JsonPath.<String>read(resposta.body(), "$.localizacao.enderecoInformado"));
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
    }

    @Test
    void detalheComSomenteEnderecoMantemCoordenadasNulasEComSomenteCoordenadasZeroPreservaOsZeros() throws Exception {
        UUID somenteEndereco = UUID.randomUUID();
        UUID somenteCoordenadasZero = UUID.randomUUID();
        inserir(somenteEndereco, "2026-10-20T15:00:00Z", null, null, ENDERECO);
        inserir(somenteCoordenadasZero, "2026-10-20T15:00:01Z", 0.0, 0.0, null);

        HttpResponse<String> endereco = get(ROTA + "/" + somenteEndereco, tokenCom("CENTRAL"));
        HttpResponse<String> zeros = get(ROTA + "/" + somenteCoordenadasZero, tokenCom("CENTRAL"));

        Map<String, Object> localizacaoEndereco = JsonPath.read(endereco.body(), "$.localizacao");
        assertEquals(3, localizacaoEndereco.size());
        assertNull(localizacaoEndereco.get("latitude"));
        assertNull(localizacaoEndereco.get("longitude"));
        assertEquals(ENDERECO, localizacaoEndereco.get("enderecoInformado"));

        Map<String, Object> localizacaoZeros = JsonPath.read(zeros.body(), "$.localizacao");
        assertEquals(0.0, localizacaoZeros.get("latitude"));
        assertEquals(0.0, localizacaoZeros.get("longitude"));
        assertNull(localizacaoZeros.get("enderecoInformado"));
    }

    @Test
    void detalheInexistenteDevolve404SanitizadoEIdentificadorMalformadoDevolve400() throws Exception {
        HttpResponse<String> inexistente = get(ROTA + "/" + UUID.randomUUID(), tokenCom("CENTRAL"));
        HttpResponse<String> malformado = get(ROTA + "/nao-e-um-uuid", tokenCom("CENTRAL"));

        assertEquals(404, inexistente.statusCode(), inexistente.body());
        assertTrue(inexistente.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
        assertEquals("OCORRENCIA_NAO_ENCONTRADA", JsonPath.<String>read(inexistente.body(), "$.codigo"));
        assertEquals("no-store", inexistente.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(400, malformado.statusCode(), malformado.body());
        assertEquals("PARAMETRO_INVALIDO", JsonPath.<String>read(malformado.body(), "$.codigo"));
        assertEquals("id", JsonPath.<String>read(malformado.body(), "$.campo"));
    }

    @Test
    void linhaPersistidaInconsistenteNoDetalheDevolve500SanitizadoEAListagemContinuaFuncionando() throws Exception {
        UUID id = UUID.randomUUID();
        inserir(id, "2026-10-20T15:00:00Z", null, null, "  " + ENDERECO + "  ");

        HttpResponse<String> detalhe = get(ROTA + "/" + id, tokenCom("CENTRAL"));
        HttpResponse<String> listagem = get(ROTA, tokenCom("CENTRAL"));

        assertEquals(500, detalhe.statusCode(), detalhe.body());
        assertEquals("ERRO_INTERNO", JsonPath.<String>read(detalhe.body(), "$.codigo"));
        assertFalse(detalhe.body().contains(ENDERECO));
        assertFalse(detalhe.body().contains(DESCRICAO));
        assertFalse(detalhe.body().contains("Exception"));
        assertEquals("no-store", detalhe.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals(200, listagem.statusCode(), listagem.body());
        assertEquals(1, JsonPath.<Integer>read(listagem.body(), "$.totalElementos"));
    }

    @Test
    void consultasNaoAlteramOBancoEMatrizDeAcessoNaoVazaDados() throws Exception {
        UUID id = UUID.randomUUID();
        inserir(id, "2026-10-20T15:00:00Z", null, null, ENDERECO);
        long antes = contar();

        assertEquals(200, get(ROTA, tokenCom("CENTRAL")).statusCode());
        assertEquals(200, get(ROTA + "/" + id, tokenCom("REGULADOR")).statusCode());
        HttpResponse<String> semToken = get(ROTA, null);
        HttpResponse<String> semPapel = get(ROTA + "/" + id, tokenCom("EQUIPE"));
        HttpResponse<String> acrInsuficiente = get(ROTA, JwtsAssinados.rs256(CONFIAVEL,
                JwtsAssinados.claimsValidasComPapeis("CENTRAL").claim("acr", "1")));
        HttpResponse<String> expirado = get(ROTA, JwtsAssinados.rs256(CONFIAVEL,
                JwtsAssinados.claimsValidasComPapeis("CENTRAL")
                        .issueTime(Date.from(Instant.now().minusSeconds(7200)))
                        .expirationTime(Date.from(Instant.now().minusSeconds(3600)))));

        assertEquals(401, semToken.statusCode());
        assertEquals(403, semPapel.statusCode());
        assertEquals(401, acrInsuficiente.statusCode());
        assertEquals(401, expirado.statusCode());
        for (HttpResponse<String> negada : List.of(semToken, semPapel, acrInsuficiente, expirado)) {
            assertEquals("", negada.body());
            assertEquals("no-store", negada.headers().firstValue("Cache-Control").orElseThrow());
            assertTrue(negada.headers().firstValue("Set-Cookie").isEmpty());
        }
        assertEquals(antes, contar());
    }

    @Test
    void metodosNaoAprovadosPermanecemBloqueadosNoServidorRealSemAlterarOBanco() throws Exception {
        UUID id = UUID.randomUUID();
        inserir(id, "2026-10-20T15:00:00Z", null, null, ENDERECO);
        String token = tokenCom("CENTRAL");

        for (String metodo : List.of("HEAD", "PUT", "PATCH", "DELETE")) {
            assertEquals(403, enviar(metodo, ROTA, token, null).statusCode(), metodo + " " + ROTA);
            assertEquals(403, enviar(metodo, ROTA + "/" + id, token, null).statusCode(), metodo + " detalhe");
        }
        assertEquals(403, enviar("GET", ROTA + "/" + id + "/pre-avaliacao", token, null).statusCode());
        assertEquals(403, enviar("POST", ROTA + "/" + id, token, "{}").statusCode());
        assertEquals(1, contar());
    }

    @Test
    void registroPublicoContinuaSemTokenEAOcorrenciaRegistradaEConsultavelPelosPapeisAutorizados() throws Exception {
        String corpo = "{\"descricao\":\"" + DESCRICAO + "\",\"telefoneContato\":\"" + TELEFONE
                + "\",\"localizacao\":{\"latitude\":0,\"longitude\":0}}";

        HttpResponse<String> criada = enviar("POST", ROTA, null, corpo);

        assertEquals(201, criada.statusCode(), criada.body());
        String id = JsonPath.read(criada.body(), "$.id");
        HttpResponse<String> detalhe = get(ROTA + "/" + id, tokenCom("REGULADOR"));
        assertEquals(200, detalhe.statusCode(), detalhe.body());
        assertEquals(DESCRICAO, JsonPath.<String>read(detalhe.body(), "$.descricao"));
        assertEquals(0.0, JsonPath.<Double>read(detalhe.body(), "$.localizacao.latitude"));
        assertEquals(0.0, JsonPath.<Double>read(detalhe.body(), "$.localizacao.longitude"));
        assertNull(JsonPath.<Object>read(detalhe.body(), "$.localizacao.enderecoInformado"));
        assertEquals(1, JsonPath.<Integer>read(get(ROTA, tokenCom("CENTRAL")).body(), "$.totalElementos"));
    }

    private void inserir(UUID id, String registradaEm, Double latitude, Double longitude, String endereco) {
        jdbc.update(INSERT, id, DESCRICAO, TELEFONE, latitude, longitude, endereco, registradaEm);
    }

    private long contar() {
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM ocorrencias", Long.class);
        return total == null ? 0 : total;
    }

    private static String tokenCom(String... papeis) {
        return JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis(papeis));
    }

    private HttpResponse<String> get(String caminho, String token) throws IOException, InterruptedException {
        return enviar("GET", caminho, token, null);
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
