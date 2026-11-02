package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce.Sessao;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce.Tipo;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.TotpDeTeste;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.JWSAlgorithm;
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
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
        SegurancaVariantesDePoliticaTestConfiguration.class})
class SegurancaMfaTotpKeycloakHttpTest {

    private static final Logger LOG = LoggerFactory.getLogger(SegurancaMfaTotpKeycloakHttpTest.class);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private static final String REALM = IdentidadeDescartavel.REALM;
    private static final String CLIENT_API = "pre-hospitalar-api";
    private static final String CLIENT_BFF = "pre-hospitalar-bff";
    private static final String CLIENT_SEM_EXIGENCIA = SegurancaVariantesDePoliticaTestConfiguration.CLIENT_SEM_EXIGENCIA_DE_ACR;
    private static final String REDIRECT_URI_BFF = "http://127.0.0.1:1/callback-de-teste";
    private static final String REDIRECT_URI_SEM_EXIGENCIA = "http://127.0.0.1:1/callback-sem-exigencia";
    private static final String ROTA = SegurancaAcessoProfissionalTestConfiguration.ROTA;
    private static final String VARIANTES = SegurancaVariantesDePoliticaTestConfiguration.PREFIXO;
    private static final String INVALID_TOKEN = "Bearer error=\"invalid_token\"";

    private static final IdentidadeDescartavel IDENTIDADE = IdentidadeDescartavel.iniciar();

    private static final String SEGREDO_DO_BFF = segredoSintetico();
    private static final String SEGREDO_DO_CLIENT_SEM_EXIGENCIA = segredoSintetico();
    private static final String SENHA = segredoSintetico();
    private static final AtomicInteger SEQUENCIA_DE_USUARIOS = new AtomicInteger();

    private static TotpDeTeste totp;
    private static int falhasAteBloqueio;
    private static String tokenCentralComSenhaETotp;
    private static String tokenSemPapelComSenhaETotp;
    private static String tokenCentralSomenteComSenha;

    private record UsuarioSintetico(String nome, String segredoTotp) {
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtDecoder jwtDecoder;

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
    }

    @BeforeAll
    static void prepararIdentidadeTemporariaEObterTokensReais() {
        String realm = IDENTIDADE.kcadm("get", "realms/" + REALM);
        totp = TotpDeTeste.daPoliticaDoRealm(realm);
        falhasAteBloqueio = JsonPath.read(realm, "$.failureFactor");

        IDENTIDADE.kcadm("update", "clients/" + idDoCliente(CLIENT_BFF), "-r", REALM,
                "-s", "enabled=true",
                "-s", "redirectUris[0]=" + REDIRECT_URI_BFF,
                "-s", "secret=" + SEGREDO_DO_BFF);
        criarClientSemExigenciaDeAcr();

        UsuarioSintetico central = criarUsuario(true, true);
        tokenCentralComSenhaETotp = obterTokenComSenhaETotp(fluxoDoBff().iniciar(), central);
        tokenSemPapelComSenhaETotp = obterTokenComSenhaETotp(fluxoDoBff().iniciar(), criarUsuario(true, false));

        Sessao somenteSenha = fluxoSemExigencia().iniciar();
        somenteSenha.enviarCredenciais(criarUsuario(false, true).nome(), SENHA);
        tokenCentralSomenteComSenha = somenteSenha.obterAccessToken();
    }

    @AfterAll
    static void encerrarIdentidade() {
        IDENTIDADE.close();
    }

    @Test
    void cadeiaDeValidacaoUsaDecoderNimbusDeProducaoComPoliticaDeNivelDois() {
        assertInstanceOf(NimbusJwtDecoder.class, jwtDecoder);
        assertFalse(Mockito.mockingDetails(jwtDecoder).isMock());
        assertEquals(2, politica.minimumAcr());
        assertEquals(IDENTIDADE.issuerEsperado(), politica.issuerUri());
    }

