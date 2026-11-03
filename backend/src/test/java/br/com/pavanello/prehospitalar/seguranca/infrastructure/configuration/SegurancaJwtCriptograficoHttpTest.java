package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SegurancaAcessoProfissionalTestConfiguration.AcessoProfissionalDeTesteController.class)
@Import({SegurancaHttpConfiguration.class, SegurancaAcessoProfissionalTestConfiguration.class})
class SegurancaJwtCriptograficoHttpTest {

    private static final String ROTA = SegurancaAcessoProfissionalTestConfiguration.ROTA;
    private static final String INVALID_TOKEN = "Bearer error=\"invalid_token\"";

    private static final ChaveRsaSintetica CONFIAVEL = ChaveRsaSintetica.gerar("chave-confiavel-1");
    private static final ChaveRsaSintetica SECUNDARIA = ChaveRsaSintetica.gerar("chave-confiavel-2");
    private static final ChaveRsaSintetica IMPOSTORA_COM_KID_CONFIAVEL = ChaveRsaSintetica.gerar("chave-confiavel-1");
    private static final ChaveRsaSintetica IMPOSTORA = ChaveRsaSintetica.gerar("chave-impostora");
    private static final ChaveRsaSintetica SEM_ALGORITMO_NO_JWKS = ChaveRsaSintetica.gerar("chave-sem-alg");

    private static final JwksServidorDeTeste JWKS = JwksServidorDeTeste.iniciar();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private JwtAuthenticationConverter conversor;

