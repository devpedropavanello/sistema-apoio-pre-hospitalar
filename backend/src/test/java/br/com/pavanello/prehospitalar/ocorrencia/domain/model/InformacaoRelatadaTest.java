package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InformacaoRelatadaTest {

    private static final OrigemInformacao ORIGEM = OrigemInformacao.ESTRUTURACAO_MANUAL;
    private static final String PONTO_SUPLEMENTAR = Character.toString(0x1F600);
    private static final String NUL = Character.toString(0);

    private static void assertInvalida(String campo, String codigo, Executable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao);
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    private static InformacaoRelatada informado(String valor) {
        return InformacaoRelatada.create(EstadoInformacao.INFORMADO, valor, ORIGEM);
    }

    @Test
    void aceitaInformacaoInformadaComValorEOrigem() {
        InformacaoRelatada informacao = informado("Dor no peito");
        assertAll(
                () -> assertEquals(EstadoInformacao.INFORMADO, informacao.estado()),
                () -> assertEquals(Optional.of("Dor no peito"), informacao.valor()),
                () -> assertEquals(Optional.of(ORIGEM), informacao.origem()));
    }

    @Test
    void aceitaAusenciaExplicitaSemValorNemOrigem() {
        InformacaoRelatada informacao = InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, null);
        assertAll(
                () -> assertEquals(EstadoInformacao.NAO_INFORMADO, informacao.estado()),
                () -> assertEquals(Optional.empty(), informacao.valor()),
                () -> assertEquals(Optional.empty(), informacao.origem()));
    }

    @Test
    void aceitaDesconhecimentoExplicitoSemValorEComOrigem() {
        InformacaoRelatada informacao = InformacaoRelatada.create(EstadoInformacao.DESCONHECIDO, null, ORIGEM);
        assertAll(
                () -> assertEquals(EstadoInformacao.DESCONHECIDO, informacao.estado()),
                () -> assertEquals(Optional.empty(), informacao.valor()),
                () -> assertEquals(Optional.of(ORIGEM), informacao.origem()));
    }

    @Test
    void rejeitaEstadoNulo() {
        assertAll(
                () -> assertInvalida("estado", "OBRIGATORIO",
                        () -> InformacaoRelatada.create(null, "Dor no peito", ORIGEM)),
                () -> assertInvalida("estado", "OBRIGATORIO",
                        () -> InformacaoRelatada.create(null, null, null)));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "   ", "\t\n" })
    void rejeitaValorAusenteOuVazioQuandoInformado(String valor) {
        assertInvalida("valor", "OBRIGATORIO", () -> informado(valor));
    }

    @Test
    void removeEspacosNasExtremidadesPreservandoConteudoInterno() {
        assertEquals(Optional.of("Dor  no\npeito"), informado("  Dor  no\npeito \n").valor());
    }

    @Test
    void rejeitaInformadoSemOrigem() {
        assertInvalida("origem", "OBRIGATORIO",
                () -> InformacaoRelatada.create(EstadoInformacao.INFORMADO, "Dor no peito", null));
    }

    @Test
    void rejeitaDesconhecidoSemOrigem() {
        assertInvalida("origem", "OBRIGATORIO",
                () -> InformacaoRelatada.create(EstadoInformacao.DESCONHECIDO, null, null));
    }

    @Test
    void rejeitaOrigemEmNaoInformado() {
        assertInvalida("origem", "COMBINACAO_INVALIDA",
                () -> InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, ORIGEM));
    }

    @ParameterizedTest
    @ValueSource(strings = { "Dor no peito", "", "   " })
    void rejeitaValorEmNaoInformado(String valor) {
        assertInvalida("valor", "COMBINACAO_INVALIDA",
                () -> InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, valor, null));
    }

    @ParameterizedTest
    @ValueSource(strings = { "Dor no peito", "", "   " })
    void rejeitaValorEmDesconhecido(String valor) {
        assertInvalida("valor", "COMBINACAO_INVALIDA",
                () -> InformacaoRelatada.create(EstadoInformacao.DESCONHECIDO, valor, ORIGEM));
    }

    @Test
    void aceitaValorComExatamente4000Caracteres() {
        assertEquals(4000, informado("a".repeat(4000)).valor().orElseThrow().length());
    }

    @Test
    void aceitaValorComExatamente4000PontosDeCodigoSuplementares() {
        String valor = PONTO_SUPLEMENTAR.repeat(4000);
        String armazenado = informado(valor).valor().orElseThrow();
        assertAll(
                () -> assertEquals(valor, armazenado),
                () -> assertEquals(4000, armazenado.codePointCount(0, armazenado.length())),
                () -> assertEquals(8000, armazenado.length()));
    }

    @Test
    void limiteConsideraTextoNormalizado() {
        assertEquals(4000, informado("  " + "a".repeat(4000) + "  ").valor().orElseThrow().length());
    }

    @Test
    void rejeitaValorComMaisDe4000Caracteres() {
        assertInvalida("valor", "TAMANHO_EXCEDIDO", () -> informado("a".repeat(4001)));
    }

    @Test
    void rejeitaValorComMaisDe4000PontosDeCodigoSuplementares() {
        assertInvalida("valor", "TAMANHO_EXCEDIDO", () -> informado(PONTO_SUPLEMENTAR.repeat(4001)));
    }

    static Stream<String> valoresComNul() {
        return Stream.of(
                NUL,
                NUL + "Dor no peito",
                "Dor no" + NUL + " peito",
                "Dor no peito" + NUL,
                " \t\n" + NUL + "\n\t ",
                "  Dor no" + NUL + " peito  ",
                PONTO_SUPLEMENTAR + NUL + PONTO_SUPLEMENTAR);
    }

    @ParameterizedTest(name = "caso {index}")
    @MethodSource("valoresComNul")
    void rejeitaValorComCaractereNul(String valor) {
        assertInvalida("valor", "FORMATO_INVALIDO", () -> informado(valor));
    }

    @Test
    void mensagemDaExcecaoNaoContemValorRejeitado() {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> informado("queixa-sensivel" + NUL + "restante"));
        assertAll(
                () -> assertEquals("Campo 'valor' inválido: FORMATO_INVALIDO", e.getMessage()),
                () -> assertFalse(e.getMessage().contains("queixa-sensivel")),
                () -> assertFalse(e.getMessage().contains(NUL)));
    }

    @Test
    void preservaCaracteresUnicodeValidosSemModificar() {
        String valor = "Dor torácica — não irradia " + PONTO_SUPLEMENTAR + " 痛み";
        assertEquals(Optional.of(valor), informado(valor).valor());
    }

    @Test
    void aceitaSequenciaLiteralDeEscapeUnicodeSemModificar() {
        String literal = "Dor \\u0000 no peito";
        assertAll(
                () -> assertEquals(6, "\\u0000".length()),
                () -> assertEquals(Optional.of(literal), informado(literal).valor()));
    }

    @Test
    void valoresIguaisSaoEquivalentesEPossuemMesmoHashCode() {
        assertAll(
                () -> assertEquals(informado(" Dor no peito "), informado("Dor no peito")),
                () -> assertEquals(informado(" Dor no peito ").hashCode(), informado("Dor no peito").hashCode()),
                () -> assertEquals(
                        InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, null),
                        InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, null)),
                () -> assertEquals(
                        InformacaoRelatada.create(EstadoInformacao.DESCONHECIDO, null, ORIGEM).hashCode(),
                        InformacaoRelatada.create(EstadoInformacao.DESCONHECIDO, null, ORIGEM).hashCode()));
    }

    @Test
    void valoresDiferentesNaoSaoEquivalentes() {
        InformacaoRelatada base = informado("Dor no peito");
        assertAll(
                () -> assertNotEquals(base, informado("Dor abdominal")),
                () -> assertNotEquals(
                        InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, null),
                        InformacaoRelatada.create(EstadoInformacao.DESCONHECIDO, null, ORIGEM)),
                () -> assertNotEquals(base, null),
                () -> assertNotEquals(base, "Dor no peito"));
    }

    @Test
    void preservaEncapsulamentoEImutabilidade() {
        assertTrue(Modifier.isFinal(InformacaoRelatada.class.getModifiers()));
        for (var campo : InformacaoRelatada.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertTrue(Modifier.isPrivate(campo.getModifiers()) && Modifier.isFinal(campo.getModifiers()),
                        campo.getName());
            }
        }
        for (Constructor<?> construtor : InformacaoRelatada.class.getDeclaredConstructors()) {
            assertTrue(Modifier.isPrivate(construtor.getModifiers()), construtor.toString());
        }
    }
}
