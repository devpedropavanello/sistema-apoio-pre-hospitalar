package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.AvaliarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ListarOcorrenciasUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.OcorrenciaController;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = OcorrenciaController.class)
@Import({OcorrenciaHttpExceptionHandler.class, OcorrenciaHttpConfiguration.class, SegurancaHttpConfiguration.class})
class SegurancaHttpPoliticaTest {

    private static final String ROTA = "/api/v1/ocorrencias";
    private static final String SENTINELA = "SENTINELA-SINTETICA-4821";
    private static final UUID ID = UUID.fromString("9c634733-8067-4ad6-9ddc-a792a1b95b0f");
    private static final Instant REGISTRADA_EM = Instant.parse("2026-10-20T15:00:00.123456Z");

    private static final String CORPO_VALIDO = "{\"descricao\":\"Ocorrência sintética.\","
            + "\"telefoneContato\":\"+5500000000000\","
            + "\"localizacao\":{\"enderecoInformado\":\"Local fictício\"}}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private FilterChainProxy filterChainProxy;

    @MockitoBean
    private RegistrarOcorrenciaUseCase useCase;

    @MockitoBean
    private AvaliarOcorrenciaUseCase avaliarUseCase;

    @MockitoBean
    private ConsultarOcorrenciaUseCase consultarUseCase;

    @MockitoBean
    private ListarOcorrenciasUseCase listarUseCase;

