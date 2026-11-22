package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.AvaliarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ListarOcorrenciasUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.LocalizacaoInput;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemCoordenadas;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemEndereco;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.configuration.OcorrenciaHttpConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto.RegistrarOcorrenciaRequest;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.OcorrenciaHttpExceptionHandler;
import br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration.SegurancaHttpConfiguration;
import com.jayway.jsonpath.JsonPath;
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
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
class OcorrenciaControllerTest {

    private static final String ROTA = "/api/v1/ocorrencias";
    private static final String PROBLEM_JSON = "application/problem+json";

    private static final UUID ID = UUID.fromString("9c634733-8067-4ad6-9ddc-a792a1b95b0f");
    private static final Instant REGISTRADA_EM = Instant.parse("2026-10-20T15:00:00.123456Z");

    private static final String DESCRICAO = "Ocorrência sintética para teste.";
    private static final String TELEFONE = "+5500000000000";
    private static final String ENDERECO = "Local fictício";

    private static final Set<String> PROPRIEDADES_PERMITIDAS_DO_PROBLEMA =
            Set.of("type", "title", "status", "detail", "instance", "campo", "codigo");

    private static final String SENTINELA = "SENTINELA-SINTETICA-9137";

    private static final String NUL = Character.toString(0);
    private static final String ESCAPE_JSON_DE_NUL = "\\" + "u0000";
    private static final String TEXTO_LITERAL_U0000 = "\\" + "u0000";
    private static final String ESCAPE_JSON_DA_BARRA_E_U0000 = "\\\\" + "u0000";

    private static final String LOCALIZACAO_VALIDA =
            "{\"latitude\":0.0,\"longitude\":0.0,\"enderecoInformado\":\"" + ENDERECO + "\"}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapperGlobal;

    @MockitoBean
    private RegistrarOcorrenciaUseCase useCase;

    @MockitoBean
    private AvaliarOcorrenciaUseCase avaliarUseCase;

    @MockitoBean
    private ConsultarOcorrenciaUseCase consultarUseCase;

