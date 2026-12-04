package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.OcorrenciaNaoEncontradaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.AvaliarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ListarOcorrenciasUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaResumoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemCoordenadas;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemEndereco;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.DadosPersistidosInconsistentesException;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration.SegurancaHttpConfiguration;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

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
@ExtendWith(OutputCaptureExtension.class)
class OcorrenciaConsultaControllerTest {

    private static final String ROTA = "/api/v1/ocorrencias";
    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String TOKEN = "token-sintetico";

    private static final UUID ID = UUID.fromString("9c634733-8067-4ad6-9ddc-a792a1b95b0f");
    private static final UUID OUTRO_ID = UUID.fromString("0f4d9a52-52b7-4a58-8d3e-0d2a9e4c8a11");
    private static final Instant REGISTRADA_EM = Instant.parse("2026-10-20T15:00:00.123456Z");
    private static final Instant ANTERIOR = Instant.parse("2026-10-20T14:00:00Z");

    private static final String DESCRICAO = "Descrição sintética: queda de bicicleta.";
    private static final String TELEFONE = "+5500000000000";
    private static final String ENDERECO = "Rua Fictícia, 100";
    private static final String SENTINELA = "SENTINELA-SINTETICA-5521";
    private static final String CABECALHO_AVALIACAO = "X-Incluir-Avaliacao";
    private static final String OBSERVACOES = "Observações sintéticas\n<script>alert(1)</script> 𝄞";
    private static final Instant AVALIADA_EM = Instant.parse("2026-10-20T16:30:00.654321Z");

    private static final Set<String> PROPRIEDADES_PERMITIDAS_DO_PROBLEMA =
            Set.of("type", "title", "status", "detail", "instance", "campo", "codigo");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RegistrarOcorrenciaUseCase registrarUseCase;

    @MockitoBean
    private AvaliarOcorrenciaUseCase avaliarUseCase;

    @MockitoBean
    private ConsultarOcorrenciaUseCase consultarUseCase;

    @MockitoBean
    private ListarOcorrenciasUseCase listarUseCase;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void autenticarComoCentral() {
        when(jwtDecoder.decode(TOKEN)).thenReturn(jwtComPapel("CENTRAL"));
    }

    @Test
    void listaComPaginacaoPadraoDeVinteItensNaPaginaZero() throws Exception {
        when(listarUseCase.listar(any())).thenReturn(pagina(List.of(resumo(ID, REGISTRADA_EM)), 0, 20, 1));

        mockMvc.perform(get(ROTA))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(header().string("Cache-Control", "no-store"));

        verify(listarUseCase, times(1)).listar(new PaginacaoOcorrencias(0, 20));
        verifyNoInteractions(consultarUseCase, registrarUseCase);
    }

    @ParameterizedTest(name = "page={0} size={1}")
    @MethodSource("paginacoesValidas")
    void repassaPaginacaoValidaAoCasoDeUsoSemAjustes(int page, int size) throws Exception {
        when(listarUseCase.listar(any())).thenReturn(pagina(List.of(), page, size, 0));

        mockMvc.perform(get(ROTA + "?page=" + page + "&size=" + size))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(page))
                .andExpect(jsonPath("$.size").value(size));