    @Autowired
    private RequestMappingHandlerMapping requestMappingHandlerMapping;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void postAnonimoRegistraOcorrenciaEDevolve201ComNoStore() throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado());

        MvcResult resultado = mockMvc.perform(postPublico())
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        assertEquals(List.of("no-store"), resultado.getResponse().getHeaders("Cache-Control"));
        verify(useCase, times(1)).registrar(any());
        verifyNoInteractions(jwtDecoder);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("credenciaisQueNaoDevemSerProcessadasNoPostPublico")
    void postPublicoIgnoraQualquerCredencialSemProcessarOToken(String nome, MockHttpServletRequestBuilder requisicao)
            throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado());
        when(jwtDecoder.decode(any())).thenThrow(new BadJwtException("falha " + SENTINELA));

        mockMvc.perform(requisicao)
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("WWW-Authenticate"));

        verify(useCase, times(1)).registrar(any());
        verifyNoInteractions(jwtDecoder);
    }

    static Stream<Arguments> credenciaisQueNaoDevemSerProcessadasNoPostPublico() {
        return Stream.of(
                Arguments.of("Bearer inválido", postPublico().header("Authorization", "Bearer token-invalido")),
                Arguments.of("Bearer malformado", postPublico().header("Authorization", "Bearer a.b.c")),
                Arguments.of("Bearer sem token", postPublico().header("Authorization", "Bearer ")),
                Arguments.of("Basic", postPublico().header("Authorization", "Basic dXN1YXJpbzpzZW5oYQ==")),
                Arguments.of("token em query string", postPublico().queryParam("access_token", "token-invalido")),
                Arguments.of("token em cookie", postPublico().header("Cookie", "access_token=token-invalido")),
                Arguments.of("Bearer com origem igual", postPublico()
                        .header("Authorization", "Bearer token-invalido")
                        .header("Origin", "http://localhost"))
        );
    }

    @Test
    void postPublicoComBearerInvalidoPreservaOsErrosAtuaisDoContrato() throws Exception {
        mockMvc.perform(postPublico().content("{\"descricao\":").header("Authorization", "Bearer token-invalido"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.codigo").value("CORPO_INVALIDO"))
                .andExpect(header().string("Cache-Control", "no-store"));

        mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                        .header("Authorization", "Bearer token-invalido")
                        .content(CORPO_VALIDO.getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isUnsupportedMediaType());

        mockMvc.perform(postPublico().accept(MediaType.TEXT_PLAIN))
                .andExpect(status().isNotAcceptable());

        verifyNoInteractions(useCase, consultarUseCase, listarUseCase, jwtDecoder);
    }

    @Test
    void postPublicoDeMesmaOrigemContinuaPermitido() throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado());

        mockMvc.perform(postPublico().header("Origin", "http://localhost"))
                .andExpect(status().isCreated());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"GET", "HEAD", "PUT", "DELETE", "PATCH", "OPTIONS"})
    void metodosNaoPermitidosNaRotaPublicaSaoNegadosComoNaoAutenticados(String metodo) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), ROTA))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Allow"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""));

        verifyNoInteractions(useCase, consultarUseCase, listarUseCase, jwtDecoder);
    }

    @Test
    void firewallRejeitaMetodoTraceAntesDeQualquerCadeiaSemAlcancarAAplicacao() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.request(HttpMethod.TRACE, ROTA))
                .andExpect(status().isBadRequest())
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""));

        verifyNoInteractions(useCase, consultarUseCase, listarUseCase, jwtDecoder);
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("requisicoesNegadas")
    void demaisRequisicoesAnonimasSaoNegadasSemAlcancarAAplicacao(String metodo, String caminho) throws Exception {
        MvcResult resultado = mockMvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), caminho))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Location"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        assertEquals(List.of("no-store"), resultado.getResponse().getHeaders("Cache-Control"));
        verifyNoInteractions(useCase, consultarUseCase, listarUseCase, jwtDecoder);
    }

    static Stream<Arguments> requisicoesNegadas() {
        List<String> caminhos = List.of(
                "/",
                ROTA + "/",
                ROTA + "/" + ID,
                ROTA + "/" + ID + "/pre-avaliacao",
                "/API/V1/OCORRENCIAS",
                "/api/v1/outro",
                "/actuator",
                "/actuator/health",
                "/error",
                "/v3/api-docs",
                "/swagger-ui/index.html",
                "/login",
                "/logout");
        return caminhos.stream().flatMap(caminho -> Stream.of(
                Arguments.of("GET", caminho),
                Arguments.of("POST", caminho)));
    }

    @Test
    void bearerInvalidoEmRotaProtegidaDevolve401SemVazarMotivoInterno() throws Exception {
        when(jwtDecoder.decode(any())).thenThrow(new BadJwtException("falha interna " + SENTINELA));

        MvcResult resultado = mockMvc.perform(MockMvcRequestBuilders.get(ROTA)
                        .header("Authorization", "Bearer token-invalido"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""))
                .andReturn();

        assertEquals("Bearer error=\"invalid_token\"", resultado.getResponse().getHeader("WWW-Authenticate"));
        assertFalse(resultado.getResponse().getContentAsString().contains(SENTINELA));
        verify(jwtDecoder, times(1)).decode("token-invalido");
        verifyNoInteractions(useCase, consultarUseCase, listarUseCase);
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("requisicoesNegadasComTokenValido")
    void identidadeAutenticadaSemAutorizacaoRecebe403SemVazamento(String metodo, String caminho) throws Exception {
        when(jwtDecoder.decode("token-valido")).thenReturn(jwtSintetico());

        MvcResult resultado = mockMvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), caminho)
                        .header("Authorization", "Bearer token-valido"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        assertEquals(List.of("no-store"), resultado.getResponse().getHeaders("Cache-Control"));
        verify(jwtDecoder, times(1)).decode("token-valido");
        verifyNoInteractions(useCase, consultarUseCase, listarUseCase);
    }

    static Stream<Arguments> requisicoesNegadasComTokenValido() {
        return Stream.of(
                Arguments.of("GET", ROTA),
                Arguments.of("GET", ROTA + "/" + ID),
                Arguments.of("PUT", ROTA),
                Arguments.of("DELETE", ROTA + "/" + ID),
                Arguments.of("POST", ROTA + "/" + ID),
                Arguments.of("POST", "/api/v1/outro"),
                Arguments.of("GET", "/actuator/health")
        );
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("requisicoesNegadasMesmoParaPapelProfissional")
    void papelProfissionalNaoAbreRotasAlemDasConsultasAprovadas(String metodo, String caminho) throws Exception {
        when(jwtDecoder.decode("token-sintetico")).thenReturn(
                JwtsSinteticos.validoComPapeis("CENTRAL", "REGULADOR").build());

        mockMvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), caminho)
                        .header("Authorization", "Bearer token-sintetico"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""));

        verifyNoInteractions(useCase, consultarUseCase, listarUseCase);
    }

    static Stream<Arguments> requisicoesNegadasMesmoParaPapelProfissional() {
        return Stream.of(
                Arguments.of("GET", ROTA + "/" + ID + "/pre-avaliacao"),
                Arguments.of("GET", ROTA + "/" + ID + "/"),
                Arguments.of("GET", ROTA + "/" + ID + "/outro"),
                Arguments.of("HEAD", ROTA),
                Arguments.of("HEAD", ROTA + "/" + ID),
                Arguments.of("POST", ROTA + "/" + ID),
                Arguments.of("PUT", ROTA),
                Arguments.of("PUT", ROTA + "/" + ID),
                Arguments.of("PATCH", ROTA),
                Arguments.of("PATCH", ROTA + "/" + ID),
                Arguments.of("DELETE", ROTA),
                Arguments.of("DELETE", ROTA + "/" + ID),
                Arguments.of("GET", "/actuator/health"),
                Arguments.of("POST", "/__test__/acesso-profissional")
        );
    }

    @Test
    void endpointExclusivoDeTesteNaoExisteNaConfiguracaoDeProducao() {
        assertTrue(requestMappingHandlerMapping.getHandlerMethods().keySet().stream()
                .noneMatch(mapeamento -> mapeamento.toString().contains("__test__")));
    }

    @Test
    void tokenValidoNoPostPublicoContinuaSendoIgnoradoMesmoComPapelProfissional() throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado());
        when(jwtDecoder.decode(any())).thenReturn(JwtsSinteticos.validoComPapeis("CENTRAL").build());

        mockMvc.perform(postPublico().header("Authorization", "Bearer token-sintetico"))
                .andExpect(status().isCreated());

        verifyNoInteractions(jwtDecoder);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mecanismosAlternativosDeToken")
    void naoAceitaTokenForaDoHeaderAuthorization(String nome, MockHttpServletRequestBuilder requisicao)
            throws Exception {
        when(jwtDecoder.decode(any())).thenReturn(jwtSintetico());

        mockMvc.perform(requisicao)
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"));

        verifyNoInteractions(jwtDecoder, useCase, consultarUseCase, listarUseCase);
    }

    static Stream<Arguments> mecanismosAlternativosDeToken() {
        return Stream.of(
                Arguments.of("query string em GET",
                        MockMvcRequestBuilders.get("/api/v1/outro").queryParam("access_token", "token-valido")),
                Arguments.of("query string na rota",
                        MockMvcRequestBuilders.get(ROTA).queryParam("access_token", "token-valido")),
                Arguments.of("cookie",
                        MockMvcRequestBuilders.get("/api/v1/outro").header("Cookie", "access_token=token-valido")),
                Arguments.of("corpo de formulário",
                        MockMvcRequestBuilders.post("/api/v1/outro")
                                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                                .content("access_token=token-valido")),
                Arguments.of("cabeçalho X-Access-Token",
                        MockMvcRequestBuilders.get("/api/v1/outro").header("X-Access-Token", "token-valido")),
                Arguments.of("esquema Basic",
                        MockMvcRequestBuilders.get("/api/v1/outro")
                                .header("Authorization", "Basic dG9rZW4tdmFsaWRvOnNlbmhh"))
        );
    }

    @Test
    void naoDesafiaComHttpBasicNemRedirecionaParaFormularioDeLogin() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/outro"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("Basic"))))
                .andExpect(header().doesNotExist("Location"));

        mockMvc.perform(MockMvcRequestBuilders.post("/login")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("username=usuario&password=senha"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(header().doesNotExist("Set-Cookie"));

        mockMvc.perform(MockMvcRequestBuilders.post("/logout"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Location"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "/.well-known/oauth-protected-resource",
            "/.well-known/oauth-protected-resource/api/v1/ocorrencias",
            "/.well-known/openid-configuration",
            "/.well-known/oauth-authorization-server",
            "/.well-known/jwks.json"
    })
    void bloqueiaMetadadosOauthSemProcessarTokens(String caminho) throws Exception {
        when(jwtDecoder.decode(any())).thenReturn(jwtSintetico());

        mockMvc.perform(MockMvcRequestBuilders.get(caminho))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""));

        mockMvc.perform(MockMvcRequestBuilders.get(caminho).header("Authorization", "Bearer token-valido"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));

        mockMvc.perform(MockMvcRequestBuilders.post(caminho))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(jwtDecoder, useCase, consultarUseCase, listarUseCase);
    }

    @Test
    void corsNaoAutorizaNenhumaOrigemNoPreflight() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.options(ROTA)
                        .header("Origin", "https://origem.teste.invalid")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Methods"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));

        verifyNoInteractions(useCase, consultarUseCase, listarUseCase, jwtDecoder);
    }

    @Test
    void corsNaoAutorizaNenhumaOrigemEmRequisicaoRealDeOutraOrigem() throws Exception {
        mockMvc.perform(postPublico().header("Origin", "https://origem.teste.invalid"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/outro")
                        .header("Origin", "https://origem.teste.invalid"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        verifyNoInteractions(useCase, consultarUseCase, listarUseCase, jwtDecoder);
    }

    @Test
    void naoCriaSessaoNemCookieEmNenhumCaminho() throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado());
        when(jwtDecoder.decode("token-valido")).thenReturn(jwtSintetico());

        List<MvcResult> resultados = List.of(
                mockMvc.perform(postPublico()).andReturn(),
                mockMvc.perform(MockMvcRequestBuilders.get(ROTA)).andReturn(),
                mockMvc.perform(MockMvcRequestBuilders.get(ROTA).header("Authorization", "Bearer token-valido"))
                        .andReturn());

        for (MvcResult resultado : resultados) {
            assertNull(resultado.getRequest().getSession(false));
            assertTrue(resultado.getResponse().getHeaders("Set-Cookie").isEmpty());
        }
    }

    @Test
    void cadeiasDeSegurancaPossuemOrdemECorrespondenciaExplicitas() {
        List<SecurityFilterChain> cadeias = filterChainProxy.getFilterChains();

        assertEquals(3, cadeias.size());

        MockHttpServletRequest metadados = new MockHttpServletRequest("GET", "/.well-known/oauth-protected-resource");
        MockHttpServletRequest registro = new MockHttpServletRequest("POST", ROTA);
        MockHttpServletRequest consulta = new MockHttpServletRequest("GET", ROTA);
        MockHttpServletRequest registroComBarraFinal = new MockHttpServletRequest("POST", ROTA + "/");

        assertTrue(cadeias.get(0).matches(metadados));
        assertFalse(cadeias.get(0).matches(registro));
        assertFalse(cadeias.get(1).matches(metadados));
        assertTrue(cadeias.get(1).matches(registro));
        assertFalse(cadeias.get(1).matches(consulta));
        assertFalse(cadeias.get(1).matches(registroComBarraFinal));
        assertTrue(cadeias.get(2).matches(consulta));
        assertTrue(cadeias.get(2).matches(registroComBarraFinal));
    }

    @Test
    void cadeiaPublicaNaoPossuiFiltroDeAutenticacaoNemMecanismosDeSessao() {
        List<String> filtros = nomesDosFiltros(filterChainProxy.getFilterChains().get(1));

        assertAusentes(filtros,
                "BearerTokenAuthenticationFilter", "BasicAuthenticationFilter",
                "UsernamePasswordAuthenticationFilter", "DefaultLoginPageGeneratingFilter",
                "LogoutFilter", "RequestCacheAwareFilter", "CsrfFilter",
                "OAuth2ProtectedResourceMetadataFilter");
    }

    @Test
    void cadeiaProtegidaPossuiSomenteAutenticacaoBearer() {
        List<String> filtros = nomesDosFiltros(filterChainProxy.getFilterChains().get(2));

        assertTrue(filtros.contains("BearerTokenAuthenticationFilter"), filtros.toString());
        assertAusentes(filtros,
                "BasicAuthenticationFilter", "UsernamePasswordAuthenticationFilter",
                "DefaultLoginPageGeneratingFilter", "DefaultLogoutPageGeneratingFilter",
                "LogoutFilter", "RequestCacheAwareFilter", "CsrfFilter");
    }

    @Test
    void cadeiaDeMetadadosNaoPossuiResourceServerNemFiltroDeMetadados() {
        List<String> filtros = nomesDosFiltros(filterChainProxy.getFilterChains().get(0));

        assertAusentes(filtros,
                "BearerTokenAuthenticationFilter", "OAuth2ProtectedResourceMetadataFilter",
                "BasicAuthenticationFilter", "UsernamePasswordAuthenticationFilter", "LogoutFilter",
                "RequestCacheAwareFilter", "CsrfFilter");
    }

    private static void assertAusentes(List<String> filtros, String... proibidos) {
        for (String proibido : proibidos) {
            assertFalse(filtros.contains(proibido), proibido + " presente em " + filtros);
        }
    }

    private static List<String> nomesDosFiltros(SecurityFilterChain cadeia) {
        return cadeia.getFilters().stream().map(Filter::getClass).map(Class::getSimpleName).toList();
    }

    private static MockHttpServletRequestBuilder postPublico() {
        return MockMvcRequestBuilders.post(ROTA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(CORPO_VALIDO.getBytes(StandardCharsets.UTF_8));
    }

    private static RegistrarOcorrenciaResult resultado() {
        return new RegistrarOcorrenciaResult(new OcorrenciaId(ID), StatusOcorrencia.RECEBIDA, REGISTRADA_EM);
    }

    private static Jwt jwtSintetico() {
        return Jwt.withTokenValue("token-valido")
                .header("alg", "RS256")
                .subject("sujeito-sintetico")
                .audience(List.of("api-sintetica"))
                .issuedAt(Instant.parse("2026-10-20T15:00:00Z"))
                .expiresAt(Instant.parse("2026-10-20T15:05:00Z"))
                .build();
    }
}