    @Test
    void loginComSenhaETotpValidoEmiteAcrDoisComClaimsConformesEAApiAceitaOPapelCentral() throws Exception {
        SignedJWT jwt = SignedJWT.parse(tokenCentralComSenhaETotp);
        JWTClaimsSet claims = jwt.getJWTClaimsSet();

        assertEquals(JWSAlgorithm.RS256, jwt.getHeader().getAlgorithm());
        assertNotNull(jwt.getHeader().getKeyID());
        assertEquals("2", claims.getStringClaim("acr"));
        assertEquals(politica.issuerUri(), claims.getIssuer());
        assertTrue(claims.getAudience().contains(CLIENT_API));
        assertEquals(CLIENT_BFF, claims.getStringClaim("azp"));
        assertEquals("Bearer", claims.getStringClaim("typ"));
        UUID.fromString(claims.getSubject());
        assertEquals(List.of(CLIENT_API), List.copyOf(claims.getJSONObjectClaim("resource_access").keySet()));
        assertEquals(List.of("CENTRAL"), rolesDaApi(claims));

        MvcResult resultado = mockMvc.perform(comBearer(ROTA, tokenCentralComSenhaETotp))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(content().string(""))
                .andReturn();
        assertNull(resultado.getRequest().getSession(false));

        LOG.info("Evidência MFA: login com senha+TOTP => acr={} azp={} roles({})={}",
                claims.getStringClaim("acr"), claims.getStringClaim("azp"), CLIENT_API, rolesDaApi(claims));
    }

    @Test
    void loginSomenteComSenhaEmClientSemExigenciaDeAcrEmiteAcrUmERejeitadoPelaApiApenasPorCausaDoNivel()
            throws Exception {
        JWTClaimsSet claims = SignedJWT.parse(tokenCentralSomenteComSenha).getJWTClaimsSet();

        assertEquals("1", claims.getStringClaim("acr"));
        assertEquals(CLIENT_SEM_EXIGENCIA, claims.getStringClaim("azp"));
        assertEquals(politica.issuerUri(), claims.getIssuer());
        assertTrue(claims.getAudience().contains(CLIENT_API));

        mockMvc.perform(comBearer(VARIANTES + "cliente-sem-exigencia-de-acr-politica-base",
                        tokenCentralSomenteComSenha))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", INVALID_TOKEN))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""));
        MvcResult controle = mockMvc.perform(comBearer(VARIANTES + "cliente-sem-exigencia-de-acr-nivel-minimo-um",
                        tokenCentralSomenteComSenha))
                .andExpect(status().isForbidden())
                .andReturn();
        String desafio = controle.getResponse().getHeader("WWW-Authenticate");
        assertTrue(desafio == null || !desafio.contains("invalid_token"),
                "O token de nível 1 deveria ser aceito na autenticação quando o nível mínimo é 1");

        LOG.info("Evidência MFA: login somente com senha => acr={}; rejeitado com 401 pela política de nível 2 "
                + "e aceito na autenticação (403 por ausência de papel) com nível mínimo 1", claims.getStringClaim("acr"));
    }

