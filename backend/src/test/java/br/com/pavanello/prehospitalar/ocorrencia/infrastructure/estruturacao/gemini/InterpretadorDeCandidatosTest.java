package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ExtracaoRelatoInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.EstadoQueixaPrincipal;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ExtracaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InterpretadorDeCandidatosTest {

    private static final String SEM_ACHADOS =
            "{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[],\"ambiguidades\":[]}";

    private static ExtracaoRelato interpretar(String json) {
        return InterpretadorDeCandidatos.interpretar(json.getBytes(StandardCharsets.UTF_8));
    }

    private static ExtracaoRelatoInvalidaException falha(String json) {
        return assertThrows(ExtracaoRelatoInvalidaException.class, () -> interpretar(json));
    }

    private static void assertFalha(String json, String campo, String codigo) {
        ExtracaoRelatoInvalidaException erro = falha(json);
        assertAll(
                () -> assertEquals(campo, erro.getCampo()),
                () -> assertEquals(codigo, erro.getCodigo()));
    }

    private static String comAchado(String achado) {
        return "{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[" + achado
                + "],\"ambiguidades\":[]}";
    }

    private static String comCitacoes(String citacoes) {
        return comAchado("{\"codigo\":\"SANGRAMENTO\",\"estado\":\"AFIRMADO\",\"citacoes\":" + citacoes + "}");
    }

    private static String preenchidoAte(String json, int bytes) {
        return json + " ".repeat(bytes - json.getBytes(StandardCharsets.UTF_8).length);
    }

    @Test
    void relatoSemAchadosProduzCandidatoVazioComQueixaNaoInformada() {
        ExtracaoRelato extracao = interpretar(SEM_ACHADOS);

        assertAll(
                () -> assertEquals(EstadoQueixaPrincipal.NAO_INFORMADO, extracao.queixaPrincipal().estado()),
                () -> assertTrue(extracao.queixaPrincipal().citacoes().isEmpty()),
                () -> assertTrue(extracao.achados().isEmpty()),
                () -> assertTrue(extracao.ambiguidades().isEmpty()));
    }

    @Test
    void interpretaDeclaracoesAfirmativaNegativaEDesconhecimentoComCitacoesLiterais() {
        String json = """
                {"queixaPrincipal":{"estado":"INFORMADO","citacoes":["caiu da moto"]},
                 "achados":[
                  {"codigo":"SANGRAMENTO","estado":"AFIRMADO","citacoes":["sangrando muito da perna"]},
                  {"codigo":"DIFICULDADE_RESPIRATORIA","estado":"NEGADO_EXPLICITAMENTE","citacoes":["não tem falta de ar"]},
                  {"codigo":"ALTERACAO_RESPONSIVIDADE","estado":"DESCONHECIDO","citacoes":["Não sei se desmaiou"]}],
                 "ambiguidades":[{"codigo":"SANGRAMENTO","citacoes":["um pouco de sangue talvez"]}]}""";

        ExtracaoRelato extracao = interpretar(json);

        assertAll(
                () -> assertEquals(EstadoQueixaPrincipal.INFORMADO, extracao.queixaPrincipal().estado()),
                () -> assertEquals(List.of("caiu da moto"), extracao.queixaPrincipal().citacoes()),
                () -> assertEquals(3, extracao.achados().size()),
                () -> assertEquals(CodigoAchado.SANGRAMENTO, extracao.achados().get(0).codigo()),
                () -> assertEquals(EstadoAchado.AFIRMADO, extracao.achados().get(0).estado()),
                () -> assertEquals(EstadoAchado.NEGADO_EXPLICITAMENTE, extracao.achados().get(1).estado()),
                () -> assertEquals(EstadoAchado.DESCONHECIDO, extracao.achados().get(2).estado()),
                () -> assertEquals(1, extracao.ambiguidades().size()),
                () -> assertEquals(CodigoAchado.SANGRAMENTO, extracao.ambiguidades().get(0).codigo()));
    }

    @Test
    void preservaAfirmacaoENegativaSimultaneasDoMesmoCodigoSemResolverConflito() {
        String json = comAchado("""
                {"codigo":"DIFICULDADE_RESPIRATORIA","estado":"AFIRMADO","citacoes":["está sem ar"]},
                {"codigo":"DIFICULDADE_RESPIRATORIA","estado":"NEGADO_EXPLICITAMENTE","citacoes":["não tem falta de ar"]}""");

        ExtracaoRelato extracao = interpretar(json);

        assertAll(
                () -> assertEquals(2, extracao.achados().size()),
                () -> assertEquals(EstadoAchado.AFIRMADO, extracao.achados().get(0).estado()),
                () -> assertEquals(EstadoAchado.NEGADO_EXPLICITAMENTE, extracao.achados().get(1).estado()),
                () -> assertTrue(extracao.ambiguidades().isEmpty()));
    }

    @Test
    void preservaCitacaoComEmojiSemAlteracao() {
        ExtracaoRelato extracao = interpretar(comCitacoes("[\"caiu 🚑 da moto\"]"));

        assertEquals(List.of("caiu 🚑 da moto"), extracao.achados().get(0).citacoes());
    }

    @Test
    void naoAlteraACitacaoDeixandoANormalizacaoParaOCasoDeUso() {
        ExtracaoRelato extracao = interpretar(comCitacoes("[\"  trecho com bordas  \"]"));

        assertEquals(List.of("  trecho com bordas  "), extracao.achados().get(0).citacoes());
    }

    @Test
    void aceitaJsonDeExatamente64KiB() {
        byte[] json = preenchidoAte(SEM_ACHADOS, 64 * 1024).getBytes(StandardCharsets.UTF_8);

        assertEquals(64 * 1024, json.length);
        assertEquals(EstadoQueixaPrincipal.NAO_INFORMADO,
                InterpretadorDeCandidatos.interpretar(json).queixaPrincipal().estado());
    }

    @Test
    void rejeitaJsonComUmByteAcimaDe64KiBAntesDeLer() {
        byte[] json = preenchidoAte(SEM_ACHADOS, 64 * 1024 + 1).getBytes(StandardCharsets.UTF_8);

        ExtracaoRelatoInvalidaException erro = assertThrows(ExtracaoRelatoInvalidaException.class,
                () -> InterpretadorDeCandidatos.interpretar(json));

        assertAll(
                () -> assertEquals("resposta", erro.getCampo()),
                () -> assertEquals(ExtracaoRelatoInvalidaException.TAMANHO_EXCEDIDO, erro.getCodigo()));
    }

    @Test
    void medeOLimiteEmBytesUtf8ENaoEmCaracteres() {
        String acentuado = SEM_ACHADOS.replace("]", "]") + "\n";
        String base = acentuado.substring(0, acentuado.length() - 1);
        StringBuilder preenchimento = new StringBuilder();
        int bytes = base.getBytes(StandardCharsets.UTF_8).length;
        while (bytes + preenchimento.length() < 64 * 1024 - 1) {
            preenchimento.append(' ');
        }
        String json = base + preenchimento + "é";
        byte[] codificado = json.getBytes(StandardCharsets.UTF_8);

        assertTrue(json.length() <= 64 * 1024);
        assertEquals(64 * 1024 + 1, codificado.length);
        assertFalha(json, "resposta", ExtracaoRelatoInvalidaException.TAMANHO_EXCEDIDO);
    }

    @Test
    void rejeitaCorpoVazioOuSomenteEspacos() {
        assertAll(
                () -> assertEquals(ExtracaoRelatoInvalidaException.OBRIGATORIO,
                        assertThrows(ExtracaoRelatoInvalidaException.class,
                                () -> InterpretadorDeCandidatos.interpretar(new byte[0])).getCodigo()),
                () -> assertEquals(ExtracaoRelatoInvalidaException.OBRIGATORIO,
                        assertThrows(ExtracaoRelatoInvalidaException.class,
                                () -> InterpretadorDeCandidatos.interpretar(null)).getCodigo()),
                () -> assertFalha("   \n\t ", "resposta", ExtracaoRelatoInvalidaException.OBRIGATORIO),
                () -> assertFalha("null", "resposta", ExtracaoRelatoInvalidaException.OBRIGATORIO));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{", "{\"queixaPrincipal\":", "nao e json", "[]", "\"texto\"", "123", "true",
            "{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[],\"ambiguidades\":[]} lixo",
            "{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[],\"ambiguidades\":[]}{}",
            "```json\n{}\n```"})
    void rejeitaJsonMalformadoOuForaDoFormatoDeObjeto(String json) {
        ExtracaoRelatoInvalidaException erro = falha(json);

        assertEquals("resposta", erro.getCampo());
        assertTrue(List.of(ExtracaoRelatoInvalidaException.FORMATO_INVALIDO).contains(erro.getCodigo()),
                erro.getCodigo());
    }

    @Test
    void rejeitaCamposObrigatoriosAusentesOuNulos() {
        assertAll(
                () -> assertFalha("{\"achados\":[],\"ambiguidades\":[]}",
                        "queixaPrincipal", ExtracaoRelatoInvalidaException.OBRIGATORIO),
                () -> assertFalha("{\"queixaPrincipal\":null,\"achados\":[],\"ambiguidades\":[]}",
                        "queixaPrincipal", ExtracaoRelatoInvalidaException.OBRIGATORIO),
                () -> assertFalha("{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"ambiguidades\":[]}",
                        "achados", ExtracaoRelatoInvalidaException.OBRIGATORIO),
                () -> assertFalha("{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":null,\"ambiguidades\":[]}",
                        "achados", ExtracaoRelatoInvalidaException.OBRIGATORIO),
                () -> assertFalha("{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[]}",
                        "ambiguidades", ExtracaoRelatoInvalidaException.OBRIGATORIO),
                () -> assertFalha("{\"queixaPrincipal\":{\"citacoes\":[]},\"achados\":[],\"ambiguidades\":[]}",
                        "queixaPrincipal.estado", ExtracaoRelatoInvalidaException.OBRIGATORIO),
                () -> assertFalha("{\"queixaPrincipal\":{\"estado\":\"INFORMADO\"},\"achados\":[],\"ambiguidades\":[]}",
                        "queixaPrincipal.citacoes", ExtracaoRelatoInvalidaException.OBRIGATORIO),
                () -> assertFalha(comAchado("{\"estado\":\"AFIRMADO\",\"citacoes\":[\"x\"]}"),
                        "achados[0].codigo", ExtracaoRelatoInvalidaException.OBRIGATORIO),
                () -> assertFalha(comAchado("{\"codigo\":\"SANGRAMENTO\",\"citacoes\":[\"x\"]}"),
                        "achados[0].estado", ExtracaoRelatoInvalidaException.OBRIGATORIO),
                () -> assertFalha(comAchado("{\"codigo\":\"SANGRAMENTO\",\"estado\":\"AFIRMADO\"}"),
                        "achados[0].citacoes", ExtracaoRelatoInvalidaException.OBRIGATORIO),
                () -> assertFalha(comAchado("null"), "achados[0]", ExtracaoRelatoInvalidaException.OBRIGATORIO));
    }

    @Test
    void rejeitaEnumeracoesDesconhecidasOuComCaixaDiferente() {
        assertAll(
                () -> assertFalha("{\"queixaPrincipal\":{\"estado\":\"GRAVE\",\"citacoes\":[]},\"achados\":[],\"ambiguidades\":[]}",
                        "queixaPrincipal.estado", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha("{\"queixaPrincipal\":{\"estado\":\"informado\",\"citacoes\":[]},\"achados\":[],\"ambiguidades\":[]}",
                        "queixaPrincipal.estado", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha(comAchado("{\"codigo\":\"FEBRE\",\"estado\":\"AFIRMADO\",\"citacoes\":[\"x\"]}"),
                        "achados[0].codigo", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha(comAchado("{\"codigo\":\"SANGRAMENTO\",\"estado\":\"GRAVE\",\"citacoes\":[\"x\"]}"),
                        "achados[0].estado", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha(comAchado("{\"codigo\":\"SANGRAMENTO\",\"estado\":\"afirmado\",\"citacoes\":[\"x\"]}"),
                        "achados[0].estado", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha(comAchado("{\"codigo\":\"SANGRAMENTO\",\"estado\":3,\"citacoes\":[\"x\"]}"),
                        "achados[0].estado", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha("{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"x\"]},\"achados\":[],\"ambiguidades\":[{\"codigo\":\"X\",\"citacoes\":[\"x\"]}]}",
                        "ambiguidades[0].codigo", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO));
    }

    @Test
    void rejeitaEstadoNaoInformadoEmAchado() {
        assertFalha(comAchado("{\"codigo\":\"SANGRAMENTO\",\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]}"),
                "achados[0].estado", ExtracaoRelatoInvalidaException.ESTADO_NAO_PERMITIDO);
    }

    @Test
    void rejeitaCamposDesconhecidosEmTodosOsNiveisSemReproduzirONome() {
        String nome = "campoSecretoDoFornecedor";
        List<ExtracaoRelatoInvalidaException> erros = List.of(
                falha("{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[],\"ambiguidades\":[],\"" + nome + "\":1}"),
                falha("{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[],\"" + nome + "\":1},\"achados\":[],\"ambiguidades\":[]}"),
                falha(comAchado("{\"codigo\":\"SANGRAMENTO\",\"estado\":\"AFIRMADO\",\"citacoes\":[\"x\"],\"" + nome + "\":1}")),
                falha("{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"x\"]},\"achados\":[],\"ambiguidades\":[{\"codigo\":\"SANGRAMENTO\",\"citacoes\":[\"x\"],\"" + nome + "\":1}]}"));

        assertAll(
                () -> assertEquals(List.of("resposta", "queixaPrincipal", "achados[0]", "ambiguidades[0]"),
                        erros.stream().map(ExtracaoRelatoInvalidaException::getCampo).toList()),
                () -> assertTrue(erros.stream().allMatch(
                        erro -> erro.getCodigo().equals(ExtracaoRelatoInvalidaException.FORMATO_INVALIDO))),
                () -> assertFalse(erros.stream().anyMatch(erro -> erro.getMessage().contains(nome))));
    }

    @Test
    void rejeitaChavesDuplicadas() {
        assertFalha("{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[],\"achados\":[],\"ambiguidades\":[]}",
                "resposta", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
    }

    @Test
    void rejeitaTiposIncorretos() {
        assertAll(
                () -> assertFalha("{\"queixaPrincipal\":\"INFORMADO\",\"achados\":[],\"ambiguidades\":[]}",
                        "queixaPrincipal", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha("{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":{},\"ambiguidades\":[]}",
                        "achados", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha("{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[],\"ambiguidades\":\"nenhuma\"}",
                        "ambiguidades", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha(comAchado("\"SANGRAMENTO\""),
                        "achados[0]", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha(comCitacoes("\"trecho\""),
                        "achados[0].citacoes", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha(comCitacoes("[1]"),
                        "achados[0].citacoes[0]", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha(comCitacoes("[{\"a\":1}]"),
                        "resposta", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha(comCitacoes("[null]"),
                        "achados[0].citacoes[0]", ExtracaoRelatoInvalidaException.OBRIGATORIO));
    }

    @Test
    void rejeitaListasAcimaDosLimitesSemConstruirColecoesGrandes() {
        String achado = "{\"codigo\":\"SANGRAMENTO\",\"estado\":\"AFIRMADO\",\"citacoes\":[\"x\"]}";
        String dezAchados = IntStream.range(0, 10).mapToObj(i -> achado).collect(Collectors.joining(","));
        String noveAchados = IntStream.range(0, 9).mapToObj(i -> achado).collect(Collectors.joining(","));
        String ambiguidade = "{\"codigo\":\"SANGRAMENTO\",\"citacoes\":[\"x\"]}";
        String quatroAmbiguidades = IntStream.range(0, 4).mapToObj(i -> ambiguidade).collect(Collectors.joining(","));
        String tresAmbiguidades = IntStream.range(0, 3).mapToObj(i -> ambiguidade).collect(Collectors.joining(","));

        assertAll(
                () -> assertFalha(comAchado(dezAchados), "achados", ExtracaoRelatoInvalidaException.LIMITE_EXCEDIDO),
                () -> assertEquals(9, interpretar(comAchado(noveAchados)).achados().size()),
                () -> assertFalha(
                        "{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[],\"ambiguidades\":[" + quatroAmbiguidades + "]}",
                        "ambiguidades", ExtracaoRelatoInvalidaException.LIMITE_EXCEDIDO),
                () -> assertEquals(3, interpretar(
                        "{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[],\"ambiguidades\":[" + tresAmbiguidades + "]}")
                        .ambiguidades().size()),
                () -> assertFalha(comCitacoes("[\"a\",\"b\",\"c\",\"d\"]"),
                        "achados[0].citacoes", ExtracaoRelatoInvalidaException.LIMITE_EXCEDIDO),
                () -> assertEquals(3, interpretar(comCitacoes("[\"a\",\"b\",\"c\"]")).achados().get(0).citacoes().size()),
                () -> assertFalha(
                        "{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"a\",\"b\",\"c\",\"d\"]},\"achados\":[],\"ambiguidades\":[]}",
                        "queixaPrincipal.citacoes", ExtracaoRelatoInvalidaException.LIMITE_EXCEDIDO));
    }

    @Test
    void rejeitaArrayGigantePelaRestricaoDeTokensSemMaterializarOsElementos() {
        String elementos = IntStream.range(0, 20_000).mapToObj(i -> "0").collect(Collectors.joining(","));
        String json = "{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[" + elementos
                + "],\"ambiguidades\":[]}";

        assertTrue(json.length() < 64 * 1024);
        assertFalha(json, "resposta", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
    }

    @Test
    void rejeitaEstruturaAninhadaAcimaDaProfundidadeMaxima() {
        String aninhado = "[[[[[[[[0]]]]]]]]";
        String json = "{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[],\"ambiguidades\":[],\"x\":"
                + aninhado + "}";

        assertFalha(json, "resposta", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
        assertFalha(comCitacoes("[[\"x\"]]"), "resposta", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
    }

    @Test
    void estruturaLegalMaximaCabeNaProfundidadeEnoLimiteDeTokens() {
        String achados = IntStream.range(0, 9)
                .mapToObj(i -> "{\"codigo\":\"SANGRAMENTO\",\"estado\":\"AFIRMADO\",\"citacoes\":[\"a\",\"b\",\"c\"]}")
                .collect(Collectors.joining(","));
        String ambiguidades = IntStream.range(0, 3)
                .mapToObj(i -> "{\"codigo\":\"SANGRAMENTO\",\"citacoes\":[\"a\",\"b\",\"c\"]}")
                .collect(Collectors.joining(","));
        String json = "{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"a\",\"b\",\"c\"]},\"achados\":["
                + achados + "],\"ambiguidades\":[" + ambiguidades + "]}";

        ExtracaoRelato extracao = interpretar(json);

        assertAll(
                () -> assertEquals(9, extracao.achados().size()),
                () -> assertEquals(3, extracao.ambiguidades().size()));
    }

    @ParameterizedTest
    @CsvSource({"400,true", "401,false"})
    void limitaOComprimentoDaCitacaoEmPontosDeCodigoAposAparar(int pontos, boolean aceita) {
        String citacao = "a".repeat(pontos);
        String json = comCitacoes("[\"" + citacao + "\"]");

        if (aceita) {
            assertEquals(List.of(citacao), interpretar(json).achados().get(0).citacoes());
        } else {
            assertFalha(json, "achados[0].citacoes[0]", ExtracaoRelatoInvalidaException.TAMANHO_EXCEDIDO);
        }
    }

    @Test
    void contaPontosDeCodigoEmCitacaoComEmoji() {
        String quatrocentos = "🚑".repeat(400);
        String quatrocentosEUm = "🚑".repeat(401);

        assertAll(
                () -> assertEquals(List.of(quatrocentos),
                        interpretar(comCitacoes("[\"" + quatrocentos + "\"]")).achados().get(0).citacoes()),
                () -> assertFalha(comCitacoes("[\"" + quatrocentosEUm + "\"]"),
                        "achados[0].citacoes[0]", ExtracaoRelatoInvalidaException.TAMANHO_EXCEDIDO));
    }

    @Test
    void citacaoMuitoAlemDoLimiteDeLeituraEBarradaPeloParser() {
        String gigante = "a".repeat(5_000);

        assertFalha(comCitacoes("[\"" + gigante + "\"]"), "resposta", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO);
    }

    @Test
    void mensagensDeErroNuncaReproduzemCitacoes() {
        String segredo = "SEGREDO-NA-CITACAO";
        ExtracaoRelatoInvalidaException erro = falha(
                comAchado("{\"codigo\":\"FEBRE\",\"estado\":\"AFIRMADO\",\"citacoes\":[\"" + segredo + "\"]}"));

        assertFalse(erro.getMessage().contains(segredo));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "dor\\ud800 forte",
            "dor\\udc00 forte",
            "dor\\udbff forte",
            "dor\\udfff forte",
            "dor\\ud83d forte",
            "dor\\ud83dx forte",
            "dor\\ud83d\\ud83d forte",
            "dor\\ude80\\ud83d forte",
            "dor\\ude80 forte",
            "\\ud800",
            "dor forte\\ud83d"})
    void rejeitaSurrogateIsoladoProduzidoPorEscapeJsonApenasAposInterpretarOsEscapes(String citacao) {
        String json = comCitacoes("[\"" + citacao + "\"]");

        assertAll(
                () -> assertTrue(json.chars().allMatch(caractere -> caractere < 128)),
                () -> assertFalha(json, "achados[0].citacoes[0]", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO));
    }

    @Test
    void rejeitaCaractereNuloProduzidoPorEscapeJson() {
        assertAll(
                () -> assertFalha(comCitacoes("[\"dor\\u0000forte\"]"), "achados[0].citacoes[0]",
                        ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha(comCitacoes("[\"\\u0000\"]"), "achados[0].citacoes[0]",
                        ExtracaoRelatoInvalidaException.FORMATO_INVALIDO));
    }

    @Test
    void rejeitaUnicodeInvalidoEmCitacoesDaQueixaPrincipalEDasAmbiguidadesComOCaminhoCorreto() {
        String queixa = "{\"queixaPrincipal\":{\"estado\":\"INFORMADO\",\"citacoes\":[\"ok\",\"a\\ud800\"]},"
                + "\"achados\":[],\"ambiguidades\":[]}";
        String ambiguidade = "{\"queixaPrincipal\":{\"estado\":\"NAO_INFORMADO\",\"citacoes\":[]},\"achados\":[],"
                + "\"ambiguidades\":[{\"codigo\":\"SANGRAMENTO\",\"citacoes\":[\"a\\u0000\"]}]}";

        assertAll(
                () -> assertFalha(queixa, "queixaPrincipal.citacoes[1]", ExtracaoRelatoInvalidaException.FORMATO_INVALIDO),
                () -> assertFalha(ambiguidade, "ambiguidades[0].citacoes[0]",
                        ExtracaoRelatoInvalidaException.FORMATO_INVALIDO));
    }

    @Test
    void rejeitaIntegralmenteOCandidatoQuandoUmaUnicaCitacaoEInvalida() {
        String json = comAchado("{\"codigo\":\"SANGRAMENTO\",\"estado\":\"AFIRMADO\",\"citacoes\":[\"valida\"]},"
                + "{\"codigo\":\"DIFICULDADE_RESPIRATORIA\",\"estado\":\"AFIRMADO\",\"citacoes\":[\"valida\",\"x\\udc00\"]}");

        ExtracaoRelatoInvalidaException erro = falha(json);

        assertEquals("achados[1].citacoes[1]", erro.getCampo());
    }

    @Test
    void preservaParSubstitutoValidoEscapadoComoCaractereSuplementar() {
        ExtracaoRelato extracao = interpretar(comCitacoes("[\"caiu \\ud83d\\ude91 da moto\"]"));

        String citacao = extracao.achados().get(0).citacoes().get(0);
        assertAll(
                () -> assertEquals("caiu 🚑 da moto", citacao),
                () -> assertEquals(1, citacao.codePoints().filter(ponto -> ponto == 0x1F691).count()));
    }

    @Test
    void preservaCitacaoComEmojiLiteralEEscapadoDeFormaEquivalente() {
        ExtracaoRelato literal = interpretar(comCitacoes("[\"🚑\"]"));
        ExtracaoRelato escapado = interpretar(comCitacoes("[\"\\ud83d\\ude91\"]"));

        assertAll(
                () -> assertEquals(List.of("🚑"), literal.achados().get(0).citacoes()),
                () -> assertEquals(literal.achados().get(0).citacoes(), escapado.achados().get(0).citacoes()));
    }

    @Test
    void naoNormalizaCaracteresCompostosEDecompostos() {
        String composto = "caf\u00e9";
        String decomposto = "cafe\u0301";

        ExtracaoRelato extracao = interpretar(comCitacoes("[\"" + composto + "\",\"" + decomposto + "\"]"));
        List<String> citacoes = extracao.achados().get(0).citacoes();

        assertAll(
                () -> assertEquals(composto, citacoes.get(0)),
                () -> assertEquals(decomposto, citacoes.get(1)),
                () -> assertFalse(citacoes.get(0).equals(citacoes.get(1))),
                () -> assertEquals(4, citacoes.get(0).length()),
                () -> assertEquals(5, citacoes.get(1).length()));
    }

    @Test
    void preservaInterrogacaoLiteralESubstituicaoUnicodeValidaSemTratarComoSurrogateInvalido() {
        ExtracaoRelato extracao = interpretar(comCitacoes("[\"dor? forte\",\"dor\\ufffd forte\",\"dor\\u003f\"]"));

        assertEquals(List.of("dor? forte", "dor\ufffd forte", "dor?"), extracao.achados().get(0).citacoes());
    }

    @Test
    void mensagemDaRejeicaoDeUnicodeInvalidoNaoReproduzOTextoDaCitacao() {
        ExtracaoRelatoInvalidaException erro = falha(comCitacoes("[\"SEGREDO-NA-CITACAO\\ud800\"]"));

        assertFalse(erro.getMessage().contains("SEGREDO"));
    }

    @Test
    void naoValidaRegrasDoCasoDeUsoComoEvidenciaObrigatoriaParaOServico() {
        ExtracaoRelato extracao = interpretar(comCitacoes("[]"));

        assertTrue(extracao.achados().get(0).citacoes().isEmpty());
    }
}
