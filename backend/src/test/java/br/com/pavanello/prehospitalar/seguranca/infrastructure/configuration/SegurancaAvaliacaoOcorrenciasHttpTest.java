package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.nio.charset.StandardCharsets;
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
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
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
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.AvaliarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AvaliarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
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
class SegurancaAvaliacaoOcorrenciasHttpTest {

    private static final String ROTA = "/api/v1/ocorrencias";
    private static final UUID ID = UUID.fromString("9c634733-8067-4ad6-9ddc-a792a1b95b0f");
    private static final String ROTA_DETALHE = ROTA + "/" + ID;
    private static final String ROTA_AVALIACAO = ROTA_DETALHE + "/avaliacao";
    private static final String INVALID_TOKEN = "Bearer error=\"invalid_token\"";
    private static final String CORPO = "{\"observacoes\":\"Avaliação manual sintética.\"}";
    private static final Instant AVALIADA_EM = Instant.parse("2026-11-12T18:30:00.123456Z");
    private static final String SENTINELA = "SENTINELA-RS256-6043";

    private static final ChaveRsaSintetica CONFIAVEL = ChaveRsaSintetica.gerar("chave-confiavel-avaliacao");
    private static final ChaveRsaSintetica IMPOSTORA = ChaveRsaSintetica.gerar("chave-impostora-avaliacao");
    private static final JwksServidorDeTeste JWKS = JwksServidorDeTeste.iniciar();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private FilterChainProxy filterChainProxy;

    @MockitoBean
    private AvaliarOcorrenciaUseCase avaliarUseCase;

