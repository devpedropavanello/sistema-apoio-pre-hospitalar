package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.EstruturarRelatoUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.EstruturarRelatoCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AchadoExtraido;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstadoQueixaPrincipal;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstruturarRelatoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.QueixaPrincipalExtraida;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao.EstruturacaoRelatoController;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao.EstruturacaoRelatoHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao.EstruturacaoRelatoHttpExceptionHandler;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = EstruturacaoRelatoController.class)
@Import({
        EstruturacaoRelatoHttpExceptionHandler.class,
        EstruturacaoRelatoHttpConfiguration.class,
        OcorrenciaHttpExceptionHandler.class,
        OcorrenciaHttpConfiguration.class,
        SegurancaHttpConfiguration.class,
        SegurancaEstruturacaoRelatoHttpTest.RelogioDeTeste.class
})
class SegurancaEstruturacaoRelatoHttpTest {

    private static final UUID ID = UUID.fromString("9c634733-8067-4ad6-9ddc-a792a1b95b0f");
    private static final String ROTA = "/api/v1/ocorrencias/" + ID + "/estruturacao-relato";
    private static final String INVALID_TOKEN = "Bearer error=\"invalid_token\"";
    private static final String DESCRICAO = "Descrição sintética: queda de bicicleta.";

    private static final ChaveRsaSintetica CONFIAVEL = ChaveRsaSintetica.gerar("chave-confiavel-estruturacao");
    private static final ChaveRsaSintetica IMPOSTORA = ChaveRsaSintetica.gerar("chave-impostora-estruturacao");
    private static final JwksServidorDeTeste JWKS = JwksServidorDeTeste.iniciar();

    static final class RelogioAvancavel extends Clock {

        private volatile Instant instante = Instant.parse("2026-11-01T12:00:00Z");

