package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jwt.JWTClaimsSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.AvaliarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ListarOcorrenciasUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.OcorrenciaController;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
class SegurancaConsultaOcorrenciasHttpTest {

    private static final String ROTA = "/api/v1/ocorrencias";
    private static final UUID ID = UUID.fromString("9c634733-8067-4ad6-9ddc-a792a1b95b0f");
    private static final String ROTA_DETALHE = ROTA + "/" + ID;
    private static final String INVALID_TOKEN = "Bearer error=\"invalid_token\"";

    private static final ChaveRsaSintetica CONFIAVEL = ChaveRsaSintetica.gerar("chave-confiavel-1");
    private static final ChaveRsaSintetica IMPOSTORA = ChaveRsaSintetica.gerar("chave-impostora");
    private static final JwksServidorDeTeste JWKS = JwksServidorDeTeste.iniciar();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtDecoder jwtDecoder;

    @MockitoBean
    private RegistrarOcorrenciaUseCase registrarUseCase;

    @MockitoBean
    private AvaliarOcorrenciaUseCase avaliarUseCase;

    @MockitoBean
    private ConsultarOcorrenciaUseCase consultarUseCase;

    @MockitoBean
    private ListarOcorrenciasUseCase listarUseCase;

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
        when(listarUseCase.listar(any())).thenReturn(new PaginaOcorrenciasResult(List.of(), 0, 20, 0));
        when(consultarUseCase.consultar(any())).thenReturn(new OcorrenciaDetalheResult(
                new OcorrenciaId(ID), "Descrição sintética.", "+5500000000000",
                Localizacao.create(null, null, "Local fictício"), StatusOcorrencia.RECEBIDA,
                Instant.parse("2026-10-20T15:00:00Z")));
    }

    @Test
    void usaODecoderNimbusDeProducaoSemSubstitutos() {
        assertInstanceOf(NimbusJwtDecoder.class, jwtDecoder);
        assertFalse(org.mockito.Mockito.mockingDetails(jwtDecoder).isMock());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("papeisProfissionais")
    void papelProfissionalAutorizadoRecebe200NaListagem(String nome, String[] papeis) throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis(papeis));

        MvcResult resultado = mockMvc.perform(comBearer(MockMvcRequestBuilders.get(ROTA), token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.itens").isArray())
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        verify(listarUseCase, times(1)).listar(any());
        verifyNoInteractions(consultarUseCase, registrarUseCase);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("papeisProfissionais")
    void papelProfissionalAutorizadoRecebe200NoDetalhe(String nome, String[] papeis) throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis(papeis));

        MvcResult resultado = mockMvc.perform(comBearer(MockMvcRequestBuilders.get(ROTA_DETALHE), token))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        verify(consultarUseCase, times(1)).consultar(new OcorrenciaId(ID));
        verifyNoInteractions(listarUseCase, registrarUseCase);
    }

    static Stream<Arguments> papeisProfissionais() {
        return Stream.of(
                Arguments.of("CENTRAL", new String[] {"CENTRAL"}),
                Arguments.of("REGULADOR", new String[] {"REGULADOR"}),
                Arguments.of("CENTRAL e REGULADOR", new String[] {"CENTRAL", "REGULADOR"}),
                Arguments.of("REGULADOR com papel desconhecido", new String[] {"EQUIPE", "REGULADOR"})
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("rotasDeConsulta")
    void semTokenRecebe401SemAlcancarOsCasosDeUso(String nome, String caminho) throws Exception {
        MvcResult resultado = mockMvc.perform(MockMvcRequestBuilders.get(caminho))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        verifyNoInteractions(listarUseCase, consultarUseCase, registrarUseCase);
    }

    static Stream<Arguments> rotasDeConsulta() {
        return Stream.of(
                Arguments.of("listagem", ROTA),
                Arguments.of("detalhe", ROTA_DETALHE)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tokensRejeitados")
    void tokenRejeitadoPelaValidacaoRecebe401NasDuasConsultas(String nome, String token) throws Exception {
        for (String caminho : List.of(ROTA, ROTA_DETALHE)) {
            MvcResult resultado = mockMvc.perform(comBearer(MockMvcRequestBuilders.get(caminho), token))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().doesNotExist("Set-Cookie"))
                    .andExpect(content().string(""))
                    .andReturn();

            assertEquals(INVALID_TOKEN, resultado.getResponse().getHeader("WWW-Authenticate"));
        }
        verifyNoInteractions(listarUseCase, consultarUseCase, registrarUseCase);
    }

    static Stream<Arguments> tokensRejeitados() {
        Date passado = Date.from(Instant.now().minusSeconds(3600));
        return Stream.of(
                Arguments.of("token malformado", "a.b.c"),
                Arguments.of("expirado", JwtsAssinados.rs256(CONFIAVEL, valido()
                        .issueTime(Date.from(Instant.now().minusSeconds(7200))).expirationTime(passado))),
                Arguments.of("assinatura adulterada",
                        JwtsAssinados.comAssinaturaAdulterada(JwtsAssinados.rs256(CONFIAVEL, valido()))),
                Arguments.of("payload substituído mantendo a assinatura",
                        JwtsAssinados.comPayloadSubstituidoMantendoAssinatura(
                                JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidas()),
                                valido())),
                Arguments.of("chave não confiável com o mesmo kid", JwtsAssinados.rs256ComKid(
                        IMPOSTORA, CONFIAVEL.kid(), valido())),
                Arguments.of("alg none", JwtsAssinados.semAssinaturaAlgNone(valido())),
                Arguments.of("HS256 com a chave pública como segredo",
                        JwtsAssinados.hs256ComChavePublicaComoSegredo(CONFIAVEL, valido())),
                Arguments.of("RS512 não permitido", JwtsAssinados.comAlgoritmoRsa(
                        JWSAlgorithm.RS512, CONFIAVEL, valido())),
                Arguments.of("issuer incompatível", JwtsAssinados.rs256(CONFIAVEL,
                        valido().issuer("https://emissor.teste.invalid/realms/outro"))),
                Arguments.of("audience incompatível", JwtsAssinados.rs256(CONFIAVEL,
                        valido().audience("outra-api"))),
                Arguments.of("azp incompatível", JwtsAssinados.rs256(CONFIAVEL,
                        valido().claim("azp", "outro-client"))),
                Arguments.of("azp ausente", JwtsAssinados.rs256(CONFIAVEL, valido().claim("azp", null))),
                Arguments.of("ACR insuficiente", JwtsAssinados.rs256(CONFIAVEL, valido().claim("acr", "1"))),
                Arguments.of("ACR ausente", JwtsAssinados.rs256(CONFIAVEL, valido().claim("acr", null))),
                Arguments.of("tipo de token diferente de Bearer", JwtsAssinados.rs256(CONFIAVEL,
                        valido().claim("typ", "ID"))),
                Arguments.of("cabeçalho JOSE com tipo inesperado", JwtsAssinados.rs256ComTipoJose(
                        CONFIAVEL, new JOSEObjectType("at+jwt-invalido"), valido()))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("identidadesSemPapelProfissional")
    void tokenValidoSemPapelProfissionalRecebe403NasDuasConsultas(String nome, JWTClaimsSet.Builder claims)
            throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, claims);

        for (String caminho : List.of(ROTA, ROTA_DETALHE)) {
            mockMvc.perform(comBearer(MockMvcRequestBuilders.get(caminho), token))
                    .andExpect(status().isForbidden())
                    .andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(header().doesNotExist("Set-Cookie"))
                    .andExpect(content().string(""));
        }
        verifyNoInteractions(listarUseCase, consultarUseCase, registrarUseCase);
    }

    static Stream<Arguments> identidadesSemPapelProfissional() {
        return Stream.of(
                Arguments.of("sem resource_access", semPapeis()),
                Arguments.of("roles vazias", JwtsAssinados.claimsValidasComPapeis()),
                Arguments.of("EQUIPE", JwtsAssinados.claimsValidasComPapeis("EQUIPE")),
                Arguments.of("HOSPITAL", JwtsAssinados.claimsValidasComPapeis("HOSPITAL")),
                Arguments.of("papel desconhecido", JwtsAssinados.claimsValidasComPapeis("MEDICO")),
                Arguments.of("prefixo falsificado ROLE_CENTRAL", JwtsAssinados.claimsValidasComPapeis("ROLE_CENTRAL")),
                Arguments.of("caixa diferente", JwtsAssinados.claimsValidasComPapeis("regulador")),
                Arguments.of("papel de outro client", semPapeis().claim("resource_access",
                        Map.of("outro-client", Map.of("roles", List.of("CENTRAL"))))),
                Arguments.of("papel somente como realm role", semPapeis().claim("realm_access",
                        Map.of("roles", List.of("CENTRAL", "REGULADOR")))),
                Arguments.of("papel somente no topo", semPapeis().claim("roles", List.of("CENTRAL"))),
                Arguments.of("papel somente em scope", semPapeis().claim("scope", "CENTRAL REGULADOR")),
                Arguments.of("administrador do realm", semPapeis().claim("resource_access",
                        Map.of("realm-management", Map.of("roles", List.of("realm-admin", "manage-users")))))
        );
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("requisicoesNaoAprovadas")
    void metodosESubrotasNaoAprovadosPermanecemBloqueadosMesmoParaPapelProfissional(String metodo, String caminho)
            throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL", "REGULADOR"));

        mockMvc.perform(comBearer(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), caminho), token))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Allow"))
                .andExpect(content().string(""));

        verifyNoInteractions(listarUseCase, consultarUseCase, registrarUseCase);
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("requisicoesNaoAprovadas")
    void metodosESubrotasNaoAprovadosRecebem401SemToken(String metodo, String caminho) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), caminho))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().string(""));

        verifyNoInteractions(listarUseCase, consultarUseCase, registrarUseCase);
    }

    static Stream<Arguments> requisicoesNaoAprovadas() {
        return Stream.of(
                Arguments.of("HEAD", ROTA),
                Arguments.of("HEAD", ROTA_DETALHE),
                Arguments.of("OPTIONS", ROTA),
                Arguments.of("OPTIONS", ROTA_DETALHE),
                Arguments.of("PUT", ROTA),
                Arguments.of("PUT", ROTA_DETALHE),
                Arguments.of("PATCH", ROTA),
                Arguments.of("PATCH", ROTA_DETALHE),
                Arguments.of("DELETE", ROTA),
                Arguments.of("DELETE", ROTA_DETALHE),
                Arguments.of("POST", ROTA_DETALHE),
                Arguments.of("GET", ROTA + "/"),
                Arguments.of("GET", ROTA_DETALHE + "/"),
                Arguments.of("GET", ROTA_DETALHE + "/pre-avaliacao"),
                Arguments.of("GET", ROTA_DETALHE + "/outro/nivel"),
                Arguments.of("GET", "/API/V1/OCORRENCIAS"),
                Arguments.of("GET", "/api/v1/outro"),
                Arguments.of("GET", "/actuator/health"),
                Arguments.of("GET", "/error")
        );
    }

    @Test
    void tokenForaDoHeaderAuthorizationNaoEAceito() throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL"));

        mockMvc.perform(MockMvcRequestBuilders.get(ROTA).queryParam("access_token", token))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.get(ROTA_DETALHE).header("Cookie", "access_token=" + token))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.get(ROTA).header("Authorization", "Basic " + token))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(listarUseCase, consultarUseCase, registrarUseCase);
    }

    @Test
    void cabecalhosDePapelFalsificadosNaoConcedemAcesso() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get(ROTA)
                        .header("X-Role", "CENTRAL")
                        .header("X-Authorities", "ROLE_CENTRAL")
                        .header("X-Forwarded-User", "central"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(comBearer(MockMvcRequestBuilders.get(ROTA)
                                .header("X-Role", "CENTRAL")
                                .header("X-Authorities", "ROLE_CENTRAL"),
                        JwtsAssinados.rs256(CONFIAVEL, semPapeis())))
                .andExpect(status().isForbidden());

        verifyNoInteractions(listarUseCase, consultarUseCase, registrarUseCase);
    }

    @Test
    void corsNaoAutorizaOrigemExternaNasConsultasAutorizadas() throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL"));

        mockMvc.perform(comBearer(MockMvcRequestBuilders.get(ROTA)
                        .header("Origin", "https://origem.teste.invalid"), token))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        mockMvc.perform(MockMvcRequestBuilders.options(ROTA)
                        .header("Origin", "https://origem.teste.invalid")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        verifyNoInteractions(listarUseCase, consultarUseCase, registrarUseCase);
    }

    private static JWTClaimsSet.Builder semPapeis() {
        return JwtsAssinados.claimsValidas();
    }

    private static JWTClaimsSet.Builder valido() {
        return JwtsAssinados.claimsValidasComPapeis("CENTRAL");
    }

    private static MockHttpServletRequestBuilder comBearer(MockHttpServletRequestBuilder requisicao, String token) {
        return requisicao.header("Authorization", "Bearer " + token);
    }
}