        verify(listarUseCase, times(1)).listar(new PaginacaoOcorrencias(page, size));
    }

    static Stream<Arguments> paginacoesValidas() {
        return Stream.of(
                Arguments.of(0, 1),
                Arguments.of(0, 50),
                Arguments.of(3, 20),
                Arguments.of(1_073_741_823, 2)
        );
    }

    @Test
    void listagemExpoeSomenteIdStatusEInstanteEOsMetadadosDePaginacao() throws Exception {
        when(listarUseCase.listar(any())).thenReturn(pagina(
                List.of(resumo(ID, REGISTRADA_EM), resumo(OUTRO_ID, ANTERIOR)), 1, 2, 7));

        MvcResult resultado = mockMvc.perform(get(ROTA + "?page=1&size=2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElementos").value(7))
                .andExpect(jsonPath("$.totalPaginas").value(4))
                .andExpect(jsonPath("$.itens.length()").value(2))
                .andExpect(jsonPath("$.itens[0].length()").value(3))
                .andExpect(jsonPath("$.itens[0].id").value(ID.toString()))
                .andExpect(jsonPath("$.itens[0].status").value("RECEBIDA"))
                .andExpect(jsonPath("$.itens[0].registradaEm").value("2026-10-20T15:00:00.123456Z"))
                .andExpect(jsonPath("$.itens[1].id").value(OUTRO_ID.toString()))
                .andReturn();

        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains("descricao"));
        assertFalse(corpo.contains("telefone"));
        assertFalse(corpo.contains("localizacao"));
        assertFalse(corpo.contains("latitude"));
        assertFalse(corpo.contains("longitude"));
    }

    @Test
    void preservaAOrdemDeItensEntreguePeloCasoDeUso() throws Exception {
        when(listarUseCase.listar(any())).thenReturn(pagina(
                List.of(resumo(OUTRO_ID, ANTERIOR), resumo(ID, REGISTRADA_EM)), 0, 20, 2));

        mockMvc.perform(get(ROTA))
                .andExpect(jsonPath("$.itens[0].id").value(OUTRO_ID.toString()))
                .andExpect(jsonPath("$.itens[1].id").value(ID.toString()));
    }

    @Test
    void listaVaziaDevolve200ComItensVaziosETotaisZerados() throws Exception {
        when(listarUseCase.listar(any())).thenReturn(pagina(List.of(), 0, 20, 0));

        mockMvc.perform(get(ROTA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itens").isArray())
                .andExpect(jsonPath("$.itens.length()").value(0))
                .andExpect(jsonPath("$.totalElementos").value(0))
                .andExpect(jsonPath("$.totalPaginas").value(0));
    }

    @Test
    void paginaAlemDoTotalDevolve200ComItensVaziosEMetadadosReais() throws Exception {
        when(listarUseCase.listar(any())).thenReturn(pagina(List.of(), 500, 50, 7));

        mockMvc.perform(get(ROTA + "?page=500&size=50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itens.length()").value(0))
                .andExpect(jsonPath("$.page").value(500))
                .andExpect(jsonPath("$.size").value(50))
                .andExpect(jsonPath("$.totalElementos").value(7))
                .andExpect(jsonPath("$.totalPaginas").value(1));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"sort=id,asc", "sort=registradaEm,asc", "order=asc", "direction=ASC", "ordenacao=id"})
    void ignoraParametrosDeOrdenacaoMantendoAOrdenacaoFixaDoCasoDeUso(String parametro) throws Exception {
        when(listarUseCase.listar(any())).thenReturn(pagina(List.of(), 0, 20, 0));

        mockMvc.perform(get(ROTA + "?" + parametro)).andExpect(status().isOk());

        verify(listarUseCase, times(1)).listar(new PaginacaoOcorrencias(0, 20));
    }

    @ParameterizedTest(name = "{0} -> {1}/{2}")
    @MethodSource("paginacoesInvalidas")
    void paginacaoForaDasRegrasDevolve400ComCampoECodigoSemChamarOCasoDeUso(
            String consulta, String campo, String codigo) throws Exception {
        MvcResult resultado = mockMvc.perform(get(ROTA + "?" + consulta))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.campo").value(campo))
                .andExpect(jsonPath("$.codigo").value(codigo))
                .andReturn();

        assertProblemaSanitizado(resultado);
        verifyNoInteractions(listarUseCase, consultarUseCase);
    }

    static Stream<Arguments> paginacoesInvalidas() {
        return Stream.of(
                Arguments.of("size=0", "size", "SIZE_FORA_DO_INTERVALO"),
                Arguments.of("size=51", "size", "SIZE_FORA_DO_INTERVALO"),
                Arguments.of("size=-1", "size", "SIZE_FORA_DO_INTERVALO"),
                Arguments.of("size=2147483647", "size", "SIZE_FORA_DO_INTERVALO"),
                Arguments.of("page=-1", "page", "PAGE_NEGATIVA"),
                Arguments.of("page=-1&size=0", "page", "PAGE_NEGATIVA"),
                Arguments.of("page=1073741824&size=2", "page", "OFFSET_NAO_SUPORTADO"),
                Arguments.of("page=2147483647&size=50", "page", "OFFSET_NAO_SUPORTADO")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("parametrosIncompativeis")
    void parametrosComTipoIncompativelDevolve400SanitizadoSemChamarOCasoDeUso(String consulta, String campo)
            throws Exception {
        MvcResult resultado = mockMvc.perform(get(ROTA + "?" + consulta))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.campo").value(campo))
                .andExpect(jsonPath("$.codigo").value("PARAMETRO_INVALIDO"))
                .andReturn();

        assertProblemaSanitizado(resultado);
        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains(SENTINELA));
        assertFalse(corpo.contains("NumberFormatException"));
        assertFalse(corpo.contains("MethodArgumentTypeMismatchException"));
        verifyNoInteractions(listarUseCase, consultarUseCase);
    }

    static Stream<Arguments> parametrosIncompativeis() {
        return Stream.of(
                Arguments.of("page=" + SENTINELA, "page"),
                Arguments.of("size=" + SENTINELA, "size"),
                Arguments.of("page=1.5", "page"),
                Arguments.of("size=1.5", "size"),
                Arguments.of("page=99999999999", "page"),
                Arguments.of("size=99999999999", "size"),
                Arguments.of("page=%20", "page")
        );
    }

    @Test
    void parametroRepetidoUsaOPrimeiroValorSemAmpliarOLimiteDePaginacao() throws Exception {
        when(listarUseCase.listar(any())).thenReturn(pagina(List.of(), 1, 20, 0));

        mockMvc.perform(get(ROTA + "?page=1&page=2&size=10&size=50")).andExpect(status().isOk());

        verify(listarUseCase, times(1)).listar(new PaginacaoOcorrencias(1, 10));
    }

    @Test
    void parametrosVaziosUsamOsValoresPadrao() throws Exception {
        when(listarUseCase.listar(any())).thenReturn(pagina(List.of(), 0, 20, 0));

        mockMvc.perform(get(ROTA + "?page=&size=")).andExpect(status().isOk());

        verify(listarUseCase, times(1)).listar(new PaginacaoOcorrencias(0, 20));
    }

    @Test
    void falhaTecnicaNaListagemDevolve500SemDetalhesInternos(CapturedOutput saida) throws Exception {
        when(listarUseCase.listar(any()))
                .thenThrow(new DataAccessResourceFailureException("falha de infraestrutura " + SENTINELA));

        MvcResult resultado = mockMvc.perform(get(ROTA))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("ERRO_INTERNO"))
                .andReturn();

        assertProblemaSanitizado(resultado);
        assertFalse(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8).contains(SENTINELA));
        assertFalse(saida.getAll().contains(SENTINELA));
    }

    @Test
    void violacaoDeInvarianteDaPaginaDevolve500EnaoErroDoCliente() throws Exception {
        when(listarUseCase.listar(any())).thenThrow(new IllegalArgumentException("invariante " + SENTINELA));

        MvcResult resultado = mockMvc.perform(get(ROTA))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.codigo").value("ERRO_INTERNO"))
                .andReturn();

        assertFalse(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8).contains(SENTINELA));
    }

    @Test
    void detalheExistenteDevolveExatamenteOsSeisCamposAprovados() throws Exception {
        when(consultarUseCase.consultar(any())).thenReturn(detalhe(
                Localizacao.create(-23.55052, -46.633308, ENDERECO)));

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andExpect(jsonPath("$.status").value("RECEBIDA"))
                .andExpect(jsonPath("$.registradaEm").value("2026-10-20T15:00:00.123456Z"))
                .andExpect(jsonPath("$.descricao").value(DESCRICAO))
                .andExpect(jsonPath("$.telefoneContato").value(TELEFONE))
                .andExpect(jsonPath("$.localizacao.length()").value(3))
                .andExpect(jsonPath("$.localizacao.latitude").value(-23.55052))
                .andExpect(jsonPath("$.localizacao.longitude").value(-46.633308))
                .andExpect(jsonPath("$.localizacao.enderecoInformado").value(ENDERECO))
                .andReturn();

        verify(consultarUseCase, times(1)).consultar(new OcorrenciaId(ID));
        verifyNoInteractions(listarUseCase, registrarUseCase);
        assertEquals(List.of("no-store"), resultado.getResponse().getHeaders("Cache-Control"));
    }

    @Test
    void aceitaIdentificadorCanonicoEmMaiusculasEntregandoOMesmoUuidAoCasoDeUso() throws Exception {
        when(consultarUseCase.consultar(any())).thenReturn(detalhe(Localizacao.create(null, null, ENDERECO)));

        mockMvc.perform(get(ROTA + "/" + ID.toString().toUpperCase())).andExpect(status().isOk());

        verify(consultarUseCase, times(1)).consultar(new OcorrenciaId(ID));
    }

    @Test
    void detalheComSomenteEnderecoMantemCoordenadasComoNulasEExplicitas() throws Exception {
        when(consultarUseCase.consultar(any())).thenReturn(detalhe(Localizacao.create(null, null, ENDERECO)));

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID)).andExpect(status().isOk()).andReturn();

        Map<String, Object> localizacao = JsonPath.read(corpo(resultado), "$.localizacao");
        assertEquals(3, localizacao.size());
        assertTrue(localizacao.containsKey("latitude"));
        assertTrue(localizacao.containsKey("longitude"));
        assertNull(localizacao.get("latitude"));
        assertNull(localizacao.get("longitude"));
        assertEquals(ENDERECO, localizacao.get("enderecoInformado"));
    }

    @Test
    void detalheComSomenteCoordenadasMantemEnderecoComoNuloEExplicito() throws Exception {
        when(consultarUseCase.consultar(any())).thenReturn(detalhe(Localizacao.create(-10.5, 20.25, null)));

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID)).andExpect(status().isOk()).andReturn();

        Map<String, Object> localizacao = JsonPath.read(corpo(resultado), "$.localizacao");
        assertEquals(3, localizacao.size());
        assertTrue(localizacao.containsKey("enderecoInformado"));
        assertNull(localizacao.get("enderecoInformado"));
        assertEquals(-10.5, localizacao.get("latitude"));
        assertEquals(20.25, localizacao.get("longitude"));
    }

    @Test
    void detalheComMetadadosDeLocalizacaoNaoExpoeCamposNovosNoContratoV1() throws Exception {
        when(consultarUseCase.consultar(any())).thenReturn(detalhe(Localizacao.create(-23.5, -46.6, ENDERECO, 12.5,
                OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.SUGESTAO_CORRIGIDA, false, true)));

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID)).andExpect(status().isOk()).andReturn();

        String json = corpo(resultado);
        Map<String, Object> raiz = JsonPath.read(json, "$");
        Map<String, Object> localizacao = JsonPath.read(json, "$.localizacao");
        assertEquals(java.util.Set.of("id", "status", "registradaEm", "descricao", "telefoneContato", "localizacao"),
                raiz.keySet());
        assertEquals(java.util.Set.of("latitude", "longitude", "enderecoInformado"), localizacao.keySet());
        assertEquals(-23.5, localizacao.get("latitude"));
        assertEquals(-46.6, localizacao.get("longitude"));
        assertEquals(ENDERECO, localizacao.get("enderecoInformado"));
        assertFalse(json.contains("precisao"));
        assertFalse(json.contains("origem"));
        assertFalse(json.contains("Confirmado"));
        assertFalse(json.contains("dispositivo"));
    }

    @Test
    void detalhePreservaCoordenadasZeroComoValoresReaisENaoComoAusencia() throws Exception {
        when(consultarUseCase.consultar(any())).thenReturn(detalhe(Localizacao.create(0.0, 0.0, null)));

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID)).andExpect(status().isOk()).andReturn();

        Map<String, Object> localizacao = JsonPath.read(corpo(resultado), "$.localizacao");
        assertEquals(0.0, localizacao.get("latitude"));
        assertEquals(0.0, localizacao.get("longitude"));
        assertNull(localizacao.get("enderecoInformado"));
    }

    @Test
    void detalheInexistenteDevolve404SemEcoDoIdentificadorNemDeDados(CapturedOutput saida) throws Exception {
        when(consultarUseCase.consultar(any())).thenThrow(new OcorrenciaNaoEncontradaException(new OcorrenciaId(ID)));

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.codigo").value("OCORRENCIA_NAO_ENCONTRADA"))
                .andReturn();

        assertProblemaSanitizado(resultado);
        assertFalse(corpoSemInstance(resultado).contains(ID.toString()));
        assertFalse(saida.getAll().contains(DESCRICAO));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"abc", "123", "não-é-uuid", "9c634733-8067-4ad6-9ddc-a792a1b95b0fx",
            "9c634733-8067-4ad6-9ddc-a792a1b95b0", "9c634733_8067_4ad6_9ddc_a792a1b95b0f", "SENTINELA-SINTETICA-5521"})
    void identificadorMalformadoDevolve400SanitizadoSemChamarOCasoDeUso(String identificador) throws Exception {
        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + identificador))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.campo").value("id"))
                .andExpect(jsonPath("$.codigo").value("PARAMETRO_INVALIDO"))
                .andReturn();

        assertProblemaSanitizado(resultado);
        assertFalse(corpoSemInstance(resultado).contains(identificador));
        verifyNoInteractions(consultarUseCase, listarUseCase);
    }

    @Test
    void dadosPersistidosInconsistentesDevolvem500SemRevelarOIdentificadorNemOErro(CapturedOutput saida)
            throws Exception {
        when(consultarUseCase.consultar(any())).thenThrow(new DadosPersistidosInconsistentesException(
                ID, new IllegalStateException("causa interna " + SENTINELA)));

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("ERRO_INTERNO"))
                .andReturn();

        assertProblemaSanitizado(resultado);
        assertFalse(corpoSemInstance(resultado).contains(ID.toString()));
        assertFalse(corpo(resultado).contains(SENTINELA));
        assertFalse(saida.getAll().contains(SENTINELA));
    }

    @Test
    void falhaTecnicaNoDetalheDevolve500EnaoViraNaoEncontrada() throws Exception {
        when(consultarUseCase.consultar(any()))
                .thenThrow(new DataAccessResourceFailureException("falha " + SENTINELA));

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.codigo").value("ERRO_INTERNO"))
                .andReturn();

        assertFalse(corpo(resultado).contains(SENTINELA));
    }

    @Test
    void detalheAvaliadaSemCabecalhoPreservaExatamenteOsSeisCamposAprovados() throws Exception {
        when(consultarUseCase.consultar(any())).thenReturn(detalheAvaliado());

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.status").value("AVALIADA"))
                .andReturn();

        assertFalse(corpo(resultado).contains("avaliacao"));
        assertFalse(corpo(resultado).contains("Observações sintéticas"));
    }

    @ParameterizedTest(name = "papel={0}")
    @ValueSource(strings = {"CENTRAL", "REGULADOR"})
    void detalheAvaliadaComCabecalhoIncluiSomenteObservacoesEInstante(String papel) throws Exception {
        when(jwtDecoder.decode(TOKEN)).thenReturn(jwtComPapel(papel));
        when(consultarUseCase.consultar(any())).thenReturn(detalheAvaliado());

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID).header(CABECALHO_AVALIACAO, "true"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.length()").value(7))
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andExpect(jsonPath("$.status").value("AVALIADA"))
                .andExpect(jsonPath("$.registradaEm").value("2026-10-20T15:00:00.123456Z"))
                .andExpect(jsonPath("$.descricao").value(DESCRICAO))
                .andExpect(jsonPath("$.telefoneContato").value(TELEFONE))
                .andExpect(jsonPath("$.localizacao.length()").value(3))
                .andExpect(jsonPath("$.avaliacao.length()").value(2))
                .andExpect(jsonPath("$.avaliacao.observacoes").value(OBSERVACOES))
                .andExpect(jsonPath("$.avaliacao.avaliadaEm").value("2026-10-20T16:30:00.654321Z"))
                .andReturn();

        assertFalse(corpo(resultado).contains("sujeito-sintetico"));
        assertFalse(corpo(resultado).contains("issuer"));
        assertFalse(corpo(resultado).contains("subject"));
        verify(consultarUseCase, times(1)).consultar(new OcorrenciaId(ID));
    }

    @ParameterizedTest(name = "valor=[{0}]")
    @ValueSource(strings = {"TRUE", "True", "false", "1", "", "yes", "true,true", "true, true", "true;q=1"})
    void cabecalhoComValorInvalidoPreservaARepresentacaoPadrao(String valor) throws Exception {
        when(consultarUseCase.consultar(any())).thenReturn(detalheAvaliado());

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID).header(CABECALHO_AVALIACAO, valor))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.length()").value(6))
                .andReturn();

        assertFalse(corpo(resultado).contains("avaliacao"));
    }

    @Test
    void cabecalhoRepetidoPreservaARepresentacaoPadrao() throws Exception {
        when(consultarUseCase.consultar(any())).thenReturn(detalheAvaliado());

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID).header(CABECALHO_AVALIACAO, "true", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andReturn();

        assertFalse(corpo(resultado).contains("avaliacao"));
    }

    @Test
    void detalheRecebidaComCabecalhoNaoApresentaAvaliacao() throws Exception {
        when(consultarUseCase.consultar(any())).thenReturn(detalhe(Localizacao.create(null, null, ENDERECO)));

        MvcResult resultado = mockMvc.perform(get(ROTA + "/" + ID).header(CABECALHO_AVALIACAO, "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$.status").value("RECEBIDA"))
                .andReturn();

        assertFalse(corpo(resultado).contains("avaliacao"));
    }

    @Test
    void consultaEstendidaSemAutenticacaoContinuaProtegida() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get(ROTA + "/" + ID)
                        .header(CABECALHO_AVALIACAO, "true")
                        .accept("application/json"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(consultarUseCase);
    }

    @Test
    void cabecalhoNaoAlteraAListagem() throws Exception {
        when(listarUseCase.listar(any())).thenReturn(pagina(List.of(resumo(ID, REGISTRADA_EM)), 0, 20, 1));

        mockMvc.perform(get(ROTA).header(CABECALHO_AVALIACAO, "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$.itens[0].length()").value(3));
    }

    @Test
    void naoUsaNemExpoeOCasoDeUsoDeRegistroNasConsultas() throws Exception {
        when(listarUseCase.listar(any())).thenReturn(pagina(List.of(), 0, 20, 0));
        when(consultarUseCase.consultar(any())).thenReturn(detalhe(Localizacao.create(null, null, ENDERECO)));

        mockMvc.perform(get(ROTA)).andExpect(status().isOk());
        mockMvc.perform(get(ROTA + "/" + ID)).andExpect(status().isOk());

        verifyNoInteractions(registrarUseCase);
    }

    private static MockHttpServletRequestBuilder get(String caminho) {
        return MockMvcRequestBuilders.get(caminho)
                .header("Authorization", "Bearer " + TOKEN)
                .accept("application/json");
    }

    private static String corpo(MvcResult resultado) throws Exception {
        return resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static String corpoSemInstance(MvcResult resultado) throws Exception {
        Map<String, Object> problema = new java.util.HashMap<>(JsonPath.<Map<String, Object>>read(corpo(resultado), "$"));
        problema.remove("instance");
        return problema.toString();
    }

    private static void assertProblemaSanitizado(MvcResult resultado) throws Exception {
        Map<String, Object> problema = JsonPath.read(corpo(resultado), "$");
        assertTrue(PROPRIEDADES_PERMITIDAS_DO_PROBLEMA.containsAll(problema.keySet()), problema.keySet().toString());
        String corpo = corpo(resultado);
        assertFalse(corpo.contains(DESCRICAO));
        assertFalse(corpo.contains(TELEFONE));
        assertFalse(corpo.contains(ENDERECO));
        assertFalse(corpo.contains("Exception"));
        assertFalse(corpo.contains("br.com.pavanello"));
        assertFalse(corpo.contains(TOKEN));
    }

    private static OcorrenciaResumoResult resumo(UUID id, Instant registradaEm) {
        return new OcorrenciaResumoResult(new OcorrenciaId(id), StatusOcorrencia.RECEBIDA, registradaEm);
    }

    private static PaginaOcorrenciasResult pagina(
            List<OcorrenciaResumoResult> itens, int page, int size, long total) {
        return new PaginaOcorrenciasResult(itens, page, size, total);
    }

    private static OcorrenciaDetalheResult detalhe(Localizacao localizacao) {
        return new OcorrenciaDetalheResult(
                new OcorrenciaId(ID), DESCRICAO, TELEFONE, localizacao, StatusOcorrencia.RECEBIDA, REGISTRADA_EM);
    }

    private static OcorrenciaDetalheResult detalheAvaliado() {
        return new OcorrenciaDetalheResult(
                new OcorrenciaId(ID), DESCRICAO, TELEFONE, Localizacao.create(-23.55052, -46.633308, ENDERECO),
                StatusOcorrencia.AVALIADA, REGISTRADA_EM,
                new OcorrenciaDetalheResult.Avaliacao(OBSERVACOES, AVALIADA_EM));
    }

    private static Jwt jwtComPapel(String papel) {
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .subject("sujeito-sintetico")
                .claim("resource_access", Map.of("pre-hospitalar-api", Map.of("roles", List.of(papel))))
                .issuedAt(Instant.parse("2026-10-20T15:00:00Z"))
                .expiresAt(Instant.parse("2026-10-20T15:05:00Z"))
                .build();
    }
}
