package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ExtracaoRelatoInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.OcorrenciaNaoEncontradaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.EstruturarRelatoUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstadoQueixaPrincipal;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato.AchadoCandidato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato.QueixaPrincipalCandidata;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoEstruturacaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.EstruturarRelatoService;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration.SegurancaHttpConfiguration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = EstruturacaoRelatoController.class,
        properties = {
                "app.estruturacao.http.max-concurrent=5",
                "app.estruturacao.http.max-per-minute=60",
                "app.estruturacao.http.max-per-day=1000"
        })
@Import({
        EstruturacaoRelatoHttpExceptionHandler.class,
        EstruturacaoRelatoHttpConfiguration.class,
        OcorrenciaHttpExceptionHandler.class,
        OcorrenciaHttpConfiguration.class,
        SegurancaHttpConfiguration.class,
        EstruturacaoRelatoControllerTest.ComposicaoDeTeste.class
})
@ExtendWith(OutputCaptureExtension.class)
class EstruturacaoRelatoControllerTest {

    private static final String PROBLEM_JSON = "application/problem+json";
    private static final String TOKEN = "token-sintetico";
    private static final Instant INSTANTE = Instant.parse("2026-11-18T12:00:00.123456789Z");
    private static final UUID ID = UUID.fromString("9c634733-8067-4ad6-9ddc-a792a1b95b0f");
    private static final UUID OUTRO_ID = UUID.fromString("0f4d9a52-52b7-4a58-8d3e-0d2a9e4c8a11");
    private static final String TELEFONE = "+5500000000999";
    private static final String ENDERECO = "Rua Sintética SENTINELA-ENDERECO, 100";
    private static final String DESCRICAO = "Homem caiu da moto 🚑 e está sangrando muito da perna.";
    private static final String SENTINELA = "SENTINELA-SDK-7731";

    private static final Set<String> PROPRIEDADES_DO_PROBLEMA =
            Set.of("type", "title", "status", "detail", "instance", "campo", "codigo");

    @TestConfiguration(proxyBeanMethods = false)
    static class ComposicaoDeTeste {

        @Bean
        Clock relogioFixo() {
            return Clock.fixed(INSTANTE, ZoneOffset.UTC);
        }

