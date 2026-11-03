package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Duration;
import java.util.List;
import java.util.stream.Stream;

import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SegurancaAcessoProfissionalTestConfiguration.AcessoProfissionalDeTesteController.class)
@Import({SegurancaHttpConfiguration.class, SegurancaAcessoProfissionalTestConfiguration.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class SegurancaJwksIndisponibilidadeHttpTest {

    private static final String ROTA = SegurancaAcessoProfissionalTestConfiguration.ROTA;
    private static final Duration LIMITE_PARA_FALHAR = Duration.ofSeconds(5);

    private static final ChaveRsaSintetica CHAVE_A = ChaveRsaSintetica.gerar("chave-a");

    private static final JwksServidorDeTeste JWKS = JwksServidorDeTeste.iniciar();

    @Autowired
    private MockMvc mockMvc;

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
    void iniciarComChaveAPublicada() {
        JWKS.restaurar();
        JWKS.publicar(CHAVE_A.publica());
    }

    @ParameterizedTest(name = "HTTP {0} do JWKS")
    @ValueSource(ints = {404, 500, 502, 503})
    void statusDeErroDoJwksComCacheVazioDevolve503Generico(int statusDoJwks) throws Exception {
        JWKS.responderComStatus(statusDoJwks);

        assertFalhaTecnicaGenerica(tokenValido());

        assertEquals(1, JWKS.totalDeRequisicoes());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposDeJwksInvalidos")
    void jwksComFormatoInvalidoNegaAcessoComSegurancaCom503(String nome, String corpo) throws Exception {
        JWKS.responderComCorpo(corpo);

        assertFalhaTecnicaGenerica(tokenValido());
    }

    static Stream<Arguments> corposDeJwksInvalidos() {
        return Stream.of(
                Arguments.of("texto que não é JSON", "{isto-nao-e-json"),
                Arguments.of("corpo vazio", ""),
                Arguments.of("HTML", "<html><body>erro</body></html>"),
                Arguments.of("keys como texto", "{\"keys\":\"texto\"}"),
                Arguments.of("raiz como array", "[]"),
                Arguments.of("chave RSA sem módulo e expoente", "{\"keys\":[{\"kty\":\"RSA\",\"kid\":\"chave-a\"}]}")
        );
    }

    @Test
    void jwksValidoEVazioNaoEFalhaTecnicaEDevolve401() throws Exception {
        JWKS.responderComCorpo("{\"keys\":[]}");

        mockMvc.perform(comBearer(tokenValido()))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer error=\"invalid_token\""))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""));
    }

    @Test
    void conexaoRecusadaComCacheVazioDevolve503Generico() throws Exception {
        JWKS.derrubar();

        assertFalhaTecnicaGenerica(tokenValido());
    }

    @Test
    void respostaLentaDoJwksEInterrompidaPeloTimeoutDeLeituraEDevolve503() throws Exception {
        JWKS.bloquearRespostas();

        assertTimeout(LIMITE_PARA_FALHAR, () -> assertFalhaTecnicaGenerica(tokenValido()));
        assertTimeout(LIMITE_PARA_FALHAR, () -> assertFalhaTecnicaGenerica(tokenValido()));

        JWKS.liberarRespostas();
    }

    @Test
    void chaveJaConfiavelEmCachePermaneceAutenticandoQuandoOJwksFicaIndisponivel() throws Exception {
        mockMvc.perform(comBearer(tokenValido())).andExpect(status().isNoContent());
        assertEquals(1, JWKS.totalDeRequisicoes());

        JWKS.responderComStatus(503);
        mockMvc.perform(comBearer(tokenValido())).andExpect(status().isNoContent());

        JWKS.derrubar();
        mockMvc.perform(comBearer(tokenValido())).andExpect(status().isNoContent());
    }

    @Test
    void chaveEmCacheNaoAceitaTokenAdulteradoDuranteAIndisponibilidade() throws Exception {
        mockMvc.perform(comBearer(tokenValido())).andExpect(status().isNoContent());
        JWKS.derrubar();

        mockMvc.perform(comBearer(JwtsAssinados.comAssinaturaAdulterada(tokenValido())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void tokensRejeitadosAntesDaBuscaDeChaveContinuamSendo401SemConsultarOJwksIndisponivel() throws Exception {
        JWKS.derrubar();
        JWTClaimsSet.Builder claims = JwtsAssinados.claimsValidasComPapeis("CENTRAL");

        mockMvc.perform(comBearer(JwtsAssinados.semAssinaturaAlgNone(claims)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(comBearer(JwtsAssinados.hs256ComChavePublicaComoSegredo(CHAVE_A, claims)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(comBearer("isto-nao-e-um-jwt"))
                .andExpect(status().isUnauthorized());

        assertEquals(0, JWKS.totalDeRequisicoes());
    }

    @Test
    void falhaTecnicaNaoEMemorizadaERecuperaQuandoOJwksVoltaAFuncionar() throws Exception {
        JWKS.responderComStatus(500);
        assertFalhaTecnicaGenerica(tokenValido());
        assertFalhaTecnicaGenerica(tokenValido());

        JWKS.publicar(CHAVE_A.publica());

        mockMvc.perform(comBearer(tokenValido())).andExpect(status().isNoContent());
        assertEquals(3, JWKS.totalDeRequisicoes());
    }

    @Test
    void tokenNuncaEAceitoSemAssinaturaValidadaMesmoComJwksIndisponivel() throws Exception {
        JWKS.derrubar();
        String impostor = JwtsAssinados.rs256(ChaveRsaSintetica.gerar("chave-a"),
                JwtsAssinados.claimsValidasComPapeis("CENTRAL"));

        MvcResult resultado = mockMvc.perform(comBearer(impostor)).andReturn();

        assertEquals(503, resultado.getResponse().getStatus());
    }

    private void assertFalhaTecnicaGenerica(String token) throws Exception {
        MvcResult resultado = mockMvc.perform(comBearer(token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        List<String> exposto = resultado.getResponse().getHeaderNames().stream()
                .map(nome -> nome + "=" + resultado.getResponse().getHeaders(nome))
                .toList();
        for (String proibido : List.of("127.0.0.1", String.valueOf(JWKS.porta()), "jwks", "Exception",
                token.substring(0, 20))) {
            assertFalse(exposto.toString().contains(proibido), proibido + " em " + exposto);
        }
        assertEquals("", resultado.getResponse().getContentAsString());
    }

    private static String tokenValido() {
        return JwtsAssinados.rs256(CHAVE_A, JwtsAssinados.claimsValidasComPapeis("CENTRAL"));
    }

    private static MockHttpServletRequestBuilder comBearer(String token) {
        return MockMvcRequestBuilders.post(ROTA).header("Authorization", "Bearer " + token);
    }
}