    @Autowired
    private FilterChainProxy filterChainProxy;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry registro) {
        JWKS.registrarUriEm(registro);
    }

    @BeforeAll
    static void publicarChavesConfiaveis() {
        JWKS.publicar(CONFIAVEL.publica(), SECUNDARIA.publica(), SEM_ALGORITMO_NO_JWKS.publicaSemAlgoritmo());
    }

    @AfterAll
    static void encerrarJwks() {
        JWKS.close();
    }

    @Test
    void cadeiaRealUsaDecoderNimbusEConversorDeProducaoSemSubstitutos() {
        assertInstanceOf(NimbusJwtDecoder.class, jwtDecoder);
        assertFalse(Mockito.mockingDetails(jwtDecoder).isMock());
        assertFalse(Mockito.mockingDetails(conversor).isMock());
        assertTrue(filterChainProxy.getFilterChains().get(0).getFilters().stream()
                .anyMatch(filtro -> filtro.getClass().getSimpleName().equals("BearerTokenAuthenticationFilter")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("papeisProfissionais")
    void rs256AssinadoPorChaveConfiavelComPapelProfissionalRecebe204(String nome, String[] papeis) throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis(papeis));

        MvcResult resultado = mockMvc.perform(comBearer(token))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
    }

    static Stream<Arguments> papeisProfissionais() {
        return Stream.of(
                Arguments.of("ROLE_CENTRAL", new String[] {"CENTRAL"}),
                Arguments.of("ROLE_REGULADOR", new String[] {"REGULADOR"}),
                Arguments.of("CENTRAL e REGULADOR", new String[] {"CENTRAL", "REGULADOR"})
        );
    }

    @Test
    void chaveCorretaESelecionadaPeloKidEntreVariasChavesPublicadas() throws Exception {
        JWTClaimsSet.Builder claims = JwtsAssinados.claimsValidasComPapeis("CENTRAL");

        mockMvc.perform(comBearer(JwtsAssinados.rs256(SECUNDARIA, claims)))
                .andExpect(status().isNoContent());
        mockMvc.perform(comBearer(JwtsAssinados.rs256(CONFIAVEL, claims)))
                .andExpect(status().isNoContent());
        assertNegado401(JwtsAssinados.rs256ComKid(CONFIAVEL, SECUNDARIA.kid(), claims));
        assertNegado401(JwtsAssinados.rs256ComKid(SECUNDARIA, CONFIAVEL.kid(), claims));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tokensComAssinaturaOuAlgoritmoInvalidos")
    void tokenSemAssinaturaConfiavelRecebe401(String nome, String token) throws Exception {
        assertNegado401(token);
    }

    static Stream<Arguments> tokensComAssinaturaOuAlgoritmoInvalidos() {
        JWTClaimsSet.Builder claims = JwtsAssinados.claimsValidasComPapeis("CENTRAL");
        String valido = JwtsAssinados.rs256(CONFIAVEL, claims);
        return Stream.of(
                Arguments.of("assinatura adulterada", JwtsAssinados.comAssinaturaAdulterada(valido)),
                Arguments.of("payload modificado após a assinatura (escalada de papel)",
                        JwtsAssinados.comPayloadSubstituidoMantendoAssinatura(
                                JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("EQUIPE")),
                                JwtsAssinados.claimsValidasComPapeis("CENTRAL"))),
                Arguments.of("chave privada não confiável com kid desconhecido",
                        JwtsAssinados.rs256(IMPOSTORA, claims)),
                Arguments.of("chave privada não confiável reutilizando kid confiável",
                        JwtsAssinados.rs256(IMPOSTORA_COM_KID_CONFIAVEL, claims)),
                Arguments.of("kid inexistente com chave confiável",
                        JwtsAssinados.rs256ComKid(CONFIAVEL, "kid-inexistente", claims)),
                Arguments.of("sem kid e assinado por chave não confiável",
                        JwtsAssinados.rs256ComKid(IMPOSTORA, null, claims)),
                Arguments.of("HS256 usando a chave pública como segredo",
                        JwtsAssinados.hs256ComChavePublicaComoSegredo(CONFIAVEL, claims)),
                Arguments.of("alg none sem assinatura", JwtsAssinados.semAssinaturaAlgNone(claims)),
                Arguments.of("alg none com kid confiável e assinatura vazia",
                        JwtsAssinados.algNoneComKidEAssinaturaVazia(CONFIAVEL.kid(), claims)),
                Arguments.of("RS384 com chave confiável",
                        JwtsAssinados.comAlgoritmoRsa(JWSAlgorithm.RS384, CONFIAVEL, claims)),
                Arguments.of("RS512 com chave confiável",
                        JwtsAssinados.comAlgoritmoRsa(JWSAlgorithm.RS512, CONFIAVEL, claims)),
                Arguments.of("PS256 com chave confiável",
                        JwtsAssinados.comAlgoritmoRsa(JWSAlgorithm.PS256, CONFIAVEL, claims)),
                Arguments.of("token malformado", "isto-nao-e-um-jwt"),
                Arguments.of("três segmentos inválidos", "a.b.c")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("algoritmosRsaNaoPermitidos")
    void algoritmoRsaNaoPermitidoERejeitadoMesmoQuandoOJwksNaoRestringeOAlgoritmoDaChave(
            JWSAlgorithm algoritmo) throws Exception {
        JWTClaimsSet.Builder claims = JwtsAssinados.claimsValidasComPapeis("CENTRAL");

        mockMvc.perform(comBearer(JwtsAssinados.comAlgoritmoRsa(JWSAlgorithm.RS256, SEM_ALGORITMO_NO_JWKS, claims)))
                .andExpect(status().isNoContent());
        assertNegado401(JwtsAssinados.comAlgoritmoRsa(algoritmo, SEM_ALGORITMO_NO_JWKS, claims));
    }

    static Stream<Arguments> algoritmosRsaNaoPermitidos() {
        return Stream.of(
                Arguments.of(JWSAlgorithm.RS384),
                Arguments.of(JWSAlgorithm.RS512),
                Arguments.of(JWSAlgorithm.PS256));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("claimsIncompativeisComAPoliticaVigente")
    void claimsIncompativeisComAPoliticaRecebem401MesmoComAssinaturaValida(String nome, String token)
            throws Exception {
        assertNegado401(token);
    }

    static Stream<Arguments> claimsIncompativeisComAPoliticaVigente() {
        Instant agora = Instant.now();
        return Stream.of(
                claim("issuer incorreto", JwtsAssinados.claimsValidasComPapeis("CENTRAL")
                        .issuer("https://emissor.teste.invalid/realms/outro")),
                claim("issuer ausente", JwtsAssinados.claimsValidasComPapeis("CENTRAL").issuer(null)),
                claim("audience incorreta", JwtsAssinados.claimsValidasComPapeis("CENTRAL")
                        .audience("outra-api")),
                claim("audience ausente", JwtsAssinados.claimsValidasComPapeis("CENTRAL")
                        .audience((String) null)),
                claim("exp ausente", JwtsAssinados.claimsValidasComPapeis("CENTRAL").expirationTime(null)),
                claim("exp expirado", JwtsAssinados.claimsValidasComPapeis("CENTRAL")
                        .issueTime(Date.from(agora.minusSeconds(7200)))
                        .expirationTime(Date.from(agora.minusSeconds(3600)))),
                claim("sub ausente", JwtsAssinados.claimsValidasComPapeis("CENTRAL").subject(null)),
                claim("sub em branco", JwtsAssinados.claimsValidasComPapeis("CENTRAL").subject(" ")),
                claim("iat ausente", JwtsAssinados.claimsValidasComPapeis("CENTRAL").issueTime(null)),
                claim("iat no futuro", JwtsAssinados.claimsValidasComPapeis("CENTRAL")
                        .issueTime(Date.from(agora.plusSeconds(3600)))
                        .expirationTime(Date.from(agora.plusSeconds(7200)))),
                claim("nbf no futuro", JwtsAssinados.claimsValidasComPapeis("CENTRAL")
                        .notBeforeTime(Date.from(agora.plusSeconds(3600)))),
                claim("azp incorreto", JwtsAssinados.claimsValidasComPapeis("CENTRAL").claim("azp", "outro-client")),
                claim("azp ausente", JwtsAssinados.claimsValidasComPapeis("CENTRAL").claim("azp", null)),
                claim("typ do payload diferente de Bearer",
                        JwtsAssinados.claimsValidasComPapeis("CENTRAL").claim("typ", "ID")),
                claim("typ do payload ausente", JwtsAssinados.claimsValidasComPapeis("CENTRAL").claim("typ", null)),
                claim("acr abaixo do mínimo", JwtsAssinados.claimsValidasComPapeis("CENTRAL").claim("acr", "0")),
                claim("acr nível 1 de autenticação somente com senha",
                        JwtsAssinados.claimsValidasComPapeis("CENTRAL").claim("acr", "1")),
                claim("acr ausente", JwtsAssinados.claimsValidasComPapeis("CENTRAL").claim("acr", null)),
                claim("acr não numérico", JwtsAssinados.claimsValidasComPapeis("CENTRAL").claim("acr", "alto")),
                Arguments.of("typ do cabeçalho diferente de JWT",
                        JwtsAssinados.rs256ComTipoJose(CONFIAVEL, new JOSEObjectType("at+jwt"),
                                JwtsAssinados.claimsValidasComPapeis("CENTRAL")))
        );
    }

    private static Arguments claim(String nome, JWTClaimsSet.Builder claims) {
        return Arguments.of(nome, JwtsAssinados.rs256(CONFIAVEL, claims));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("identidadesValidasSemPapelProfissional")
    void tokenValidoSemPapelPermitidoRecebe403(String nome, JWTClaimsSet.Builder claims) throws Exception {
        MvcResult resultado = mockMvc.perform(comBearer(JwtsAssinados.rs256(CONFIAVEL, claims)))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
    }

    static Stream<Arguments> identidadesValidasSemPapelProfissional() {
        return Stream.of(
                Arguments.of("sem resource_access", JwtsAssinados.claimsValidas()),
                Arguments.of("EQUIPE", JwtsAssinados.claimsValidasComPapeis("EQUIPE")),
                Arguments.of("HOSPITAL", JwtsAssinados.claimsValidasComPapeis("HOSPITAL")),
                Arguments.of("prefixo ROLE_ literal", JwtsAssinados.claimsValidasComPapeis("ROLE_CENTRAL")),
                Arguments.of("CENTRAL somente como realm role", JwtsAssinados.claimsValidas()
                        .claim("realm_access", Map.of("roles", List.of("CENTRAL")))),
                Arguments.of("CENTRAL em outro client", JwtsAssinados.claimsValidas()
                        .claim("resource_access", Map.of("outro-client", Map.of("roles", List.of("CENTRAL")))))
        );
    }

    @Test
    void headersDeIdentidadeFalsificadosNaoConcedemAcessoComTokenValidoSemPapel() throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidas());

        mockMvc.perform(comBearer(token)
                        .header("X-Role", "CENTRAL")
                        .header("X-Roles", "CENTRAL,REGULADOR")
                        .header("X-User", "central")
                        .header("X-Authorities", "ROLE_CENTRAL")
                        .header("X-Forwarded-User", "central")
                        .header("X-Forwarded-Roles", "CENTRAL"))
                .andExpect(status().isForbidden())
                .andExpect(content().string(""));
    }

    @Test
    void headersDeIdentidadeFalsificadosNaoSubstituemTokenInvalidoNemAusente() throws Exception {
        String adulterado = JwtsAssinados.comAssinaturaAdulterada(
                JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL")));

        mockMvc.perform(comBearer(adulterado).header("X-Role", "CENTRAL").header("X-Authorities", "ROLE_CENTRAL"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA).header("X-Role", "CENTRAL").header("X-User", "central"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"));
    }

    private void assertNegado401(String token) throws Exception {
        MvcResult resultado = mockMvc.perform(comBearer(token))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", INVALID_TOKEN))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        assertEquals(List.of("no-store"), resultado.getResponse().getHeaders("Cache-Control"));
    }

    private static MockHttpServletRequestBuilder comBearer(String token) {
        return MockMvcRequestBuilders.post(ROTA).header("Authorization", "Bearer " + token);
    }
}
