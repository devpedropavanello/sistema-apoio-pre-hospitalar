package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce.Sessao;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce.Tipo;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.TotpDeTeste;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SegurancaAcessoProfissionalTestConfiguration.AcessoProfissionalDeTesteController.class)
@Import({SegurancaHttpConfiguration.class, SegurancaAcessoProfissionalTestConfiguration.class})
class SegurancaProvisionamentoProfissionalKeycloakHttpTest {

    private static final Logger LOG =
            LoggerFactory.getLogger(SegurancaProvisionamentoProfissionalKeycloakHttpTest.class);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private static final String REALM = IdentidadeDescartavel.REALM;
    private static final String CLIENT_API = "pre-hospitalar-api";
    private static final String CLIENT_BFF = "pre-hospitalar-bff";
    private static final String CLIENT_GESTAO = "realm-management";
    private static final String REDIRECT_URI_BFF = "http://127.0.0.1:1/callback-de-teste";
    private static final String ROTA = SegurancaAcessoProfissionalTestConfiguration.ROTA;
    private static final String USUARIO_ALVO = "provisionamento.alvo";
    private static final String USUARIO_CONTROLE = "provisionamento.controle";
    private static final String PAPEL_CENTRAL = "CENTRAL";
    private static final String PAPEL_REGULADOR = "REGULADOR";

    private static final IdentidadeDescartavel IDENTIDADE = IdentidadeDescartavel.iniciar();

    private static final String SEGREDO_DO_BFF = segredoSintetico();
    private static final String SENHA = segredoSintetico();

    private record Conta(String id, String nome, String segredoTotp) {
    }

    private record PapeisDaConta(List<String> grupos, List<String> realmEfetivos, List<String> apiDiretos,
            List<String> apiEfetivos, List<String> gestaoEfetivos) {
    }

    private static TotpDeTeste totp;
    private static String idClientApi;
    private static String idClientGestao;
    private static Conta alvo;
    private static Conta controle;

    private static PapeisDaConta papeisDaContaCriadaPeloCaminhoPadrao;
    private static PapeisDaConta papeisDoAlvoAntes;
    private static List<String> titularesDeCentralAntes;
    private static List<String> titularesDeReguladorAntes;
    private static String tokenDoAlvoAntes;

    private static PapeisDaConta papeisDoAlvoDepois;
    private static PapeisDaConta papeisDoControleDepois;
    private static String tokenDoAlvoDepois;
    private static String tokenDoControleDepois;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private JwtAuthenticationConverter conversor;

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
    static void prepararContasSinteticasEObterTokensAntesEDepoisDaConcessao() {
        totp = TotpDeTeste.daPoliticaDoRealm(IDENTIDADE.kcadm("get", "realms/" + REALM));
        idClientApi = idDoCliente(CLIENT_API);
        idClientGestao = idDoCliente(CLIENT_GESTAO);
        IDENTIDADE.kcadm("update", "clients/" + idDoCliente(CLIENT_BFF), "-r", REALM,
                "-s", "enabled=true",
                "-s", "redirectUris[0]=" + REDIRECT_URI_BFF,
                "-s", "secret=" + SEGREDO_DO_BFF);

        alvo = criarContaSemPapelProfissional(USUARIO_ALVO);
        controle = criarContaSemPapelProfissional(USUARIO_CONTROLE);

        papeisDaContaCriadaPeloCaminhoPadrao = lerPapeis(criarContaPeloCaminhoAdministrativoPadrao());
        papeisDoAlvoAntes = lerPapeis(alvo);
        titularesDeCentralAntes = usuariosComPapel(PAPEL_CENTRAL);
        titularesDeReguladorAntes = usuariosComPapel(PAPEL_REGULADOR);
        tokenDoAlvoAntes = autenticarComSenhaETotp(alvo, Instant.now());

        simularConcessaoAdministrativaDeCentral(alvo);

        tokenDoAlvoDepois = autenticarComSenhaETotp(alvo, Instant.now().plusSeconds(totp.periodoEmSegundos()));
        papeisDoAlvoDepois = lerPapeis(alvo);
        papeisDoControleDepois = lerPapeis(controle);
        tokenDoControleDepois = autenticarComSenhaETotp(controle, Instant.now());
    }

    @AfterAll
    static void encerrarIdentidade() {
        IDENTIDADE.close();
    }

