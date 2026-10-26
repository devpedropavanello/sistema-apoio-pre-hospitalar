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

class PendenciaDadosTest {

    private static final EvidenciaRef EVIDENCIA =
            new EvidenciaRef(UUID.fromString("00000000-0000-0000-0000-0000000000c1"), 1);
    private static final EvidenciaRef OUTRA_EVIDENCIA =
            new EvidenciaRef(UUID.fromString("00000000-0000-0000-0000-0000000000c2"), 1);

    private static void assertInvalida(String campo, String codigo, Executable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao);
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    @Test
    void motivosPossiveisSaoTresEDistintos() {
        assertEquals(
                List.of("AMBIGUIDADE", "CONFLITO", "CONTEUDO_NAO_REPRESENTAVEL"),
                Arrays.stream(MotivoPendencia.values()).map(Enum::name).toList());
    }

    @ParameterizedTest
    @EnumSource(MotivoPendencia.class)
    void preservaMotivoEEvidenciasRelacionadas(MotivoPendencia motivo) {
        PendenciaDados pendencia = new PendenciaDados(motivo, List.of(EVIDENCIA, OUTRA_EVIDENCIA));
        assertAll(
                () -> assertEquals(motivo, pendencia.motivo()),
                () -> assertEquals(List.of(EVIDENCIA, OUTRA_EVIDENCIA), pendencia.evidencias()));
    }

    @ParameterizedTest
    @EnumSource(MotivoPendencia.class)
    void aceitaPendenciaSemEvidenciaLocalizada(MotivoPendencia motivo) {
        PendenciaDados pendencia = new PendenciaDados(motivo, List.of());
        assertAll(
                () -> assertEquals(motivo, pendencia.motivo()),
                () -> assertTrue(pendencia.evidencias().isEmpty()));
    }

    @Test
    void rejeitaMotivoNulo() {
        assertInvalida("motivo", "OBRIGATORIO", () -> new PendenciaDados(null, List.of(EVIDENCIA)));
    }

    @Test
    void rejeitaColecaoNula() {
        assertInvalida("evidencias", "OBRIGATORIO", () -> new PendenciaDados(MotivoPendencia.CONFLITO, null));
    }

    @Test
    void rejeitaElementoNuloNaColecao() {
        List<EvidenciaRef> comNulo = new ArrayList<>();
        comNulo.add(null);
        assertInvalida("evidencias", "OBRIGATORIO", () -> new PendenciaDados(MotivoPendencia.CONFLITO, comNulo));
    }

    @Test
    void colecaoExpostaNaoPodeSerModificada() {
        PendenciaDados pendencia = new PendenciaDados(MotivoPendencia.AMBIGUIDADE, List.of(EVIDENCIA));
        assertThrows(UnsupportedOperationException.class, () -> pendencia.evidencias().add(OUTRA_EVIDENCIA));
    }

    @Test
    void alteracaoPosteriorNaColecaoOriginalNaoAfetaAPendencia() {
        List<EvidenciaRef> original = new ArrayList<>(List.of(EVIDENCIA));
        PendenciaDados pendencia = new PendenciaDados(MotivoPendencia.AMBIGUIDADE, original);
        original.add(OUTRA_EVIDENCIA);
        original.clear();
        assertEquals(List.of(EVIDENCIA), pendencia.evidencias());
    }

    @Test
    void comparaPorConteudoEPossuiMesmoHashCode() {
        PendenciaDados primeira = new PendenciaDados(MotivoPendencia.CONFLITO, List.of(EVIDENCIA));
        PendenciaDados segunda = new PendenciaDados(MotivoPendencia.CONFLITO, new ArrayList<>(List.of(EVIDENCIA)));
        assertAll(
                () -> assertEquals(primeira, segunda),
                () -> assertEquals(primeira.hashCode(), segunda.hashCode()));
    }

    @Test
    void pendenciasDiferentesNaoSaoEquivalentes() {
        PendenciaDados base = new PendenciaDados(MotivoPendencia.CONFLITO, List.of(EVIDENCIA));
        assertAll(
                () -> assertNotEquals(base, new PendenciaDados(MotivoPendencia.AMBIGUIDADE, List.of(EVIDENCIA))),
                () -> assertNotEquals(base, new PendenciaDados(MotivoPendencia.CONFLITO, List.of())),
                () -> assertNotEquals(base, null));
    }

    @Test
    void naoArmazenaTextoLivre() {
        for (var componente : PendenciaDados.class.getRecordComponents()) {
            assertFalse(CharSequence.class.isAssignableFrom(componente.getType()), componente.getName());
        }
    }

    @Test
    void eImutavel() {
        assertTrue(Modifier.isFinal(PendenciaDados.class.getModifiers()));
        for (var campo : PendenciaDados.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertTrue(Modifier.isPrivate(campo.getModifiers()) && Modifier.isFinal(campo.getModifiers()),
                        campo.getName());
            }
        }
    }
}