        void avancar(Duration duracao) {
            instante = instante.plus(duracao);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instante;
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RelogioDeTeste {

        @Bean
        RelogioAvancavel relogio() {
            return new RelogioAvancavel();
        }
    }

    @Autowired
    private RelogioAvancavel relogio;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private FilterChainProxy filterChainProxy;

    @Autowired
    private org.springframework.context.ApplicationContext applicationContext;

    @MockitoBean
    private ConsultarOcorrenciaUseCase consultarUseCase;

    @MockitoBean
    private EstruturarRelatoUseCase estruturarUseCase;

    @DynamicPropertySource
    static void propriedades(DynamicPropertyRegistry registro) {
        JWKS.registrarUriEm(registro);
    }

    @BeforeAll
    static void publicarChaveConfiavel() {
        JWKS.publicar(CONFIAVEL.publica());
    }

    @AfterAll
    static void encerrarJwks() {
        JWKS.close();
    }

    @BeforeEach
    void prepararCasosDeUso() {
        relogio.avancar(Duration.ofDays(2));
        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(new OcorrenciaDetalheResult(
                new OcorrenciaId(ID), DESCRICAO, "+5500000000000",
                Localizacao.create(null, null, "Local fictício"), StatusOcorrencia.RECEBIDA,
                Instant.parse("2026-10-20T15:00:00Z")));
        when(estruturarUseCase.estruturar(any())).thenReturn(resultado());
    }

    private static EstruturarRelatoResult resultado() {
        return new EstruturarRelatoResult(
                Instant.parse("2026-11-18T12:00:00.123456Z"),
                new QueixaPrincipalExtraida(EstadoQueixaPrincipal.NAO_INFORMADO, null, List.of()),
                List.of(CodigoAchado.values()).stream()
                        .map(codigo -> new AchadoExtraido(codigo, EstadoAchado.NAO_INFORMADO, List.of()))
                        .toList(),
                List.of());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("papeisAutorizados")
    void somenteReguladorAutenticadoEstruturaEOCasoDeUsoRecebeADescricaoDaOcorrencia(String nome, String[] papeis)
            throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis(papeis));

        MvcResult resultado = mockMvc.perform(estruturar(token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        ArgumentCaptor<EstruturarRelatoCommand> comando = ArgumentCaptor.forClass(EstruturarRelatoCommand.class);
        verify(consultarUseCase, times(1)).consultar(new OcorrenciaId(ID));
        verify(estruturarUseCase, times(1)).estruturar(comando.capture());
        assertEquals(DESCRICAO, comando.getValue().descricao());
    }

    static Stream<Arguments> papeisAutorizados() {
        return Stream.of(
                Arguments.of("REGULADOR", new String[] {"REGULADOR"}),
                Arguments.of("CENTRAL e REGULADOR", new String[] {"CENTRAL", "REGULADOR"}),
                Arguments.of("REGULADOR com papel desconhecido", new String[] {"EQUIPE", "REGULADOR"})
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("identidadesSemRegulador")
    void tokenValidoSemReguladorRecebe403SemConsultarSemFornecedorENoStore(String nome, JWTClaimsSet.Builder claims)
            throws Exception {
        MvcResult resultado = mockMvc.perform(estruturar(JwtsAssinados.rs256(CONFIAVEL, claims)))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        String desafio = resultado.getResponse().getHeader("WWW-Authenticate");
        assertTrue(desafio.startsWith("Bearer error=\"insufficient_scope\""), desafio);
        assertNull(resultado.getRequest().getSession(false));
        verifyNoInteractions(consultarUseCase, estruturarUseCase);
    }

    static Stream<Arguments> identidadesSemRegulador() {
        return Stream.of(
                Arguments.of("CENTRAL isoladamente", JwtsAssinados.claimsValidasComPapeis("CENTRAL")),
                Arguments.of("EQUIPE", JwtsAssinados.claimsValidasComPapeis("EQUIPE")),
                Arguments.of("HOSPITAL", JwtsAssinados.claimsValidasComPapeis("HOSPITAL")),
                Arguments.of("papel desconhecido", JwtsAssinados.claimsValidasComPapeis("MEDICO")),
                Arguments.of("autenticado sem papel", JwtsAssinados.claimsValidasComPapeis()),
                Arguments.of("sem resource_access", JwtsAssinados.claimsValidas()),
                Arguments.of("prefixo falsificado ROLE_REGULADOR",
                        JwtsAssinados.claimsValidasComPapeis("ROLE_REGULADOR")),
                Arguments.of("caixa diferente", JwtsAssinados.claimsValidasComPapeis("regulador")),
                Arguments.of("REGULADOR em outro client", JwtsAssinados.claimsValidas().claim("resource_access",
                        Map.of("outro-client", Map.of("roles", List.of("REGULADOR"))))),
                Arguments.of("REGULADOR somente como realm role", JwtsAssinados.claimsValidas().claim("realm_access",
                        Map.of("roles", List.of("REGULADOR")))),
                Arguments.of("REGULADOR somente no topo", JwtsAssinados.claimsValidas()
                        .claim("roles", List.of("REGULADOR"))),
                Arguments.of("REGULADOR somente em scope", JwtsAssinados.claimsValidas()
                        .claim("scope", "REGULADOR ROLE_REGULADOR")),
                Arguments.of("administrador do realm", JwtsAssinados.claimsValidas().claim("resource_access",
                        Map.of("realm-management", Map.of("roles", List.of("realm-admin", "manage-users")))))
        );
    }

    @Test
    void anonimoRecebe401SemConsultarSemFornecedorENoStore() throws Exception {
        MvcResult resultado = mockMvc.perform(MockMvcRequestBuilders.post(ROTA))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        verifyNoInteractions(consultarUseCase, estruturarUseCase);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tokensRejeitados")
    void tokenRejeitadoRecebe401SemConsultarSemFornecedorENoStore(String nome, String token) throws Exception {
        MvcResult resultado = mockMvc.perform(estruturar(token))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertEquals(INVALID_TOKEN, resultado.getResponse().getHeader("WWW-Authenticate"));
        verifyNoInteractions(consultarUseCase, estruturarUseCase);
    }

    static Stream<Arguments> tokensRejeitados() {
        Date passado = Date.from(Instant.now().minusSeconds(3600));
        return Stream.of(
                Arguments.of("token malformado", "a.b.c"),
                Arguments.of("expirado", JwtsAssinados.rs256(CONFIAVEL, regulador()
                        .issueTime(Date.from(Instant.now().minusSeconds(7200))).expirationTime(passado))),
                Arguments.of("assinatura adulterada",
                        JwtsAssinados.comAssinaturaAdulterada(JwtsAssinados.rs256(CONFIAVEL, regulador()))),
                Arguments.of("payload elevado para REGULADOR mantendo a assinatura de CENTRAL",
                        JwtsAssinados.comPayloadSubstituidoMantendoAssinatura(
                                JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL")),
                                regulador())),
                Arguments.of("chave não confiável com o mesmo kid",
                        JwtsAssinados.rs256ComKid(IMPOSTORA, CONFIAVEL.kid(), regulador())),
                Arguments.of("alg none", JwtsAssinados.semAssinaturaAlgNone(regulador())),
                Arguments.of("HS256 com a chave pública como segredo",
                        JwtsAssinados.hs256ComChavePublicaComoSegredo(CONFIAVEL, regulador())),
                Arguments.of("RS512 não permitido",
                        JwtsAssinados.comAlgoritmoRsa(JWSAlgorithm.RS512, CONFIAVEL, regulador())),
                Arguments.of("issuer incompatível", JwtsAssinados.rs256(CONFIAVEL,
                        regulador().issuer("https://emissor.teste.invalid/realms/outro"))),
                Arguments.of("audience incompatível", JwtsAssinados.rs256(CONFIAVEL, regulador().audience("outra-api"))),
                Arguments.of("azp incompatível", JwtsAssinados.rs256(CONFIAVEL, regulador().claim("azp", "outro"))),
                Arguments.of("ACR insuficiente", JwtsAssinados.rs256(CONFIAVEL, regulador().claim("acr", "1"))),
                Arguments.of("ACR ausente", JwtsAssinados.rs256(CONFIAVEL, regulador().claim("acr", null))),
                Arguments.of("tipo de token diferente de Bearer",
                        JwtsAssinados.rs256(CONFIAVEL, regulador().claim("typ", "ID")))
        );
    }

    @Test
    void tokenForaDoHeaderAuthorizationNaoEAceito() throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, regulador());

        mockMvc.perform(MockMvcRequestBuilders.post(ROTA).queryParam("access_token", token))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"));
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA).header("Cookie", "access_token=" + token))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA).header("Authorization", "Basic " + token))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(consultarUseCase, estruturarUseCase);
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("requisicoesNaoAprovadas")
    void metodosECaminhosNaoAprovadosSaoNegadosSemAlcancarCasosDeUsoComToken(String metodo, String caminho)
            throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, regulador());

        mockMvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), caminho)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().is4xxClientError())
                .andExpect(header().string("Cache-Control", "no-store"));

        verifyNoInteractions(consultarUseCase, estruturarUseCase);
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("requisicoesNaoAprovadas")
    void metodosECaminhosNaoAprovadosSaoNegadosSemAlcancarCasosDeUsoSemToken(String metodo, String caminho)
            throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), caminho))
                .andExpect(status().is4xxClientError());

        verifyNoInteractions(consultarUseCase, estruturarUseCase);
    }

    static Stream<Arguments> requisicoesNaoAprovadas() {
        String base = "/api/v1/ocorrencias/" + ID;
        return Stream.of(
                Arguments.of("GET", ROTA),
                Arguments.of("HEAD", ROTA),
                Arguments.of("OPTIONS", ROTA),
                Arguments.of("PUT", ROTA),
                Arguments.of("PATCH", ROTA),
                Arguments.of("DELETE", ROTA),
                Arguments.of("POST", ROTA + "/"),
                Arguments.of("POST", ROTA + "/extra"),
                Arguments.of("POST", base + "/estruturacao"),
                Arguments.of("POST", base + "/estruturacao-relatos"),
                Arguments.of("POST", base + "/ESTRUTURACAO-RELATO"),
                Arguments.of("POST", base + "/avaliacao/estruturacao-relato"),
                Arguments.of("POST", base + "/" + ID + "/estruturacao-relato"),
                Arguments.of("POST", "/api/v1/ocorrencias/estruturacao-relato"),
                Arguments.of("POST", "/API/V1/OCORRENCIAS/" + ID + "/estruturacao-relato"),
                Arguments.of("POST", "/api/v1/estruturacao-relato"),
                Arguments.of("POST", "/api/v1/estruturacoes/" + ID)
        );
    }

    @Test
    void rejeicoesDeSegurancaNaoConsomemQuotaDeAdmissao() throws Exception {
        String regulador = JwtsAssinados.rs256(CONFIAVEL, regulador());
        String central = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL"));

        for (int i = 0; i < 25; i++) {
            mockMvc.perform(MockMvcRequestBuilders.post(ROTA)).andExpect(status().isUnauthorized());
            mockMvc.perform(estruturar(central)).andExpect(status().isForbidden());
            mockMvc.perform(estruturar("a.b.c")).andExpect(status().isUnauthorized());
        }
        verify(estruturarUseCase, never()).estruturar(any());

        mockMvc.perform(estruturar(regulador)).andExpect(status().isOk());
        mockMvc.perform(estruturar(regulador)).andExpect(status().isOk());
        mockMvc.perform(estruturar(regulador)).andExpect(status().isOk());
        mockMvc.perform(estruturar(regulador)).andExpect(status().isTooManyRequests());
        verify(estruturarUseCase, times(3)).estruturar(any());
    }

    @Test
    void aRotaEAtendidaSomentePelaCadeiaProtegidaComResourceServer() {
        List<SecurityFilterChain> cadeias = filterChainProxy.getFilterChains();
        MockHttpServletRequest requisicao = new MockHttpServletRequest("POST", ROTA);

        assertEquals(3, cadeias.size());
        assertFalse(cadeias.get(0).matches(requisicao));
        assertFalse(cadeias.get(1).matches(requisicao));
        assertTrue(cadeias.get(2).matches(requisicao));
    }

    @Test
    void aRejeicaoDeCorpoFicaSomenteNaCadeiaProtegidaEDepoisDaAutorizacao() {
        List<SecurityFilterChain> cadeias = filterChainProxy.getFilterChains();

        for (int i = 0; i < 2; i++) {
            assertTrue(cadeias.get(i).getFilters().stream()
                    .noneMatch(RejeicaoDeCorpoDeRequisicaoFilter.class::isInstance));
        }
        List<jakarta.servlet.Filter> filtros = cadeias.get(2).getFilters();
        int autorizacao = indiceDe(filtros, org.springframework.security.web.access.intercept.AuthorizationFilter.class);
        int excecoes = indiceDe(filtros, org.springframework.security.web.access.ExceptionTranslationFilter.class);
        int rejeicao = indiceDe(filtros, RejeicaoDeCorpoDeRequisicaoFilter.class);
        assertTrue(excecoes >= 0 && excecoes < autorizacao, "tradução de exceções antes da autorização");
        assertEquals(autorizacao + 1, rejeicao, "rejeição de corpo imediatamente após a autorização");
        assertEquals(1, filtros.stream().filter(RejeicaoDeCorpoDeRequisicaoFilter.class::isInstance).count());
    }

    @Test
    void rejeicaoDeCorpoNaoEhRegistradaComoFiltroGlobalDoContainer() {
        assertTrue(applicationContext.getBeansOfType(jakarta.servlet.Filter.class).values().stream()
                .noneMatch(RejeicaoDeCorpoDeRequisicaoFilter.class::isInstance));
        assertTrue(applicationContext.getBeansOfType(RejeicaoDeCorpoDeRequisicaoFilter.class).isEmpty());
    }

    private static int indiceDe(List<jakarta.servlet.Filter> filtros, Class<?> tipo) {
        for (int i = 0; i < filtros.size(); i++) {
            if (tipo.isInstance(filtros.get(i))) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void corsNaoAutorizaOrigemExternaNaEstruturacao() throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, regulador());

        mockMvc.perform(estruturar(token).header("Origin", "https://origem.teste.invalid"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        verifyNoInteractions(consultarUseCase, estruturarUseCase);
    }

    private static JWTClaimsSet.Builder regulador() {
        return JwtsAssinados.claimsValidasComPapeis("REGULADOR");
    }

    private static MockHttpServletRequestBuilder estruturar(String token) {
        return MockMvcRequestBuilders.post(ROTA).header("Authorization", "Bearer " + token);
    }
}