    @Test
    void tokenRealComTotpDeUsuarioSemPapelProfissionalRecebe403() throws Exception {
        JWTClaimsSet claims = SignedJWT.parse(tokenSemPapelComSenhaETotp).getJWTClaimsSet();
        Map<String, Object> recursos = claims.getJSONObjectClaim("resource_access");

        assertEquals("2", claims.getStringClaim("acr"));
        assertTrue(recursos == null || !recursos.containsKey(CLIENT_API));
        mockMvc.perform(comBearer(ROTA, tokenSemPapelComSenhaETotp))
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
    @MethodSource("tokensReaisComAcrDoisAdulterados")
    void tokenRealComAcrDoisAdulteradoOuMalformadoRecebe401(String nome, String token) throws Exception {
        mockMvc.perform(comBearer(ROTA, token))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", INVALID_TOKEN))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""));
    }

    static Stream<Arguments> tokensReaisComAcrDoisAdulterados() throws Exception {
        JWTClaimsSet.Builder payloadComAcrDois = new JWTClaimsSet.Builder(
                SignedJWT.parse(tokenCentralComSenhaETotp).getJWTClaimsSet());
        return Stream.of(
                Arguments.of("assinatura adulterada", JwtsAssinados.comAssinaturaAdulterada(tokenCentralComSenhaETotp)),
                Arguments.of("payload com acr=2 sobre a assinatura de um token com acr=1",
                        JwtsAssinados.comPayloadSubstituidoMantendoAssinatura(
                                tokenCentralSomenteComSenha, payloadComAcrDois)),
                Arguments.of("token sem assinatura", tokenCentralComSenhaETotp.substring(
                        0, tokenCentralComSenhaETotp.lastIndexOf('.') + 1)),
                Arguments.of("token malformado", "isto-nao-e-um-jwt"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("politicasIncompativeisComOTokenRealComAcrDois")
    void tokenRealComAcrDoisQueNaoAtendeAPoliticaDaVarianteRecebe401(String variante) throws Exception {
        mockMvc.perform(comBearer(VARIANTES + variante, tokenCentralComSenhaETotp))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", INVALID_TOKEN))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""));
    }

    static Stream<Arguments> politicasIncompativeisComOTokenRealComAcrDois() {
        return Stream.of(
                Arguments.of("issuer-incorreto"),
                Arguments.of("audiencia-incorreta"),
                Arguments.of("azp-incorreto"),
                Arguments.of("acr-minimo-maior"),
                Arguments.of("token-expirado"));
    }

    @Test
    void varianteDeControleAceitaOTokenRealComAcrDois() throws Exception {
        mockMvc.perform(comBearer(VARIANTES + "controle", tokenCentralComSenhaETotp))
                .andExpect(status().isNoContent());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("solicitacoesDeAcr")
    void qualquerSolicitacaoDeAcrNoClientBffExigeTotpEEmiteAcrDois(String nome, Map<String, String> parametros)
            throws Exception {
        UsuarioSintetico usuario = criarUsuario(true, true);
        FluxoAuthorizationCodePkce fluxo = fluxoDoBff();
        for (Map.Entry<String, String> parametro : parametros.entrySet()) {
            fluxo = fluxo.comParametro(parametro.getKey(), parametro.getValue());
        }

        Sessao sessao = fluxo.iniciar();
        sessao.enviarCredenciais(usuario.nome(), SENHA);
        assertEquals(Tipo.OTP, sessao.etapa().tipo(), "Senha correta não pode bastar para o authorization code");
        sessao.enviarOtp(totp.codigoAtual(usuario.segredoTotp()));
        assertEquals(Tipo.CODIGO, sessao.etapa().tipo());

        assertEquals("2", SignedJWT.parse(sessao.obterAccessToken()).getJWTClaimsSet().getStringClaim("acr"));
    }

    static Stream<Arguments> solicitacoesDeAcr() {
        return Stream.of(
                Arguments.of("sem solicitar ACR", Map.<String, String>of()),
                Arguments.of("acr_values=1 (nível inferior)", Map.of("acr_values", "1")),
                Arguments.of("acr_values=2", Map.of("acr_values", "2")),
                Arguments.of("claims com acr=1 não essencial",
                        Map.of("claims", "{\"id_token\":{\"acr\":{\"values\":[\"1\"]}}}")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("segundosFatoresInvalidos")
    void segundoFatorInvalidoNaoProduzAuthorizationCodeENaoImpedeOCodigoCorretoDepois(
            String nome, Function<UsuarioSintetico, String> codigoInvalido) throws Exception {
        UsuarioSintetico usuario = criarUsuario(true, true);
        Sessao sessao = fluxoDoBff().iniciar();
        sessao.enviarCredenciais(usuario.nome(), SENHA);
        assertEquals(Tipo.OTP, sessao.etapa().tipo());

        sessao.enviarOtp(codigoInvalido.apply(usuario));
        assertEquals(Tipo.OTP, sessao.etapa().tipo(), "Segundo fator inválido não pode avançar o fluxo");

        sessao.enviarOtp(totp.codigoAtual(usuario.segredoTotp()));
        assertEquals(Tipo.CODIGO, sessao.etapa().tipo());
    }

    static Stream<Arguments> segundosFatoresInvalidos() {
        return Stream.of(
                Arguments.of("código incorreto",
                        (Function<UsuarioSintetico, String>) usuario ->
                                codigoIncorreto(usuario.segredoTotp())),
                Arguments.of("código ausente",
                        (Function<UsuarioSintetico, String>) usuario -> ""),
                Arguments.of("código expirado",
                        (Function<UsuarioSintetico, String>) usuario ->
                                totp.codigoExpirado(usuario.segredoTotp())));
    }

    @Test
    void codigoTotpJaUtilizadoNaoPodeSerReutilizadoEmOutraAutenticacao() {
        UsuarioSintetico usuario = criarUsuario(true, true);
        String codigo = totp.codigoAtual(usuario.segredoTotp());

        Sessao primeira = fluxoDoBff().iniciar();
        primeira.enviarCredenciais(usuario.nome(), SENHA);
        primeira.enviarOtp(codigo);
        assertEquals(Tipo.CODIGO, primeira.etapa().tipo());

        Sessao segunda = fluxoDoBff().iniciar();
        segunda.enviarCredenciais(usuario.nome(), SENHA);
        assertEquals(Tipo.OTP, segunda.etapa().tipo());
        segunda.enviarOtp(codigo);
        assertEquals(Tipo.OTP, segunda.etapa().tipo(), "O mesmo código TOTP não pode ser aceito duas vezes");
    }

    @Test
    void falhasRepetidasDeTotpAcionamABloqueioTemporarioEMesmoOCodigoCorretoNaoGeraAuthorizationCode() {
        UsuarioSintetico usuario = criarUsuario(true, true);
        Sessao sessao = fluxoDoBff().iniciar();
        sessao.enviarCredenciais(usuario.nome(), SENHA);
        for (int tentativa = 0; tentativa < falhasAteBloqueio && sessao.etapa().tipo() == Tipo.OTP; tentativa++) {
            sessao.enviarOtp(codigoIncorreto(usuario.segredoTotp()));
        }

        Sessao posterior = fluxoDoBff().iniciar();
        posterior.enviarCredenciais(usuario.nome(), SENHA);
        if (posterior.etapa().tipo() == Tipo.OTP) {
            posterior.enviarOtp(totp.codigoAtual(usuario.segredoTotp()));
        }

        assertNotEquals(Tipo.CODIGO, posterior.etapa().tipo(), "Usuário bloqueado obteve authorization code");
    }

    @Test
    void usuarioCentralSemOtpRecebeConfiguracaoDeOtpEOCodigoSoSaiAposCodigoValidoDeCadastro() throws Exception {
        UsuarioSintetico usuario = criarUsuario(false, true);

        Sessao sessao = fluxoDoBff().iniciar();
        sessao.enviarCredenciais(usuario.nome(), SENHA);
        assertEquals(Tipo.CONFIGURAR_OTP, sessao.etapa().tipo(), "Senha correta não pode bastar sem OTP configurado");

        String segredo = sessao.segredoDeOtpEmConfiguracao();
        sessao.enviarConfiguracaoDeOtp(codigoIncorreto(segredo));
        assertEquals(Tipo.CONFIGURAR_OTP, sessao.etapa().tipo(), "Cadastro com código inválido não pode concluir");

        sessao.enviarConfiguracaoDeOtp(totp.codigoAtual(segredo));
        assertEquals(Tipo.CODIGO, sessao.etapa().tipo());
        String token = sessao.obterAccessToken();
        assertEquals("2", SignedJWT.parse(token).getJWTClaimsSet().getStringClaim("acr"));
        mockMvc.perform(comBearer(ROTA, token)).andExpect(status().isNoContent());

        Sessao seguinte = fluxoDoBff().iniciar();
        seguinte.enviarCredenciais(usuario.nome(), SENHA);
        assertEquals(Tipo.OTP, seguinte.etapa().tipo(), "A credencial OTP cadastrada deve ser exigida no login seguinte");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("usuariosComESemOtp")
    void autenticacaoInterrompidaAntesDoSegundoFatorNaoCriaSessaoReutilizavel(String nome, boolean comOtp,
            Tipo etapaEsperadaAposASenha) {
        UsuarioSintetico usuario = criarUsuario(comOtp, true);
        Sessao interrompida = fluxoDoBff().iniciar();
        interrompida.enviarCredenciais(usuario.nome(), SENHA);
        assertEquals(etapaEsperadaAposASenha, interrompida.etapa().tipo());

        Sessao semInteracao = fluxoDoBff().comParametro("prompt", "none").iniciarReutilizandoCookiesDe(interrompida);
        assertEquals(Tipo.ERRO_NO_REDIRECIONAMENTO, semInteracao.etapa().tipo());
        assertEquals("login_required", semInteracao.etapa().detalhe());

        Sessao nova = fluxoDoBff().iniciarReutilizandoCookiesDe(interrompida);
        assertEquals(Tipo.LOGIN, nova.etapa().tipo(), "Sessão interrompida não pode pular autenticação");
    }

    static Stream<Arguments> usuariosComESemOtp() {
        return Stream.of(
                Arguments.of("usuário com OTP interrompido no formulário OTP", true, Tipo.OTP),
                Arguments.of("usuário sem OTP interrompido na configuração do OTP", false, Tipo.CONFIGURAR_OTP));
    }

    @Test
    void sessaoSsoQueAlcancouSomenteNivelUmNaoSatisfazONivelDoisDoClientBff() throws Exception {
        UsuarioSintetico usuario = criarUsuario(true, true);
        Sessao nivelUm = fluxoSemExigencia().iniciar();
        nivelUm.enviarCredenciais(usuario.nome(), SENHA);
        assertEquals(Tipo.CODIGO, nivelUm.etapa().tipo());
        assertEquals("1", SignedJWT.parse(nivelUm.obterAccessToken()).getJWTClaimsSet().getStringClaim("acr"));

        Sessao reutilizada = fluxoDoBff().iniciarReutilizandoCookiesDe(nivelUm);
        assertEquals(Tipo.OTP, reutilizada.etapa().tipo(), "Sessão de nível 1 não pode satisfazer o nível 2");

        reutilizada.enviarOtp(totp.codigoAtual(usuario.segredoTotp()));
        assertEquals(Tipo.CODIGO, reutilizada.etapa().tipo());
        assertEquals("2", SignedJWT.parse(reutilizada.obterAccessToken()).getJWTClaimsSet().getStringClaim("acr"));
    }

    @Test
    void sessaoSsoQueAlcancouNivelDoisEhReutilizadaSemNovoTotpEMantemAcrDois() throws Exception {
        UsuarioSintetico usuario = criarUsuario(true, true);
        Sessao original = fluxoDoBff().iniciar();
        original.enviarCredenciais(usuario.nome(), SENHA);
        original.enviarOtp(totp.codigoAtual(usuario.segredoTotp()));
        assertEquals(Tipo.CODIGO, original.etapa().tipo());

        for (FluxoAuthorizationCodePkce fluxo : List.of(
                fluxoDoBff(), fluxoDoBff().comParametro("acr_values", "1"))) {
            Sessao reutilizada = fluxo.iniciarReutilizandoCookiesDe(original);
            assertEquals(Tipo.CODIGO, reutilizada.etapa().tipo());
            assertEquals("2", SignedJWT.parse(reutilizada.obterAccessToken()).getJWTClaimsSet().getStringClaim("acr"));
        }
    }

    @Test
    void passwordGrantComTotpEClientCredentialsContinuamRejeitadosPeloBff() throws Exception {
        UsuarioSintetico usuario = criarUsuario(true, true);
        String endpoint = IDENTIDADE.urlPublica("/realms/" + REALM + "/protocol/openid-connect/token");

        HttpResponse<String> senha = postarFormulario(endpoint, Map.of(
                "grant_type", "password", "username", usuario.nome(), "password", SENHA,
                "totp", totp.codigoAtual(usuario.segredoTotp())));
        HttpResponse<String> credenciais = postarFormulario(endpoint, Map.of("grant_type", "client_credentials"));

        assertEquals(400, senha.statusCode());
        assertEquals(401, credenciais.statusCode());
        for (HttpResponse<String> resposta : List.of(senha, credenciais)) {
            assertEquals("unauthorized_client", JsonPath.read(resposta.body(), "$.error"));
            assertFalse(resposta.body().contains("access_token"));
        }
    }

    private static String obterTokenComSenhaETotp(Sessao sessao, UsuarioSintetico usuario) {
        sessao.enviarCredenciais(usuario.nome(), SENHA);
        assertEquals(Tipo.OTP, sessao.etapa().tipo());
        sessao.enviarOtp(totp.codigoAtual(usuario.segredoTotp()));
        return sessao.obterAccessToken();
    }

    private static String codigoIncorreto(String segredo) {
        Instant agora = Instant.now();
        Set<String> aceitaveis = new HashSet<>();
        for (int janela = -totp.janelaDeTolerancia() - 1; janela <= totp.janelaDeTolerancia() + 1; janela++) {
            aceitaveis.add(totp.codigo(segredo, agora.plusSeconds((long) janela * totp.periodoEmSegundos())));
        }
        for (int candidato = 0; ; candidato++) {
            String codigo = String.format("%0" + totp.digitos() + "d", candidato);
            if (!aceitaveis.contains(codigo)) {
                return codigo;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static List<String> rolesDaApi(JWTClaimsSet claims) throws ParseException {
        Map<String, Object> recursos = claims.getJSONObjectClaim("resource_access");
        return (List<String>) ((Map<String, Object>) recursos.get(CLIENT_API)).get("roles");
    }

    private static MockHttpServletRequestBuilder comBearer(String rota, String token) {
        return MockMvcRequestBuilders.post(rota).header("Authorization", "Bearer " + token);
    }

    private static FluxoAuthorizationCodePkce fluxoDoBff() {
        return new FluxoAuthorizationCodePkce(IDENTIDADE, CLIENT_BFF, SEGREDO_DO_BFF, REDIRECT_URI_BFF);
    }

    private static FluxoAuthorizationCodePkce fluxoSemExigencia() {
        return new FluxoAuthorizationCodePkce(
                IDENTIDADE, CLIENT_SEM_EXIGENCIA, SEGREDO_DO_CLIENT_SEM_EXIGENCIA, REDIRECT_URI_SEM_EXIGENCIA);
    }

    private static UsuarioSintetico criarUsuario(boolean comOtp, boolean comPapelCentral) {
        String nome = "mfa.sintetico." + SEQUENCIA_DE_USUARIOS.incrementAndGet();
        String segredo = comOtp ? totp.segredoAleatorio() : null;
        String credenciais = "{\"type\":\"password\",\"value\":\"" + SENHA + "\",\"temporary\":false}"
                + (comOtp ? "," + totp.credencialDeImportacao(segredo) : "");
        String papeis = comPapelCentral ? ",\"clientRoles\":{\"" + CLIENT_API + "\":[\"CENTRAL\"]}" : "";
        String usuario = "{\"username\":\"" + nome + "\",\"enabled\":true,\"email\":\"" + nome
                + "@teste.invalid\",\"emailVerified\":true,\"firstName\":\"Sintetico\",\"lastName\":\"Teste\","
                + "\"credentials\":[" + credenciais + "]" + papeis + "}";
        IDENTIDADE.kcadm("create", "partialImport", "-r", REALM, "-s", "ifResourceExists=FAIL",
                "-s", "users=[" + usuario + "]");
        return new UsuarioSintetico(nome, segredo);
    }

    private static void criarClientSemExigenciaDeAcr() {
        String id = IDENTIDADE.kcadm("create", "clients", "-r", REALM, "-i",
                "-s", "clientId=" + CLIENT_SEM_EXIGENCIA,
                "-s", "enabled=true",
                "-s", "publicClient=false",
                "-s", "standardFlowEnabled=true",
                "-s", "directAccessGrantsEnabled=false",
                "-s", "serviceAccountsEnabled=false",
                "-s", "fullScopeAllowed=false",
                "-s", "redirectUris=[\"" + REDIRECT_URI_SEM_EXIGENCIA + "\"]",
                "-s", "secret=" + SEGREDO_DO_CLIENT_SEM_EXIGENCIA,
                "-s", "attributes.\"pkce.code.challenge.method\"=S256").trim();
        IDENTIDADE.kcadm("create", "clients/" + id + "/protocol-mappers/models", "-r", REALM,
                "-s", "name=audience-" + CLIENT_API,
                "-s", "protocol=openid-connect",
                "-s", "protocolMapper=oidc-audience-mapper",
                "-s", "config.\"included.client.audience\"=" + CLIENT_API,
                "-s", "config.\"access.token.claim\"=true",
                "-s", "config.\"id.token.claim\"=false");
    }

    private static String idDoCliente(String clientId) {
        String json = IDENTIDADE.kcadm("get", "clients", "-r", REALM, "-q", "clientId=" + clientId, "--fields", "id");
        List<String> ids = JsonPath.read(json, "$[*].id");
        assertEquals(1, ids.size());
        return ids.get(0);
    }

    private static HttpResponse<String> postarFormulario(String url, Map<String, String> campos) throws Exception {
        String corpo = campos.entrySet().stream()
                .map(entrada -> codificar(entrada.getKey()) + "=" + codificar(entrada.getValue()))
                .collect(Collectors.joining("&"));
        String basico = Base64.getEncoder().encodeToString(
                (CLIENT_BFF + ":" + SEGREDO_DO_BFF).getBytes(StandardCharsets.UTF_8));
        return HTTP.send(HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Authorization", "Basic " + basico)
                .POST(HttpRequest.BodyPublishers.ofString(corpo)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String codificar(String valor) {
        return URLEncoder.encode(valor, StandardCharsets.UTF_8);
    }

    private static String segredoSintetico() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
