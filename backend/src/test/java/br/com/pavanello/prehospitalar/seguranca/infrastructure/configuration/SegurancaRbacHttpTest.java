package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SegurancaAcessoProfissionalTestConfiguration.AcessoProfissionalDeTesteController.class)
@Import({SegurancaHttpConfiguration.class, SegurancaAcessoProfissionalTestConfiguration.class})
class SegurancaRbacHttpTest {

    private static final String ROTA = SegurancaAcessoProfissionalTestConfiguration.ROTA;
    private static final String API = JwtsSinteticos.CLIENT_DA_API;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private FilterChainProxy filterChainProxy;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @ParameterizedTest(name = "{0}")
    @MethodSource("identidadesProfissionais")
    void centralEReguladorAutenticadosRecebem204(String nome, Object[] papeis) throws Exception {
        when(jwtDecoder.decode("token-sintetico")).thenReturn(JwtsSinteticos.validoComPapeis(papeis).build());

        MvcResult resultado = mockMvc.perform(comBearer(postAcesso()))
                .andExpect(status().isNoContent())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        verify(jwtDecoder, times(1)).decode("token-sintetico");
    }

    static Stream<Arguments> identidadesProfissionais() {
        return Stream.of(
                Arguments.of("CENTRAL", new Object[] {"CENTRAL"}),
                Arguments.of("REGULADOR", new Object[] {"REGULADOR"}),
                Arguments.of("CENTRAL e REGULADOR", new Object[] {"CENTRAL", "REGULADOR"}),
                Arguments.of("REGULADOR com papel desconhecido", new Object[] {"EQUIPE", "REGULADOR"})
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("identidadesSemAcessoProfissional")
    void identidadeValidaSemPapelProfissionalRecebe403SemVazamento(String nome, Jwt jwt) throws Exception {
        when(jwtDecoder.decode("token-sintetico")).thenReturn(jwt);

        MvcResult resultado = mockMvc.perform(comBearer(postAcesso()))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        verify(jwtDecoder, times(1)).decode("token-sintetico");
    }

    static Stream<Arguments> identidadesSemAcessoProfissional() {
        Map<String, Object> comNulo = new HashMap<>();
        comNulo.put(API, null);

        return Stream.of(
                Arguments.of("identidade sem resource_access", JwtsSinteticos.valido().build()),
                Arguments.of("roles vazias", JwtsSinteticos.validoComPapeis().build()),
                Arguments.of("EQUIPE", JwtsSinteticos.validoComPapeis("EQUIPE").build()),
                Arguments.of("HOSPITAL", JwtsSinteticos.validoComPapeis("HOSPITAL").build()),
                Arguments.of("papel desconhecido", JwtsSinteticos.validoComPapeis("MEDICO").build()),
                Arguments.of("prefixo falsificado ROLE_CENTRAL", JwtsSinteticos.validoComPapeis("ROLE_CENTRAL").build()),
                Arguments.of("caixa diferente", JwtsSinteticos.validoComPapeis("central").build()),
                Arguments.of("administrador do realm", JwtsSinteticos.valido()
                        .claim("realm_access", Map.of("roles", List.of("admin", "CENTRAL")))
                        .claim("resource_access", Map.of("realm-management",
                                Map.of("roles", List.of("realm-admin", "manage-users"))))
                        .build()),
                Arguments.of("CENTRAL de outro client", JwtsSinteticos.valido()
                        .claim("resource_access", Map.of("outro-client", Map.of("roles", List.of("CENTRAL"))))
                        .build()),
                Arguments.of("CENTRAL somente como realm role", JwtsSinteticos.valido()
                        .claim("realm_access", Map.of("roles", List.of("CENTRAL"))).build()),
                Arguments.of("CENTRAL somente em roles no topo", JwtsSinteticos.valido()
                        .claim("roles", List.of("CENTRAL")).build()),
                Arguments.of("CENTRAL somente em scope", JwtsSinteticos.valido()
                        .claim("scope", "CENTRAL ROLE_CENTRAL").build()),
                Arguments.of("resource_access texto", JwtsSinteticos.valido()
                        .claim("resource_access", "CENTRAL").build()),
                Arguments.of("resource_access lista", JwtsSinteticos.valido()
                        .claim("resource_access", List.of(API)).build()),
                Arguments.of("client nulo", JwtsSinteticos.valido().claim("resource_access", comNulo).build()),
                Arguments.of("client como texto", JwtsSinteticos.valido()
                        .claim("resource_access", Map.of(API, "CENTRAL")).build()),
                Arguments.of("roles como texto", JwtsSinteticos.valido()
                        .claim("resource_access", Map.of(API, Map.of("roles", "CENTRAL"))).build()),
                Arguments.of("roles com tipo inesperado", JwtsSinteticos.validoComPapeis("CENTRAL", 7).build()),
                Arguments.of("roles com mapa", JwtsSinteticos.validoComPapeis(Map.of("name", "CENTRAL")).build())
        );
    }

    @Test
    void headersFalsificadosNaoConcedemAutorizacao() throws Exception {
        when(jwtDecoder.decode("token-sintetico")).thenReturn(JwtsSinteticos.valido().build());

        mockMvc.perform(comBearer(postAcesso())
                        .header("X-Role", "CENTRAL")
                        .header("X-Roles", "CENTRAL,REGULADOR")
                        .header("X-User", "central")
                        .header("X-Authorities", "ROLE_CENTRAL")
                        .header("X-Forwarded-User", "central"))
                .andExpect(status().isForbidden())
                .andExpect(content().string(""));
    }

    @Test
    void headersFalsificadosSemTokenRecebem401() throws Exception {
        mockMvc.perform(postAcesso().header("X-Role", "CENTRAL").header("X-User", "central"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""));

        verifyNoInteractions(jwtDecoder);
    }

    @Test
    void cookieEQueryStringNaoSubstituemOTokenBearer() throws Exception {
        when(jwtDecoder.decode(any())).thenReturn(JwtsSinteticos.validoComPapeis("CENTRAL").build());

        mockMvc.perform(postAcesso().header("Cookie", "access_token=token-sintetico; role=CENTRAL")
                        .queryParam("role", "CENTRAL"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(postAcesso().queryParam("access_token", "token-sintetico"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(jwtDecoder);
    }

    @Test
    void tokenAusenteRecebe401() throws Exception {
        MvcResult resultado = mockMvc.perform(postAcesso())
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""))
                .andReturn();

        assertEquals("Bearer", resultado.getResponse().getHeader("WWW-Authenticate"));
        verifyNoInteractions(jwtDecoder);
    }

    @Test
    void tokenInvalidoRecebe401SemVazarMotivo() throws Exception {
        when(jwtDecoder.decode(any())).thenThrow(new BadJwtException("falha interna SENTINELA-SINTETICA"));

        MvcResult resultado = mockMvc.perform(comBearer(postAcesso()))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""))
                .andReturn();

        assertEquals("Bearer error=\"invalid_token\"", resultado.getResponse().getHeader("WWW-Authenticate"));
    }

    @Test
    void esquemaBasicRecebe401() throws Exception {
        mockMvc.perform(postAcesso().header("Authorization", "Basic Y2VudHJhbDpzZW5oYQ=="))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(jwtDecoder);
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("requisicoesQueNaoCorrespondemAoEndpointDeTeste")
    void centralNaoAcessaRotasAlemDoEndpointDeTeste(String metodo, String caminho) throws Exception {
        when(jwtDecoder.decode("token-sintetico")).thenReturn(JwtsSinteticos.validoComPapeis("CENTRAL").build());

        mockMvc.perform(comBearer(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), caminho)))
                .andExpect(status().isForbidden())
                .andExpect(content().string(""));
    }

    static Stream<Arguments> requisicoesQueNaoCorrespondemAoEndpointDeTeste() {
        return Stream.of(
                Arguments.of("GET", ROTA),
                Arguments.of("PUT", ROTA),
                Arguments.of("DELETE", ROTA),
                Arguments.of("POST", ROTA + "/"),
                Arguments.of("POST", ROTA + "/outro"),
                Arguments.of("POST", "/__test__/outro"),
                Arguments.of("PUT", "/api/v1/ocorrencias"),
                Arguments.of("GET", "/api/v1/ocorrencias/9c634733-8067-4ad6-9ddc-a792a1b95b0f/pre-avaliacao"),
                Arguments.of("POST", "/api/v1/ocorrencias/9c634733-8067-4ad6-9ddc-a792a1b95b0f"),
                Arguments.of("GET", "/actuator/health")
        );
    }

    @Test
    void cadeiaDeTesteTemPrecedenciaESomenteCorrespondeAoEndpointDeTeste() {
        List<SecurityFilterChain> cadeias = filterChainProxy.getFilterChains();

        assertEquals(4, cadeias.size());
        assertTrue(cadeias.get(0).matches(new MockHttpServletRequest("POST", ROTA)));
        assertTrue(!cadeias.get(0).matches(new MockHttpServletRequest("GET", ROTA)));
        assertTrue(!cadeias.get(0).matches(new MockHttpServletRequest("POST", ROTA + "/")));
        assertTrue(!cadeias.get(0).matches(new MockHttpServletRequest("POST", "/api/v1/ocorrencias")));
        assertTrue(!cadeias.get(1).matches(new MockHttpServletRequest("POST", ROTA)));
        assertTrue(cadeias.get(3).matches(new MockHttpServletRequest("GET", "/api/v1/ocorrencias")));
        assertTrue(!cadeias.get(2).matches(new MockHttpServletRequest("GET", "/api/v1/ocorrencias")));
    }

    @Test
    void cadeiaDeTesteUsaSomenteAutenticacaoBearer() {
        List<String> filtros = filterChainProxy.getFilterChains().get(0).getFilters().stream()
                .map(Filter::getClass).map(Class::getSimpleName).toList();

        assertTrue(filtros.contains("BearerTokenAuthenticationFilter"), filtros.toString());
        for (String proibido : List.of("BasicAuthenticationFilter", "UsernamePasswordAuthenticationFilter",
                "LogoutFilter", "RequestCacheAwareFilter", "CsrfFilter")) {
            assertTrue(!filtros.contains(proibido), proibido + " presente em " + filtros);
        }
    }

    private static MockHttpServletRequestBuilder postAcesso() {
        return MockMvcRequestBuilders.post(ROTA);
    }

    private static MockHttpServletRequestBuilder comBearer(MockHttpServletRequestBuilder requisicao) {
        return requisicao.header("Authorization", "Bearer token-sintetico");
    }
}