        @Bean
        EstruturarRelatoUseCase estruturarRelatoUseCase(ServicoEstruturacaoRelato servico, Clock relogio) {
            return new EstruturarRelatoService(servico, relogio);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ServicoEstruturacaoRelato servico;

    @MockitoBean
    private ConsultarOcorrenciaUseCase consultarUseCase;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void autenticarComoRegulador() {
        when(jwtDecoder.decode(TOKEN)).thenReturn(jwtComPapel("REGULADOR"));
        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(detalhe(ID, DESCRICAO, StatusOcorrencia.RECEBIDA));
        when(servico.extrair(any())).thenReturn(extracao("caiu da moto"));
    }

    @Test
    void devolveOContratoV1ComExatamenteOsSeisCamposEPosicoesEmPontosDeCodigo() throws Exception {
        MvcResult resultado = mockMvc.perform(estruturar(ID))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.tipoContrato").value("ESTRUTURACAO_RELATO"))
                .andExpect(jsonPath("$.versaoContrato").value(1))
                .andExpect(jsonPath("$.processadoEm").value("2026-11-18T12:00:00.123456Z"))
                .andExpect(jsonPath("$.queixaPrincipal.estado").value("INFORMADO"))
                .andExpect(jsonPath("$.queixaPrincipal.valor").value("caiu da moto"))
                .andExpect(jsonPath("$.queixaPrincipal.evidencias[0].inicio").value(6))
                .andExpect(jsonPath("$.queixaPrincipal.evidencias[0].fim").value(18))
                .andExpect(jsonPath("$.queixaPrincipal.evidencias[0].trecho").value("caiu da moto"))
                .andExpect(jsonPath("$.achados.length()").value(3))
                .andExpect(jsonPath("$.pendencias.length()").value(0))
                .andReturn();

        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(Set.of("tipoContrato", "versaoContrato", "processadoEm", "queixaPrincipal", "achados",
                "pendencias"), JsonPath.<Map<String, Object>>read(corpo, "$").keySet());
        assertEquals(Set.of("estado", "valor", "evidencias"),
                JsonPath.<Map<String, Object>>read(corpo, "$.queixaPrincipal").keySet());
        assertEquals(Set.of("inicio", "fim", "trecho"),
                JsonPath.<Map<String, Object>>read(corpo, "$.queixaPrincipal.evidencias[0]").keySet());
        assertEquals(Set.of("codigo", "estado", "evidencias"),
                JsonPath.<Map<String, Object>>read(corpo, "$.achados[0]").keySet());
        assertEquals(List.of("SANGRAMENTO", "DIFICULDADE_RESPIRATORIA", "ALTERACAO_RESPONSIVIDADE"),
                JsonPath.<List<String>>read(corpo, "$.achados[*].codigo"));
        assertEquals(List.of("NAO_INFORMADO", "NAO_INFORMADO", "NAO_INFORMADO"),
                JsonPath.<List<String>>read(corpo, "$.achados[*].estado"));
    }

    @Test
    void preservaCamposObrigatoriosNulosEListasVazias() throws Exception {
        when(servico.extrair(any())).thenReturn(new ExtracaoRelato(
                new QueixaPrincipalCandidata(EstadoQueixaPrincipal.NAO_INFORMADO, List.of()), List.of(), List.of()));

        MvcResult resultado = mockMvc.perform(estruturar(ID))
                .andExpect(status().isOk())
                .andReturn();

        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> queixa = JsonPath.read(corpo, "$.queixaPrincipal");
        assertEquals(Set.of("estado", "valor", "evidencias"), queixa.keySet());
        assertNull(queixa.get("valor"));
        assertEquals(List.of(), queixa.get("evidencias"));
        assertEquals(List.of(), JsonPath.<List<Object>>read(corpo, "$.achados[0].evidencias"));
        assertEquals(List.of(), JsonPath.<List<Object>>read(corpo, "$.pendencias"));
    }

    @Test
    void serializaPendenciasComAlvoMotivoEEvidenciasDeConflito() throws Exception {
        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(detalhe(ID,
                "Disse que não tem falta de ar. Depois falou que está sem ar.", StatusOcorrencia.RECEBIDA));
        when(servico.extrair(any())).thenReturn(new ExtracaoRelato(
                new QueixaPrincipalCandidata(EstadoQueixaPrincipal.NAO_INFORMADO, List.of()),
                List.of(new AchadoCandidato(CodigoAchado.DIFICULDADE_RESPIRATORIA,
                                EstadoAchado.NEGADO_EXPLICITAMENTE, List.of("não tem falta de ar")),
                        new AchadoCandidato(CodigoAchado.DIFICULDADE_RESPIRATORIA,
                                EstadoAchado.AFIRMADO, List.of("está sem ar"))),
                List.of()));

        MvcResult resultado = mockMvc.perform(estruturar(ID)).andExpect(status().isOk()).andReturn();

        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(1, JsonPath.<List<Object>>read(corpo, "$.pendencias").size());
        assertEquals(Set.of("alvo", "motivo", "evidencias"),
                JsonPath.<Map<String, Object>>read(corpo, "$.pendencias[0]").keySet());
        assertEquals("CONFLITO", JsonPath.<String>read(corpo, "$.pendencias[0].motivo"));
        assertEquals(Set.of("tipo", "codigo"),
                JsonPath.<Map<String, Object>>read(corpo, "$.pendencias[0].alvo").keySet());
        assertEquals("ACHADO", JsonPath.<String>read(corpo, "$.pendencias[0].alvo.tipo"));
        assertEquals("DIFICULDADE_RESPIRATORIA", JsonPath.<String>read(corpo, "$.pendencias[0].alvo.codigo"));
        assertEquals(2, JsonPath.<List<Object>>read(corpo, "$.pendencias[0].evidencias").size());
    }

    @Test
    void serializaAlvoDaQueixaPrincipalComCodigoNulo() throws Exception {
        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(
                detalhe(ID, "Passou mal, não sei explicar.", StatusOcorrencia.RECEBIDA));
        when(servico.extrair(any())).thenReturn(new ExtracaoRelato(
                new QueixaPrincipalCandidata(EstadoQueixaPrincipal.AMBIGUO, List.of("Passou mal")),
                List.of(), List.of()));

        MvcResult resultado = mockMvc.perform(estruturar(ID)).andExpect(status().isOk()).andReturn();

        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        Map<String, Object> alvo = JsonPath.read(corpo, "$.pendencias[0].alvo");
        assertEquals(Set.of("tipo", "codigo"), alvo.keySet());
        assertEquals("QUEIXA_PRINCIPAL", alvo.get("tipo"));
        assertNull(alvo.get("codigo"));
        assertNull(JsonPath.read(corpo, "$.queixaPrincipal.valor"));
    }

    @Test
    void naoAdicionaDadosDaOcorrenciaNemDoSdkAResposta() throws Exception {
        MvcResult resultado = mockMvc.perform(estruturar(ID)).andExpect(status().isOk()).andReturn();

        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains(DESCRICAO));
        assertFalse(corpo.contains(TELEFONE));
        assertFalse(corpo.contains("SENTINELA-ENDERECO"));
        assertFalse(corpo.contains(ID.toString()));
        assertFalse(corpo.contains("sujeito-sintetico"));
        for (String proibido : List.of("gravidade", "diagnostico", "prioridade", "manchester", "conduta", "telefone",
                "localizacao", "latitude", "longitude", "status", "regulador", "candidates")) {
            assertFalse(corpo.toLowerCase().contains(proibido), proibido);
        }
    }

