package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.OcorrenciaNaoEncontradaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.AvaliarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ListarOcorrenciasUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.AvaliarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AvaliarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaJaAvaliadaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration.SegurancaHttpConfiguration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = OcorrenciaController.class)
@Import({OcorrenciaHttpExceptionHandler.class, OcorrenciaHttpConfiguration.class, SegurancaHttpConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class OcorrenciaAvaliacaoControllerTest {

    private static final UUID ID = UUID.fromString("9c634733-8067-4ad6-9ddc-a792a1b95b0f");
    private static final String ROTA = "/api/v1/ocorrencias/" + ID + "/avaliacao";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String INVALID_TOKEN = "Bearer error=\"invalid_token\"";
    private static final String TOKEN = "token-simulado";

    private static final String ISSUER = "https://emissor.teste.invalid/realms/sintetico";
    private static final String SUBJECT = "Sujeito-Sintetico-7731";
    private static final Instant AVALIADA_EM = Instant.parse("2026-11-12T18:30:00.123456Z");
    private static final String OBSERVACOES = "Avaliação manual registrada pelo profissional.";
    private static final String SENTINELA = "SENTINELA-AVALIACAO-5519";
    private static final String CLAVE_DE_SOL = "\uD834\uDD1E";

    private static final Set<String> PROPRIEDADES_PERMITIDAS_DO_PROBLEMA =
            Set.of("type", "title", "status", "detail", "instance", "campo", "codigo");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AvaliarOcorrenciaUseCase avaliarUseCase;

    @MockitoBean
    private RegistrarOcorrenciaUseCase registrarUseCase;

    @MockitoBean
    private ConsultarOcorrenciaUseCase consultarUseCase;

    @MockitoBean
    private ListarOcorrenciasUseCase listarUseCase;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void autenticarReguladorSimulado() {
        when(jwtDecoder.decode(TOKEN)).thenReturn(jwtRegulador(claims -> {
        }));
    }

    @Test
    void avaliaDevolvendo200ComSomenteIdStatusEInstanteDoResultado() throws Exception {
        when(avaliarUseCase.avaliar(any())).thenReturn(resultado());

        MvcResult resultado = mockMvc.perform(avaliar(corpo(OBSERVACOES)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Location"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andExpect(jsonPath("$.status").value("AVALIADA"))
                .andExpect(jsonPath("$.avaliadaEm").value("2026-11-12T18:30:00.123456Z"))
                .andReturn();

        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains(OBSERVACOES));
        assertFalse(corpo.contains(SUBJECT));
        assertFalse(corpo.contains(ISSUER));
        assertFalse(corpo.contains("REGULADOR"));
        assertNull(resultado.getRequest().getSession(false));
        assertEquals(List.of("no-store"), resultado.getResponse().getHeaders("Cache-Control"));
    }

    @Test
    void entregaAoCasoDeUsoUmUnicoComandoComIdObservacoesBrutasEAutoriaDoPrincipal() throws Exception {
        when(avaliarUseCase.avaliar(any())).thenReturn(resultado());
        String observacoesComBordas = "  \t" + OBSERVACOES + " \n";

        mockMvc.perform(avaliar(corpo(observacoesComBordas))).andExpect(status().isOk());

        AvaliarOcorrenciaCommand comando = comandoRecebido();
        assertEquals(new OcorrenciaId(ID), comando.id());
        assertEquals(observacoesComBordas, comando.observacoes());
        assertEquals(AutorAvaliacao.create(ISSUER, SUBJECT), comando.autor());
        verifyNoMoreInteractions(avaliarUseCase);
        verifyNoInteractions(registrarUseCase, consultarUseCase, listarUseCase);
    }

    @Test
    void preservaLiteralmenteIssuerESubjectDoPrincipal() throws Exception {
        String subjectLiteral = "  SuJeItO-jose\u0301-" + CLAVE_DE_SOL + " ";
        when(jwtDecoder.decode(TOKEN)).thenReturn(jwtRegulador(claims -> claims.put("sub", subjectLiteral)));
        when(avaliarUseCase.avaliar(any())).thenReturn(resultado());

        mockMvc.perform(avaliar(corpo(OBSERVACOES))).andExpect(status().isOk());

        AutorAvaliacao autor = comandoRecebido().autor();
        assertEquals(subjectLiteral, autor.subject());
        assertEquals(ISSUER, autor.issuer());
    }

    @Test
    void ignoraCabecalhosDeIdentidadeFalsificadosEUsaSomenteOPrincipal() throws Exception {
        when(avaliarUseCase.avaliar(any())).thenReturn(resultado());

        mockMvc.perform(avaliar(corpo(OBSERVACOES))
                        .header("X-Forwarded-User", "impostor")
                        .header("X-User-Subject", "sujeito-falsificado")
                        .header("X-Issuer", "https://falso.teste.invalid")
                        .header("X-Role", "REGULADOR"))
                .andExpect(status().isOk());

        assertEquals(AutorAvaliacao.create(ISSUER, SUBJECT), comandoRecebido().autor());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("payloadsComAutoriaOuEstadoFalsificados")
    void rejeitaPayloadComAutoriaOuEstadoFalsificadosComo400SemChamarOCasoDeUso(String nome, String json)
            throws Exception {
        MvcResult resultado = mockMvc.perform(avaliar(json))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("CORPO_INVALIDO"))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        assertFalse(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8).contains(SENTINELA));
        verifyNoInteractions(avaliarUseCase);
    }

    static Stream<Arguments> payloadsComAutoriaOuEstadoFalsificados() {
        String observacoes = "\"observacoes\":\"" + OBSERVACOES + "\"";
        return Stream.of(
                Arguments.of("issuer", "{" + observacoes + ",\"issuer\":\"" + SENTINELA + "\"}"),
                Arguments.of("subject", "{" + observacoes + ",\"subject\":\"" + SENTINELA + "\"}"),
                Arguments.of("autor", "{" + observacoes + ",\"autor\":{\"issuer\":\"x\",\"subject\":\""
                        + SENTINELA + "\"}}"),
                Arguments.of("papel", "{" + observacoes + ",\"papel\":\"REGULADOR\"}"),
                Arguments.of("status", "{" + observacoes + ",\"status\":\"AVALIADA\"}"),
                Arguments.of("avaliadaEm", "{" + observacoes + ",\"avaliadaEm\":\"2020-01-01T00:00:00Z\"}"),
                Arguments.of("id", "{" + observacoes + ",\"id\":\"" + UUID.randomUUID() + "\"}"),
                Arguments.of("propriedade desconhecida", "{" + observacoes + ",\"" + SENTINELA + "\":1}"),
                Arguments.of("somente autoria sem observações", "{\"subject\":\"" + SENTINELA + "\"}")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposInvalidos")
    void rejeitaCorpoAusenteMalformadoOuIncompativelComo400SemChamarOCasoDeUso(String nome, String json)
            throws Exception {
        MockHttpServletRequestBuilder requisicao = json == null
                ? MockMvcRequestBuilders.post(ROTA).contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + TOKEN)
                : avaliar(json);

        MvcResult resultado = mockMvc.perform(requisicao)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("CORPO_INVALIDO"))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        assertFalse(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8).contains(SENTINELA));
        verifyNoInteractions(avaliarUseCase);
    }

    static Stream<Arguments> corposInvalidos() {
        return Stream.of(
                Arguments.of("corpo ausente", null),
                Arguments.of("corpo vazio", ""),
                Arguments.of("JSON malformado", "{\"observacoes\":"),
                Arguments.of("JSON truncado com sentinela", "{\"observacoes\":\"" + SENTINELA),
                Arguments.of("literal null", "null"),
                Arguments.of("array no topo", "[{\"observacoes\":\"x\"}]"),
                Arguments.of("texto no topo", "\"" + SENTINELA + "\""),
                Arguments.of("observações inteiras", "{\"observacoes\":12345}"),
                Arguments.of("observações decimais", "{\"observacoes\":1.5}"),
                Arguments.of("observações booleanas", "{\"observacoes\":true}"),
                Arguments.of("observações como objeto", "{\"observacoes\":{\"texto\":\"" + SENTINELA + "\"}}"),
                Arguments.of("observações como array", "{\"observacoes\":[\"" + SENTINELA + "\"]}"),
                Arguments.of("NUL cru dentro da string", "{\"observacoes\":\"a" + Character.toString(0) + "b\"}")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("observacoesEstruturalmenteAusentes")
    void rejeitaObservacoesAusentesNulasOuEmBrancoComo422SemChamarOCasoDeUso(String nome, String json)
            throws Exception {
        MvcResult resultado = mockMvc.perform(avaliar(json))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.campo").value("observacoes"))
                .andExpect(jsonPath("$.codigo").value("OBRIGATORIO"))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        verifyNoInteractions(avaliarUseCase);
    }

    static Stream<Arguments> observacoesEstruturalmenteAusentes() {
        return Stream.of(
                Arguments.of("objeto vazio", "{}"),
                Arguments.of("observações nulas", "{\"observacoes\":null}"),
                Arguments.of("observações vazias", "{\"observacoes\":\"\"}"),
                Arguments.of("observações com espaços ASCII", "{\"observacoes\":\"   \"}"),
                Arguments.of("observações com tabulação e quebras", "{\"observacoes\":\" \\t\\n\\r \"}"),
                Arguments.of("observações com whitespace Unicode", "{\"observacoes\":\"\u2003\u3000\"}")
        );
    }

    @Test
    void entregaAoCasoDeUso4000PontosDeCodigoSuplementaresSemTruncarNemLimitarNaFronteiraHttp() throws Exception {
        when(avaliarUseCase.avaliar(any())).thenAnswer(invocacao -> aplicarDominio(invocacao.getArgument(0)));
        String limite = CLAVE_DE_SOL.repeat(AvaliacaoOcorrencia.TAMANHO_MAXIMO_OBSERVACOES);

        mockMvc.perform(avaliar(corpo(limite))).andExpect(status().isOk());

        String recebidas = comandoRecebido().observacoes();
        assertEquals(limite, recebidas);
        assertEquals(8000, recebidas.length());
        assertEquals(4000, recebidas.codePointCount(0, recebidas.length()));
    }

    @Test
    void aceita4000PontosDeCodigoComWhitespaceNasBordasPoisONormalizadorEhODominio() throws Exception {
        when(avaliarUseCase.avaliar(any())).thenAnswer(invocacao -> aplicarDominio(invocacao.getArgument(0)));
        String comBordas = "  " + CLAVE_DE_SOL.repeat(AvaliacaoOcorrencia.TAMANHO_MAXIMO_OBSERVACOES) + "\u2003\n";

        mockMvc.perform(avaliar(corpo(comBordas))).andExpect(status().isOk());

        assertEquals(comBordas, comandoRecebido().observacoes());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("observacoesRejeitadasPeloDominio")
    void traduzRejeicaoDoDominioDasObservacoesEm422ComCampoECodigo(String nome, String observacoesJson,
            String codigo) throws Exception {
        when(avaliarUseCase.avaliar(any())).thenAnswer(invocacao -> aplicarDominio(invocacao.getArgument(0)));

        MvcResult resultado = mockMvc.perform(avaliar("{\"observacoes\":" + observacoesJson + "}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.campo").value("observacoes"))
                .andExpect(jsonPath("$.codigo").value(codigo))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        verify(avaliarUseCase, times(1)).avaliar(any());
    }

    static Stream<Arguments> observacoesRejeitadasPeloDominio() {
        return Stream.of(
                Arguments.of("4001 pontos de código suplementares",
                        "\"" + CLAVE_DE_SOL.repeat(AvaliacaoOcorrencia.TAMANHO_MAXIMO_OBSERVACOES + 1) + "\"",
                        "TAMANHO_EXCEDIDO"),
                Arguments.of("4001 caracteres ASCII", "\"" + "a".repeat(4001) + "\"", "TAMANHO_EXCEDIDO"),
                Arguments.of("NUL por escape JSON", "\"a\\u0000b\"", "FORMATO_INVALIDO"),
                Arguments.of("high surrogate isolado por escape JSON", "\"a\\ud834b\"", "FORMATO_INVALIDO"),
                Arguments.of("low surrogate isolado por escape JSON", "\"a\\udd1eb\"", "FORMATO_INVALIDO")
        );
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "nao-e-um-uuid",
            "9c634733806740d69ddca792a1b95b0f",
            "urn:uuid:9c634733-8067-4ad6-9ddc-a792a1b95b0f",
            "9c634733-8067-4ad6-9ddc-a792a1b95b0",
            "9c634733-8067-4ad6-9ddc-a792a1b95b0fa",
            "9c634733-8067-4ad6-9ddc-a792a1b95b0g",
            "1-1-1-1-1"
    })
    void rejeitaIdentificadorForaDoUuidCanonicoComo400SemChamarOCasoDeUso(String id) throws Exception {
        MvcResult resultado = mockMvc.perform(avaliar("/api/v1/ocorrencias/" + id + "/avaliacao", corpo(OBSERVACOES)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.campo").value("id"))
                .andExpect(jsonPath("$.codigo").value("PARAMETRO_INVALIDO"))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        verifyNoInteractions(avaliarUseCase);
    }

    @Test
    void ocorrenciaInexistenteDevolve404Sanitizado() throws Exception {
        when(avaliarUseCase.avaliar(any())).thenThrow(new OcorrenciaNaoEncontradaException(new OcorrenciaId(ID)));

        MvcResult resultado = mockMvc.perform(avaliar(corpo(OBSERVACOES)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("OCORRENCIA_NAO_ENCONTRADA"))
                .andExpect(jsonPath("$.instance").value(ROTA))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        assertFalse(corpoSemInstance(resultado).contains(ID.toString()));
    }

    @Test
    void ocorrenciaJaAvaliadaDevolve409ComCodigoEspecificoSemVazarDados() throws Exception {
        when(avaliarUseCase.avaliar(any())).thenThrow(new OcorrenciaJaAvaliadaException(new OcorrenciaId(ID)));

        MvcResult resultado = mockMvc.perform(avaliar(corpo(OBSERVACOES)))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.codigo").value("OCORRENCIA_JA_AVALIADA"))
                .andExpect(jsonPath("$.campo").doesNotExist())
                .andExpect(jsonPath("$.instance").value(ROTA))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        String corpo = corpoSemInstance(resultado);
        assertFalse(corpo.contains(ID.toString()));
        assertFalse(corpo.contains(OBSERVACOES));
        assertFalse(corpo.contains(SUBJECT));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("falhasTecnicas")
    void falhaTecnicaOuTransacionalDevolve500GenericoSemSerClassificadaComoConflito(String nome, RuntimeException falha,
            CapturedOutput saida) throws Exception {
        when(avaliarUseCase.avaliar(any())).thenThrow(falha);

        MvcResult resultado = mockMvc.perform(avaliar(corpo(SENTINELA + " " + OBSERVACOES)))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("ERRO_INTERNO"))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains(SENTINELA));
        assertFalse(corpo.contains("Exception"));
        assertFalse(saida.getAll().contains(SENTINELA), saida::getAll);
        assertFalse(saida.getAll().contains(SUBJECT), saida::getAll);
        verify(avaliarUseCase, times(1)).avaliar(any());
    }

    static Stream<Arguments> falhasTecnicas() {
        return Stream.of(
                Arguments.of("estado inesperado", new IllegalStateException("estado " + SENTINELA)),
                Arguments.of("violação de integridade", new DataIntegrityViolationException(
                        "violação " + SENTINELA, new SQLException("duplicate " + SENTINELA, "23505"))),
                Arguments.of("falha de commit", new TransactionSystemException("commit " + SENTINELA)),
                Arguments.of("transação indisponível", new CannotCreateTransactionException("conexão " + SENTINELA)),
                Arguments.of("argumento ilegal", new IllegalArgumentException("argumento " + SENTINELA))
        );
    }

    @Test
    void invalidacaoDeAutoriaPeloDominioDentroDoCasoDeUsoNaoEhTratadaComo401() throws Exception {
        when(avaliarUseCase.avaliar(any())).thenThrow(new OcorrenciaInvalidaException("observacoes", "OBRIGATORIO"));

        mockMvc.perform(avaliar(corpo(OBSERVACOES)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(header().doesNotExist("WWW-Authenticate"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("identidadesIncompativeis")
    void identidadeIncompativelComAutoriaDevolve401SanitizadoSemChamarOCasoDeUso(String nome,
            Consumer<Map<String, Object>> ajuste, CapturedOutput saida) throws Exception {
        when(jwtDecoder.decode(TOKEN)).thenReturn(jwtRegulador(ajuste));

        MvcResult resultado = mockMvc.perform(avaliar(corpo(OBSERVACOES)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Set-Cookie"))
                .andExpect(content().string(""))
                .andReturn();

        assertEquals(INVALID_TOKEN, resultado.getResponse().getHeader("WWW-Authenticate"));
        assertNull(resultado.getRequest().getSession(false));
        assertFalse(saida.getAll().contains(SENTINELA), saida::getAll);
        assertFalse(saida.getAll().contains(OBSERVACOES), saida::getAll);
        verifyNoInteractions(avaliarUseCase, registrarUseCase, consultarUseCase, listarUseCase);
    }

    static Stream<Arguments> identidadesIncompativeis() {
        return Stream.of(
                Arguments.of("subject com 256 pontos de código",
                        ajuste(claims -> claims.put("sub", SENTINELA + "x".repeat(256)))),
                Arguments.of("subject com 256 pontos de código suplementares",
                        ajuste(claims -> claims.put("sub", CLAVE_DE_SOL.repeat(256)))),
                Arguments.of("subject com NUL", ajuste(claims -> claims.put("sub", SENTINELA + Character.toString(0)))),
                Arguments.of("subject com surrogate isolado", ajuste(claims -> claims.put("sub", SENTINELA + "\uD834"))),
                Arguments.of("subject ausente", ajuste(claims -> claims.remove("sub"))),
                Arguments.of("subject não textual", ajuste(claims -> claims.put("sub", 42))),
                Arguments.of("issuer ausente", ajuste(claims -> claims.remove("iss"))),
                Arguments.of("issuer em branco", ajuste(claims -> claims.put("iss", " ")))
        );
    }

    @Test
    void identidadeIncompativelPrevaleceSobreIdentificadorInvalido() throws Exception {
        when(jwtDecoder.decode(TOKEN)).thenReturn(jwtRegulador(claims -> claims.put("sub", "x".repeat(256))));

        mockMvc.perform(avaliar("/api/v1/ocorrencias/nao-e-um-uuid/avaliacao", corpo(OBSERVACOES)))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));

        verifyNoInteractions(avaliarUseCase);
    }

    @Test
    void rejeitaMidiaIncompativelComo415SemChamarOCasoDeUso() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.TEXT_PLAIN)
                        .content(corpo(OBSERVACOES)))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string("Cache-Control", "no-store"));

        mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                        .header("Authorization", "Bearer " + TOKEN)
                        .content(corpo(OBSERVACOES)))
                .andExpect(status().isUnsupportedMediaType());

        verifyNoInteractions(avaliarUseCase);
    }

    @Test
    void rejeitaAcceptIncompativelComo406SemChamarOCasoDeUso() throws Exception {
        mockMvc.perform(avaliar(corpo(OBSERVACOES)).accept(MediaType.TEXT_PLAIN))
                .andExpect(status().isNotAcceptable());

        verifyNoInteractions(avaliarUseCase);
    }

    @Test
    void aceitaJsonComCharsetUtf8PreservandoAcentos() throws Exception {
        when(avaliarUseCase.avaliar(any())).thenReturn(resultado());

        mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType("application/json;charset=UTF-8")
                        .accept(MediaType.APPLICATION_JSON)
                        .content(corpo("Ação, observação e ênfase.").getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isOk());

        assertEquals("Ação, observação e ênfase.", comandoRecebido().observacoes());
    }

    @Test
    void naoRegistraEmLogObservacoesTokensOuClaims(CapturedOutput saida) throws Exception {
        when(avaliarUseCase.avaliar(any())).thenThrow(new IllegalStateException("falha " + SENTINELA));

        mockMvc.perform(avaliar(corpo(SENTINELA))).andExpect(status().isInternalServerError());
        mockMvc.perform(avaliar("{\"observacoes\":\"" + SENTINELA + "\",\"subject\":\"" + SENTINELA + "\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(avaliar("{\"observacoes\":\"   \"}")).andExpect(status().isUnprocessableContent());

        assertFalse(saida.getAll().contains(SENTINELA), saida::getAll);
        assertFalse(saida.getAll().contains(TOKEN), saida::getAll);
        assertFalse(saida.getAll().contains(SUBJECT), saida::getAll);
    }

    private static Consumer<Map<String, Object>> ajuste(Consumer<Map<String, Object>> ajuste) {
        return ajuste;
    }

    private static Object aplicarDominio(AvaliarOcorrenciaCommand comando) {
        AvaliacaoOcorrencia.create(comando.observacoes(), comando.autor(), AVALIADA_EM);
        return resultado();
    }

    private static String corpoSemInstance(MvcResult resultado) throws Exception {
        Map<String, Object> propriedades = new HashMap<>(JsonPath.read(
                resultado.getResponse().getContentAsString(StandardCharsets.UTF_8), "$"));
        propriedades.remove("instance");
        return propriedades.toString();
    }

    private void assertSomentePropriedadesDoProblema(MvcResult resultado) throws Exception {
        Map<String, Object> propriedades = JsonPath.read(
                resultado.getResponse().getContentAsString(StandardCharsets.UTF_8), "$");
        assertTrue(propriedades.keySet().containsAll(Set.of("title", "status", "detail", "codigo")),
                propriedades.keySet().toString());
        assertTrue(PROPRIEDADES_PERMITIDAS_DO_PROBLEMA.containsAll(propriedades.keySet()),
                propriedades.keySet().toString());
    }

    private AvaliarOcorrenciaCommand comandoRecebido() {
        ArgumentCaptor<AvaliarOcorrenciaCommand> captor = ArgumentCaptor.forClass(AvaliarOcorrenciaCommand.class);
        verify(avaliarUseCase, times(1)).avaliar(captor.capture());
        return captor.getValue();
    }

    private static AvaliarOcorrenciaResult resultado() {
        return new AvaliarOcorrenciaResult(new OcorrenciaId(ID), StatusOcorrencia.AVALIADA, AVALIADA_EM);
    }

    private static Jwt jwtRegulador(Consumer<Map<String, Object>> ajuste) {
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .claim("iss", ISSUER)
                .claim("sub", SUBJECT)
                .claim("resource_access", Map.of("pre-hospitalar-api", Map.of("roles", List.of("REGULADOR"))))
                .issuedAt(Instant.parse("2026-11-12T18:00:00Z"))
                .expiresAt(Instant.parse("2026-11-12T18:05:00Z"))
                .claims(ajuste)
                .build();
    }

    private static MockHttpServletRequestBuilder avaliar(String json) {
        return avaliar(ROTA, json);
    }

    private static MockHttpServletRequestBuilder avaliar(String caminho, String json) {
        return MockMvcRequestBuilders.post(caminho)
                .header("Authorization", "Bearer " + TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.getBytes(StandardCharsets.UTF_8));
    }

    private static String corpo(String observacoes) {
        return "{\"observacoes\":\"" + observacoes.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\t", "\\t").replace("\r", "\\r") + "\"}";
    }
}
