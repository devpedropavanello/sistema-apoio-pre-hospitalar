package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.serialization;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OrigemRelato;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RelatoEstruturadoResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.EstadoInformacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.InformacaoRelatada;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemInformacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.RelatoEstruturado;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RelatoEstruturadoJsonMapperTest {

    private static final int LIMITE_BYTES = 64 * 1024;
    private static final OcorrenciaId ID = new OcorrenciaId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
    private static final Instant PROCESSADO_EM = Instant.parse("2026-10-25T00:00:00Z");
    private static final OrigemInformacao ORIGEM = OrigemInformacao.ESTRUTURACAO_MANUAL;
    private static final String PONTO_SUPLEMENTAR = Character.toString(0x1F600);

    private static final String VERSAO_OK = "1";
    private static final String ID_OK = "\"00000000-0000-0000-0000-000000000001\"";
    private static final String ORIGEM_RELATO_OK = "\"DESCRICAO_OCORRENCIA\"";
    private static final String INSTANTE_OK = "\"2026-10-25T00:00:00Z\"";
    private static final String QUEIXA_OK =
            "{\"estado\":\"INFORMADO\",\"valor\":\"Relato sintético\",\"origem\":\"ESTRUTURACAO_MANUAL\"}";

    private final RelatoEstruturadoJsonMapper mapper = new RelatoEstruturadoJsonMapper();
    private final JsonMapper leitorDeReferencia = JsonMapper.builder().build();

    private static String json(String versao, String id, String origem, String instante, String informacoes) {
        List<String> campos = new ArrayList<>();
        adicionar(campos, "versaoContrato", versao);
        adicionar(campos, "ocorrenciaId", id);
        adicionar(campos, "origemRelato", origem);
        adicionar(campos, "processadoEm", instante);
        adicionar(campos, "informacoes", informacoes);
        return "{" + String.join(",", campos) + "}";
    }

    private static void adicionar(List<String> campos, String nome, String valor) {
        if (valor != null) {
            campos.add("\"" + nome + "\":" + valor);
        }
    }

    private static String valido() {
        return comQueixa(QUEIXA_OK);
    }

    private static String comQueixa(String queixa) {
        return comInformacoes("{\"queixaPrincipal\":" + queixa + "}");
    }

    private static String comInformacoes(String informacoes) {
        return json(VERSAO_OK, ID_OK, ORIGEM_RELATO_OK, INSTANTE_OK, informacoes);
    }

    private static String comVersao(String versao) {
        return json(versao, ID_OK, ORIGEM_RELATO_OK, INSTANTE_OK, "{}");
    }

    private static String comId(String id) {
        return json(VERSAO_OK, id, ORIGEM_RELATO_OK, INSTANTE_OK, "{}");
    }

    private static String comOrigemRelato(String origem) {
        return json(VERSAO_OK, ID_OK, origem, INSTANTE_OK, "{}");
    }

    private static String comInstante(String instante) {
        return json(VERSAO_OK, ID_OK, ORIGEM_RELATO_OK, instante, "{}");
    }

    private static RelatoEstruturadoResult resultadoCom(InformacaoRelatada queixa) {
        return new RelatoEstruturadoResult(
                ID, OrigemRelato.DESCRICAO_OCORRENCIA, PROCESSADO_EM, RelatoEstruturado.create(queixa));
    }

    private static InformacaoRelatada informado(String valor) {
        return InformacaoRelatada.create(EstadoInformacao.INFORMADO, valor, ORIGEM);
    }

    private static void assertInvalida(String campo, String codigo, Executable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao);
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    private void assertDesserializacaoInvalida(String campo, String codigo, String documento) {
        assertInvalida(campo, codigo, () -> mapper.desserializar(documento));
    }

    private JsonNode arvore(String documento) {
        return leitorDeReferencia.readTree(documento);
    }

    @Test
    void serializaQueixaInformada() {
        String documento = mapper.serializar(resultadoCom(informado("Relato sintético")));
        assertEquals(arvore("""
                {
                  "versaoContrato": 1,
                  "ocorrenciaId": "00000000-0000-0000-0000-000000000001",
                  "origemRelato": "DESCRICAO_OCORRENCIA",
                  "processadoEm": "2026-10-25T00:00:00Z",
                  "informacoes": {
                    "queixaPrincipal": {
                      "estado": "INFORMADO",
                      "valor": "Relato sintético",
                      "origem": "ESTRUTURACAO_MANUAL"
                    }
                  }
                }
                """), arvore(documento));
    }

    @Test
    void serializaQueixaNaoInformadaSemValorNemOrigem() {
        String documento = mapper.serializar(resultadoCom(
                InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, null)));
        assertEquals(arvore("{\"estado\":\"NAO_INFORMADO\"}"),
                arvore(documento).get("informacoes").get("queixaPrincipal"));
    }

    @Test
    void serializaQueixaDesconhecidaComOrigemESemValor() {
        String documento = mapper.serializar(resultadoCom(
                InformacaoRelatada.create(EstadoInformacao.DESCONHECIDO, null, ORIGEM)));
        assertEquals(arvore("{\"estado\":\"DESCONHECIDO\",\"origem\":\"ESTRUTURACAO_MANUAL\"}"),
                arvore(documento).get("informacoes").get("queixaPrincipal"));
    }

    static Stream<InformacaoRelatada> queixasDeTodosOsEstados() {
        return Stream.of(
                InformacaoRelatada.create(EstadoInformacao.INFORMADO, "Dor no peito " + PONTO_SUPLEMENTAR, ORIGEM),
                InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, null),
                InformacaoRelatada.create(EstadoInformacao.DESCONHECIDO, null, ORIGEM));
    }

    @ParameterizedTest
    @MethodSource("queixasDeTodosOsEstados")
    void preservaOResultadoNoRoundTrip(InformacaoRelatada queixa) {
        RelatoEstruturadoResult original = resultadoCom(queixa);
        assertEquals(original, mapper.desserializar(mapper.serializar(original)));
    }

    @Test
    void serializaSomenteOsCamposDoContratoSemDadosPessoais() {
        JsonNode raiz = arvore(mapper.serializar(resultadoCom(informado("Relato sintético"))));
        assertAll(
                () -> assertEquals(
                        Set.of("versaoContrato", "ocorrenciaId", "origemRelato", "processadoEm", "informacoes"),
                        Set.copyOf(raiz.propertyNames())),
                () -> assertEquals(Set.of("queixaPrincipal"), Set.copyOf(raiz.get("informacoes").propertyNames())),
                () -> assertEquals(
                        Set.of("estado", "valor", "origem"),
                        Set.copyOf(raiz.get("informacoes").get("queixaPrincipal").propertyNames())));
    }

    @Test
    void naoSerializaDocumentoAcimaDoLimite() {
        RelatoEstruturadoJsonMapper mapperComLimiteBaixo = new RelatoEstruturadoJsonMapper(50);
        assertInvalida("documento", "TAMANHO_EXCEDIDO",
                () -> mapperComLimiteBaixo.serializar(resultadoCom(informado("Relato sintético"))));
    }

    @Test
    void rejeitaSerializacaoDeResultadoNulo() {
        assertThrows(NullPointerException.class, () -> mapper.serializar(null));
    }

    @ParameterizedTest
    @ValueSource(strings = { "{", "{\"versaoContrato\":", "isto não é json", "{'versaoContrato':1}", "{\"a\":1,}" })
    void rejeitaJsonMalformado(String documento) {
        assertDesserializacaoInvalida("documento", "ESTRUTURA_INVALIDA", documento);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", "   ", "\n", "null", "[]", "\"texto\"", "123", "true" })
    void rejeitaDocumentoVazioNuloOuQueNaoEObjeto(String documento) {
        assertDesserializacaoInvalida("documento", "ESTRUTURA_INVALIDA", documento);
    }

    @Test
    void aceitaEspacosEmBrancoAposODocumento() {
        assertDoesNotThrow(() -> mapper.desserializar(valido() + " \n\t "));
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", " x", "[]", "}", "null" })
    void rejeitaConteudoAdicionalAposODocumento(String sufixo) {
        assertDesserializacaoInvalida("documento", "ESTRUTURA_INVALIDA", valido() + sufixo);
    }

    static Stream<String> documentosComChaveDuplicada() {
        return Stream.of(
                "{\"versaoContrato\":1,\"versaoContrato\":1,\"ocorrenciaId\":" + ID_OK
                        + ",\"origemRelato\":" + ORIGEM_RELATO_OK + ",\"processadoEm\":" + INSTANTE_OK
                        + ",\"informacoes\":{}}",
                comInformacoes("{\"queixaPrincipal\":" + QUEIXA_OK + ",\"queixaPrincipal\":" + QUEIXA_OK + "}"),
                comQueixa("{\"estado\":\"NAO_INFORMADO\",\"estado\":\"NAO_INFORMADO\"}"));
    }

    @ParameterizedTest
    @MethodSource("documentosComChaveDuplicada")
    void rejeitaChavesDuplicadasEmQualquerNivel(String documento) {
        assertDesserializacaoInvalida("documento", "ESTRUTURA_INVALIDA", documento);
    }

    static Stream<Arguments> documentosComPropriedadeDesconhecida() {
        return Stream.of(
                Arguments.of("documento", valido().replaceFirst("\\{", "{\"telefoneContato\":\"+5511999999999\",")),
                Arguments.of("informacoes", comInformacoes(
                        "{\"queixaPrincipal\":" + QUEIXA_OK + ",\"localizacao\":{}}")),
                Arguments.of("informacoes.queixaPrincipal", comQueixa(
                        "{\"estado\":\"NAO_INFORMADO\",\"gravidade\":\"VERMELHO\"}")));
    }

    @ParameterizedTest
    @MethodSource("documentosComPropriedadeDesconhecida")
    void rejeitaPropriedadesDesconhecidasEmQualquerNivel(String campo, String documento) {
        assertInvalida(campo, "ESTRUTURA_INVALIDA", () -> mapper.desserializar(documento));
    }

    @Test
    void rejeitaVersaoAusenteOuNula() {
        assertAll(
                () -> assertDesserializacaoInvalida("versaoContrato", "OBRIGATORIO", comVersao(null)),
                () -> assertDesserializacaoInvalida("versaoContrato", "OBRIGATORIO", comVersao("null")));
    }

    @ParameterizedTest
    @ValueSource(strings = { "0", "2", "-1", "100000000000" })
    void rejeitaVersaoDiferenteDeUm(String versao) {
        assertDesserializacaoInvalida("versaoContrato", "VERSAO_NAO_SUPORTADA", comVersao(versao));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\"1\"", "1.0", "1e0", "true", "[1]", "{}" })
    void rejeitaVersaoComTipoIncorretoSemCoercao(String versao) {
        assertDesserializacaoInvalida("versaoContrato", "TIPO_INVALIDO", comVersao(versao));
    }

    @Test
    void verificaAVersaoAntesDasDemaisPropriedades() {
        assertDesserializacaoInvalida("versaoContrato", "VERSAO_NAO_SUPORTADA",
                "{\"versaoContrato\":2,\"campoDaVersaoFutura\":true}");
    }

    @Test
    void rejeitaIdentificadorAusenteOuNulo() {
        assertAll(
                () -> assertDesserializacaoInvalida("ocorrenciaId", "OBRIGATORIO", comId(null)),
                () -> assertDesserializacaoInvalida("ocorrenciaId", "OBRIGATORIO", comId("null")));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\"\"", "\"abc\"", "\"1-1-1-1-1\"", "\"00000000-0000-0000-0000-00000000000g\"",
            "\"00000000000000000000000000000001\"", "\" 00000000-0000-0000-0000-000000000001\"" })
    void rejeitaIdentificadorComFormatoInvalido(String id) {
        assertDesserializacaoInvalida("ocorrenciaId", "FORMATO_INVALIDO", comId(id));
    }

    @ParameterizedTest
    @ValueSource(strings = { "1", "true", "[]", "{}" })
    void rejeitaIdentificadorComTipoIncorreto(String id) {
        assertDesserializacaoInvalida("ocorrenciaId", "TIPO_INVALIDO", comId(id));
    }

    @Test
    void rejeitaOrigemDoRelatoAusenteOuNula() {
        assertAll(
                () -> assertDesserializacaoInvalida("origemRelato", "OBRIGATORIO", comOrigemRelato(null)),
                () -> assertDesserializacaoInvalida("origemRelato", "OBRIGATORIO", comOrigemRelato("null")));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\"\"", "\"AUDIO\"", "\"IA\"", "\"descricao_ocorrencia\"", "\"ESTRUTURACAO_MANUAL\"" })
    void rejeitaOrigemDoRelatoInvalida(String origem) {
        assertDesserializacaoInvalida("origemRelato", "FORMATO_INVALIDO", comOrigemRelato(origem));
    }

    @ParameterizedTest
    @ValueSource(strings = { "1", "false", "[]" })
    void rejeitaOrigemDoRelatoComTipoIncorreto(String origem) {
        assertDesserializacaoInvalida("origemRelato", "TIPO_INVALIDO", comOrigemRelato(origem));
    }

    @Test
    void rejeitaInstanteAusenteOuNulo() {
        assertAll(
                () -> assertDesserializacaoInvalida("processadoEm", "OBRIGATORIO", comInstante(null)),
                () -> assertDesserializacaoInvalida("processadoEm", "OBRIGATORIO", comInstante("null")));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\"\"", "\"ontem\"", "\"2026-13-01T00:00:00Z\"", "\"2026-02-30T00:00:00Z\"",
            "\"2026-10-25\"", "\"2026-10-25T00:00:00\"", "\"2026-10-25T00:00:00+00:00\"",
            "\"2026-10-24T21:00:00-03:00\"", "\"2026-10-25t00:00:00z\"", "\" 2026-10-25T00:00:00Z\"" })
    void rejeitaInstanteInvalidoOuSemReferenciaUtc(String instante) {
        assertDesserializacaoInvalida("processadoEm", "FORMATO_INVALIDO", comInstante(instante));
    }

    @ParameterizedTest
    @ValueSource(strings = { "1792886400", "1792886400.5", "true", "{}" })
    void rejeitaInstanteComTipoIncorreto(String instante) {
        assertDesserializacaoInvalida("processadoEm", "TIPO_INVALIDO", comInstante(instante));
    }

    @Test
    void preservaMicrossegundosNaDesserializacaoENaSerializacao() {
        RelatoEstruturadoResult lido = mapper.desserializar(comInstante("\"2026-10-25T00:00:00.123456Z\""));
        String escrito = mapper.serializar(lido);
        assertAll(
                () -> assertEquals(Instant.parse("2026-10-25T00:00:00.123456Z"), lido.processadoEm()),
                () -> assertEquals(123_456_000, lido.processadoEm().getNano()),
                () -> assertEquals("2026-10-25T00:00:00.123456Z", arvore(escrito).get("processadoEm").stringValue()));
    }

    static Stream<Arguments> instantesValidosComSerializacaoEsperada() {
        return Stream.of(
                Arguments.of("2026-10-25T00:00:00Z", "2026-10-25T00:00:00Z"),
                Arguments.of("2026-10-25T00:00:00.123Z", "2026-10-25T00:00:00.123Z"),
                Arguments.of("2026-10-25T00:00:00.123456Z", "2026-10-25T00:00:00.123456Z"),
                Arguments.of("2026-10-25T00:00:00.000001Z", "2026-10-25T00:00:00.000001Z"),
                Arguments.of("2026-10-25T00:00:00.123456000Z", "2026-10-25T00:00:00.123456Z"));
    }

    @ParameterizedTest
    @MethodSource("instantesValidosComSerializacaoEsperada")
    void aceitaInstanteComPrecisaoAteMicrossegundosEPreservaNoRoundTrip(String texto, String serializado) {
        RelatoEstruturadoResult lido = mapper.desserializar(comInstante("\"" + texto + "\""));
        String escrito = mapper.serializar(lido);
        assertAll(
                () -> assertEquals(Instant.parse(texto), lido.processadoEm()),
                () -> assertEquals(serializado, arvore(escrito).get("processadoEm").stringValue()),
                () -> assertEquals(lido, mapper.desserializar(escrito)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"2026-10-25T00:00:00.123456789Z\"",
            "\"2026-10-25T00:00:00.000000001Z\"",
            "\"2026-10-25T00:00:00.123456001Z\"",
            "\"2026-10-25T00:00:00.999999999Z\"" })
    void rejeitaInstanteComPrecisaoSuperiorAMicrossegundos(String instante) {
        assertDesserializacaoInvalida("processadoEm", "FORMATO_INVALIDO", comInstante(instante));
    }

    @Test
    void naoExpoeDocumentoNaMensagemDeErroDePrecisaoDoInstante() {
        String documento = json(VERSAO_OK, ID_OK, ORIGEM_RELATO_OK, "\"2026-10-25T00:00:00.123456789Z\"",
                "{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"valor\":\"SEGREDO-CLINICO\","
                        + "\"origem\":\"ESTRUTURACAO_MANUAL\"}}");
        OcorrenciaInvalidaException e = assertThrows(
                OcorrenciaInvalidaException.class, () -> mapper.desserializar(documento));
        assertAll(
                () -> assertEquals("Campo 'processadoEm' inválido: FORMATO_INVALIDO", e.getMessage()),
                () -> assertFalse(e.getMessage().contains("SEGREDO")),
                () -> assertFalse(e.getMessage().contains("123456789")),
                () -> assertNull(e.getCause()));
    }

    @Test
    void serializaInstanteSemFracaoQuandoNaoHaPrecisaoSubsegundo() {
        String escrito = mapper.serializar(resultadoCom(informado("Relato sintético")));
        assertEquals("2026-10-25T00:00:00Z", arvore(escrito).get("processadoEm").stringValue());
    }

    @Test
    void rejeitaInformacoesAusentesOuNulas() {
        assertAll(
                () -> assertDesserializacaoInvalida("informacoes", "OBRIGATORIO", comInformacoes(null)),
                () -> assertDesserializacaoInvalida("informacoes", "OBRIGATORIO", comInformacoes("null")));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\"texto\"", "1", "true", "[]" })
    void rejeitaInformacoesQueNaoSejamObjeto(String informacoes) {
        assertDesserializacaoInvalida("informacoes", "TIPO_INVALIDO", comInformacoes(informacoes));
    }

    @Test
    void trataQueixaPrincipalAusenteComoNaoInformada() {
        RelatoEstruturadoResult lido = mapper.desserializar(comInformacoes("{}"));
        assertEquals(
                InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, null),
                lido.informacoes().queixaPrincipal());
    }

    @Test
    void trataQueixaPrincipalNulaComoNaoInformada() {
        RelatoEstruturadoResult lido = mapper.desserializar(comQueixa("null"));
        assertEquals(
                InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, null),
                lido.informacoes().queixaPrincipal());
    }

    @Test
    void serializaQueixaPrincipalAusenteComoObjetoExplicito() {
        RelatoEstruturadoResult lido = mapper.desserializar(comInformacoes("{}"));
        assertEquals(
                arvore("{\"estado\":\"NAO_INFORMADO\"}"),
                arvore(mapper.serializar(lido)).get("informacoes").get("queixaPrincipal"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\"texto\"", "1", "true", "[]" })
    void rejeitaQueixaPrincipalQueNaoSejaObjeto(String queixa) {
        assertDesserializacaoInvalida("informacoes.queixaPrincipal", "TIPO_INVALIDO", comQueixa(queixa));
    }

    @Test
    void rejeitaEstadoAusenteOuNuloDentroDaInformacao() {
        assertAll(
                () -> assertDesserializacaoInvalida("informacoes.queixaPrincipal.estado", "OBRIGATORIO",
                        comQueixa("{}")),
                () -> assertDesserializacaoInvalida("informacoes.queixaPrincipal.estado", "OBRIGATORIO",
                        comQueixa("{\"valor\":\"Relato sintético\",\"origem\":\"ESTRUTURACAO_MANUAL\"}")),
                () -> assertDesserializacaoInvalida("informacoes.queixaPrincipal.estado", "OBRIGATORIO",
                        comQueixa("{\"estado\":null,\"valor\":\"Relato sintético\"}")));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\"\"", "\"TALVEZ\"", "\"informado\"", "\"NEGADO\"" })
    void rejeitaEstadoInvalido(String estado) {
        assertDesserializacaoInvalida("informacoes.queixaPrincipal.estado", "FORMATO_INVALIDO",
                comQueixa("{\"estado\":" + estado + "}"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "1", "true", "[]", "{}" })
    void rejeitaEstadoComTipoIncorreto(String estado) {
        assertDesserializacaoInvalida("informacoes.queixaPrincipal.estado", "TIPO_INVALIDO",
                comQueixa("{\"estado\":" + estado + "}"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "1", "true", "[\"x\"]", "{}" })
    void rejeitaValorComTipoIncorretoSemCoercao(String valor) {
        assertDesserializacaoInvalida("informacoes.queixaPrincipal.valor", "TIPO_INVALIDO",
                comQueixa("{\"estado\":\"INFORMADO\",\"valor\":" + valor + ",\"origem\":\"ESTRUTURACAO_MANUAL\"}"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "\"\"", "\"AUDIO\"", "\"IA\"", "\"estruturacao_manual\"" })
    void rejeitaOrigemDaInformacaoInvalida(String origem) {
        assertDesserializacaoInvalida("informacoes.queixaPrincipal.origem", "FORMATO_INVALIDO",
                comQueixa("{\"estado\":\"DESCONHECIDO\",\"origem\":" + origem + "}"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "1", "false", "[]" })
    void rejeitaOrigemDaInformacaoComTipoIncorreto(String origem) {
        assertDesserializacaoInvalida("informacoes.queixaPrincipal.origem", "TIPO_INVALIDO",
                comQueixa("{\"estado\":\"DESCONHECIDO\",\"origem\":" + origem + "}"));
    }

    static Stream<Arguments> combinacoesContraditorias() {
        return Stream.of(
                Arguments.of("valor", "COMBINACAO_INVALIDA",
                        "{\"estado\":\"NAO_INFORMADO\",\"valor\":\"Relato sintético\"}"),
                Arguments.of("origem", "COMBINACAO_INVALIDA",
                        "{\"estado\":\"NAO_INFORMADO\",\"origem\":\"ESTRUTURACAO_MANUAL\"}"),
                Arguments.of("valor", "COMBINACAO_INVALIDA",
                        "{\"estado\":\"DESCONHECIDO\",\"valor\":\"Relato sintético\","
                                + "\"origem\":\"ESTRUTURACAO_MANUAL\"}"),
                Arguments.of("origem", "OBRIGATORIO", "{\"estado\":\"DESCONHECIDO\"}"),
                Arguments.of("valor", "OBRIGATORIO",
                        "{\"estado\":\"INFORMADO\",\"origem\":\"ESTRUTURACAO_MANUAL\"}"),
                Arguments.of("valor", "OBRIGATORIO",
                        "{\"estado\":\"INFORMADO\",\"valor\":null,\"origem\":\"ESTRUTURACAO_MANUAL\"}"),
                Arguments.of("origem", "OBRIGATORIO",
                        "{\"estado\":\"INFORMADO\",\"valor\":\"Relato sintético\"}"));
    }

    @ParameterizedTest
    @MethodSource("combinacoesContraditorias")
    void aplicaAsRegrasDeCombinacaoDoDominioComCaminhoCompleto(String campo, String codigo, String queixa) {
        assertDesserializacaoInvalida("informacoes.queixaPrincipal." + campo, codigo, comQueixa(queixa));
    }

    @Test
    void trataValorEOrigemNulosComoAusentesQuandoNaoInformado() {
        RelatoEstruturadoResult lido = mapper.desserializar(
                comQueixa("{\"estado\":\"NAO_INFORMADO\",\"valor\":null,\"origem\":null}"));
        assertEquals(EstadoInformacao.NAO_INFORMADO, lido.informacoes().queixaPrincipal().estado());
    }

    @Test
    void rejeitaTextoVazioOuApenasEspacos() {
        assertAll(
                () -> assertDesserializacaoInvalida("informacoes.queixaPrincipal.valor", "OBRIGATORIO",
                        comQueixa(informadoComValor("\"\""))),
                () -> assertDesserializacaoInvalida("informacoes.queixaPrincipal.valor", "OBRIGATORIO",
                        comQueixa(informadoComValor("\"  \\t\""))));
    }

    @Test
    void aceitaTextoNoLimiteERejeitaTextoExcessivo() {
        assertAll(
                () -> assertEquals(4000, mapper.desserializar(
                        comQueixa(informadoComValor("\"" + "a".repeat(4000) + "\"")))
                        .informacoes().queixaPrincipal().valor().orElseThrow().length()),
                () -> assertDesserializacaoInvalida("informacoes.queixaPrincipal.valor", "TAMANHO_EXCEDIDO",
                        comQueixa(informadoComValor("\"" + "a".repeat(4001) + "\""))));
    }

    @Test
    void rejeitaCaractereNuloNoTexto() {
        assertDesserializacaoInvalida("informacoes.queixaPrincipal.valor", "FORMATO_INVALIDO",
                comQueixa(informadoComValor("\"dor\\u0000no peito\"")));
    }

    @Test
    void aceitaUnicodeSuplementarContandoPontosDeCodigo() {
        String textoNoLimite = PONTO_SUPLEMENTAR.repeat(4000);
        RelatoEstruturadoResult lido = mapper.desserializar(
                comQueixa(informadoComValor("\"" + textoNoLimite + "\"")));
        assertAll(
                () -> assertEquals(Optional.of(textoNoLimite), lido.informacoes().queixaPrincipal().valor()),
                () -> assertDesserializacaoInvalida("informacoes.queixaPrincipal.valor", "TAMANHO_EXCEDIDO",
                        comQueixa(informadoComValor("\"" + PONTO_SUPLEMENTAR.repeat(4001) + "\""))),
                () -> assertEquals(lido, mapper.desserializar(mapper.serializar(lido))));
    }

    @Test
    void aceitaDocumentoExatamenteNoLimiteDeBytes() {
        String documento = valido();
        String noLimite = documento + " ".repeat(LIMITE_BYTES - bytes(documento));
        assertAll(
                () -> assertEquals(LIMITE_BYTES, bytes(noLimite)),
                () -> assertDoesNotThrow(() -> mapper.desserializar(noLimite)));
    }

    @Test
    void rejeitaDocumentoUmByteAcimaDoLimite() {
        String documento = valido();
        String acimaDoLimite = documento + " ".repeat(LIMITE_BYTES + 1 - bytes(documento));
        assertAll(
                () -> assertEquals(LIMITE_BYTES + 1, bytes(acimaDoLimite)),
                () -> assertDesserializacaoInvalida("documento", "TAMANHO_EXCEDIDO", acimaDoLimite));
    }

    @Test
    void medeOLimiteEmBytesUtf8EmVezDeCaracteres() {
        String documento = "{\"x\":\"" + "é".repeat(LIMITE_BYTES / 2 + 10) + "\"}";
        assertAll(
                () -> assertTrue(documento.length() < LIMITE_BYTES),
                () -> assertTrue(bytes(documento) > LIMITE_BYTES),
                () -> assertDesserializacaoInvalida("documento", "TAMANHO_EXCEDIDO", documento));
    }

    @Test
    void rejeitaAninhamentoExcessivoSemExporErroInterno() {
        String documento = "{\"informacoes\":" + "[".repeat(5000);
        assertDesserializacaoInvalida("documento", "ESTRUTURA_INVALIDA", documento);
    }

    static Stream<String> documentosInvalidosComConteudoSensivel() {
        return Stream.of(
                "{\"segredo-clinico\":\"SEGREDO\"",
                comQueixa("{\"estado\":\"NAO_INFORMADO\",\"valor\":\"SEGREDO-CLINICO\"}"),
                comQueixa("{\"estado\":\"INFORMADO\",\"valor\":\"SEGREDO-CLINICO\",\"origem\":\"SEGREDO-ORIGEM\"}"),
                comInformacoes("{\"SEGREDO-PROPRIEDADE\":\"SEGREDO-CLINICO\"}"),
                comId("\"SEGREDO-UUID\""),
                comInstante("\"SEGREDO-INSTANTE\""),
                comOrigemRelato("\"SEGREDO-ORIGEM-RELATO\""),
                comQueixa("{\"estado\":\"SEGREDO-ESTADO\"}"),
                comQueixa("{\"estado\":\"INFORMADO\",\"valor\":\"SEGREDO-CLINICO\\u0000\","
                        + "\"origem\":\"ESTRUTURACAO_MANUAL\"}"));
    }

    @ParameterizedTest
    @MethodSource("documentosInvalidosComConteudoSensivel")
    void naoExpoeConteudoDoDocumentoNasMensagensDeErro(String documento) {
        OcorrenciaInvalidaException e = assertThrows(
                OcorrenciaInvalidaException.class, () -> mapper.desserializar(documento));
        assertAll(
                () -> assertNotNull(e.getMessage()),
                () -> assertFalse(e.getMessage().contains("SEGREDO")),
                () -> assertFalse(e.getCampo().contains("SEGREDO")),
                () -> assertFalse(e.getCodigo().contains("SEGREDO")),
                () -> assertNull(e.getCause()));
    }

    private static int bytes(String texto) {
        return texto.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String informadoComValor(String valorJson) {
        return "{\"estado\":\"INFORMADO\",\"valor\":" + valorJson + ",\"origem\":\"ESTRUTURACAO_MANUAL\"}";
    }
}
