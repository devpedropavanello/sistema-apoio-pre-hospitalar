package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        SegurancaAcessoProfissionalTestConfiguration.AcessoProfissionalDeTesteController.class,
        SegurancaVariantesDePoliticaTestConfiguration.VarianteDePoliticaDeTesteController.class})
@Import({
        SegurancaHttpConfiguration.class,
        SegurancaAcessoProfissionalTestConfiguration.class,
        SegurancaVariantesDePoliticaTestConfiguration.class,
        SegurancaTokensReaisKeycloakHttpTest.DecoderSinteticoDeNivelUmDeTeste.class})
class SegurancaTokensReaisKeycloakHttpTest {

    private static final Logger LOG = LoggerFactory.getLogger(SegurancaTokensReaisKeycloakHttpTest.class);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private static final String REALM = IdentidadeDescartavel.REALM;
    private static final String CLIENT_API = "pre-hospitalar-api";
    private static final String CLIENT_BFF = "pre-hospitalar-bff";
    private static final String REDIRECT_URI_DE_TESTE = "http://127.0.0.1:1/callback-de-teste";
    private static final String ROTA = SegurancaAcessoProfissionalTestConfiguration.ROTA;
    private static final int NIVEL_ACR_SINTETICO = 1;
    private static final String INVALID_TOKEN = "Bearer error=\"invalid_token\"";
    private static final String DESCRICAO_PAR_OBRIGATORIO = "Pushed Authorization Request is only allowed.";
    private static final String DESCRICAO_SEM_METODO_PKCE = "Missing parameter: code_challenge_method";
    private static final String DESCRICAO_SEM_CODE_CHALLENGE = "Missing parameter: code_challenge";
    private static final String DESCRICAO_CODE_CHALLENGE_INVALIDO = "Invalid parameter: code_challenge";
    private static final String DESCRICAO_METODO_PKCE_DIVERGENTE =
            "Invalid parameter: code challenge method is not matching the configured one";
    private static final Map<String, String> PKCE_S256_VALIDO = Map.of(
            "code_challenge", desafioS256(segredoSintetico()), "code_challenge_method", "S256");

    private static final IdentidadeDescartavel IDENTIDADE = IdentidadeDescartavel.iniciar();

    private static final String SEGREDO_DO_CLIENT = segredoSintetico();
    private static final String SENHA_CENTRAL = segredoSintetico();
    private static final String SENHA_SEM_PAPEL = segredoSintetico();

    private static String idCentral;
    private static String tokenCentral;
    private static String tokenSemPapel;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private JwtAuthenticationConverter conversor;

