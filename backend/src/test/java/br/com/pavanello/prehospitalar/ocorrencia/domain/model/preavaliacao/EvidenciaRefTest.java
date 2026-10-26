package br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvidenciaRefTest {

    private static final UUID FONTE = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID OUTRA_FONTE = UUID.fromString("00000000-0000-0000-0000-0000000000a2");

    private static void assertInvalida(String campo, String codigo, Executable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao);
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    @Test
    void preservaFonteERevisaoInformadas() {
        EvidenciaRef evidencia = new EvidenciaRef(FONTE, 3);
        assertAll(
                () -> assertEquals(FONTE, evidencia.fonte()),
                () -> assertEquals(3, evidencia.revisao()));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, Integer.MAX_VALUE })
    void aceitaRevisaoPositiva(int revisao) {
        assertEquals(revisao, new EvidenciaRef(FONTE, revisao).revisao());
    }

    @Test
    void rejeitaFonteNula() {
        assertInvalida("fonte", "OBRIGATORIO", () -> new EvidenciaRef(null, 1));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, -1, Integer.MIN_VALUE })
    void rejeitaRevisaoNaoPositiva(int revisao) {
        assertInvalida("revisao", "FORMATO_INVALIDO", () -> new EvidenciaRef(FONTE, revisao));
    }

    @Test
    void mensagemDaExcecaoNaoContemValorRejeitado() {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> new EvidenciaRef(FONTE, -12345));
        assertAll(
                () -> assertEquals("Campo 'revisao' inválido: FORMATO_INVALIDO", e.getMessage()),
                () -> assertFalse(e.getMessage().contains("12345")));
    }

    @Test
    void comparaPorConteudoEPossuiMesmoHashCode() {
        assertAll(
                () -> assertEquals(new EvidenciaRef(FONTE, 1), new EvidenciaRef(FONTE, 1)),
                () -> assertEquals(new EvidenciaRef(FONTE, 1).hashCode(), new EvidenciaRef(FONTE, 1).hashCode()));
    }

    @Test
    void referenciasDiferentesNaoSaoEquivalentes() {
        EvidenciaRef base = new EvidenciaRef(FONTE, 1);
        assertAll(
                () -> assertNotEquals(base, new EvidenciaRef(OUTRA_FONTE, 1)),
                () -> assertNotEquals(base, new EvidenciaRef(FONTE, 2)),
                () -> assertNotEquals(base, null));
    }

    @Test
    void eImutavel() {
        assertTrue(Modifier.isFinal(EvidenciaRef.class.getModifiers()));
        for (var campo : EvidenciaRef.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertTrue(Modifier.isPrivate(campo.getModifiers()) && Modifier.isFinal(campo.getModifiers()),
                        campo.getName());
            }
        }
    }

    @Test
    void contratoContemApenasIdentificadorOpacoERevisao() {
        var tipos = Arrays.stream(EvidenciaRef.class.getRecordComponents())
                .<Class<?>>map(componente -> componente.getType())
                .toList();
        assertEquals(List.of(UUID.class, int.class), tipos);
    }
}