    @Test
    void contaSinteticaNaoRecebePapeisProfissionaisPorDefaultsGruposNemComposites() {
        assertEquals(List.of(), papeisDoAlvoAntes.grupos());
        assertEquals(List.of(), papeisDoAlvoAntes.apiDiretos());
        assertEquals(List.of(), papeisDoAlvoAntes.apiEfetivos());
        assertEquals(List.of(), papeisDoAlvoAntes.gestaoEfetivos());
        assertFalse(papeisDoAlvoAntes.realmEfetivos().contains(PAPEL_CENTRAL));
        assertFalse(papeisDoAlvoAntes.realmEfetivos().contains(PAPEL_REGULADOR));
        assertEquals(List.of(), titularesDeCentralAntes);
        assertEquals(List.of(), titularesDeReguladorAntes);

        LOG.info("Evidência provisionamento: conta nova => grupos={} realm(efetivos)={} api(efetivos)={} "
                        + "realm-management(efetivos)={}",
                papeisDoAlvoAntes.grupos(), papeisDoAlvoAntes.realmEfetivos(), papeisDoAlvoAntes.apiEfetivos(),
                papeisDoAlvoAntes.gestaoEfetivos());
    }

    @Test
    void contaCriadaPeloCaminhoAdministrativoPadraoRecebeOsDefaultsDoRealmMasNenhumPapelProfissional() {
        PapeisDaConta papeis = papeisDaContaCriadaPeloCaminhoPadrao;

        assertTrue(papeis.realmEfetivos().contains("default-roles-" + REALM),
                "O caminho padrão deveria aplicar o papel default do realm: " + papeis.realmEfetivos());
        assertEquals(List.of(), papeis.grupos());
        assertEquals(List.of(), papeis.apiDiretos());
        assertEquals(List.of(), papeis.apiEfetivos());
        assertEquals(List.of(), papeis.gestaoEfetivos());
        assertFalse(papeis.realmEfetivos().contains(PAPEL_CENTRAL));
        assertFalse(papeis.realmEfetivos().contains(PAPEL_REGULADOR));
    }

    @Test
    void autenticacaoComSenhaETotpEmiteTokenRealValidoSemPapelProfissionalEAApiNegaOAcesso() throws Exception {
        SignedJWT jwt = SignedJWT.parse(tokenDoAlvoAntes);
        JWTClaimsSet claims = jwt.getJWTClaimsSet();

        assertEquals(JWSAlgorithm.RS256, jwt.getHeader().getAlgorithm());
        assertTrue(assinaturaConfereComChavePublicaDoJwks(jwt), "Assinatura não confere com a chave do JWKS");
        assertEquals("2", claims.getStringClaim("acr"));
        assertEquals(IDENTIDADE.issuerEsperado(), claims.getIssuer());
        assertTrue(claims.getAudience().contains(CLIENT_API));
        assertEquals(CLIENT_BFF, claims.getStringClaim("azp"));
        assertEquals(alvo.id(), claims.getSubject());
        assertEquals(List.of(), rolesDaApi(claims));
        assertEquals(Set.of(), autoridadesProfissionais(tokenDoAlvoAntes));

        MvcResult resultado = mockMvc.perform(comBearer(tokenDoAlvoAntes))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();
        assertNull(resultado.getRequest().getSession(false));

        LOG.info("Evidência provisionamento: login senha+TOTP sem papel => acr={} roles({})={} => HTTP {}",
                claims.getStringClaim("acr"), CLIENT_API, rolesDaApi(claims), resultado.getResponse().getStatus());
    }

    @Test
    void concessaoAdministrativaSimuladaAtribuiSomenteCentralAoUsuarioEsperado() {
        assertEquals(List.of(PAPEL_CENTRAL), papeisDoAlvoDepois.apiDiretos());
        assertEquals(List.of(PAPEL_CENTRAL), papeisDoAlvoDepois.apiEfetivos());
        assertEquals(List.of(), papeisDoAlvoDepois.gestaoEfetivos());
        assertEquals(List.of(), papeisDoAlvoDepois.grupos());
        assertEquals(papeisDoAlvoAntes.realmEfetivos(), papeisDoAlvoDepois.realmEfetivos());
        assertEquals(List.of(USUARIO_ALVO), usuariosComPapel(PAPEL_CENTRAL));
        assertEquals(List.of(), usuariosComPapel(PAPEL_REGULADOR));

        assertEquals(List.of(), papeisDoControleDepois.apiDiretos());
        assertEquals(List.of(), papeisDoControleDepois.apiEfetivos());
        assertEquals(List.of(), papeisDoControleDepois.gestaoEfetivos());
    }