    @MockitoBean
    private RegistrarOcorrenciaUseCase registrarUseCase;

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
        when(avaliarUseCase.avaliar(any())).thenReturn(
                new AvaliarOcorrenciaResult(new OcorrenciaId(ID), StatusOcorrencia.AVALIADA, AVALIADA_EM));
        when(listarUseCase.listar(any())).thenReturn(new PaginaOcorrenciasResult(List.of(), 0, 20, 0));
        when(consultarUseCase.consultar(any())).thenReturn(new OcorrenciaDetalheResult(
                new OcorrenciaId(ID), "Descrição sintética.", "+5500000000000",
                Localizacao.create(null, null, "Local fictício"), StatusOcorrencia.RECEBIDA,
                Instant.parse("2026-10-20T15:00:00Z")));
        when(registrarUseCase.registrar(any())).thenReturn(new RegistrarOcorrenciaResult(
                new OcorrenciaId(ID), StatusOcorrencia.RECEBIDA, Instant.parse("2026-10-20T15:00:00Z")));
    }

    @Test
    void usaODecoderNimbusDeProducaoComAssinaturaRs256Real() {
        assertInstanceOf(NimbusJwtDecoder.class, jwtDecoder);
        assertFalse(org.mockito.Mockito.mockingDetails(jwtDecoder).isMock());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("papeisAutorizados")
    void reguladorAutenticadoAvaliaComAutoriaDerivadaDoTokenAssinado(String nome, String[] papeis) throws Exception {
        String subject = "sujeito-assinado-" + UUID.randomUUID();
        String token = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis(papeis).subject(subject));

        MvcResult resultado = mockMvc.perform(avaliar(token, CORPO))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andExpect(jsonPath("$.status").value("AVALIADA"))
                .andExpect(jsonPath("$.avaliadaEm").value("2026-11-12T18:30:00.123456Z"))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        assertFalse(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8).contains(subject));
        AvaliarOcorrenciaCommand comando = comandoRecebido();
        assertEquals(AutorAvaliacao.create(JwtsSinteticos.ISSUER, subject), comando.autor());
        assertEquals(new OcorrenciaId(ID), comando.id());
        verifyNoInteractions(registrarUseCase, consultarUseCase, listarUseCase);
    }

    static Stream<Arguments> papeisAutorizados() {
        return Stream.of(
                Arguments.of("REGULADOR", new String[] {"REGULADOR"}),
                Arguments.of("REGULADOR e CENTRAL", new String[] {"CENTRAL", "REGULADOR"}),
                Arguments.of("REGULADOR com papel desconhecido", new String[] {"EQUIPE", "REGULADOR"})
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("identidadesSemRegulador")
    void tokenValidoSemReguladorRecebe403SemAlcancarOCasoDeUso(String nome, JWTClaimsSet.Builder claims)
            throws Exception {
        MvcResult resultado = mockMvc.perform(avaliar(JwtsAssinados.rs256(CONFIAVEL, claims), CORPO))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        String desafio = resultado.getResponse().getHeader("WWW-Authenticate");
        assertTrue(desafio.startsWith("Bearer error=\"insufficient_scope\""), desafio);
        assertFalse(desafio.contains("sujeito"), desafio);
        assertFalse(desafio.contains(JwtsSinteticos.ISSUER), desafio);
        assertNull(resultado.getRequest().getSession(false));
        verifyNoInteractions(avaliarUseCase, registrarUseCase, consultarUseCase, listarUseCase);
    }

    static Stream<Arguments> identidadesSemRegulador() {
        return Stream.of(
                Arguments.of("CENTRAL isoladamente", JwtsAssinados.claimsValidasComPapeis("CENTRAL")),
                Arguments.of("EQUIPE", JwtsAssinados.claimsValidasComPapeis("EQUIPE")),
                Arguments.of("HOSPITAL", JwtsAssinados.claimsValidasComPapeis("HOSPITAL")),
                Arguments.of("EQUIPE, HOSPITAL e CENTRAL",
                        JwtsAssinados.claimsValidasComPapeis("EQUIPE", "HOSPITAL", "CENTRAL")),
                Arguments.of("papel desconhecido", JwtsAssinados.claimsValidasComPapeis("MEDICO")),
                Arguments.of("roles vazias", JwtsAssinados.claimsValidasComPapeis()),
                Arguments.of("sem resource_access", JwtsAssinados.claimsValidas()),
                Arguments.of("prefixo falsificado ROLE_REGULADOR",
                        JwtsAssinados.claimsValidasComPapeis("ROLE_REGULADOR")),
                Arguments.of("caixa diferente", JwtsAssinados.claimsValidasComPapeis("regulador")),
                Arguments.of("REGULADOR em outro client", JwtsAssinados.claimsValidas().claim("resource_access",
                        Map.of("outro-client", Map.of("roles", List.of("REGULADOR"))))),
                Arguments.of("REGULADOR somente como realm role", JwtsAssinados.claimsValidas().claim("realm_access",
                        Map.of("roles", List.of("REGULADOR")))),
                Arguments.of("realm role REGULADOR com client role CENTRAL",
                        JwtsAssinados.claimsValidasComPapeis("CENTRAL").claim("realm_access",
                                Map.of("roles", List.of("REGULADOR")))),
                Arguments.of("REGULADOR somente no topo", JwtsAssinados.claimsValidas()
                        .claim("roles", List.of("REGULADOR"))),
                Arguments.of("REGULADOR somente em scope", JwtsAssinados.claimsValidas()
                        .claim("scope", "REGULADOR ROLE_REGULADOR")),
                Arguments.of("REGULADOR somente em scp", JwtsAssinados.claimsValidas()
                        .claim("scp", List.of("REGULADOR"))),
                Arguments.of("administrador do realm", JwtsAssinados.claimsValidas().claim("resource_access",
                        Map.of("realm-management", Map.of("roles", List.of("realm-admin", "manage-users")))))
        );
    }

    @Test
    void semTokenRecebe401SemAlcancarOCasoDeUso() throws Exception {
        MvcResult resultado = mockMvc.perform(MockMvcRequestBuilders.post(ROTA_AVALIACAO)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CORPO.getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("WWW-Authenticate", "Bearer"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertNull(resultado.getRequest().getSession(false));
        verifyNoInteractions(avaliarUseCase);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tokensRejeitados")
    void tokenRejeitadoPelaValidacaoRecebe401SemAlcancarOCasoDeUso(String nome, String token) throws Exception {
        MvcResult resultado = mockMvc.perform(avaliar(token, CORPO))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertEquals(INVALID_TOKEN, resultado.getResponse().getHeader("WWW-Authenticate"));
        verifyNoInteractions(avaliarUseCase);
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
                Arguments.of("subject trocado mantendo a assinatura",
                        JwtsAssinados.comPayloadSubstituidoMantendoAssinatura(
                                JwtsAssinados.rs256(CONFIAVEL, regulador()),
                                regulador().subject("sujeito-trocado"))),
                Arguments.of("chave não confiável com o mesmo kid",
                        JwtsAssinados.rs256ComKid(IMPOSTORA, CONFIAVEL.kid(), regulador())),
                Arguments.of("alg none", JwtsAssinados.semAssinaturaAlgNone(regulador())),
                Arguments.of("HS256 com a chave pública como segredo",
                        JwtsAssinados.hs256ComChavePublicaComoSegredo(CONFIAVEL, regulador())),
                Arguments.of("RS512 não permitido",
                        JwtsAssinados.comAlgoritmoRsa(JWSAlgorithm.RS512, CONFIAVEL, regulador())),
                Arguments.of("issuer incompatível", JwtsAssinados.rs256(CONFIAVEL,
                        regulador().issuer("https://emissor.teste.invalid/realms/outro"))),
                Arguments.of("issuer ausente", JwtsAssinados.rs256(CONFIAVEL, regulador().issuer(null))),
                Arguments.of("subject ausente", JwtsAssinados.rs256(CONFIAVEL, regulador().subject(null))),
                Arguments.of("subject em branco", JwtsAssinados.rs256(CONFIAVEL, regulador().subject("   "))),
                Arguments.of("audience incompatível", JwtsAssinados.rs256(CONFIAVEL, regulador().audience("outra-api"))),
                Arguments.of("azp incompatível", JwtsAssinados.rs256(CONFIAVEL, regulador().claim("azp", "outro"))),
                Arguments.of("ACR insuficiente", JwtsAssinados.rs256(CONFIAVEL, regulador().claim("acr", "1"))),
                Arguments.of("ACR ausente", JwtsAssinados.rs256(CONFIAVEL, regulador().claim("acr", null))),
                Arguments.of("tipo de token diferente de Bearer",
                        JwtsAssinados.rs256(CONFIAVEL, regulador().claim("typ", "ID"))),
                Arguments.of("cabeçalho JOSE com tipo inesperado", JwtsAssinados.rs256ComTipoJose(
                        CONFIAVEL, new JOSEObjectType("at+jwt-invalido"), regulador()))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("subjectsAssinadosIncompativeis")
    void tokenAssinadoValidoComSubjectIncompativelComAutoriaRecebe401Sanitizado(String nome, String subject)
            throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, regulador().subject(subject));

        MvcResult resultado = mockMvc.perform(avaliar(token, CORPO))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertEquals(INVALID_TOKEN, resultado.getResponse().getHeader("WWW-Authenticate"));
        assertNull(resultado.getRequest().getSession(false));
        verifyNoInteractions(avaliarUseCase);
    }

    static Stream<Arguments> subjectsAssinadosIncompativeis() {
        return Stream.of(
                Arguments.of("256 caracteres ASCII", SENTINELA + "s".repeat(256)),
                Arguments.of("256 pontos de código suplementares", "𝄞".repeat(256)),
                Arguments.of("NUL", SENTINELA + Character.toString(0))
        );
    }

    @Test
    void subjectAssinadoCom255PontosDeCodigoSuplementaresEhAceitoLiteralmente() throws Exception {
        String subject = "𝄞".repeat(255);

        mockMvc.perform(avaliar(JwtsAssinados.rs256(CONFIAVEL, regulador().subject(subject)), CORPO))
                .andExpect(status().isOk());

        assertEquals(subject, comandoRecebido().autor().subject());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("payloadsComAutoriaFalsificada")
    void reguladorNaoConsegueFalsificarAutoriaPeloPayload(String nome, String json) throws Exception {
        mockMvc.perform(avaliar(JwtsAssinados.rs256(CONFIAVEL, regulador()), json))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.codigo").value("CORPO_INVALIDO"));

        verifyNoInteractions(avaliarUseCase);
    }

    static Stream<Arguments> payloadsComAutoriaFalsificada() {
        return Stream.of(
                Arguments.of("issuer e subject", "{\"observacoes\":\"x\",\"issuer\":\"https://falso\","
                        + "\"subject\":\"" + SENTINELA + "\"}"),
                Arguments.of("autor", "{\"observacoes\":\"x\",\"autor\":{\"subject\":\"" + SENTINELA + "\"}}"),
                Arguments.of("papel", "{\"observacoes\":\"x\",\"papel\":\"REGULADOR\"}"),
                Arguments.of("status e avaliadaEm",
                        "{\"observacoes\":\"x\",\"status\":\"AVALIADA\",\"avaliadaEm\":\"2020-01-01T00:00:00Z\"}")
        );
    }

    @Test
    void cabecalhosDeIdentidadeFalsificadosNaoConcedemAcessoNemAlteramAutoria() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA_AVALIACAO)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(CORPO)
                        .header("X-Role", "REGULADOR")
                        .header("X-Authorities", "ROLE_REGULADOR")
                        .header("X-Forwarded-User", "regulador"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(avaliar(JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL")), CORPO)
                        .header("X-Role", "REGULADOR")
                        .header("X-Authorities", "ROLE_REGULADOR"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(avaliarUseCase);

        mockMvc.perform(avaliar(JwtsAssinados.rs256(CONFIAVEL, regulador()), CORPO)
                        .header("X-Forwarded-User", "impostor")
                        .header("X-User-Subject", SENTINELA))
                .andExpect(status().isOk());

        assertEquals("sujeito-sintetico", comandoRecebido().autor().subject());
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("requisicoesNaoAprovadas")
    void metodosECaminhosNaoAprovadosPermanecemBloqueadosMesmoParaRegulador(String metodo, String caminho)
            throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL", "REGULADOR"));

        mockMvc.perform(comBearer(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), caminho)
                        .contentType(MediaType.APPLICATION_JSON).content(CORPO), token))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Allow"))
                .andExpect(content().string(""));

        mockMvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), caminho)
                        .contentType(MediaType.APPLICATION_JSON).content(CORPO))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));

        verifyNoInteractions(avaliarUseCase, registrarUseCase, consultarUseCase, listarUseCase);
    }

    static Stream<Arguments> requisicoesNaoAprovadas() {
        return Stream.of(
                Arguments.of("GET", ROTA_AVALIACAO),
                Arguments.of("HEAD", ROTA_AVALIACAO),
                Arguments.of("OPTIONS", ROTA_AVALIACAO),
                Arguments.of("PUT", ROTA_AVALIACAO),
                Arguments.of("PATCH", ROTA_AVALIACAO),
                Arguments.of("DELETE", ROTA_AVALIACAO),
                Arguments.of("POST", ROTA_AVALIACAO + "/"),
                Arguments.of("POST", ROTA_AVALIACAO + "/extra"),
                Arguments.of("POST", ROTA_DETALHE + "/avaliacoes"),
                Arguments.of("POST", ROTA_DETALHE + "/AVALIACAO"),
                Arguments.of("POST", ROTA_DETALHE + "/" + ID + "/avaliacao"),
                Arguments.of("POST", ROTA + "/avaliacao"),
                Arguments.of("POST", "/API/V1/OCORRENCIAS/" + ID + "/avaliacao"),
                Arguments.of("POST", ROTA_DETALHE),
                Arguments.of("POST", "/api/v1/avaliacao")
        );
    }

    @Test
    void cadeiaPublicaNaoAlcancaAAvaliacaoEACadeiaProtegidaAAtende() {
        List<SecurityFilterChain> cadeias = filterChainProxy.getFilterChains();
        MockHttpServletRequest avaliacao = new MockHttpServletRequest("POST", ROTA_AVALIACAO);

        assertEquals(3, cadeias.size());
        assertFalse(cadeias.get(0).matches(avaliacao));
        assertFalse(cadeias.get(1).matches(avaliacao));
        assertTrue(cadeias.get(2).matches(avaliacao));
        assertTrue(cadeias.get(1).matches(new MockHttpServletRequest("POST", ROTA)));
    }

    @Test
    void consultasProfissionaisERegistroPublicoPermanecemCompativeis() throws Exception {
        String central = JwtsAssinados.rs256(CONFIAVEL, JwtsAssinados.claimsValidasComPapeis("CENTRAL"));
        String regulador = JwtsAssinados.rs256(CONFIAVEL, regulador());

        mockMvc.perform(comBearer(MockMvcRequestBuilders.get(ROTA), central)).andExpect(status().isOk());
        mockMvc.perform(comBearer(MockMvcRequestBuilders.get(ROTA_DETALHE), central)).andExpect(status().isOk());
        mockMvc.perform(comBearer(MockMvcRequestBuilders.get(ROTA), regulador)).andExpect(status().isOk());
        mockMvc.perform(comBearer(MockMvcRequestBuilders.get(ROTA_DETALHE), regulador)).andExpect(status().isOk());
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer token-invalido")
                        .content("{\"descricao\":\"Ocorrência sintética.\",\"telefoneContato\":\"+5500000000000\","
                                + "\"localizacao\":{\"enderecoInformado\":\"Local fictício\"}}"))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("WWW-Authenticate"));

        verifyNoInteractions(avaliarUseCase);
    }

    @Test
    void tokenForaDoHeaderAuthorizationNaoEAceitoNaAvaliacao() throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, regulador());

        mockMvc.perform(MockMvcRequestBuilders.post(ROTA_AVALIACAO).queryParam("access_token", token)
                        .contentType(MediaType.APPLICATION_JSON).content(CORPO))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA_AVALIACAO).header("Cookie", "access_token=" + token)
                        .contentType(MediaType.APPLICATION_JSON).content(CORPO))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA_AVALIACAO).header("Authorization", "Basic " + token)
                        .contentType(MediaType.APPLICATION_JSON).content(CORPO))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(avaliarUseCase);
    }

    @Test
    void corsNaoAutorizaOrigemExternaNaAvaliacao() throws Exception {
        String token = JwtsAssinados.rs256(CONFIAVEL, regulador());

        mockMvc.perform(avaliar(token, CORPO).header("Origin", "https://origem.teste.invalid"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        mockMvc.perform(MockMvcRequestBuilders.options(ROTA_AVALIACAO)
                        .header("Origin", "https://origem.teste.invalid")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "authorization,content-type"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        verifyNoInteractions(avaliarUseCase);
    }

    private AvaliarOcorrenciaCommand comandoRecebido() {
        ArgumentCaptor<AvaliarOcorrenciaCommand> captor = ArgumentCaptor.forClass(AvaliarOcorrenciaCommand.class);
        verify(avaliarUseCase, times(1)).avaliar(captor.capture());
        return captor.getValue();
    }

    private static JWTClaimsSet.Builder regulador() {
        return JwtsAssinados.claimsValidasComPapeis("REGULADOR");
    }

    private static MockHttpServletRequestBuilder avaliar(String token, String json) {
        return comBearer(MockMvcRequestBuilders.post(ROTA_AVALIACAO)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.getBytes(StandardCharsets.UTF_8)), token);
    }

    private static MockHttpServletRequestBuilder comBearer(MockHttpServletRequestBuilder requisicao, String token) {
        return requisicao.header("Authorization", "Bearer " + token);
    }
}
