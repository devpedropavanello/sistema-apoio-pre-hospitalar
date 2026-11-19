package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.MotivoPendencia;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EstruturarRelatoSchemaTest {

    private static final String RECURSO = "ia/estruturacao-relato-v1.schema.json";

    private static JsonNode schema;

    @BeforeAll
    static void carregaSchema() throws IOException {
        try (InputStream conteudo = EstruturarRelatoSchemaTest.class.getClassLoader().getResourceAsStream(RECURSO)) {
            assertNotNull(conteudo, "schema ausente no classpath: " + RECURSO);
            schema = JsonMapper.builder().build().readTree(conteudo);
        }
    }

    private static Set<String> valoresDe(JsonNode lista) {
        Set<String> valores = new LinkedHashSet<>();
        lista.forEach(item -> valores.add(item.stringValue()));
        return valores;
    }

    private static Set<String> nomes(Enum<?>[] constantes) {
        Set<String> nomes = new LinkedHashSet<>();
        Arrays.stream(constantes).forEach(constante -> nomes.add(constante.name()));
        return nomes;
    }

    private static Set<String> componentes(Class<?> tipo) {
        Set<String> nomes = new LinkedHashSet<>();
        Arrays.stream(tipo.getRecordComponents()).map(RecordComponent::getName).forEach(nomes::add);
        return nomes;
    }

    private static Set<String> propriedades(JsonNode objeto) {
        Set<String> nomes = new LinkedHashSet<>();
        objeto.propertyNames().forEach(nomes::add);
        return nomes;
    }

    private static JsonNode definicao(String nome) {
        JsonNode definicao = schema.get("$defs").get(nome);
        assertNotNull(definicao, "definição ausente: " + nome);
        return definicao;
    }

    @Test
    void declaraOEsquemaJsonSchema2020Doze() {
        assertEquals("https://json-schema.org/draft/2020-12/schema", schema.get("$schema").stringValue());
    }

    @Test
    void identificaOContratoComTipoEVersaoFixosDefinidosPelaAplicacao() {
        JsonNode propriedades = schema.get("properties");

        assertAll(
                () -> assertEquals(EstruturarRelatoResult.TIPO_CONTRATO,
                        propriedades.get("tipoContrato").get("const").stringValue()),
                () -> assertEquals(EstruturarRelatoResult.VERSAO_CONTRATO,
                        propriedades.get("versaoContrato").get("const").intValue()));
    }

    @Test
    void oObjetoRaizDescreveExatamenteOsCamposDoResultadoSemPropriedadesExtras() {
        Set<String> esperados = new LinkedHashSet<>(Set.of("tipoContrato", "versaoContrato"));
        esperados.addAll(componentes(EstruturarRelatoResult.class));

        assertAll(
                () -> assertEquals(esperados, propriedades(schema.get("properties"))),
                () -> assertEquals(esperados, valoresDe(schema.get("required"))),
                () -> assertFalse(schema.get("additionalProperties").booleanValue()));
    }

    @Test
    void osObjetosAninhadosDescrevemExatamenteOsCamposDosTiposJava() {
        assertAll(
                () -> assertEquals(componentes(TrechoEvidencia.class),
                        propriedades(definicao("trechoEvidencia").get("properties"))),
                () -> assertEquals(componentes(QueixaPrincipalExtraida.class),
                        propriedades(definicao("queixaPrincipal").get("properties"))),
                () -> assertEquals(componentes(AchadoExtraido.class),
                        propriedades(definicao("achado").get("properties"))),
                () -> assertEquals(componentes(PendenciaExtracao.class),
                        propriedades(definicao("pendencia").get("properties"))),
                () -> assertEquals(componentes(AlvoPendencia.class),
                        propriedades(definicao("alvo").get("properties"))));
    }

    @Test
    void asEnumeracoesDoSchemaCoincidemComOsTiposJavaReutilizadosEComOsNovos() {
        assertAll(
                () -> assertEquals(nomes(EstadoQueixaPrincipal.values()),
                        valoresDe(definicao("estadoQueixaPrincipal").get("enum"))),
                () -> assertEquals(nomes(CodigoAchado.values()),
                        valoresDe(definicao("codigoAchado").get("enum"))),
                () -> assertEquals(nomes(EstadoAchado.values()),
                        valoresDe(definicao("estadoAchado").get("enum"))),
                () -> assertEquals(nomes(AlvoPendencia.TipoAlvo.values()),
                        valoresDe(definicao("tipoAlvo").get("enum"))));
    }

    @Test
    void oMotivoDePendenciaNoSchemaSoPermiteAmbiguidadeEConflito() {
        assertEquals(Set.of(MotivoPendencia.AMBIGUIDADE.name(), MotivoPendencia.CONFLITO.name()),
                valoresDe(definicao("motivoPendencia").get("enum")));
    }

    @Test
    void oSchemaAplicaOsLimitesDeCitacaoEvidenciasEQuantidadeDeAchados() {
        assertAll(
                () -> assertEquals(LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_CITACAO,
                        definicao("trechoEvidencia").get("properties").get("trecho").get("maxLength").intValue()),
                () -> assertEquals(LimitesEstruturacaoRelato.MAX_CITACOES_POR_ITEM,
                        definicao("evidenciasDoItem").get("maxItems").intValue()),
                () -> assertEquals(LimitesEstruturacaoRelato.MAX_EVIDENCIAS_CONFLITO,
                        definicao("evidenciasDoConflito").get("maxItems").intValue()),
                () -> assertEquals(CodigoAchado.values().length,
                        schema.get("properties").get("achados").get("minItems").intValue()),
                () -> assertTrue(schema.get("properties").get("achados").get("uniqueItems").booleanValue()));
    }

    @Test
    void oSchemaLimitaAQuantidadeDeAchadosAoMaximoQueOJavaAceita() {
        int estadosDeDeclaracao = EstadoAchado.values().length - 1;
        int maximoDeAchados = CodigoAchado.values().length * estadosDeDeclaracao;
        JsonNode achados = schema.get("properties").get("achados");

        assertAll(
                () -> assertEquals(9, maximoDeAchados),
                () -> assertEquals(maximoDeAchados, achados.get("maxItems").intValue()),
                () -> assertTrue(achados.get("minItems").intValue() <= achados.get("maxItems").intValue()));
    }

    @Test
    void oSchemaLimitaAQuantidadeDePendenciasAoMaximoQueOJavaAceita() {
        int motivosPermitidos = definicao("motivoPendencia").get("enum").size();
        int maximoDePendencias = 1 + CodigoAchado.values().length * motivosPermitidos;

        assertAll(
                () -> assertEquals(7, maximoDePendencias),
                () -> assertEquals(maximoDePendencias,
                        schema.get("properties").get("pendencias").get("maxItems").intValue()));
    }

    @Test
    void oSchemaLimitaOsIntervalosAoTamanhoMaximoDaDescricaoEmPontosDeCodigo() {
        int limite = LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_DESCRICAO;
        JsonNode propriedades = definicao("trechoEvidencia").get("properties");
        JsonNode inicio = propriedades.get("inicio");
        JsonNode fim = propriedades.get("fim");

        assertAll(
                () -> assertEquals(4000, limite),
                () -> assertEquals(0, inicio.get("minimum").intValue()),
                () -> assertEquals(limite - 1, inicio.get("maximum").intValue()),
                () -> assertEquals(1, fim.get("minimum").intValue()),
                () -> assertEquals(limite, fim.get("maximum").intValue()),
                () -> assertEquals(1, propriedades.get("trecho").get("minLength").intValue()));
    }

    @Test
    void oSchemaLimitaOValorDaQueixaAoMaximoDerivavelDasEvidencias() {
        int separadores = LimitesEstruturacaoRelato.MAX_CITACOES_POR_ITEM - 1;
        int maximoDoValor = LimitesEstruturacaoRelato.MAX_CITACOES_POR_ITEM
                * LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_CITACAO
                + separadores * QueixaPrincipalExtraida.SEPARADOR_DE_TRECHOS.codePointCount(
                        0, QueixaPrincipalExtraida.SEPARADOR_DE_TRECHOS.length());

        assertAll(
                () -> assertEquals(1214, maximoDoValor),
                () -> assertEquals(maximoDoValor,
                        definicao("queixaPrincipal").get("properties").get("valor").get("maxLength").intValue()));
    }

    @Test
    void oInstanteDeProcessamentoPreservaDateTimeELimitaAPrecisaoFracionariaAMicrossegundos() {
        JsonNode processadoEm = schema.get("properties").get("processadoEm");

        assertAll(
                () -> assertEquals("string", processadoEm.get("type").stringValue()),
                () -> assertEquals("date-time", processadoEm.get("format").stringValue()),
                () -> assertNotNull(processadoEm.get("pattern"), "pattern de precisão ausente"));
    }

    @Test
    void oPadraoDoInstanteRejeitaMaisDeSeisDigitosFracionariosEPreservaAsDemaisRepresentacoes() {
        Pattern padrao = Pattern.compile(schema.get("properties").get("processadoEm").get("pattern").stringValue());

        assertAll(
                () -> assertTrue(padrao.matcher("2026-01-15T12:00:00Z").find()),
                () -> assertTrue(padrao.matcher("2026-01-15T12:00:00.1Z").find()),
                () -> assertTrue(padrao.matcher("2026-01-15T12:00:00.123Z").find()),
                () -> assertTrue(padrao.matcher("2026-01-15T12:00:00.123456Z").find()),
                () -> assertTrue(padrao.matcher("2026-01-15T12:00:00.123456+03:00").find()),
                () -> assertTrue(padrao.matcher("2026-01-15T12:00:00-03:00").find()),
                () -> assertFalse(padrao.matcher("2026-01-15T12:00:00.1234567Z").find()),
                () -> assertFalse(padrao.matcher("2026-01-15T12:00:00.123456789Z").find()),
                () -> assertFalse(padrao.matcher("2026-01-15T12:00:00.1234567+03:00").find()),
                () -> assertFalse(padrao.matcher("2026-01-15T12:00:00.000000000Z").find()));
    }

    @Test
    void oPadraoDoInstanteCoincideComAPrecisaoQueOResultadoJavaAceita() {
        Pattern padrao = Pattern.compile(schema.get("properties").get("processadoEm").get("pattern").stringValue());
        Instant emMicrossegundos = Instant.parse("2026-01-15T12:00:00.123456Z");
        Instant emNanossegundos = Instant.parse("2026-01-15T12:00:00.123456789Z");

        assertAll(
                () -> assertTrue(padrao.matcher(emMicrossegundos.toString()).find()),
                () -> assertFalse(padrao.matcher(emNanossegundos.toString()).find()),
                () -> assertEquals(0, emMicrossegundos.getNano() % 1_000),
                () -> assertTrue(emNanossegundos.getNano() % 1_000 != 0));
    }
}