    @Test
    void enviaAoCasoDeUsoSomenteADescricaoRegistradaDaOcorrenciaSolicitada() throws Exception {
        when(consultarUseCase.consultar(new OcorrenciaId(OUTRO_ID))).thenReturn(detalhe(OUTRO_ID,
                "Mulher com dor no peito, sem sangramento visível.", StatusOcorrencia.AVALIADA));
        when(servico.extrair(DESCRICAO)).thenReturn(extracao("caiu da moto"));
        when(servico.extrair("Mulher com dor no peito, sem sangramento visível."))
                .thenReturn(new ExtracaoRelato(
                        new QueixaPrincipalCandidata(EstadoQueixaPrincipal.INFORMADO, List.of("dor no peito")),
                        List.of(), List.of()));

        mockMvc.perform(estruturar(OUTRO_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queixaPrincipal.valor").value("dor no peito"));
        mockMvc.perform(estruturar(ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queixaPrincipal.valor").value("caiu da moto"));

        ArgumentCaptor<String> enviados = ArgumentCaptor.forClass(String.class);
        verify(servico, times(2)).extrair(enviados.capture());
        assertEquals(List.of("Mulher com dor no peito, sem sangramento visível.", DESCRICAO), enviados.getAllValues());
        verify(consultarUseCase).consultar(new OcorrenciaId(ID));
        verify(consultarUseCase).consultar(new OcorrenciaId(OUTRO_ID));
    }

    @Test
    void consultaAOcorrenciaAntesDeAcionarOFornecedorEUmaUnicaVez() throws Exception {
        mockMvc.perform(estruturar(ID)).andExpect(status().isOk());

        InOrder ordem = inOrder(consultarUseCase, servico);
        ordem.verify(consultarUseCase, times(1)).consultar(new OcorrenciaId(ID));
        ordem.verify(servico, times(1)).extrair(DESCRICAO);
        verifyNoMoreInteractionsComOFornecedor();
    }

    private void verifyNoMoreInteractionsComOFornecedor() {
        org.mockito.Mockito.verifyNoMoreInteractions(servico, consultarUseCase);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(StatusOcorrencia.class)
    void estruturaOcorrenciasRecebidasEAvaliadasSemAlterarOStatus(StatusOcorrencia statusDaOcorrencia) throws Exception {
        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(detalhe(ID, DESCRICAO, statusDaOcorrencia));

        mockMvc.perform(estruturar(ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queixaPrincipal.estado").value("INFORMADO"));
    }

    @Test
    void preservaPontosDeCodigoSuplementaresNosIndicesEmVezDeUnidadesUtf16() throws Exception {
        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(
                detalhe(ID, "Vítima 🚑 caiu da moto 🚑🚑 e sangra.", StatusOcorrencia.RECEBIDA));
        when(servico.extrair(any())).thenReturn(new ExtracaoRelato(
                new QueixaPrincipalCandidata(EstadoQueixaPrincipal.INFORMADO, List.of("caiu da moto")),
                List.of(new AchadoCandidato(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of("sangra"))),
                List.of()));

        mockMvc.perform(estruturar(ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queixaPrincipal.evidencias[0].inicio").value(9))
                .andExpect(jsonPath("$.queixaPrincipal.evidencias[0].fim").value(21))
                .andExpect(jsonPath("$.achados[0].evidencias[0].inicio").value(27))
                .andExpect(jsonPath("$.achados[0].evidencias[0].fim").value(33))
                .andExpect(jsonPath("$.achados[0].evidencias[0].trecho").value("sangra"));
    }

    @Test
    void naoNormalizaUnicodeCitacaoDecompostaLocalizaTextoDecomposto() throws Exception {
        String decomposto = Normalizer.normalize("Paciente está sangrando", Normalizer.Form.NFD);
        String citacao = Normalizer.normalize("está sangrando", Normalizer.Form.NFD);
        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(
                detalhe(ID, decomposto, StatusOcorrencia.RECEBIDA));
        when(servico.extrair(any())).thenReturn(extracao(citacao));

        mockMvc.perform(estruturar(ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.queixaPrincipal.valor").value(citacao))
                .andExpect(jsonPath("$.queixaPrincipal.evidencias[0].inicio").value(9))
                .andExpect(jsonPath("$.queixaPrincipal.evidencias[0].fim").value(9 + citacao.codePointCount(0, citacao.length())));
    }

    @Test
    void naoNormalizaUnicodeCitacaoComposta() throws Exception {
        String decomposto = Normalizer.normalize("Paciente está sangrando", Normalizer.Form.NFD);
        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(
                detalhe(ID, decomposto, StatusOcorrencia.RECEBIDA));
        when(servico.extrair(any())).thenReturn(extracao(Normalizer.normalize("está sangrando", Normalizer.Form.NFC)));

        mockMvc.perform(estruturar(ID))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.codigo").value("EXTRACAO_INVALIDA"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "abc",
            "9c634733-8067-4ad6-9ddc-a792a1b95b0",
            "9c634733-8067-4ad6-9ddc-a792a1b95b0f0",
            "9c634733806740ad69ddca792a1b95b0f",
            "9c634733-8067-4ad6-9ddc-a792a1b95b0g",
            "null",
            "9c634733-8067-4ad6-9ddc-a792a1b95b0f-1"
    })
    void uuidInvalidoRecebe400SemConsultarNemAcionarOFornecedor(String identificador) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post("/api/v1/ocorrencias/" + identificador + "/estruturacao-relato")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.campo").value("id"))
                .andExpect(jsonPath("$.codigo").value("PARAMETRO_INVALIDO"));

        verifyNoInteractions(servico);
        org.mockito.Mockito.verify(consultarUseCase, org.mockito.Mockito.never()).consultar(any());
    }

    @Test
    void ocorrenciaInexistenteRecebe404SemAcionarOFornecedor() throws Exception {
        when(consultarUseCase.consultar(new OcorrenciaId(OUTRO_ID)))
                .thenThrow(new OcorrenciaNaoEncontradaException(new OcorrenciaId(OUTRO_ID)));

        MvcResult resultado = mockMvc.perform(estruturar(OUTRO_ID))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("OCORRENCIA_NAO_ENCONTRADA"))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        verifyNoInteractions(servico);
    }

    @Test
    void corpoVazioEAceito() throws Exception {
        mockMvc.perform(estruturar(ID).content(new byte[0])).andExpect(status().isOk());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposNaoPermitidos")
    void corpoPresenteRecebe400SemConsultarNemAcionarOFornecedor(String nome, String tipo, String corpo)
            throws Exception {
        MockHttpServletRequestBuilder requisicao = estruturar(ID).content(corpo.getBytes(StandardCharsets.UTF_8));
        if (tipo != null) {
            requisicao.contentType(tipo);
        }

        MvcResult resultado = mockMvc.perform(requisicao)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("CORPO_NAO_PERMITIDO"))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        assertFalse(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8).contains(SENTINELA));
        verifyNoInteractions(servico);
        org.mockito.Mockito.verify(consultarUseCase, org.mockito.Mockito.never()).consultar(any());
    }

    static Stream<Arguments> corposNaoPermitidos() {
        return Stream.of(
                Arguments.of("JSON com descrição alternativa", "application/json",
                        "{\"descricao\":\"" + SENTINELA + "\"}"),
                Arguments.of("JSON com identidade", "application/json", "{\"role\":\"REGULADOR\"}"),
                Arguments.of("JSON vazio", "application/json", "{}"),
                Arguments.of("texto", "text/plain", SENTINELA),
                Arguments.of("formulário", "application/x-www-form-urlencoded", "descricao=" + SENTINELA),
                Arguments.of("sem tipo de conteúdo", null, SENTINELA),
                Arguments.of("um único byte", null, " ")
        );
    }

    @ParameterizedTest(name = "Accept: {0}")
    @ValueSource(strings = {"application/json", "*/*", "application/json, text/plain;q=0.5"})
    void aceitaCabecalhosAcceptCompativeis(String accept) throws Exception {
        mockMvc.perform(estruturar(ID).header("Accept", accept)).andExpect(status().isOk());
    }

    @ParameterizedTest(name = "Accept: {0}")
    @ValueSource(strings = {"text/plain", "application/xml", "text/html"})
    void acceptIncompativelRecebe406SemConsultarNemAcionarOFornecedor(String accept) throws Exception {
        mockMvc.perform(estruturar(ID).header("Accept", accept))
                .andExpect(status().isNotAcceptable())
                .andExpect(header().string("Cache-Control", "no-store"));

        verifyNoInteractions(servico);
        org.mockito.Mockito.verify(consultarUseCase, org.mockito.Mockito.never()).consultar(any());
    }

    @Test
    void descricaoRegistradaInvalidaParaEstruturacaoRecebe422SemAcionarOFornecedor() throws Exception {
        when(consultarUseCase.consultar(new OcorrenciaId(ID))).thenReturn(
                detalhe(ID, "texto com nulo \u0000 " + SENTINELA, StatusOcorrencia.RECEBIDA));

        MvcResult resultado = mockMvc.perform(estruturar(ID))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.campo").value("descricao"))
                .andExpect(jsonPath("$.codigo").value("FORMATO_INVALIDO"))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        assertFalse(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8).contains(SENTINELA));
        verifyNoInteractions(servico);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("falhasDeExtracaoRejeitadas")
    void candidatoInvalidoOuExtracaoRejeitadaRecebe502SanitizadoSemResultadoFicticio(
            String nome, ExtracaoRelato candidato) throws Exception {
        when(servico.extrair(any())).thenReturn(candidato);

        MvcResult resultado = mockMvc.perform(estruturar(ID))
                .andExpect(status().isBadGateway())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("EXTRACAO_INVALIDA"))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains("tipoContrato"));
        assertFalse(corpo.contains("achados"));
        assertFalse(corpo.contains(DESCRICAO));
        assertFalse(corpo.contains("inexistente-" + SENTINELA));
    }

    static Stream<Arguments> falhasDeExtracaoRejeitadas() {
        return Stream.of(
                Arguments.of("citação inexistente", extracao("inexistente-" + SENTINELA)),
                Arguments.of("citação vazia", extracao("   ")),
                Arguments.of("queixa informada sem citação", new ExtracaoRelato(
                        new QueixaPrincipalCandidata(EstadoQueixaPrincipal.INFORMADO, List.of()), List.of(), List.of())),
                Arguments.of("achado NAO_INFORMADO vindo do fornecedor", new ExtracaoRelato(
                        new QueixaPrincipalCandidata(EstadoQueixaPrincipal.NAO_INFORMADO, List.of()),
                        List.of(new AchadoCandidato(CodigoAchado.SANGRAMENTO, EstadoAchado.NAO_INFORMADO,
                                List.of("sangrando"))), List.of())),
                Arguments.of("achado duplicado", new ExtracaoRelato(
                        new QueixaPrincipalCandidata(EstadoQueixaPrincipal.NAO_INFORMADO, List.of()),
                        List.of(new AchadoCandidato(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of("sangrando")),
                                new AchadoCandidato(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of("perna"))),
                        List.of())),
                Arguments.of("queixa ausente", new ExtracaoRelato(null, List.of(), List.of()))
        );
    }

    @Test
    void extracaoNulaDoFornecedorRecebe502() throws Exception {
        when(servico.extrair(any())).thenReturn(null);

        mockMvc.perform(estruturar(ID))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.codigo").value("EXTRACAO_INVALIDA"));
    }

    @Test
    void rejeicaoDoAdaptadorPorCandidatoInvalidoRecebe502() throws Exception {
        when(servico.extrair(any())).thenThrow(
                new ExtracaoRelatoInvalidaException("resposta.candidato", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO));

        mockMvc.perform(estruturar(ID))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.codigo").value("EXTRACAO_INVALIDA"));
    }

    @Test
    void falhaTecnicaDoFornecedorRecebe503SemVazarCausaNemRelato(CapturedOutput saida) throws Exception {
        when(servico.extrair(any())).thenThrow(new EstruturacaoRelatoIndisponivelException(
                new IllegalStateException("corpo do SDK " + SENTINELA + " " + DESCRICAO)));

        MvcResult resultado = mockMvc.perform(estruturar(ID))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("ESTRUTURACAO_INDISPONIVEL"))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains(SENTINELA));
        assertFalse(corpo.contains("tipoContrato"));
        assertFalse(saida.getAll().contains(SENTINELA), saida.getAll());
        assertFalse(saida.getAll().contains(DESCRICAO), saida.getAll());
    }

    @Test
    void erroInesperadoDaAplicacaoRecebe500SemDetalhes(CapturedOutput saida) throws Exception {
        when(servico.extrair(any())).thenThrow(new IllegalStateException("falha " + SENTINELA + " " + DESCRICAO));

        MvcResult resultado = mockMvc.perform(estruturar(ID))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.codigo").value("ERRO_INTERNO"))
                .andReturn();

        assertSomentePropriedadesDoProblema(resultado);
        assertFalse(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8).contains(SENTINELA));
        assertFalse(saida.getAll().contains(DESCRICAO), saida.getAll());
    }

    @Test
    void naoHaRotaAlternativaNemAcaoAutomaticaNoRegistro() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/ocorrencias/" + ID + "/estruturacao-relato")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().is4xxClientError());

        verifyNoInteractions(servico);
    }

    private static void assertSomentePropriedadesDoProblema(MvcResult resultado) throws Exception {
        Map<String, Object> problema = JsonPath.read(
                resultado.getResponse().getContentAsString(StandardCharsets.UTF_8), "$");
        assertTrue(PROPRIEDADES_DO_PROBLEMA.containsAll(problema.keySet()), problema.keySet().toString());
    }

    private static ExtracaoRelato extracao(String citacaoDaQueixa) {
        return new ExtracaoRelato(
                new QueixaPrincipalCandidata(EstadoQueixaPrincipal.INFORMADO, List.of(citacaoDaQueixa)),
                List.of(), List.of());
    }

    private static MockHttpServletRequestBuilder estruturar(UUID id) {
        return MockMvcRequestBuilders.post("/api/v1/ocorrencias/" + id + "/estruturacao-relato")
                .header("Authorization", "Bearer " + TOKEN);
    }

    private static OcorrenciaDetalheResult detalhe(UUID id, String descricao, StatusOcorrencia status) {
        return new OcorrenciaDetalheResult(
                new OcorrenciaId(id), descricao, TELEFONE,
                Localizacao.create(-23.55, -46.63, ENDERECO), status, Instant.parse("2026-10-20T15:00:00Z"));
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
