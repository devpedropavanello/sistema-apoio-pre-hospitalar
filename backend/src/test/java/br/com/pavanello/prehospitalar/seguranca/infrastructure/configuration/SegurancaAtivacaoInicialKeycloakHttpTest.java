package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.security.SecureRandom;
import java.text.ParseException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce.Sessao;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.FluxoAuthorizationCodePkce.Tipo;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.TotpDeTeste;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SegurancaAcessoProfissionalTestConfiguration.AcessoProfissionalDeTesteController.class)
@Import({SegurancaHttpConfiguration.class, SegurancaAcessoProfissionalTestConfiguration.class})
class SegurancaAtivacaoInicialKeycloakHttpTest {

    private static final Logger LOG = LoggerFactory.getLogger(SegurancaAtivacaoInicialKeycloakHttpTest.class);

    private static final String REALM = IdentidadeDescartavel.REALM;
    private static final String CLIENT_API = "pre-hospitalar-api";
    private static final String CLIENT_BFF = "pre-hospitalar-bff";
    private static final String CLIENT_NIVEL_UM = "cliente-descartavel-nivel-um";
    private static final String REDIRECT_URI_BFF = "http://127.0.0.1:1/callback-de-teste";
    private static final String REDIRECT_URI_NIVEL_UM = "http://127.0.0.1:1/callback-nivel-um";
    private static final String ROTA = SegurancaAcessoProfissionalTestConfiguration.ROTA;
    private static final String PAPEL_CENTRAL = "CENTRAL";
    private static final AtomicInteger SEQUENCIA_DE_CONTAS = new AtomicInteger();

    private static final IdentidadeDescartavel IDENTIDADE = IdentidadeDescartavel.iniciar();

    private static final String SEGREDO_DO_BFF = segredoSintetico();
    private static final String SEGREDO_DO_CLIENT_NIVEL_UM = segredoSintetico();

    private record Conta(String id, String nome, String senhaTemporaria) {
    }

    private static TotpDeTeste totp;
    private static String idClientApi;

    @Autowired
    private MockMvc mockMvc;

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
    static void prepararClientsDescartaveis() {
        totp = TotpDeTeste.daPoliticaDoRealm(IDENTIDADE.kcadm("get", "realms/" + REALM));
        idClientApi = idDoCliente(CLIENT_API);
        IDENTIDADE.kcadm("update", "clients/" + idDoCliente(CLIENT_BFF), "-r", REALM,
                "-s", "enabled=true",
                "-s", "redirectUris[0]=" + REDIRECT_URI_BFF,
                "-s", "secret=" + SEGREDO_DO_BFF);
        IDENTIDADE.kcadm("create", "clients", "-r", REALM,
                "-s", "clientId=" + CLIENT_NIVEL_UM,
                "-s", "enabled=true",
                "-s", "publicClient=false",
                "-s", "standardFlowEnabled=true",
                "-s", "directAccessGrantsEnabled=false",
                "-s", "serviceAccountsEnabled=false",
                "-s", "fullScopeAllowed=false",
                "-s", "redirectUris=[\"" + REDIRECT_URI_NIVEL_UM + "\"]",
                "-s", "secret=" + SEGREDO_DO_CLIENT_NIVEL_UM,
                "-s", "attributes.\"pkce.code.challenge.method\"=S256");
    }

    @AfterAll
    static void encerrarIdentidade() {
        IDENTIDADE.close();
    }

    @Test
    void ordemDeExecucaoDasAcoesObrigatoriasNoRealmColocaOTotpAntesDaTrocaDeSenha() {
        String acoes = IDENTIDADE.kcadm("get", "authentication/required-actions", "-r", REALM);

        int prioridadeTotp = JsonPath.<List<Integer>>read(acoes, "$[?(@.alias=='CONFIGURE_TOTP')].priority").get(0);
        int prioridadeSenha = JsonPath.<List<Integer>>read(acoes, "$[?(@.alias=='UPDATE_PASSWORD')].priority").get(0);

        assertTrue(prioridadeTotp < prioridadeSenha,
                "CONFIGURE_TOTP=" + prioridadeTotp + " deveria preceder UPDATE_PASSWORD=" + prioridadeSenha);
        LOG.info("Evidência ativação: prioridade CONFIGURE_TOTP={} UPDATE_PASSWORD={}",
                prioridadeTotp, prioridadeSenha);
    }

