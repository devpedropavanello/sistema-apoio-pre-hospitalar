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
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AvaliacaoOcorrenciaKeycloakRealIntegrationTest {

    private static final String REALM = IdentidadeDescartavel.REALM;
    private static final String CLIENT_API = "pre-hospitalar-api";
    private static final String CLIENT_BFF = "pre-hospitalar-bff";
    private static final String REDIRECT_URI_BFF = "http://127.0.0.1:1/callback-de-teste";
    private static final String LOOPBACK = "127.0.0.1";
    private static final String ROTA = "/api/v1/ocorrencias";
    private static final String INVALID_TOKEN = "Bearer error=\"invalid_token\"";
    private static final String OBSERVACOES = "Avaliação manual registrada pelo profissional.";
    private static final String CORPO = "{\"observacoes\":\"" + OBSERVACOES + "\"}";
    private static final String INSERT = """
            INSERT INTO ocorrencias
                (id, descricao, telefone_contato, latitude, longitude, endereco_informado, status, registrada_em)
            VALUES (?, 'Descrição sintética.', '+5511999990000', NULL, NULL, 'Rua Fictícia, 100', 'RECEBIDA',
                    '2026-10-20T15:00:00Z'::timestamptz)
            """;
    private static final String SELECT_AVALIACAO = """
            SELECT status, avaliacao_observacoes, avaliador_issuer, avaliador_subject, avaliador_papel
            FROM ocorrencias WHERE id = ?
            """;

    private static final IdentidadeDescartavel IDENTIDADE = IdentidadeDescartavel.iniciar();

    private static final String SEGREDO_DO_BFF = segredoSintetico();
    private static final String SENHA = segredoSintetico();
    private static final AtomicInteger SEQUENCIA_DE_USUARIOS = new AtomicInteger();

    private static TotpDeTeste totp;
    private static String tokenReguladorComMfa;
    private static String tokenCentralComMfa;
    private static String tokenSemPapelComMfa;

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

        tokenReguladorComMfa = obterTokenComSenhaETotp(criarUsuario("REGULADOR"));
        tokenCentralComMfa = obterTokenComSenhaETotp(criarUsuario("CENTRAL"));
        tokenSemPapelComMfa = obterTokenComSenhaETotp(criarUsuario(null));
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
    void servidorRealValidaTokensDoKeycloakComDecoderNimbusDeProducao() throws Exception {
        assertInstanceOf(NimbusJwtDecoder.class, jwtDecoder);
        assertFalse(Mockito.mockingDetails(jwtDecoder).isMock());
        JWTClaimsSet claims = SignedJWT.parse(tokenReguladorComMfa).getJWTClaimsSet();
        assertEquals("2", claims.getStringClaim("acr"));
        assertEquals(CLIENT_BFF, claims.getStringClaim("azp"));
        assertEquals(IDENTIDADE.issuerEsperado(), claims.getIssuer());
        assertEquals(List.of("REGULADOR"), rolesDaApi(claims));
    }

    @Test
    void reguladorComMfaAvaliaPersistindoIssuerESubjectDoTokenRealSemAlteracao() throws Exception {
        UUID id = inserir();
        JWTClaimsSet claims = SignedJWT.parse(tokenReguladorComMfa).getJWTClaimsSet();

        HttpResponse<String> resposta = avaliar(id, tokenReguladorComMfa);

        assertEquals(200, resposta.statusCode(), resposta.body());
        assertEquals(3, JsonPath.<Map<String, Object>>read(resposta.body(), "$").size());
        assertEquals("AVALIADA", JsonPath.<String>read(resposta.body(), "$.status"));
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertFalse(resposta.body().contains(claims.getSubject()));
        Map<String, Object> linha = jdbc.queryForMap(SELECT_AVALIACAO, id);
        assertEquals("AVALIADA", linha.get("status"));
        assertEquals(OBSERVACOES, linha.get("avaliacao_observacoes"));
        assertEquals(claims.getIssuer(), linha.get("avaliador_issuer"));
        assertEquals(claims.getSubject(), linha.get("avaliador_subject"));
        assertEquals("REGULADOR", linha.get("avaliador_papel"));

        HttpResponse<String> repetida = avaliar(id, tokenReguladorComMfa);
        assertEquals(409, repetida.statusCode(), repetida.body());
        assertEquals("OCORRENCIA_JA_AVALIADA", JsonPath.<String>read(repetida.body(), "$.codigo"));
        assertEquals(linha, jdbc.queryForMap(SELECT_AVALIACAO, id));
    }

    @Test
    void centralSemPapelAdulteradoEAusenteSaoRejeitadosSemEscrita() throws Exception {
        UUID id = inserir();

        HttpResponse<String> central = avaliar(id, tokenCentralComMfa);
        HttpResponse<String> semPapel = avaliar(id, tokenSemPapelComMfa);
        HttpResponse<String> adulterado = avaliar(id, JwtsAssinados.comAssinaturaAdulterada(tokenReguladorComMfa));
        HttpResponse<String> semToken = avaliar(id, null);

        assertEquals(403, central.statusCode());
        assertEquals(403, semPapel.statusCode());
        assertEquals(401, adulterado.statusCode());
        assertEquals(INVALID_TOKEN, adulterado.headers().firstValue("WWW-Authenticate").orElseThrow());
        assertEquals(401, semToken.statusCode());
        assertEquals("Bearer", semToken.headers().firstValue("WWW-Authenticate").orElseThrow());
        for (HttpResponse<String> negada : List.of(central, semPapel, adulterado, semToken)) {
            assertEquals("", negada.body());
            assertEquals("no-store", negada.headers().firstValue("Cache-Control").orElseThrow());
            assertTrue(negada.headers().firstValue("Set-Cookie").isEmpty());
        }
        Map<String, Object> linha = jdbc.queryForMap(SELECT_AVALIACAO, id);
        assertEquals("RECEBIDA", linha.get("status"));
        assertNull(linha.get("avaliacao_observacoes"));
        assertNull(linha.get("avaliador_subject"));
    }

    @Test
    void centralContinuaConsultandoAOcorrenciaAvaliada() throws Exception {
        UUID id = inserir();
        assertEquals(200, avaliar(id, tokenReguladorComMfa).statusCode());

        HttpResponse<String> detalhe = enviar("GET", ROTA + "/" + id, tokenCentralComMfa, null);

        assertEquals(200, detalhe.statusCode(), detalhe.body());
        assertEquals("AVALIADA", JsonPath.<String>read(detalhe.body(), "$.status"));
        assertFalse(detalhe.body().contains(OBSERVACOES));
    }

    private UUID inserir() {
        UUID id = UUID.randomUUID();
        jdbc.update(INSERT, id);
        return id;
    }

    private HttpResponse<String> avaliar(UUID id, String token) throws IOException, InterruptedException {
        return enviar("POST", ROTA + "/" + id + "/avaliacao", token, CORPO);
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

    private static UsuarioSintetico criarUsuario(String papel) {
        String nome = "avaliacao.sintetico." + SEQUENCIA_DE_USUARIOS.incrementAndGet();
        String segredo = totp.segredoAleatorio();
        String credenciais = "{\"type\":\"password\",\"value\":\"" + SENHA + "\",\"temporary\":false},"
                + totp.credencialDeImportacao(segredo);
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