    @MockitoBean
    private ListarOcorrenciasUseCase listarUseCase;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void registraOcorrenciaValidaDevolvendo201ComSomenteIdStatusEInstanteDoCasoDeUso() throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado(REGISTRADA_EM));

        MvcResult resultado = mockMvc.perform(post(corpoValido()))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("Location"))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$.id").value(ID.toString()))
                .andExpect(jsonPath("$.status").value("RECEBIDA"))
                .andExpect(jsonPath("$.registradaEm").value("2026-10-20T15:00:00.123456Z"))
                .andReturn();

        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains(DESCRICAO));
        assertFalse(corpo.contains(TELEFONE));
        assertFalse(corpo.contains(ENDERECO));
        assertFalse(corpo.contains("latitude"));
        assertFalse(corpo.contains("longitude"));
        verify(useCase, times(1)).registrar(any());
    }

    @Test
    void entregaAoCasoDeUsoOComandoComOsCamposExatosDaRequisicao() throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado(REGISTRADA_EM));

        mockMvc.perform(post(corpoValido())).andExpect(status().isCreated());

        assertEquals(
                new RegistrarOcorrenciaCommand(DESCRICAO, TELEFONE, new LocalizacaoInput(0.0, 0.0, ENDERECO)),
                comandoRecebido());
    }

    @Test
    void preservaOInstanteComPrecisaoDeMicrossegundosSemExigirSeisCasasNaRepresentacao() throws Exception {
        Instant comZerosFinais = Instant.parse("2026-10-20T15:00:00.120000Z");
        when(useCase.registrar(any())).thenReturn(resultado(comZerosFinais));

        MvcResult resultado = mockMvc.perform(post(corpoValido())).andExpect(status().isCreated()).andReturn();

        String texto = JsonPath.read(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.registradaEm");
        assertEquals(comZerosFinais, Instant.parse(texto));
    }

    @Test
    void aceitaContentTypeJsonComCharsetUtf8PreservandoAcentos() throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado(REGISTRADA_EM));

        mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                        .contentType("application/json;charset=UTF-8")
                        .content(corpoValido().getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isCreated());

        assertEquals(DESCRICAO, comandoRecebido().descricao());
        assertEquals(ENDERECO, comandoRecebido().localizacao().enderecoInformado());
    }

    @Test
    void naoAlteraOMapperGlobalDoSpringQueContinuaTolerante() {
        RegistrarOcorrenciaRequest lido = jsonMapperGlobal.readValue(
                "{\"descricao\":123,\"campoDesconhecido\":true,\"localizacao\":{\"latitude\":\"1.5\"}}",
                RegistrarOcorrenciaRequest.class);

        assertEquals("123", lido.descricao());
        assertEquals(1.5, lido.localizacao().latitude());
    }

    @Test
    void naoNormalizaTextosNaFronteiraHttp() throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado(REGISTRADA_EM));
        String descricaoComBordas = "  Texto com bordas \\n";
        String enderecoComBordas = "  Rua Sintética, 100  ";

        mockMvc.perform(post(corpo(
                        "\"" + descricaoComBordas + "\"",
                        "\" " + TELEFONE + " \"",
                        "{\"enderecoInformado\":\"" + enderecoComBordas + "\"}")))
                .andExpect(status().isCreated());

        assertEquals(
                new RegistrarOcorrenciaCommand(
                        "  Texto com bordas \n",
                        " " + TELEFONE + " ",
                        new LocalizacaoInput(null, null, "  Rua Sintética, 100  ")),
                comandoRecebido());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("localizacoesAceitasPelaFronteira")
    void convertePreservandoNulosEZerosDaLocalizacao(String nome, String localizacaoJson, LocalizacaoInput esperada)
            throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado(REGISTRADA_EM));

        mockMvc.perform(post(corpo("\"" + DESCRICAO + "\"", "\"" + TELEFONE + "\"", localizacaoJson)))
                .andExpect(status().isCreated());

        assertEquals(new RegistrarOcorrenciaCommand(DESCRICAO, TELEFONE, esperada), comandoRecebido());
    }

    static Stream<Arguments> localizacoesAceitasPelaFronteira() {
        return Stream.of(
                Arguments.of("somente endereço",
                        "{\"enderecoInformado\":\"" + ENDERECO + "\"}",
                        new LocalizacaoInput(null, null, ENDERECO)),
                Arguments.of("somente coordenadas decimais",
                        "{\"latitude\":-23.55052,\"longitude\":-46.633308}",
                        new LocalizacaoInput(-23.55052, -46.633308, null)),
                Arguments.of("coordenadas inteiras",
                        "{\"latitude\":10,\"longitude\":-20}",
                        new LocalizacaoInput(10.0, -20.0, null)),
                Arguments.of("endereço e coordenadas",
                        "{\"latitude\":10.5,\"longitude\":-20.5,\"enderecoInformado\":\"" + ENDERECO + "\"}",
                        new LocalizacaoInput(10.5, -20.5, ENDERECO)),
                Arguments.of("coordenadas zero decimais",
                        "{\"latitude\":0.0,\"longitude\":0.0}",
                        new LocalizacaoInput(0.0, 0.0, null)),
                Arguments.of("coordenadas zero inteiras",
                        "{\"latitude\":0,\"longitude\":0}",
                        new LocalizacaoInput(0.0, 0.0, null)),
                Arguments.of("nulos explícitos",
                        "{\"latitude\":null,\"longitude\":null,\"enderecoInformado\":\"" + ENDERECO + "\"}",
                        new LocalizacaoInput(null, null, ENDERECO)),
                Arguments.of("objeto vazio sem campos",
                        "{}",
                        new LocalizacaoInput(null, null, null)),
                Arguments.of("coordenada isolada segue para validação do domínio",
                        "{\"latitude\":1.0}",
                        new LocalizacaoInput(1.0, null, null)),
                Arguments.of("metadados completos do dispositivo",
                        "{\"latitude\":-23.5,\"longitude\":-46.6,\"precisaoMetros\":12.5,"
                                + "\"origemCoordenadas\":\"DISPOSITIVO\",\"dispositivoNoLocal\":true,"
                                + "\"enderecoInformado\":\"" + ENDERECO + "\",\"origemEndereco\":\"SUGESTAO_CORRIGIDA\","
                                + "\"enderecoConfirmado\":false}",
                        new LocalizacaoInput(-23.5, -46.6, ENDERECO, 12.5, OrigemCoordenadas.DISPOSITIVO,
                                OrigemEndereco.SUGESTAO_CORRIGIDA, false, true)),
                Arguments.of("precisão zero inteira",
                        "{\"latitude\":0,\"longitude\":0,\"precisaoMetros\":0,"
                                + "\"origemCoordenadas\":\"DISPOSITIVO\",\"dispositivoNoLocal\":true}",
                        new LocalizacaoInput(0.0, 0.0, null, 0.0, OrigemCoordenadas.DISPOSITIVO, null, null, true)),
                Arguments.of("endereço manual com confirmação falsa",
                        "{\"enderecoInformado\":\"" + ENDERECO + "\",\"origemEndereco\":\"MANUAL\","
                                + "\"enderecoConfirmado\":false}",
                        new LocalizacaoInput(null, null, ENDERECO, null, null, OrigemEndereco.MANUAL, false, null)),
                Arguments.of("dispositivo em outro local falso",
                        "{\"enderecoInformado\":\"" + ENDERECO + "\",\"dispositivoNoLocal\":false}",
                        new LocalizacaoInput(null, null, ENDERECO, null, null, null, null, false)),
                Arguments.of("metadados nulos explícitos",
                        "{\"enderecoInformado\":\"" + ENDERECO + "\",\"precisaoMetros\":null,"
                                + "\"origemCoordenadas\":null,\"origemEndereco\":null,"
                                + "\"enderecoConfirmado\":null,\"dispositivoNoLocal\":null}",
                        new LocalizacaoInput(null, null, ENDERECO)),
                Arguments.of("origemEndereco MANUAL exato",
                        "{\"enderecoInformado\":\"" + ENDERECO + "\",\"origemEndereco\":\"MANUAL\"}",
                        new LocalizacaoInput(null, null, ENDERECO, null, null, OrigemEndereco.MANUAL, null, null)),
                Arguments.of("origemEndereco SUGESTAO exato",
                        "{\"enderecoInformado\":\"" + ENDERECO + "\",\"origemEndereco\":\"SUGESTAO\"}",
                        new LocalizacaoInput(null, null, ENDERECO, null, null, OrigemEndereco.SUGESTAO, null, null)),
                Arguments.of("origemEndereco SUGESTAO_CORRIGIDA exato",
                        "{\"enderecoInformado\":\"" + ENDERECO + "\",\"origemEndereco\":\"SUGESTAO_CORRIGIDA\"}",
                        new LocalizacaoInput(null, null, ENDERECO, null, null, OrigemEndereco.SUGESTAO_CORRIGIDA,
                                null, null)),
                Arguments.of("origemEndereco null isolado",
                        "{\"enderecoInformado\":\"" + ENDERECO + "\",\"origemEndereco\":null}",
                        new LocalizacaoInput(null, null, ENDERECO)),
                Arguments.of("origemCoordenadas DISPOSITIVO exato",
                        "{\"latitude\":1.5,\"longitude\":2.5,\"origemCoordenadas\":\"DISPOSITIVO\","
                                + "\"dispositivoNoLocal\":true}",
                        new LocalizacaoInput(1.5, 2.5, null, null, OrigemCoordenadas.DISPOSITIVO, null, null, true)),
                Arguments.of("origemCoordenadas null isolado",
                        "{\"latitude\":1.5,\"longitude\":2.5,\"origemCoordenadas\":null}",
                        new LocalizacaoInput(1.5, 2.5, null)),
                Arguments.of("origemCoordenadas ausente com dispositivo no local",
                        "{\"latitude\":1.5,\"longitude\":2.5,\"dispositivoNoLocal\":true}",
                        new LocalizacaoInput(1.5, 2.5, null, null, null, null, null, true))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("camposAusentesOuNulosAceitosPelaFronteira")
    void naoLancaExcecaoDeConversaoQuandoCamposObrigatoriosEstaoAusentesOuNulos(
            String nome, String corpoJson, RegistrarOcorrenciaCommand esperado) throws Exception {
        when(useCase.registrar(any())).thenThrow(new OcorrenciaInvalidaException("campo", "OBRIGATORIO"));

        mockMvc.perform(post(corpoJson))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON));

        assertEquals(esperado, comandoRecebido());
    }

    static Stream<Arguments> camposAusentesOuNulosAceitosPelaFronteira() {
        return Stream.of(
                Arguments.of("localizacao ausente",
                        "{\"descricao\":\"" + DESCRICAO + "\",\"telefoneContato\":\"" + TELEFONE + "\"}",
                        new RegistrarOcorrenciaCommand(DESCRICAO, TELEFONE, null)),
                Arguments.of("localizacao nula",
                        "{\"descricao\":\"" + DESCRICAO + "\",\"telefoneContato\":\"" + TELEFONE
                                + "\",\"localizacao\":null}",
                        new RegistrarOcorrenciaCommand(DESCRICAO, TELEFONE, null)),
                Arguments.of("descricao ausente",
                        "{\"telefoneContato\":\"" + TELEFONE + "\",\"localizacao\":" + LOCALIZACAO_VALIDA + "}",
                        new RegistrarOcorrenciaCommand(null, TELEFONE, new LocalizacaoInput(0.0, 0.0, ENDERECO))),
                Arguments.of("telefoneContato nulo",
                        "{\"descricao\":\"" + DESCRICAO + "\",\"telefoneContato\":null,\"localizacao\":"
                                + LOCALIZACAO_VALIDA + "}",
                        new RegistrarOcorrenciaCommand(DESCRICAO, null, new LocalizacaoInput(0.0, 0.0, ENDERECO))),
                Arguments.of("raiz vazia",
                        "{}",
                        new RegistrarOcorrenciaCommand(null, null, null))
        );
    }

    @Test
    void entregaAoDominioONulRealDecodificadoDeUmEscapeUnicodeEResponde422() throws Exception {
        when(useCase.registrar(any())).thenThrow(
                new OcorrenciaInvalidaException(Ocorrencia.CAMPO_DESCRICAO, Ocorrencia.FORMATO_INVALIDO));

        MvcResult resultado = mockMvc.perform(post(corpo(
                        "\"Texto antes" + ESCAPE_JSON_DE_NUL + "texto depois\"",
                        "\"" + TELEFONE + "\"",
                        LOCALIZACAO_VALIDA)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.campo").value("descricao"))
                .andExpect(jsonPath("$.codigo").value("FORMATO_INVALIDO"))
                .andReturn();

        assertEquals("Texto antes" + NUL + "texto depois", comandoRecebido().descricao());
        assertFalse(resultado.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("Texto antes"));
    }

    @Test
    void mantemValidoOTextoLiteralBarraUZeroZeroZeroZeroSemConverterEmNul() throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado(REGISTRADA_EM));

        mockMvc.perform(post(corpo(
                        "\"Texto" + ESCAPE_JSON_DA_BARRA_E_U0000 + "literal\"",
                        "\"" + TELEFONE + "\"",
                        LOCALIZACAO_VALIDA)))
                .andExpect(status().isCreated());

        String descricao = comandoRecebido().descricao();
        assertEquals("Texto" + TEXTO_LITERAL_U0000 + "literal", descricao);
        assertEquals(-1, descricao.indexOf('\0'));
        assertEquals(6, TEXTO_LITERAL_U0000.length());
    }

    @Test
    void rejeitaNulCruDentroDoJsonComoLeituraInvalidaSemChamarOCasoDeUso() throws Exception {
        String corpoComNulCru = corpo(
                "\"Texto antes" + NUL + "texto depois\"", "\"" + TELEFONE + "\"", LOCALIZACAO_VALIDA);

        MvcResult resultado = mockMvc.perform(post(corpoComNulCru))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andReturn();

        assertInstanceOf(HttpMessageNotReadableException.class, resultado.getResolvedException());
        verifyNoInteractions(useCase);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("corposIlegiveisOuIncompativeis")
    void respondeProblemDetail400SemChamarOCasoDeUsoENemVazarOConteudoRecebido(
            String nome, MockHttpServletRequestBuilder requisicao) throws Exception {
        MvcResult resultado = mockMvc.perform(requisicao)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.title").value("Requisição inválida"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail")
                        .value("O corpo da requisição está ausente, malformado ou incompatível com o contrato."))
                .andExpect(jsonPath("$.instance").value(ROTA))
                .andExpect(jsonPath("$.codigo").value("CORPO_INVALIDO"))
                .andReturn();

        assertInstanceOf(HttpMessageNotReadableException.class, resultado.getResolvedException());
        assertSomentePropriedadesDoProblema(resultado, Set.of("title", "status", "detail", "instance", "codigo"));
        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains(SENTINELA));
        assertFalse(corpo.contains("jackson"));
        assertFalse(corpo.contains("RegistrarOcorrenciaRequest"));
        assertFalse(corpo.contains("br.com.pavanello"));
        verifyNoInteractions(useCase);
    }

    static Stream<Arguments> corposIlegiveisOuIncompativeis() {
        String tel = "\"" + TELEFONE + "\"";
        String desc = "\"" + DESCRICAO + "\"";
        return Stream.of(
                Arguments.of("corpo ausente", requisicaoSemCorpo()),
                Arguments.of("corpo vazio", post("")),
                Arguments.of("corpo JSON null", post("null")),
                Arguments.of("JSON malformado", post("{\"descricao\":\"" + SENTINELA + "\",")),
                Arguments.of("raiz array", post("[\"" + SENTINELA + "\"]")),
                Arguments.of("raiz string", post("\"" + SENTINELA + "\"")),
                Arguments.of("raiz número", post("123")),
                Arguments.of("raiz booleana", post("true")),
                Arguments.of("número em descricao", post(corpo("123", tel, LOCALIZACAO_VALIDA))),
                Arguments.of("decimal em descricao", post(corpo("1.5", tel, LOCALIZACAO_VALIDA))),
                Arguments.of("booleano em descricao", post(corpo("true", tel, LOCALIZACAO_VALIDA))),
                Arguments.of("número em telefoneContato", post(corpo(desc, "5500000000000", LOCALIZACAO_VALIDA))),
                Arguments.of("booleano em telefoneContato", post(corpo(desc, "false", LOCALIZACAO_VALIDA))),
                Arguments.of("array em descricao", post(corpo("[\"" + SENTINELA + "\"]", tel, LOCALIZACAO_VALIDA))),
                Arguments.of("objeto em telefoneContato",
                        post(corpo(desc, "{\"valor\":\"" + SENTINELA + "\"}", LOCALIZACAO_VALIDA))),
                Arguments.of("número em enderecoInformado",
                        post(corpo(desc, tel, "{\"enderecoInformado\":42}"))),
                Arguments.of("booleano em enderecoInformado",
                        post(corpo(desc, tel, "{\"enderecoInformado\":true}"))),
                Arguments.of("string em latitude",
                        post(corpo(desc, tel, "{\"latitude\":\"1.5\",\"longitude\":2.5}"))),
                Arguments.of("string em longitude",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":\"2.5\"}"))),
                Arguments.of("string vazia em latitude",
                        post(corpo(desc, tel, "{\"latitude\":\"\",\"longitude\":2.5}"))),
                Arguments.of("string NaN em latitude",
                        post(corpo(desc, tel, "{\"latitude\":\"NaN\",\"longitude\":2.5}"))),
                Arguments.of("string Infinity em longitude",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":\"Infinity\"}"))),
                Arguments.of("token NaN sem aspas",
                        post(corpo(desc, tel, "{\"latitude\":NaN,\"longitude\":2.5}"))),
                Arguments.of("token Infinity sem aspas",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":Infinity}"))),
                Arguments.of("booleano em latitude",
                        post(corpo(desc, tel, "{\"latitude\":true,\"longitude\":2.5}"))),
                Arguments.of("array em longitude",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":[2.5]}"))),
                Arguments.of("objeto em latitude",
                        post(corpo(desc, tel, "{\"latitude\":{\"v\":1.5},\"longitude\":2.5}"))),
                Arguments.of("localizacao como string",
                        post(corpo(desc, tel, "\"" + SENTINELA + "\""))),
                Arguments.of("localizacao como array",
                        post(corpo(desc, tel, "[{\"enderecoInformado\":\"" + SENTINELA + "\"}]"))),
                Arguments.of("localizacao como número", post(corpo(desc, tel, "7"))),
                Arguments.of("campo desconhecido na raiz",
                        post("{\"descricao\":" + desc + ",\"telefoneContato\":" + tel + ",\"localizacao\":"
                                + LOCALIZACAO_VALIDA + ",\"" + SENTINELA + "\":1}")),
                Arguments.of("id enviado indevidamente",
                        post("{\"id\":\"" + ID + "\",\"descricao\":" + desc + ",\"telefoneContato\":" + tel
                                + ",\"localizacao\":" + LOCALIZACAO_VALIDA + "}")),
                Arguments.of("status enviado indevidamente",
                        post("{\"status\":\"RECEBIDA\",\"descricao\":" + desc + ",\"telefoneContato\":" + tel
                                + ",\"localizacao\":" + LOCALIZACAO_VALIDA + "}")),
                Arguments.of("registradaEm enviado indevidamente",
                        post("{\"registradaEm\":\"2026-10-20T15:00:00Z\",\"descricao\":" + desc
                                + ",\"telefoneContato\":" + tel + ",\"localizacao\":" + LOCALIZACAO_VALIDA + "}")),
                Arguments.of("campo desconhecido na localização",
                        post(corpo(desc, tel, "{\"enderecoInformado\":\"" + ENDERECO + "\",\"" + SENTINELA
                                + "\":\"x\"}"))),
                Arguments.of("campo desconhecido com nome em maiúsculas",
                        post(corpo(desc, tel, "{\"Latitude\":1.5,\"longitude\":2.5}"))),
                Arguments.of("string em precisaoMetros",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":2.5,\"precisaoMetros\":\"5\"}"))),
                Arguments.of("string NaN em precisaoMetros",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":2.5,\"precisaoMetros\":\"NaN\"}"))),
                Arguments.of("token NaN sem aspas em precisaoMetros",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":2.5,\"precisaoMetros\":NaN}"))),
                Arguments.of("booleano em precisaoMetros",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":2.5,\"precisaoMetros\":true}"))),
                Arguments.of("array em precisaoMetros",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":2.5,\"precisaoMetros\":[5]}"))),
                Arguments.of("enum desconhecido em origemCoordenadas",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":2.5,\"origemCoordenadas\":\"GPS\"}"))),
                Arguments.of("enum em minúsculas em origemCoordenadas",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":2.5,\"origemCoordenadas\":\"dispositivo\"}"))),
                Arguments.of("ordinal em origemCoordenadas",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":2.5,\"origemCoordenadas\":0}"))),
                Arguments.of("string vazia em origemCoordenadas",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":2.5,\"origemCoordenadas\":\"\"}"))),
                Arguments.of("booleano em origemCoordenadas",
                        post(corpo(desc, tel, "{\"latitude\":1.5,\"longitude\":2.5,\"origemCoordenadas\":true}"))),
                Arguments.of("enum desconhecido em origemEndereco",
                        post(corpo(desc, tel, "{\"enderecoInformado\":\"" + ENDERECO + "\",\"origemEndereco\":\"AUTOMATICO\"}"))),
                Arguments.of("ordinal em origemEndereco",
                        post(corpo(desc, tel, "{\"enderecoInformado\":\"" + ENDERECO + "\",\"origemEndereco\":1}"))),
                Arguments.of("string vazia em origemEndereco",
                        post(corpo(desc, tel, "{\"enderecoInformado\":\"" + ENDERECO + "\",\"origemEndereco\":\"\"}"))),
                Arguments.of("booleano textual em enderecoConfirmado",
                        post(corpo(desc, tel, "{\"enderecoInformado\":\"" + ENDERECO + "\",\"enderecoConfirmado\":\"true\"}"))),
                Arguments.of("número em enderecoConfirmado",
                        post(corpo(desc, tel, "{\"enderecoInformado\":\"" + ENDERECO + "\",\"enderecoConfirmado\":1}"))),
                Arguments.of("string vazia em enderecoConfirmado",
                        post(corpo(desc, tel, "{\"enderecoInformado\":\"" + ENDERECO + "\",\"enderecoConfirmado\":\"\"}"))),
                Arguments.of("booleano textual em dispositivoNoLocal",
                        post(corpo(desc, tel, "{\"enderecoInformado\":\"" + ENDERECO + "\",\"dispositivoNoLocal\":\"false\"}"))),
                Arguments.of("número em dispositivoNoLocal",
                        post(corpo(desc, tel, "{\"enderecoInformado\":\"" + ENDERECO + "\",\"dispositivoNoLocal\":0}"))),
                Arguments.of("nome de metadado com caixa incorreta",
                        post(corpo(desc, tel, "{\"enderecoInformado\":\"" + ENDERECO + "\",\"PrecisaoMetros\":1}")))
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("representacoesInvalidasDasOrigens")
    void rejeitaRepresentacaoNaoLiteralDasOrigensCom400SemChamarOCasoDeUso(String nome, String localizacaoJson)
            throws Exception {
        MvcResult resultado = mockMvc.perform(post(corpo("\"" + DESCRICAO + "\"", "\"" + TELEFONE + "\"",
                        localizacaoJson)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(jsonPath("$.codigo").value("CORPO_INVALIDO"))
                .andReturn();

        assertInstanceOf(HttpMessageNotReadableException.class, resultado.getResolvedException());
        assertSomentePropriedadesDoProblema(resultado, Set.of("title", "status", "detail", "instance", "codigo"));
        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains("jackson"));
        assertFalse(corpo.contains("OrigemEndereco"));
        assertFalse(corpo.contains("OrigemCoordenadas"));
        assertFalse(corpo.contains("br.com.pavanello"));
        assertFalse(corpo.contains(ENDERECO));
        verifyNoInteractions(useCase);
    }

    static Stream<Arguments> representacoesInvalidasDasOrigens() {
        String endereco = "{\"enderecoInformado\":\"" + ENDERECO + "\",\"origemEndereco\":";
        String coordenadas = "{\"latitude\":1.5,\"longitude\":2.5,\"dispositivoNoLocal\":true,\"origemCoordenadas\":";
        return Stream.of(
                Arguments.of("origemEndereco ordinal textual 0", endereco + "\"0\"}"),
                Arguments.of("origemEndereco ordinal textual 1", endereco + "\"1\"}"),
                Arguments.of("origemEndereco ordinal textual 2", endereco + "\"2\"}"),
                Arguments.of("origemEndereco com espaços nas duas bordas", endereco + "\" MANUAL \"}"),
                Arguments.of("origemEndereco com espaço à direita", endereco + "\"MANUAL \"}"),
                Arguments.of("origemEndereco com espaço à esquerda", endereco + "\" MANUAL\"}"),
                Arguments.of("origemEndereco com tabulação na borda", endereco + "\"MANUAL\\t\"}"),
                Arguments.of("origemEndereco em minúsculas", endereco + "\"manual\"}"),
                Arguments.of("origemEndereco com caixa mista", endereco + "\"Sugestao\"}"),
                Arguments.of("origemEndereco string vazia", endereco + "\"\"}"),
                Arguments.of("origemEndereco somente espaços", endereco + "\"   \"}"),
                Arguments.of("origemEndereco número JSON 0", endereco + "0}"),
                Arguments.of("origemEndereco número JSON 1", endereco + "1}"),
                Arguments.of("origemEndereco número decimal", endereco + "1.0}"),
                Arguments.of("origemEndereco booleano true", endereco + "true}"),
                Arguments.of("origemEndereco booleano false", endereco + "false}"),
                Arguments.of("origemEndereco objeto", endereco + "{\"nome\":\"MANUAL\"}}"),
                Arguments.of("origemEndereco array", endereco + "[\"MANUAL\"]}"),
                Arguments.of("origemEndereco nome desconhecido", endereco + "\"GEOCODIFICADO\"}"),
                Arguments.of("origemCoordenadas ordinal textual 0", coordenadas + "\"0\"}"),
                Arguments.of("origemCoordenadas com espaços nas bordas", coordenadas + "\" DISPOSITIVO \"}"),
                Arguments.of("origemCoordenadas com espaço à direita", coordenadas + "\"DISPOSITIVO \"}"),
                Arguments.of("origemCoordenadas em minúsculas", coordenadas + "\"dispositivo\"}"),
                Arguments.of("origemCoordenadas string vazia", coordenadas + "\"\"}"),
                Arguments.of("origemCoordenadas número JSON", coordenadas + "0}"),
                Arguments.of("origemCoordenadas booleano", coordenadas + "true}"),
                Arguments.of("origemCoordenadas objeto", coordenadas + "{}}"),
                Arguments.of("origemCoordenadas array", coordenadas + "[\"DISPOSITIVO\"]}"),
                Arguments.of("origemCoordenadas nome desconhecido", coordenadas + "\"GPS\"}")
        );
    }

    @ParameterizedTest(name = "{0}/{1}")
    @MethodSource("errosDeDominio")
    void traduzOcorrenciaInvalidaExceptionEm422CopiandoSomenteCampoECodigo(String campo, String codigo)
            throws Exception {
        OcorrenciaInvalidaException erro = new OcorrenciaInvalidaException(campo, codigo);
        when(useCase.registrar(any())).thenThrow(erro);

        MvcResult resultado = mockMvc.perform(post(corpo(
                        "\"" + SENTINELA + "\"", "\"" + TELEFONE + "\"", LOCALIZACAO_VALIDA)))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.title").value("Dados da ocorrência inválidos"))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.detail").value("Revise o campo informado."))
                .andExpect(jsonPath("$.instance").value(ROTA))
                .andExpect(jsonPath("$.campo").value(campo))
                .andExpect(jsonPath("$.codigo").value(codigo))
                .andReturn();

        assertSame(erro, resultado.getResolvedException());
        assertSomentePropriedadesDoProblema(
                resultado, Set.of("title", "status", "detail", "instance", "campo", "codigo"));
        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains(SENTINELA));
        assertFalse(corpo.contains(TELEFONE));
        assertFalse(corpo.contains(DESCRICAO));
        assertFalse(corpo.contains(erro.getMessage()));
        assertFalse(corpo.contains("stackTrace"));
        assertFalse(corpo.contains("Exception"));
        assertFalse(corpo.contains("br.com.pavanello"));
        verify(useCase, times(1)).registrar(any());
    }

    static Stream<Arguments> errosDeDominio() {
        return Stream.of(
                Arguments.of(Ocorrencia.CAMPO_DESCRICAO, Ocorrencia.OBRIGATORIO),
                Arguments.of(Ocorrencia.CAMPO_DESCRICAO, Ocorrencia.TAMANHO_EXCEDIDO),
                Arguments.of(Ocorrencia.CAMPO_DESCRICAO, Ocorrencia.FORMATO_INVALIDO),
                Arguments.of(Ocorrencia.CAMPO_TELEFONE, Ocorrencia.OBRIGATORIO),
                Arguments.of(Ocorrencia.CAMPO_TELEFONE, Ocorrencia.FORMATO_INVALIDO),
                Arguments.of(Ocorrencia.CAMPO_LOCALIZACAO, Ocorrencia.OBRIGATORIO),
                Arguments.of(Localizacao.CAMPO, Localizacao.LOCALIZACAO_INSUFICIENTE),
                Arguments.of(Localizacao.CAMPO, Localizacao.COORDENADAS_INCOMPLETAS),
                Arguments.of(Localizacao.CAMPO_LATITUDE, Localizacao.FORA_DO_INTERVALO),
                Arguments.of(Localizacao.CAMPO_LONGITUDE, Localizacao.FORA_DO_INTERVALO),
                Arguments.of(Localizacao.CAMPO_ENDERECO, Localizacao.TAMANHO_EXCEDIDO),
                Arguments.of(Localizacao.CAMPO_ENDERECO, Localizacao.FORMATO_INVALIDO),
                Arguments.of(Localizacao.CAMPO_PRECISAO_METROS, Localizacao.FORA_DO_INTERVALO),
                Arguments.of(Localizacao.CAMPO_PRECISAO_METROS, Localizacao.METADADOS_INCOMPATIVEIS),
                Arguments.of(Localizacao.CAMPO_ORIGEM_COORDENADAS, Localizacao.METADADOS_INCOMPATIVEIS),
                Arguments.of(Localizacao.CAMPO_ORIGEM_ENDERECO, Localizacao.METADADOS_INCOMPATIVEIS),
                Arguments.of(Localizacao.CAMPO_ENDERECO_CONFIRMADO, Localizacao.METADADOS_INCOMPATIVEIS),
                Arguments.of(Localizacao.CAMPO_DISPOSITIVO_NO_LOCAL, Localizacao.METADADOS_INCOMPATIVEIS)
        );
    }

    @Test
    void rejeitaMidiaIncompativelComo415SemChamarOCasoDeUso() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                        .contentType(MediaType.TEXT_PLAIN)
                        .content(corpoValido().getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(header().string("Cache-Control", "no-store"));

        verifyNoInteractions(useCase);
    }

    @Test
    void rejeitaRequisicaoSemContentTypeComo415SemChamarOCasoDeUso() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA).content(corpoValido().getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isUnsupportedMediaType());

        verifyNoInteractions(useCase);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"GET", "PUT", "DELETE", "PATCH"})
    void negaMetodoIncompativelComo401AntesDeAlcancarOMapeamentoMvc(String metodo) throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.request(HttpMethod.valueOf(metodo), ROTA))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Allow"))
                .andExpect(header().string("Cache-Control", "no-store"));

        verifyNoInteractions(useCase);
    }

    @Test
    void rejeitaAcceptIncompativelComo406SemChamarOCasoDeUso() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_PLAIN)
                        .content(corpoValido().getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isNotAcceptable());

        verifyNoInteractions(useCase);
    }

    @Test
    void aceitaAcceptJsonExplicito() throws Exception {
        when(useCase.registrar(any())).thenReturn(resultado(REGISTRADA_EM));

        mockMvc.perform(MockMvcRequestBuilders.post(ROTA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .content(corpoValido().getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isCreated());
    }

    @Test
    void traduzFalhaInesperadaEm500GenericoPreservandoAExcecaoParaDiagnosticoInterno() throws Exception {
        IllegalStateException causa = new IllegalStateException(
                "jdbc:postgresql://interno/pre_hospitalar " + SENTINELA);
        FalhaSinteticaDoTeste falha = new FalhaSinteticaDoTeste("detalhe interno " + SENTINELA + " " + TELEFONE, causa);
        when(useCase.registrar(any())).thenThrow(falha);

        MvcResult resultado = mockMvc.perform(post(corpoValido()))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(PROBLEM_JSON))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.title").value("Erro interno"))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.detail").value("Não foi possível processar a requisição."))
                .andExpect(jsonPath("$.instance").value(ROTA))
                .andExpect(jsonPath("$.codigo").value("ERRO_INTERNO"))
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.registradaEm").doesNotExist())
                .andReturn();

        assertSame(falha, resultado.getResolvedException());
        assertSame(causa, resultado.getResolvedException().getCause());
        assertSomentePropriedadesDoProblema(resultado, Set.of("title", "status", "detail", "instance", "codigo"));
        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains(SENTINELA));
        assertFalse(corpo.contains("jdbc"));
        assertFalse(corpo.contains("FalhaSinteticaDoTeste"));
        assertFalse(corpo.contains("IllegalStateException"));
        assertFalse(corpo.contains(TELEFONE));
        assertFalse(corpo.contains("stackTrace"));
    }

    @Test
    void naoClassificaFalhaDePersistenciaComo422() throws Exception {
        DataIntegrityViolationException falha = new DataIntegrityViolationException(
                "violação sintética de pk_ocorrencias " + SENTINELA);
        when(useCase.registrar(any())).thenThrow(falha);

        MvcResult resultado = mockMvc.perform(post(corpoValido()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.codigo").value("ERRO_INTERNO"))
                .andReturn();

        assertSame(falha, resultado.getResolvedException());
        String corpo = resultado.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(corpo.contains("pk_ocorrencias"));
        assertFalse(corpo.contains(SENTINELA));
    }

    @Test
    void naoRegistraEmLogOsDadosDaRequisicaoNemAsMensagensDeCausasInternas(CapturedOutput saida) throws Exception {
        when(useCase.registrar(any())).thenThrow(new FalhaSinteticaDoTeste(
                "detalhe interno " + SENTINELA, new IllegalStateException("causa " + SENTINELA)));

        mockMvc.perform(post(corpo("\"" + SENTINELA + "\"", "\"" + TELEFONE + "\"", LOCALIZACAO_VALIDA)))
                .andExpect(status().isInternalServerError());
        mockMvc.perform(post("{\"descricao\":\"" + SENTINELA + "\","))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("{\"" + SENTINELA + "\":1}"))
                .andExpect(status().isBadRequest());

        assertTrue(saida.getAll().contains("FalhaSinteticaDoTeste"));
        assertFalse(saida.getAll().contains(SENTINELA), saida::getAll);
        assertFalse(saida.getAll().contains(TELEFONE), saida::getAll);
    }

    private static void assertSomentePropriedadesDoProblema(MvcResult resultado, Set<String> obrigatorias)
            throws Exception {
        Map<String, Object> propriedades = JsonPath.read(
                resultado.getResponse().getContentAsString(StandardCharsets.UTF_8), "$");

        assertTrue(propriedades.keySet().containsAll(obrigatorias), propriedades.keySet().toString());
        assertTrue(PROPRIEDADES_PERMITIDAS_DO_PROBLEMA.containsAll(propriedades.keySet()),
                propriedades.keySet().toString());
    }

    private RegistrarOcorrenciaCommand comandoRecebido() {
        ArgumentCaptor<RegistrarOcorrenciaCommand> captor = ArgumentCaptor.forClass(RegistrarOcorrenciaCommand.class);
        verify(useCase, times(1)).registrar(captor.capture());
        return captor.getValue();
    }

    private static RegistrarOcorrenciaResult resultado(Instant registradaEm) {
        return new RegistrarOcorrenciaResult(new OcorrenciaId(ID), StatusOcorrencia.RECEBIDA, registradaEm);
    }

    private static MockHttpServletRequestBuilder post(String corpoJson) {
        return MockMvcRequestBuilders.post(ROTA)
                .contentType(MediaType.APPLICATION_JSON)
                .content(corpoJson.getBytes(StandardCharsets.UTF_8));
    }

    private static MockHttpServletRequestBuilder requisicaoSemCorpo() {
        return MockMvcRequestBuilders.post(ROTA).contentType(MediaType.APPLICATION_JSON);
    }

    private static String corpoValido() {
        return corpo("\"" + DESCRICAO + "\"", "\"" + TELEFONE + "\"", LOCALIZACAO_VALIDA);
    }

    private static String corpo(String descricaoJson, String telefoneJson, String localizacaoJson) {
        return "{\"descricao\":" + descricaoJson
                + ",\"telefoneContato\":" + telefoneJson
                + ",\"localizacao\":" + localizacaoJson + "}";
    }

    static final class FalhaSinteticaDoTeste extends RuntimeException {

        FalhaSinteticaDoTeste(String mensagem, Throwable causa) {
            super(mensagem, causa);
        }
    }
}
