package br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AchadoEstruturadoTest {

    private static final EvidenciaRef EVIDENCIA =
            new EvidenciaRef(UUID.fromString("00000000-0000-0000-0000-0000000000b1"), 1);
    private static final EvidenciaRef OUTRA_EVIDENCIA =
            new EvidenciaRef(UUID.fromString("00000000-0000-0000-0000-0000000000b2"), 2);

    private static void assertInvalida(String campo, String codigo, Executable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao);
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    @Test
    void estadosPossiveisSaoQuatroEDistintos() {
        assertEquals(
                List.of("AFIRMADO", "NEGADO_EXPLICITAMENTE", "DESCONHECIDO", "NAO_INFORMADO"),
                Arrays.stream(EstadoAchado.values()).map(Enum::name).toList());
    }

    @Test
    void catalogoInicialDeAchadosEFechadoEDescritivo() {
        assertEquals(
                List.of("SANGRAMENTO", "DIFICULDADE_RESPIRATORIA", "ALTERACAO_RESPONSIVIDADE"),
                Arrays.stream(CodigoAchado.values()).map(Enum::name).toList());
    }

    @Test
    void aceitaAfirmacaoComEvidencia() {
        AchadoEstruturado achado = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(EVIDENCIA));
        assertAll(
                () -> assertEquals(CodigoAchado.SANGRAMENTO, achado.codigo()),
                () -> assertEquals(EstadoAchado.AFIRMADO, achado.estado()),
                () -> assertEquals(List.of(EVIDENCIA), achado.evidencias()));
    }

    @Test
    void aceitaNegativaExplicitaComEvidencia() {
        AchadoEstruturado achado = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE, List.of(EVIDENCIA));
        assertAll(
                () -> assertEquals(EstadoAchado.NEGADO_EXPLICITAMENTE, achado.estado()),
                () -> assertEquals(List.of(EVIDENCIA), achado.evidencias()));
    }

    @Test
    void aceitaDesconhecimentoComEvidencia() {
        AchadoEstruturado achado = new AchadoEstruturado(
                CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.DESCONHECIDO, List.of(EVIDENCIA));
        assertAll(
                () -> assertEquals(EstadoAchado.DESCONHECIDO, achado.estado()),
                () -> assertEquals(List.of(EVIDENCIA), achado.evidencias()));
    }

    @Test
    void aceitaAusenciaDeInformacaoSemEvidencia() {
        AchadoEstruturado achado = new AchadoEstruturado(
                CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.NAO_INFORMADO, List.of());
        assertAll(
                () -> assertEquals(EstadoAchado.NAO_INFORMADO, achado.estado()),
                () -> assertTrue(achado.evidencias().isEmpty()));
    }

    @Test
    void preservaMultiplasEvidenciasNaOrdemInformada() {
        AchadoEstruturado achado = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(OUTRA_EVIDENCIA, EVIDENCIA));
        assertEquals(List.of(OUTRA_EVIDENCIA, EVIDENCIA), achado.evidencias());
    }

    @ParameterizedTest
    @EnumSource(value = EstadoAchado.class, names = { "AFIRMADO", "NEGADO_EXPLICITAMENTE", "DESCONHECIDO" })
    void rejeitaEstadoDeclaradoSemEvidencia(EstadoAchado estado) {
        assertInvalida("evidencias", "OBRIGATORIO",
                () -> new AchadoEstruturado(CodigoAchado.SANGRAMENTO, estado, List.of()));
    }

    @Test
    void rejeitaNaoInformadoComEvidencia() {
        assertInvalida("evidencias", "COMBINACAO_INVALIDA",
                () -> new AchadoEstruturado(CodigoAchado.SANGRAMENTO, EstadoAchado.NAO_INFORMADO, List.of(EVIDENCIA)));
    }

    @Test
    void rejeitaCodigoNulo() {
        assertInvalida("codigo", "OBRIGATORIO",
                () -> new AchadoEstruturado(null, EstadoAchado.AFIRMADO, List.of(EVIDENCIA)));
    }

    @Test
    void rejeitaEstadoNulo() {
        assertInvalida("estado", "OBRIGATORIO",
                () -> new AchadoEstruturado(CodigoAchado.SANGRAMENTO, null, List.of(EVIDENCIA)));
    }

    @ParameterizedTest
    @EnumSource(EstadoAchado.class)
    void rejeitaColecaoNulaEmQualquerEstado(EstadoAchado estado) {
        assertInvalida("evidencias", "OBRIGATORIO",
                () -> new AchadoEstruturado(CodigoAchado.SANGRAMENTO, estado, null));
    }

    @Test
    void rejeitaElementoNuloNaColecao() {
        List<EvidenciaRef> comNulo = new ArrayList<>();
        comNulo.add(EVIDENCIA);
        comNulo.add(null);
        assertInvalida("evidencias", "OBRIGATORIO",
                () -> new AchadoEstruturado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, comNulo));
    }

    @Test
    void colecaoExpostaNaoPodeSerModificada() {
        AchadoEstruturado achado = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(EVIDENCIA));
        assertThrows(UnsupportedOperationException.class, () -> achado.evidencias().add(OUTRA_EVIDENCIA));
    }

    @Test
    void alteracaoPosteriorNaColecaoOriginalNaoAfetaOAchado() {
        List<EvidenciaRef> original = new ArrayList<>(List.of(EVIDENCIA));
        AchadoEstruturado achado = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, original);
        original.add(OUTRA_EVIDENCIA);
        original.clear();
        assertEquals(List.of(EVIDENCIA), achado.evidencias());
    }

    @Test
    void afirmacaoENegativaDoMesmoCodigoSaoAchadosDistintos() {
        AchadoEstruturado afirmado = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(EVIDENCIA));
        AchadoEstruturado negado = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE, List.of(EVIDENCIA));
        assertNotEquals(afirmado, negado);
    }

    @Test
    void comparaPorConteudoEPossuiMesmoHashCode() {
        AchadoEstruturado primeiro = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(EVIDENCIA));
        AchadoEstruturado segundo = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, new ArrayList<>(List.of(EVIDENCIA)));
        assertAll(
                () -> assertEquals(primeiro, segundo),
                () -> assertEquals(primeiro.hashCode(), segundo.hashCode()));
    }

    @Test
    void achadosComConteudoDiferenteNaoSaoEquivalentes() {
        AchadoEstruturado base = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(EVIDENCIA));
        assertAll(
                () -> assertNotEquals(base, new AchadoEstruturado(
                        CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.AFIRMADO, List.of(EVIDENCIA))),
                () -> assertNotEquals(base, new AchadoEstruturado(
                        CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(OUTRA_EVIDENCIA))),
                () -> assertNotEquals(base, null));
    }

    @Test
    void mensagemDaExcecaoNaoContemEvidenciaInformada() {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> new AchadoEstruturado(CodigoAchado.SANGRAMENTO, EstadoAchado.NAO_INFORMADO, List.of(EVIDENCIA)));
        assertAll(
                () -> assertEquals("Campo 'evidencias' inválido: COMBINACAO_INVALIDA", e.getMessage()),
                () -> assertFalse(e.getMessage().contains(EVIDENCIA.fonte().toString())));
    }

    @Test
    void naoArmazenaTextoLivre() {
        for (var componente : AchadoEstruturado.class.getRecordComponents()) {
            assertFalse(CharSequence.class.isAssignableFrom(componente.getType()), componente.getName());
        }
    }

    @Test
    void eImutavel() {
        assertTrue(Modifier.isFinal(AchadoEstruturado.class.getModifiers()));
        for (var campo : AchadoEstruturado.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertTrue(Modifier.isPrivate(campo.getModifiers()) && Modifier.isFinal(campo.getModifiers()),
                        campo.getName());
            }
        }
    }
}