    @Autowired
    private SegurancaJwtProperties politica;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry registro) {
        registro.add("app.security.jwt.issuer-uri", IDENTIDADE::issuerEsperado);
        registro.add("app.security.jwt.jwk-set-uri",
                () -> IDENTIDADE.urlPublica("/realms/" + REALM + "/protocol/openid-connect/certs"));
        registro.add("app.security.jwt.audiences", () -> CLIENT_API);
        registro.add("app.security.jwt.authorized-party", () -> CLIENT_BFF);
        registro.add("app.security.jwt.minimum-acr", () -> "2");
        registro.add(SegurancaVariantesDePoliticaTestConfiguration.PROPRIEDADE_NIVEL_BASE_SINTETICO,
                () -> String.valueOf(NIVEL_ACR_SINTETICO));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class DecoderSinteticoDeNivelUmDeTeste {

        @Bean
        @Primary
        JwtDecoder decoderSinteticoDeNivelUm(SegurancaJwtProperties operacional, SegurancaJwksProperties jwks) {
            SegurancaJwtProperties politica = new SegurancaJwtProperties(
                    operacional.issuerUri(), operacional.jwkSetUri(), operacional.audiences(),
                    operacional.authorizedParty(), NIVEL_ACR_SINTETICO, operacional.clockSkew());
            return new SegurancaJwtConfiguration().jwtDecoder(
                    politica, jwks, SegurancaJwtConfiguration.validadorDeAccessToken(politica, Clock.systemUTC()));
        }
    }

    @BeforeAll
    static void configurarIdentidadeTemporariaEObterTokensReais() {
        String idBff = idDoCliente(CLIENT_BFF);
        IDENTIDADE.kcadm("update", "clients/" + idBff, "-r", REALM,
                "-s", "enabled=true",
                "-s", "redirectUris[0]=" + REDIRECT_URI_DE_TESTE,
                "-s", "secret=" + SEGREDO_DO_CLIENT);
        reduzirNivelMinimoDeAcrDoBffParaUmParaDemonstrarLoginSomenteComSenha(idBff);

        idCentral = criarUsuarioSintetico("central.sintetico", SENHA_CENTRAL);
        criarUsuarioSintetico("sem.papel.sintetico", SENHA_SEM_PAPEL);
        IDENTIDADE.kcadm("add-roles", "-r", REALM, "--uusername", "central.sintetico",
                "--cclientid", CLIENT_API, "--rolename", "CENTRAL");

        tokenCentral = novoFluxo().obterAccessToken("central.sintetico", SENHA_CENTRAL);
        tokenSemPapel = novoFluxo().obterAccessToken("sem.papel.sintetico", SENHA_SEM_PAPEL);
    }

    @AfterAll
    static void encerrarIdentidade() {
        IDENTIDADE.close();
    }

    @Test
    void cadeiaRealUsaDecoderNimbusEConversorDeProducaoSemSubstitutos() {
        assertInstanceOf(NimbusJwtDecoder.class, jwtDecoder);
        assertFalse(Mockito.mockingDetails(jwtDecoder).isMock());
        assertFalse(Mockito.mockingDetails(conversor).isMock());
        assertEquals(IDENTIDADE.issuerEsperado(), politica.issuerUri());
    }

    @Test
    void accessTokenRealComPapelCentralRecebe204() throws Exception {
        MvcResult resultado = mockMvc.perform(comBearer(ROTA, tokenCentral))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
    }

    @Test
    void accessTokenRealDeUsuarioSemPapelPermitidoRecebe403() throws Exception {
        mockMvc.perform(comBearer(ROTA, tokenSemPapel))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""));
    }

    @Test
    void tokenAusenteRecebe401() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(content().string(""));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tokensReaisAdulterados")
    void tokenRealAdulteradoOuMalformadoRecebe401(String nome, String token) throws Exception {
        mockMvc.perform(comBearer(ROTA, token))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", INVALID_TOKEN))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""));
    }

    static Stream<Arguments> tokensReaisAdulterados() throws Exception {
        JWTClaimsSet.Builder claimsDoCentral = new JWTClaimsSet.Builder(
                SignedJWT.parse(tokenCentral).getJWTClaimsSet());
        return Stream.of(
                Arguments.of("assinatura adulterada", JwtsAssinados.comAssinaturaAdulterada(tokenCentral)),
                Arguments.of("payload do papel CENTRAL com a assinatura de usuário sem papel",
                        JwtsAssinados.comPayloadSubstituidoMantendoAssinatura(tokenSemPapel, claimsDoCentral)),
                Arguments.of("token sem assinatura", tokenCentral.substring(0, tokenCentral.lastIndexOf('.') + 1)),
                Arguments.of("token malformado", "isto-nao-e-um-jwt"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("politicasIncompativeisComOTokenReal")
    void tokenRealQueNaoAtendeAPoliticaDaVarianteRecebe401(String variante) throws Exception {
        mockMvc.perform(comBearer(SegurancaVariantesDePoliticaTestConfiguration.PREFIXO + variante, tokenCentral))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", INVALID_TOKEN))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""));
    }

    static Stream<Arguments> politicasIncompativeisComOTokenReal() {
        return Stream.of(
                Arguments.of("issuer-incorreto"),
                Arguments.of("audiencia-incorreta"),
                Arguments.of("azp-incorreto"),
                Arguments.of("acr-minimo-maior"),
                Arguments.of("token-expirado"));
    }

    @Test
    void variantesDePoliticaSoRejeitamPorCausaDaClaimAlterada() throws Exception {
        mockMvc.perform(comBearer(SegurancaVariantesDePoliticaTestConfiguration.PREFIXO + "controle", tokenCentral))
                .andExpect(status().isNoContent());
    }

    @Test
    void claimsEAssinaturaDoTokenRealCorrespondemEstritamenteAPoliticaConfigurada() throws Exception {
        SignedJWT jwt = SignedJWT.parse(tokenCentral);
        JWTClaimsSet claims = jwt.getJWTClaimsSet();
        Instant agora = Instant.now();

        assertEquals(JWSAlgorithm.RS256, jwt.getHeader().getAlgorithm());
        assertNotNull(jwt.getHeader().getKeyID());
        assertEquals("JWT", jwt.getHeader().getType().getType());
        assertTrue(assinaturaConfereComChavePublicaDoJwks(jwt), "Assinatura não confere com a chave do JWKS");

        assertEquals(politica.issuerUri(), claims.getIssuer());
        assertTrue(claims.getAudience().contains(CLIENT_API));
        assertEquals(politica.audiences().get(0), CLIENT_API);
        assertEquals(politica.authorizedParty(), claims.getStringClaim("azp"));
        assertEquals("Bearer", claims.getStringClaim("typ"));
        assertEquals(idCentral, claims.getSubject());
        assertDoesNotThrowUuid(claims.getSubject());
        assertTrue(claims.getIssueTime().toInstant().isBefore(agora.plusSeconds(60)));
        assertTrue(claims.getExpirationTime().toInstant().isAfter(agora));
        assertEquals(300, Duration.between(claims.getIssueTime().toInstant(),
                claims.getExpirationTime().toInstant()).toSeconds());
        if (claims.getNotBeforeTime() != null) {
            assertFalse(claims.getNotBeforeTime().toInstant().isAfter(agora.plusSeconds(60)));
        }

        Map<String, Object> recursos = claims.getJSONObjectClaim("resource_access");
        assertEquals(List.of(CLIENT_API), List.copyOf(recursos.keySet()));
        @SuppressWarnings("unchecked")
        Map<String, Object> daApi = (Map<String, Object>) recursos.get(CLIENT_API);
        assertEquals(List.of("CENTRAL"), daApi.get("roles"));

        String acr = claims.getStringClaim("acr");
        assertNotNull(acr);
        assertTrue(acr.matches("[0-9]{1,9}"));
        assertTrue(Integer.parseInt(acr) >= NIVEL_ACR_SINTETICO);

        LOG.info("Token real observado: alg={} typ(header)={} kid=presente iss={} aud={} azp={} typ(payload)={} "
                        + "acr={} nbf={} ttl={}s roles({})={} claims={}",
                jwt.getHeader().getAlgorithm(), jwt.getHeader().getType(), claims.getIssuer(),
                claims.getAudience(), claims.getStringClaim("azp"), claims.getStringClaim("typ"), acr,
                claims.getNotBeforeTime() == null ? "ausente" : "presente", 300, CLIENT_API, daApi.get("roles"),
                claims.getClaims().keySet().stream().sorted().collect(Collectors.joining(",")));
    }

    @Test
    void acrEmitidoAposLoginSemMfaEONivelUmEOValorNaoComprovaMfa() throws Exception {
        assertEquals("1", SignedJWT.parse(tokenCentral).getJWTClaimsSet().getStringClaim("acr"));
        assertEquals("1", SignedJWT.parse(tokenSemPapel).getJWTClaimsSet().getStringClaim("acr"));
    }

    @Test
    void tokenRealDeUsuarioSemPapelNaoTemResourceAccessDaApi() throws Exception {
        JWTClaimsSet claims = SignedJWT.parse(tokenSemPapel).getJWTClaimsSet();
        Map<String, Object> recursos = claims.getJSONObjectClaim("resource_access");

        assertTrue(recursos == null || !recursos.containsKey(CLIENT_API));
    }

    @Test
    void directAccessGrantsEClientCredentialsContinuamRejeitadosPeloBff() throws Exception {
        String endpoint = IDENTIDADE.urlPublica("/realms/" + REALM + "/protocol/openid-connect/token");

        HttpResponse<String> senha = postarFormulario(endpoint, Map.of(
                "grant_type", "password", "username", "central.sintetico", "password", SENHA_CENTRAL));
        HttpResponse<String> credenciais = postarFormulario(endpoint, Map.of("grant_type", "client_credentials"));

        assertEquals(400, senha.statusCode());
        assertEquals(401, credenciais.statusCode());
        for (HttpResponse<String> resposta : List.of(senha, credenciais)) {
            assertEquals("unauthorized_client", JsonPath.read(resposta.body(), "$.error"));
            assertFalse(resposta.body().contains("access_token"));
        }
    }

    @Test
    void autorizacaoDiretaSemParEhRejeitadaMesmoComPkceS256Valido() throws Exception {
        HttpResponse<String> resposta = autorizar(parametrosDeAutorizacao(PKCE_S256_VALIDO));

        assertEquals(302, resposta.statusCode());
        String destino = resposta.headers().firstValue("Location").orElse("");
        assertTrue(destino.startsWith(REDIRECT_URI_DE_TESTE + "?"), "Redirecionamento inesperado");
        Map<String, String> retorno = decodificar(URI.create(destino).getRawQuery());
        assertEquals("invalid_request", retorno.get("error"));
        assertEquals(DESCRICAO_PAR_OBRIGATORIO, retorno.get("error_description"));
        assertFalse(retorno.containsKey("code"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("parsSemPkceS256")
    void parAutenticadoSemPkceS256EhRejeitadoPeloEndpointPar(String nome, Map<String, String> pkce,
            String descricaoEsperada) throws Exception {
        HttpResponse<String> resposta = postarFormulario(enderecoDoPar(), parametrosDeAutorizacao(pkce));

        assertEquals(400, resposta.statusCode());
        assertEquals("invalid_request", JsonPath.read(resposta.body(), "$.error"));
        assertEquals(descricaoEsperada, JsonPath.read(resposta.body(), "$.error_description"));
        assertFalse(resposta.body().contains("request_uri"));
    }

    static Stream<Arguments> parsSemPkceS256() {
        return Stream.of(
                Arguments.of("sem parâmetros PKCE", Map.<String, String>of(), DESCRICAO_SEM_METODO_PKCE),
                Arguments.of("S256 sem code_challenge", Map.of("code_challenge_method", "S256"),
                        DESCRICAO_SEM_CODE_CHALLENGE),
                Arguments.of("S256 com code_challenge malformado", Map.of(
                        "code_challenge", "curto", "code_challenge_method", "S256"),
                        DESCRICAO_CODE_CHALLENGE_INVALIDO),
                Arguments.of("code_challenge_method plain", Map.of(
                        "code_challenge", "a".repeat(43), "code_challenge_method", "plain"),
                        DESCRICAO_METODO_PKCE_DIVERGENTE));
    }

    @Test
    void parAutenticadoComOsMesmosParametrosEPkceS256ValidoEhAceitoEConduzAoLogin() throws Exception {
        HttpResponse<String> par = postarFormulario(enderecoDoPar(), parametrosDeAutorizacao(PKCE_S256_VALIDO));

        assertEquals(201, par.statusCode());
        String requestUri = JsonPath.read(par.body(), "$.request_uri");
        assertTrue(requestUri.startsWith("urn:ietf:params:oauth:request_uri:"));
        assertTrue(((Number) JsonPath.read(par.body(), "$.expires_in")).longValue() > 0);

        HttpResponse<String> autorizacao = autorizar(Map.of("client_id", CLIENT_BFF, "request_uri", requestUri));

        assertEquals(302, autorizacao.statusCode());
        URI interno = URI.create(autorizacao.headers().firstValue("Location").orElseThrow());
        assertEquals(URI.create(IDENTIDADE.issuerEsperado()).getAuthority(), interno.getAuthority());
        assertEquals("/realms/" + REALM + "/login-actions/authenticate", interno.getRawPath());
        assertFalse(decodificar(interno.getRawQuery()).containsKey("error"));

        HttpResponse<String> login = HTTP.send(HttpRequest.newBuilder(URI.create(IDENTIDADE.urlPublica(
                        interno.getRawPath() + "?" + interno.getRawQuery())))
                .header("Cookie", cookiesDe(autorizacao))
                .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());

        assertEquals(200, login.statusCode());
        assertTrue(login.body().contains("id=\"kc-form-login\""), "Autorização por PAR não chegou ao login");
    }

    private static String cookiesDe(HttpResponse<?> resposta) {
        return resposta.headers().allValues("Set-Cookie").stream()
                .map(definicao -> definicao.split(";", 2)[0].strip())
                .filter(par -> par.indexOf('=') > 0 && !par.endsWith("="))
                .collect(Collectors.joining("; "));
    }

    @Test
    void helperUsaParSomenteParaOClientProfissional() {
        assertEquals(CLIENT_BFF, FluxoAuthorizationCodePkce.CLIENT_PROFISSIONAL);
        assertTrue(novoFluxo().exigePar());
        assertFalse(new FluxoAuthorizationCodePkce(IDENTIDADE, "client-sintetico-de-controle", SEGREDO_DO_CLIENT,
                REDIRECT_URI_DE_TESTE).exigePar());
    }

    private static Map<String, String> parametrosDeAutorizacao(Map<String, String> pkce) {
        Map<String, String> parametros = new LinkedHashMap<>();
        parametros.put("client_id", CLIENT_BFF);
        parametros.put("response_type", "code");
        parametros.put("scope", "openid");
        parametros.put("redirect_uri", REDIRECT_URI_DE_TESTE);
        parametros.put("state", UUID.randomUUID().toString());
        parametros.put("nonce", UUID.randomUUID().toString());
        parametros.putAll(pkce);
        return parametros;
    }

    private static HttpResponse<String> autorizar(Map<String, String> parametros)
            throws IOException, InterruptedException {
        String consulta = parametros.entrySet().stream()
                .map(entrada -> codificar(entrada.getKey()) + "=" + codificar(entrada.getValue()))
                .collect(Collectors.joining("&"));
        return HTTP.send(HttpRequest.newBuilder(URI.create(IDENTIDADE.urlPublica(
                        "/realms/" + REALM + "/protocol/openid-connect/auth?" + consulta)))
                .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String enderecoDoPar() {
        return IDENTIDADE.urlPublica(FluxoAuthorizationCodePkce.CAMINHO_DO_ENDPOINT_PAR);
    }

    private static Map<String, String> decodificar(String consulta) {
        Map<String, String> valores = new LinkedHashMap<>();
        for (String par : consulta.split("&")) {
            int separador = par.indexOf('=');
            if (separador > 0) {
                valores.put(URLDecoder.decode(par.substring(0, separador), StandardCharsets.UTF_8),
                        URLDecoder.decode(par.substring(separador + 1), StandardCharsets.UTF_8));
            }
        }
        return valores;
    }

    private static boolean assinaturaConfereComChavePublicaDoJwks(SignedJWT jwt) throws Exception {
        HttpResponse<String> resposta = HTTP.send(HttpRequest.newBuilder(URI.create(IDENTIDADE.urlPublica(
                        "/realms/" + REALM + "/protocol/openid-connect/certs")))
                .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
        JWK chave = JWKSet.parse(resposta.body()).getKeyByKeyId(jwt.getHeader().getKeyID());
        assertNotNull(chave, "kid do token ausente no JWKS");
        return jwt.verify(new RSASSAVerifier(((RSAKey) chave).toRSAPublicKey()));
    }

    private static void assertDoesNotThrowUuid(String valor) {
        UUID.fromString(valor);
    }

    private static MockHttpServletRequestBuilder comBearer(String rota, String token) {
        return MockMvcRequestBuilders.post(rota).header("Authorization", "Bearer " + token);
    }

    private static FluxoAuthorizationCodePkce novoFluxo() {
        return new FluxoAuthorizationCodePkce(IDENTIDADE, CLIENT_BFF, SEGREDO_DO_CLIENT, REDIRECT_URI_DE_TESTE);
    }

    private static HttpResponse<String> postarFormulario(String url, Map<String, String> campos)
            throws IOException, InterruptedException {
        String corpo = campos.entrySet().stream()
                .map(entrada -> codificar(entrada.getKey()) + "=" + codificar(entrada.getValue()))
                .collect(Collectors.joining("&"));
        String basico = Base64.getEncoder().encodeToString(
                (CLIENT_BFF + ":" + SEGREDO_DO_CLIENT).getBytes(StandardCharsets.UTF_8));
        return HTTP.send(HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Authorization", "Basic " + basico)
                .POST(HttpRequest.BodyPublishers.ofString(corpo)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void reduzirNivelMinimoDeAcrDoBffParaUmParaDemonstrarLoginSomenteComSenha(String idBff) {
        IDENTIDADE.kcadm("update", "clients/" + idBff, "-r", REALM, "-s", "attributes.\"minimum.acr.value\"=1");
    }

    private static String criarUsuarioSintetico(String usuario, String senha) {
        String id = IDENTIDADE.kcadm("create", "users", "-r", REALM, "-i",
                "-s", "username=" + usuario, "-s", "enabled=true",
                "-s", "email=" + usuario + "@teste.invalid", "-s", "emailVerified=true",
                "-s", "firstName=Sintetico", "-s", "lastName=Teste").trim();
        IDENTIDADE.kcadm("set-password", "-r", REALM, "--username", usuario, "--new-password", senha);
        return id;
    }

    private static String idDoCliente(String clientId) {
        String json = IDENTIDADE.kcadm("get", "clients", "-r", REALM, "-q", "clientId=" + clientId,
                "--fields", "id");
        List<String> ids = JsonPath.read(json, "$[*].id");
        assertEquals(1, ids.size());
        return ids.get(0);
    }

    private static String codificar(String valor) {
        return URLEncoder.encode(valor, StandardCharsets.UTF_8);
    }

    private static String segredoSintetico() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static String desafioS256(String verificador) {
        try {
            byte[] resumo = MessageDigest.getInstance("SHA-256").digest(verificador.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(resumo);
        } catch (NoSuchAlgorithmException erro) {
            throw new IllegalStateException("SHA-256 indisponível", erro);
        }
    }
}
