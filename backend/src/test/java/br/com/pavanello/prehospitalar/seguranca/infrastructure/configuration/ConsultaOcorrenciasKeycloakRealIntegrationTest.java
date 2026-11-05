package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import javax.sql.DataSource;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce.Sessao;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce.Tipo;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.TotpDeTeste;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class ConsultaOcorrenciasKeycloakRealIntegrationTest {

    private static final String REALM = IdentidadeDescartavel.REALM;
    private static final String CLIENT_API = "pre-hospitalar-api";
    private static final String CLIENT_BFF = "pre-hospitalar-bff";
    private static final String REDIRECT_URI_BFF = "http://127.0.0.1:1/callback-de-teste";
    private static final String LOOPBACK = "127.0.0.1";
    private static final String ROTA = "/api/v1/ocorrencias";
    private static final String INVALID_TOKEN = "Bearer error=\"invalid_token\"";
    private static final String TELEFONE = "+5511999990000";
    private static final String DESCRICAO = "Descrição sintética: queda de bicicleta.";
    private static final String ENDERECO = "Rua Fictícia, 100";
    private static final String INSERT = """
            INSERT INTO ocorrencias
                (id, descricao, telefone_contato, latitude, longitude, endereco_informado, status, registrada_em)
            VALUES (?, ?, ?, ?::double precision, ?::double precision, ?::text, 'RECEBIDA', ?::timestamptz)
            """;

    private static final IdentidadeDescartavel IDENTIDADE = IdentidadeDescartavel.iniciar();

    private static final String SEGREDO_DO_BFF = segredoSintetico();
    private static final String SENHA = segredoSintetico();
    private static final AtomicInteger SEQUENCIA_DE_USUARIOS = new AtomicInteger();

    private static TotpDeTeste totp;
    private static String tokenCentralComMfa;
    private static String tokenReguladorComMfa;
    private static String tokenSemPapelComMfa;
    private static String tokenCentralSomenteComSenha;

    private record UsuarioSintetico(String nome, String segredoTotp) {
    }

    @LocalServerPort
    private int porta;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private SegurancaJwtProperties politica;

    private HttpClient cliente;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry registro) {
        registro.add("app.security.jwt.issuer-uri", IDENTIDADE::issuerEsperado);
        registro.add("app.security.jwt.jwk-set-uri",
                () -> IDENTIDADE.urlPublica("/realms/" + REALM + "/protocol/openid-connect/certs"));
        registro.add("app.security.jwt.audiences", () -> CLIENT_API);
        registro.add("app.security.jwt.authorized-party", () -> CLIENT_BFF);
        registro.add("app.security.jwt.minimum-acr", () -> "2");
    }

    @BeforeAll
    static void prepararIdentidadeTemporariaEObterTokensReais() {
        totp = TotpDeTeste.daPoliticaDoRealm(IDENTIDADE.kcadm("get", "realms/" + REALM));

        String idBff = idDoCliente(CLIENT_BFF);
        IDENTIDADE.kcadm("update", "clients/" + idBff, "-r", REALM,
                "-s", "enabled=true",
                "-s", "redirectUris[0]=" + REDIRECT_URI_BFF,
                "-s", "secret=" + SEGREDO_DO_BFF);

        tokenCentralComMfa = obterTokenComSenhaETotp(criarUsuario("CENTRAL", true));
        tokenReguladorComMfa = obterTokenComSenhaETotp(criarUsuario("REGULADOR", true));
        tokenSemPapelComMfa = obterTokenComSenhaETotp(criarUsuario(null, true));

        IDENTIDADE.kcadm("update", "clients/" + idBff, "-r", REALM, "-s", "attributes.\"minimum.acr.value\"=1");
        UsuarioSintetico somenteSenha = criarUsuario("CENTRAL", false);
        tokenCentralSomenteComSenha = fluxoDoBff().obterAccessToken(somenteSenha.nome(), SENHA);
    }

    @AfterAll
    static void encerrarIdentidade() {
        IDENTIDADE.close();
    }

    @BeforeEach
    void comprovarBancoDescartavelEPrepararCenario() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        TestcontainersConfiguration.verificarDataSource(container, dataSource);
        jdbc.update("DELETE FROM ocorrencias");
        cliente = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    @AfterEach
    void limparBancoDescartavel() {
        cliente.close();
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        jdbc.update("DELETE FROM ocorrencias");
    }

    @Test
    void servidorRealValidaTokensDoKeycloakDescartavelComDecoderNimbusDeProducaoENivelDois() {
        assertInstanceOf(NimbusJwtDecoder.class, jwtDecoder);
        assertFalse(Mockito.mockingDetails(jwtDecoder).isMock());
        assertEquals(2, politica.minimumAcr());
        assertEquals(IDENTIDADE.issuerEsperado(), politica.issuerUri());
        assertEquals(IDENTIDADE.urlPublica("/realms/" + REALM + "/protocol/openid-connect/certs"),
                politica.jwkSetUri().toString());
    }

    @Test
    void tokensDeMfaEmitidosPeloKeycloakCarregamAcrDoisAzpDoBffEPapelEsperado() throws Exception {
        for (Map.Entry<String, String> entrada : Map.of(
                "CENTRAL", tokenCentralComMfa, "REGULADOR", tokenReguladorComMfa).entrySet()) {
            JWTClaimsSet claims = SignedJWT.parse(entrada.getValue()).getJWTClaimsSet();

            assertEquals("2", claims.getStringClaim("acr"));
            assertEquals(CLIENT_BFF, claims.getStringClaim("azp"));
            assertEquals(IDENTIDADE.issuerEsperado(), claims.getIssuer());
            assertTrue(claims.getAudience().contains(CLIENT_API));
            assertEquals(List.of(entrada.getKey()), rolesDaApi(claims));
        }
    }

    @Test
    void papelCentralComMfaListaOcorrenciasComProjecaoMinima() throws Exception {
        UUID maisAntigo = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID maisRecente = UUID.fromString("00000000-0000-0000-0000-000000000002");
        inserir(maisAntigo, "2026-10-20T10:00:00.000001Z", -23.5, -46.6, ENDERECO);
        inserir(maisRecente, "2026-10-20T12:00:00.123456Z", null, null, ENDERECO);

        HttpResponse<String> resposta = get(ROTA, tokenCentralComMfa);

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
        assertEquals(List.of(maisRecente.toString(), maisAntigo.toString()),
                JsonPath.<List<String>>read(resposta.body(), "$.itens[*].id"));
        assertEquals(3, JsonPath.<Map<String, Object>>read(resposta.body(), "$.itens[0]").size());
        assertEquals("2026-10-20T12:00:00.123456Z", JsonPath.<String>read(resposta.body(), "$.itens[0].registradaEm"));
        assertEquals("RECEBIDA", JsonPath.<String>read(resposta.body(), "$.itens[0].status"));
        assertEquals(2, JsonPath.<Integer>read(resposta.body(), "$.totalElementos"));
        assertFalse(resposta.body().contains(DESCRICAO));
        assertFalse(resposta.body().contains(TELEFONE));
        assertFalse(resposta.body().contains(ENDERECO));
        assertFalse(resposta.body().contains("latitude"));
    }

    @Test
    void papelReguladorComMfaConsultaDetalheComOsCamposAprovados() throws Exception {
        UUID id = UUID.randomUUID();
        inserir(id, "2026-10-20T15:00:00.120000Z", -23.55052, -46.633308, ENDERECO);

        HttpResponse<String> resposta = get(ROTA + "/" + id, tokenReguladorComMfa);

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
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
    }

    @Test
    void papelCentralComMfaTambemConsultaDetalheEReguladorTambemListaOcorrencias() throws Exception {
        UUID id = UUID.randomUUID();
        inserir(id, "2026-10-20T15:00:00Z", null, null, ENDERECO);

        assertEquals(200, get(ROTA + "/" + id, tokenCentralComMfa).statusCode());
        assertEquals(200, get(ROTA, tokenReguladorComMfa).statusCode());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rotasDeConsulta")
    void contaAutenticadaComMfaSemPapelAutorizadoRecebe403SemCorpo(String nome, String caminho) throws Exception {
        HttpResponse<String> resposta = get(caminho, tokenSemPapelComMfa);

        assertEquals(403, resposta.statusCode());
        assertEquals("", resposta.body());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rotasDeConsulta")
    void tokenRealComPapelCentralMasAcrUmEhRejeitadoComInvalidTokenSomentePorCausaDoNivel(
            String nome, String caminho) throws Exception {
        JWTClaimsSet claims = SignedJWT.parse(tokenCentralSomenteComSenha).getJWTClaimsSet();
        assertEquals("1", claims.getStringClaim("acr"));
        assertEquals(CLIENT_BFF, claims.getStringClaim("azp"));
        assertEquals(IDENTIDADE.issuerEsperado(), claims.getIssuer());
        assertEquals(List.of("CENTRAL"), rolesDaApi(claims));

        HttpResponse<String> resposta = get(caminho, tokenCentralSomenteComSenha);

        assertEquals(401, resposta.statusCode());
        assertEquals(INVALID_TOKEN, resposta.headers().firstValue("WWW-Authenticate").orElseThrow());
        assertEquals("", resposta.body());
        assertTrue(resposta.headers().firstValue("Set-Cookie").isEmpty());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rotasDeConsulta")
    void ausenciaDeTokenRecebe401SemDetalhes(String nome, String caminho) throws Exception {
        HttpResponse<String> resposta = get(caminho, null);

        assertEquals(401, resposta.statusCode());
        assertEquals("Bearer", resposta.headers().firstValue("WWW-Authenticate").orElseThrow());
        assertEquals("", resposta.body());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rotasDeConsulta")
    void tokenDoKeycloakComAssinaturaAdulteradaRecebe401(String nome, String caminho) throws Exception {
        HttpResponse<String> resposta = get(caminho, JwtsAssinados.comAssinaturaAdulterada(tokenCentralComMfa));

        assertEquals(401, resposta.statusCode());
        assertEquals(INVALID_TOKEN, resposta.headers().firstValue("WWW-Authenticate").orElseThrow());
        assertEquals("", resposta.body());
    }

    static Stream<Arguments> rotasDeConsulta() {
        return Stream.of(
                Arguments.of("listagem", ROTA),
                Arguments.of("detalhe", ROTA + "/" + UUID.fromString("00000000-0000-0000-0000-0000000000aa")));
    }

    @Test
    void demaisRotasEMetodosPermanecemNegadosParaPapeisAutorizadosComMfaESemAlterarOBanco() throws Exception {
        UUID id = UUID.randomUUID();
        inserir(id, "2026-10-20T15:00:00Z", null, null, ENDERECO);

        for (String token : List.of(tokenCentralComMfa, tokenReguladorComMfa)) {
            for (String metodo : List.of("PUT", "PATCH", "DELETE")) {
                assertEquals(403, enviar(metodo, ROTA, token, null).statusCode(), metodo + " " + ROTA);
                assertEquals(403, enviar(metodo, ROTA + "/" + id, token, null).statusCode(), metodo + " detalhe");
            }
            assertEquals(403, enviar("POST", ROTA + "/" + id, token, "{}").statusCode());
            assertEquals(403, enviar("GET", ROTA + "/" + id + "/pre-avaliacao", token, null).statusCode());
            assertEquals(403, enviar("GET", "/api/v1/outra-rota", token, null).statusCode());
            assertEquals(403, enviar("GET", "/actuator/health", token, null).statusCode());
        }
        assertEquals(1, contar());
    }

    @Test
    void consultasComTokensRealmenteEmitidosNaoAlteramOBanco() throws Exception {
        UUID id = UUID.randomUUID();
        inserir(id, "2026-10-20T15:00:00Z", null, null, ENDERECO);
        long antes = contar();

        assertEquals(200, get(ROTA, tokenCentralComMfa).statusCode());
        assertEquals(200, get(ROTA + "/" + id, tokenReguladorComMfa).statusCode());
        assertEquals(403, get(ROTA, tokenSemPapelComMfa).statusCode());
        assertEquals(401, get(ROTA, tokenCentralSomenteComSenha).statusCode());
        assertEquals(401, get(ROTA, null).statusCode());

        assertEquals(antes, contar());
    }

    @Test
    void registroPublicoContinuaSemTokenEAOcorrenciaRegistradaEConsultavelComTokenRealDoKeycloak() throws Exception {
        String corpo = "{\"descricao\":\"" + DESCRICAO + "\",\"telefoneContato\":\"" + TELEFONE
                + "\",\"localizacao\":{\"latitude\":0,\"longitude\":0}}";

        HttpResponse<String> criada = enviar("POST", ROTA, null, corpo);

        assertEquals(201, criada.statusCode(), criada.body());
        String id = JsonPath.read(criada.body(), "$.id");
        HttpResponse<String> detalhe = get(ROTA + "/" + id, tokenReguladorComMfa);
        assertEquals(200, detalhe.statusCode(), detalhe.body());
        assertEquals(DESCRICAO, JsonPath.<String>read(detalhe.body(), "$.descricao"));
        assertEquals(1, JsonPath.<Integer>read(get(ROTA, tokenCentralComMfa).body(), "$.totalElementos"));
    }

    private void inserir(UUID id, String registradaEm, Double latitude, Double longitude, String endereco) {
        jdbc.update(INSERT, id, DESCRICAO, TELEFONE, latitude, longitude, endereco, registradaEm);
    }

    private long contar() {
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM ocorrencias", Long.class);
        return total == null ? 0 : total;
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

    private static String obterTokenComSenhaETotp(UsuarioSintetico usuario) {
        Sessao sessao = fluxoDoBff().iniciar();
        sessao.enviarCredenciais(usuario.nome(), SENHA);
        assertEquals(Tipo.OTP, sessao.etapa().tipo());
        sessao.enviarOtp(totp.codigoAtual(usuario.segredoTotp()));
        assertEquals(Tipo.CODIGO, sessao.etapa().tipo());
        String token = sessao.obterAccessToken();
        assertNotNull(token);
        return token;
    }

    @SuppressWarnings("unchecked")
    private static List<String> rolesDaApi(JWTClaimsSet claims) throws ParseException {
        Map<String, Object> recursos = claims.getJSONObjectClaim("resource_access");
        return (List<String>) ((Map<String, Object>) recursos.get(CLIENT_API)).get("roles");
    }

    private static FluxoAuthorizationCodePkce fluxoDoBff() {
        return new FluxoAuthorizationCodePkce(IDENTIDADE, CLIENT_BFF, SEGREDO_DO_BFF, REDIRECT_URI_BFF);
    }

    private static UsuarioSintetico criarUsuario(String papel, boolean comOtp) {
        String nome = "consulta.sintetico." + SEQUENCIA_DE_USUARIOS.incrementAndGet();
        String segredo = comOtp ? totp.segredoAleatorio() : null;
        String credenciais = "{\"type\":\"password\",\"value\":\"" + SENHA + "\",\"temporary\":false}"
                + (comOtp ? "," + totp.credencialDeImportacao(segredo) : "");
        String papeis = papel == null ? "" : ",\"clientRoles\":{\"" + CLIENT_API + "\":[\"" + papel + "\"]}";
        String usuario = "{\"username\":\"" + nome + "\",\"enabled\":true,\"email\":\"" + nome
                + "@teste.invalid\",\"emailVerified\":true,\"firstName\":\"Sintetico\",\"lastName\":\"Teste\","
                + "\"credentials\":[" + credenciais + "]" + papeis + "}";
        IDENTIDADE.kcadm("create", "partialImport", "-r", REALM, "-s", "ifResourceExists=FAIL",
                "-s", "users=[" + usuario + "]");
        return new UsuarioSintetico(nome, segredo);
    }

    private static String idDoCliente(String clientId) {
        String json = IDENTIDADE.kcadm("get", "clients", "-r", REALM, "-q", "clientId=" + clientId, "--fields", "id");
        List<String> ids = JsonPath.read(json, "$[*].id");
        assertEquals(1, ids.size());
        return ids.get(0);
    }

    private static String segredoSintetico() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