    @Test
    void tokenEmitidoAntesDaConcessaoNaoGanhaOPapelRetroativamenteEContinuaRecebendo403() throws Exception {
        assertFalse(tokenDoAlvoAntes.equals(tokenDoAlvoDepois), "Os dois logins não deveriam emitir o mesmo token");
        assertEquals(List.of(), rolesDaApi(SignedJWT.parse(tokenDoAlvoAntes).getJWTClaimsSet()));
        assertEquals(Set.of(), autoridadesProfissionais(tokenDoAlvoAntes));

        mockMvc.perform(comBearer(tokenDoAlvoAntes))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""));
    }

    @Test
    void novoTokenAposAConcessaoTrazSomenteCentralComAcrDoisEARecebe204() throws Exception {
        SignedJWT jwt = SignedJWT.parse(tokenDoAlvoDepois);
        JWTClaimsSet claims = jwt.getJWTClaimsSet();
        JWTClaimsSet anteriores = SignedJWT.parse(tokenDoAlvoAntes).getJWTClaimsSet();

        assertEquals(JWSAlgorithm.RS256, jwt.getHeader().getAlgorithm());
        assertTrue(assinaturaConfereComChavePublicaDoJwks(jwt), "Assinatura não confere com a chave do JWKS");
        assertEquals("2", claims.getStringClaim("acr"));
        assertEquals(IDENTIDADE.issuerEsperado(), claims.getIssuer());
        assertTrue(claims.getAudience().contains(CLIENT_API));
        assertEquals(CLIENT_BFF, claims.getStringClaim("azp"));
        assertEquals(anteriores.getSubject(), claims.getSubject());
        assertFalse(claims.getIssueTime().before(anteriores.getIssueTime()));
        assertEquals(List.of(PAPEL_CENTRAL), rolesDaApi(claims));
        assertEquals(List.of(CLIENT_API), List.copyOf(claims.getJSONObjectClaim("resource_access").keySet()));
        assertEquals(Set.of("ROLE_CENTRAL"), autoridadesProfissionais(tokenDoAlvoDepois));

        MvcResult resultado = mockMvc.perform(comBearer(tokenDoAlvoDepois))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(content().string(""))
                .andReturn();
        assertNull(resultado.getRequest().getSession(false));

        LOG.info("Evidência provisionamento: novo login senha+TOTP após concessão simulada => acr={} roles({})={} "
                        + "=> HTTP {}",
                claims.getStringClaim("acr"), CLIENT_API, rolesDaApi(claims), resultado.getResponse().getStatus());
    }

    @Test
    void contaDeControleSemConcessaoContinuaAutenticadaComAcrDoisENaoAutorizada() throws Exception {
        JWTClaimsSet claims = SignedJWT.parse(tokenDoControleDepois).getJWTClaimsSet();

        assertEquals("2", claims.getStringClaim("acr"));
        assertEquals(controle.id(), claims.getSubject());
        assertEquals(List.of(), rolesDaApi(claims));
        mockMvc.perform(comBearer(tokenDoControleDepois))
                .andExpect(status().isForbidden())
                .andExpect(content().string(""));
    }

    private static Conta criarContaSemPapelProfissional(String nome) {
        String segredo = totp.segredoAleatorio();
        String usuario = "{\"username\":\"" + nome + "\",\"enabled\":true,\"email\":\"" + nome
                + "@teste.invalid\",\"emailVerified\":true,\"firstName\":\"Sintetico\",\"lastName\":\"Teste\","
                + "\"credentials\":[{\"type\":\"password\",\"value\":\"" + SENHA + "\",\"temporary\":false},"
                + totp.credencialDeImportacao(segredo) + "]}";
        IDENTIDADE.kcadm("create", "partialImport", "-r", REALM, "-s", "ifResourceExists=FAIL",
                "-s", "users=[" + usuario + "]");
        String id = JsonPath.<List<String>>read(IDENTIDADE.kcadm("get", "users", "-r", REALM,
                "-q", "username=" + nome, "-q", "exact=true", "--fields", "id"), "$[*].id").get(0);
        return new Conta(id, nome, segredo);
    }

    private static Conta criarContaPeloCaminhoAdministrativoPadrao() {
        String nome = "provisionamento.padrao";
        String id = IDENTIDADE.kcadm("create", "users", "-r", REALM, "-i",
                "-s", "username=" + nome, "-s", "enabled=true",
                "-s", "email=" + nome + "@teste.invalid", "-s", "emailVerified=true",
                "-s", "firstName=Sintetico", "-s", "lastName=Teste").trim();
        return new Conta(id, nome, null);
    }

    private static void simularConcessaoAdministrativaDeCentral(Conta conta) {
        IDENTIDADE.kcadm("add-roles", "-r", REALM, "--uusername", conta.nome(),
                "--cclientid", CLIENT_API, "--rolename", PAPEL_CENTRAL);
    }

    private static String autenticarComSenhaETotp(Conta conta, Instant instanteDoCodigo) {
        Sessao sessao = fluxoDoBff().iniciar();
        sessao.enviarCredenciais(conta.nome(), SENHA);
        assertEquals(Tipo.OTP, sessao.etapa().tipo(), "Senha correta não pode bastar para o authorization code");
        sessao.enviarOtp(totp.codigo(conta.segredoTotp(), instanteDoCodigo));
        assertEquals(Tipo.CODIGO, sessao.etapa().tipo());
        return sessao.obterAccessToken();
    }

    private static PapeisDaConta lerPapeis(Conta conta) {
        String base = "users/" + conta.id();
        return new PapeisDaConta(
                nomes(IDENTIDADE.kcadm("get", base + "/groups", "-r", REALM), "$[*].name"),
                nomes(IDENTIDADE.kcadm("get", base + "/role-mappings/realm/composite", "-r", REALM), "$[*].name"),
                nomes(IDENTIDADE.kcadm("get", base + "/role-mappings/clients/" + idClientApi, "-r", REALM),
                        "$[*].name"),
                nomes(IDENTIDADE.kcadm("get", base + "/role-mappings/clients/" + idClientApi + "/composite",
                        "-r", REALM), "$[*].name"),
                nomes(IDENTIDADE.kcadm("get", base + "/role-mappings/clients/" + idClientGestao + "/composite",
                        "-r", REALM), "$[*].name"));
    }

    private static List<String> usuariosComPapel(String papel) {
        return nomes(IDENTIDADE.kcadm("get", "clients/" + idClientApi + "/roles/" + papel + "/users", "-r", REALM),
                "$[*].username");
    }

    private static List<String> nomes(String json, String caminho) {
        return JsonPath.<List<String>>read(json, caminho).stream().sorted().toList();
    }

    private Set<String> autoridadesProfissionais(String token) {
        return conversor.convert(jwtDecoder.decode(token)).getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(autoridade -> autoridade.startsWith("ROLE_"))
                .collect(Collectors.toSet());
    }

    @SuppressWarnings("unchecked")
    private static List<String> rolesDaApi(JWTClaimsSet claims) throws ParseException {
        Map<String, Object> recursos = claims.getJSONObjectClaim("resource_access");
        if (recursos == null || !recursos.containsKey(CLIENT_API)) {
            return List.of();
        }
        return List.copyOf((List<String>) ((Map<String, Object>) recursos.get(CLIENT_API)).get("roles"));
    }

    private static boolean assinaturaConfereComChavePublicaDoJwks(SignedJWT jwt) throws Exception {
        HttpResponse<String> resposta = HTTP.send(HttpRequest.newBuilder(URI.create(IDENTIDADE.urlPublica(
                        "/realms/" + REALM + "/protocol/openid-connect/certs")))
                .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
        JWK chave = JWKSet.parse(resposta.body()).getKeyByKeyId(jwt.getHeader().getKeyID());
        assertNotNull(chave, "kid do token ausente no JWKS");
        return jwt.verify(new RSASSAVerifier(((RSAKey) chave).toRSAPublicKey()));
    }

    private static MockHttpServletRequestBuilder comBearer(String token) {
        return MockMvcRequestBuilders.post(ROTA).header("Authorization", "Bearer " + token);
    }

    private static FluxoAuthorizationCodePkce fluxoDoBff() {
        return new FluxoAuthorizationCodePkce(IDENTIDADE, CLIENT_BFF, SEGREDO_DO_BFF, REDIRECT_URI_BFF);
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