    @Test
    void contaCriadaAdministrativamenteNaoTemPapeisNemTotpETemSomenteSenhaTemporariaComTrocaPendente() {
        Conta conta = criarContaComSenhaTemporaria(false);
        String base = "users/" + conta.id();

        assertEquals(List.of(), nomesDoRecurso(base + "/role-mappings/clients/" + idClientApi + "/composite"));
        assertEquals(List.of(), nomesDoRecurso(base + "/role-mappings/clients/" + idClientApi));
        assertEquals(List.of(), nomesDoRecurso(base + "/groups"));
        assertEquals(List.of("password"), tiposDeCredencial(conta));
        assertEquals(List.of("UPDATE_PASSWORD"), acoesObrigatorias(conta));
    }

    @ParameterizedTest(name = "CONFIGURE_TOTP atribuído explicitamente: {0}")
    @ValueSource(booleans = {false, true})
    void primeiroAcessoExigeTotpETrocaDeSenhaNaOrdemDoRealmEEmiteAcrDoisSemPapelProfissional(
            boolean totpAtribuidoExplicitamente) throws Exception {
        Conta conta = criarContaComSenhaTemporaria(totpAtribuidoExplicitamente);
        if (totpAtribuidoExplicitamente) {
            assertEquals(List.of("CONFIGURE_TOTP", "UPDATE_PASSWORD"), acoesObrigatorias(conta));
        }
        String novaSenha = segredoSintetico();

        Sessao sessao = fluxoDoBff().iniciar();
        sessao.enviarCredenciais(conta.nome(), conta.senhaTemporaria());
        assertEquals(Tipo.CONFIGURAR_OTP, sessao.etapa().tipo(), "O TOTP precede a troca de senha no realm");

        String segredoTotp = sessao.segredoDeOtpEmConfiguracao();
        sessao.enviarConfiguracaoDeOtp(totp.codigoIncorreto(segredoTotp));
        assertEquals(Tipo.CONFIGURAR_OTP, sessao.etapa().tipo(), "Código inválido não pode concluir o cadastro");
        assertEquals(List.of("password"), tiposDeCredencial(conta));

        sessao.enviarConfiguracaoDeOtp(totp.codigoAtual(segredoTotp));
        assertEquals(Tipo.ATUALIZAR_SENHA, sessao.etapa().tipo(), "Com a troca pendente não pode haver código");
        assertEquals(List.of("otp", "password"), tiposDeCredencial(conta));
        assertThrows(IllegalStateException.class, sessao::obterAccessToken);

        sessao.enviarNovaSenha(novaSenha, segredoSintetico());
        assertEquals(Tipo.ATUALIZAR_SENHA, sessao.etapa().tipo(), "Confirmação divergente não pode concluir a troca");

        sessao.enviarNovaSenha(novaSenha, novaSenha);
        assertEquals(Tipo.CODIGO, sessao.etapa().tipo());
        assertEquals(List.of(), acoesObrigatorias(conta));
        String token = sessao.obterAccessToken();

        JWTClaimsSet claims = SignedJWT.parse(token).getJWTClaimsSet();
        assertEquals("2", claims.getStringClaim("acr"));
        assertEquals(IDENTIDADE.issuerEsperado(), claims.getIssuer());
        assertTrue(claims.getAudience().contains(CLIENT_API));
        assertEquals(CLIENT_BFF, claims.getStringClaim("azp"));
        assertEquals(conta.id(), claims.getSubject());
        assertEquals(List.of(), rolesDaApi(claims));
        mockMvc.perform(comBearer(token))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""));

        Sessao senhaTemporariaRepetida = fluxoDoBff().iniciar();
        senhaTemporariaRepetida.enviarCredenciais(conta.nome(), conta.senhaTemporaria());
        assertEquals(Tipo.LOGIN, senhaTemporariaRepetida.etapa().tipo(), "A senha temporária deixou de valer");

        Sessao novoLogin = fluxoDoBff().iniciar();
        novoLogin.enviarCredenciais(conta.nome(), novaSenha);
        assertEquals(Tipo.OTP, novoLogin.etapa().tipo());
        novoLogin.enviarOtp(totp.codigo(segredoTotp, Instant.now().plusSeconds(totp.periodoEmSegundos())));
        assertEquals(Tipo.CODIGO, novoLogin.etapa().tipo());
        JWTClaimsSet segundo = SignedJWT.parse(novoLogin.obterAccessToken()).getJWTClaimsSet();
        assertEquals("2", segundo.getStringClaim("acr"));
        assertEquals(List.of(), rolesDaApi(segundo));

        LOG.info("Evidência ativação: temporária -> TOTP -> nova senha => acr={} roles({})={} => HTTP 403",
                claims.getStringClaim("acr"), CLIENT_API, rolesDaApi(claims));
    }

    @Test
    void trocaDeSenhaPrimeiroEmClientDeNivelUmDepoisTotpNoBffEmiteAcrDoisSemPapelProfissional() throws Exception {
        Conta conta = criarContaComSenhaTemporaria(false);
        String novaSenha = segredoSintetico();

        Sessao faseDaSenha = fluxoDeNivelUm().iniciar();
        faseDaSenha.enviarCredenciais(conta.nome(), conta.senhaTemporaria());
        assertEquals(Tipo.ATUALIZAR_SENHA, faseDaSenha.etapa().tipo());
        assertEquals(List.of("password"), tiposDeCredencial(conta));
        faseDaSenha.enviarNovaSenha(novaSenha, novaSenha);
        assertEquals(Tipo.CODIGO, faseDaSenha.etapa().tipo());
        JWTClaimsSet nivelUm = SignedJWT.parse(faseDaSenha.obterAccessToken()).getJWTClaimsSet();
        assertEquals("1", nivelUm.getStringClaim("acr"));
        assertEquals(List.of("password"), tiposDeCredencial(conta));
        assertEquals(List.of(), acoesObrigatorias(conta));

        Sessao senhaAntiga = fluxoDoBff().iniciar();
        senhaAntiga.enviarCredenciais(conta.nome(), conta.senhaTemporaria());
        assertEquals(Tipo.LOGIN, senhaAntiga.etapa().tipo());

        Sessao faseDoTotp = fluxoDoBff().iniciar();
        faseDoTotp.enviarCredenciais(conta.nome(), novaSenha);
        assertEquals(Tipo.CONFIGURAR_OTP, faseDoTotp.etapa().tipo(), "Senha trocada não dispensa o segundo fator");
        String segredoTotp = faseDoTotp.segredoDeOtpEmConfiguracao();
        faseDoTotp.enviarConfiguracaoDeOtp(totp.codigoAtual(segredoTotp));
        assertEquals(Tipo.CODIGO, faseDoTotp.etapa().tipo());

        String token = faseDoTotp.obterAccessToken();
        JWTClaimsSet claims = SignedJWT.parse(token).getJWTClaimsSet();
        assertEquals("2", claims.getStringClaim("acr"));
        assertEquals(List.of(), rolesDaApi(claims));
        assertEquals(List.of("otp", "password"), tiposDeCredencial(conta));
        mockMvc.perform(comBearer(token)).andExpect(status().isForbidden()).andExpect(content().string(""));

        LOG.info("Evidência ativação: fase 1 (senha, nível 1) acr={}; fase 2 (TOTP, BFF) acr={} => HTTP 403",
                nivelUm.getStringClaim("acr"), claims.getStringClaim("acr"));
    }

    @Test
    void senhaInicialInvalidaNaoAvancaParaAsAcoesObrigatoriasNemConsomeATrocaPendente() {
        Conta conta = criarContaComSenhaTemporaria(false);

        Sessao sessao = fluxoDoBff().iniciar();
        sessao.enviarCredenciais(conta.nome(), segredoSintetico());

        assertEquals(Tipo.LOGIN, sessao.etapa().tipo());
        assertEquals(List.of("UPDATE_PASSWORD"), acoesObrigatorias(conta));
        assertEquals(List.of("password"), tiposDeCredencial(conta));
    }

    @Test
    void acoesObrigatoriasPendentesNaoSaoContornadasNaEtapaDoTotp() {
        Conta conta = criarContaComSenhaTemporaria(false);
        Sessao interrompida = fluxoDoBff().iniciar();
        interrompida.enviarCredenciais(conta.nome(), conta.senhaTemporaria());
        assertEquals(Tipo.CONFIGURAR_OTP, interrompida.etapa().tipo());
        assertThrows(IllegalStateException.class, interrompida::obterAccessToken);

        exigirQueNenhumContornoGereCodigo(interrompida);
        assertEquals(List.of("password"), tiposDeCredencial(conta));
    }

    @Test
    void acoesObrigatoriasPendentesNaoSaoContornadasNaEtapaDaTrocaDeSenha() {
        Conta conta = criarContaComSenhaTemporaria(false);
        Sessao interrompida = fluxoDoBff().iniciar();
        interrompida.enviarCredenciais(conta.nome(), conta.senhaTemporaria());
        interrompida.enviarConfiguracaoDeOtp(totp.codigoAtual(interrompida.segredoDeOtpEmConfiguracao()));
        assertEquals(Tipo.ATUALIZAR_SENHA, interrompida.etapa().tipo());
        assertThrows(IllegalStateException.class, interrompida::obterAccessToken);

        exigirQueNenhumContornoGereCodigo(interrompida);
        assertEquals(List.of("UPDATE_PASSWORD"), acoesObrigatorias(conta));
    }

    @Test
    void concessaoAdministrativaPosteriorDeCentralSoApareceNoTokenEmitidoDepoisDela() throws Exception {
        Conta conta = criarContaComSenhaTemporaria(false);
        String novaSenha = segredoSintetico();
        Sessao ativacao = fluxoDoBff().iniciar();
        ativacao.enviarCredenciais(conta.nome(), conta.senhaTemporaria());
        String segredoTotp = ativacao.segredoDeOtpEmConfiguracao();
        ativacao.enviarConfiguracaoDeOtp(totp.codigoAtual(segredoTotp));
        ativacao.enviarNovaSenha(novaSenha, novaSenha);
        String tokenAntes = ativacao.obterAccessToken();
        assertEquals(List.of(), rolesDaApi(SignedJWT.parse(tokenAntes).getJWTClaimsSet()));
        mockMvc.perform(comBearer(tokenAntes)).andExpect(status().isForbidden());
        String papeisDaConta = "users/" + conta.id() + "/role-mappings/clients/" + idClientApi;
        assertEquals(List.of(), nomesDoRecurso(papeisDaConta + "/composite"));

        IDENTIDADE.kcadm("add-roles", "-r", REALM, "--uusername", conta.nome(),
                "--cclientid", CLIENT_API, "--rolename", PAPEL_CENTRAL);
        assertEquals(List.of(PAPEL_CENTRAL), nomesDoRecurso(papeisDaConta));
        assertEquals(List.of(PAPEL_CENTRAL), nomesDoRecurso(papeisDaConta + "/composite"));

        mockMvc.perform(comBearer(tokenAntes)).andExpect(status().isForbidden());
        Sessao posterior = fluxoDoBff().iniciar();
        posterior.enviarCredenciais(conta.nome(), novaSenha);
        posterior.enviarOtp(totp.codigo(segredoTotp, Instant.now().plusSeconds(totp.periodoEmSegundos())));
        String tokenDepois = posterior.obterAccessToken();
        JWTClaimsSet claims = SignedJWT.parse(tokenDepois).getJWTClaimsSet();
        assertEquals("2", claims.getStringClaim("acr"));
        assertEquals(List.of(PAPEL_CENTRAL), rolesDaApi(claims));
        mockMvc.perform(comBearer(tokenDepois)).andExpect(status().isNoContent());
    }

    private void exigirQueNenhumContornoGereCodigo(Sessao interrompida) {
        Sessao semInteracao = fluxoDoBff().comParametro("prompt", "none").iniciarReutilizandoCookiesDe(interrompida);
        assertEquals(Tipo.ERRO_NO_REDIRECIONAMENTO, semInteracao.etapa().tipo());
        assertEquals("login_required", semInteracao.etapa().detalhe());

        Sessao acrInferior = fluxoDoBff().comParametro("acr_values", "1").iniciarReutilizandoCookiesDe(interrompida);
        assertNotEquals(Tipo.CODIGO, acrInferior.etapa().tipo(), "acr_values=1 não pode dispensar as ações");

        Sessao reutilizada = fluxoDoBff().iniciarReutilizandoCookiesDe(interrompida);
        assertNotEquals(Tipo.CODIGO, reutilizada.etapa().tipo(), "Sessão interrompida não pode gerar código");

        Sessao semCookies = fluxoDoBff().iniciar();
        assertEquals(Tipo.LOGIN, semCookies.etapa().tipo());
    }

    private static Conta criarContaComSenhaTemporaria(boolean comTotpAtribuido) {
        String nome = "ativacao.sintetica." + SEQUENCIA_DE_CONTAS.incrementAndGet();
        String senhaTemporaria = segredoSintetico();
        List<String> argumentos = new ArrayList<>(List.of("create", "users", "-r", REALM, "-i",
                "-s", "username=" + nome, "-s", "enabled=true",
                "-s", "email=" + nome + "@teste.invalid", "-s", "emailVerified=true",
                "-s", "firstName=Sintetico", "-s", "lastName=Teste"));
        if (comTotpAtribuido) {
            argumentos.addAll(List.of("-s", "requiredActions=[\"CONFIGURE_TOTP\"]"));
        }
        String id = IDENTIDADE.kcadm(argumentos.toArray(String[]::new)).trim();
        IDENTIDADE.kcadm("set-password", "-r", REALM, "--username", nome,
                "--new-password", senhaTemporaria, "--temporary");
        return new Conta(id, nome, senhaTemporaria);
    }

    private static List<String> tiposDeCredencial(Conta conta) {
        return JsonPath.<List<String>>read(
                IDENTIDADE.kcadm("get", "users/" + conta.id() + "/credentials", "-r", REALM), "$[*].type")
                .stream().sorted().toList();
    }

    private static List<String> acoesObrigatorias(Conta conta) {
        return JsonPath.<List<String>>read(
                IDENTIDADE.kcadm("get", "users/" + conta.id(), "-r", REALM), "$.requiredActions")
                .stream().sorted().toList();
    }

    private static List<String> nomesDoRecurso(String caminho) {
        return JsonPath.<List<String>>read(IDENTIDADE.kcadm("get", caminho, "-r", REALM), "$[*].name")
                .stream().sorted().toList();
    }

    @SuppressWarnings("unchecked")
    private static List<String> rolesDaApi(JWTClaimsSet claims) throws ParseException {
        Map<String, Object> recursos = claims.getJSONObjectClaim("resource_access");
        if (recursos == null || !recursos.containsKey(CLIENT_API)) {
            return List.of();
        }
        return List.copyOf((List<String>) ((Map<String, Object>) recursos.get(CLIENT_API)).get("roles"));
    }

    private static MockHttpServletRequestBuilder comBearer(String token) {
        return MockMvcRequestBuilders.post(ROTA).header("Authorization", "Bearer " + token);
    }

    private static FluxoAuthorizationCodePkce fluxoDoBff() {
        return new FluxoAuthorizationCodePkce(IDENTIDADE, CLIENT_BFF, SEGREDO_DO_BFF, REDIRECT_URI_BFF);
    }

    private static FluxoAuthorizationCodePkce fluxoDeNivelUm() {
        return new FluxoAuthorizationCodePkce(
                IDENTIDADE, CLIENT_NIVEL_UM, SEGREDO_DO_CLIENT_NIVEL_UM, REDIRECT_URI_NIVEL_UM);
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
