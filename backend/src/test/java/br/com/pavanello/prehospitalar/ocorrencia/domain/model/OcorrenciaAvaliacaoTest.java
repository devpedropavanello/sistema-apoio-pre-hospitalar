package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OcorrenciaAvaliacaoTest {

    private static final OcorrenciaId ID = new OcorrenciaId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");
    private static final Instant AVALIADA_EM = Instant.parse("2026-01-01T12:30:00Z");
    private static final Localizacao LOCALIZACAO = Localizacao.create(-23.55, -46.63, null);
    private static final String TELEFONE = "+5511999999999";
    private static final AutorAvaliacao AUTOR = AutorAvaliacao.create("https://identidade.exemplo.test", "operador-01");

    private static Ocorrencia recebida() {
        return Ocorrencia.create(ID, "Queda de moto", TELEFONE, LOCALIZACAO, REGISTRADA_EM);
    }

    private static AvaliacaoOcorrencia avaliacao(Instant avaliadaEm) {
        return AvaliacaoOcorrencia.create("Paciente consciente", AUTOR, avaliadaEm);
    }

    private static void assertInvalida(String campo, String codigo, Executable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao);
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    @Test
    void ocorrenciaRecebidaNaoPossuiAvaliacao() {
        Ocorrencia ocorrencia = recebida();
        assertAll(
                () -> assertEquals(StatusOcorrencia.RECEBIDA, ocorrencia.status()),
                () -> assertEquals(Optional.empty(), ocorrencia.avaliacao()));
    }

    @Test
    void avaliarProduzNovaInstanciaAvaliadaComAAvaliacaoInformada() {
        Ocorrencia original = recebida();
        AvaliacaoOcorrencia avaliacao = avaliacao(AVALIADA_EM);

        Ocorrencia avaliada = original.avaliar(avaliacao);

        assertAll(
                () -> assertNotSame(original, avaliada),
                () -> assertEquals(StatusOcorrencia.AVALIADA, avaliada.status()),
                () -> assertSame(avaliacao, avaliada.avaliacao().orElseThrow()));
    }

    @Test
    void avaliarPreservaTodosOsDadosOriginais() {
        Ocorrencia original = recebida();

        Ocorrencia avaliada = original.avaliar(avaliacao(AVALIADA_EM));

        assertAll(
                () -> assertSame(original.id(), avaliada.id()),
                () -> assertEquals(original.descricao(), avaliada.descricao()),
                () -> assertEquals(original.telefoneContato(), avaliada.telefoneContato()),
                () -> assertSame(original.localizacao(), avaliada.localizacao()),
                () -> assertEquals(original.registradaEm(), avaliada.registradaEm()));
    }

    @Test
    void avaliarNaoAlteraAInstanciaOriginal() {
        Ocorrencia original = recebida();

        original.avaliar(avaliacao(AVALIADA_EM));

        assertAll(
                () -> assertEquals(StatusOcorrencia.RECEBIDA, original.status()),
                () -> assertEquals(Optional.empty(), original.avaliacao()),
                () -> assertEquals("Queda de moto", original.descricao()));
    }

    @Test
    void rejeitaSegundaAvaliacaoPorRegraDeDominio() {
        Ocorrencia avaliada = recebida().avaliar(avaliacao(AVALIADA_EM));
        AvaliacaoOcorrencia outra = AvaliacaoOcorrencia.create("Outra avaliação",
                AutorAvaliacao.create("https://identidade.exemplo.test", "operador-02"), AVALIADA_EM.plusSeconds(60));

        OcorrenciaJaAvaliadaException e = assertThrows(OcorrenciaJaAvaliadaException.class,
                () -> avaliada.avaliar(outra));

        assertAll(
                () -> assertEquals(ID, e.getOcorrenciaId()),
                () -> assertEquals("Ocorrência já avaliada", e.getMessage()));
    }

    @Test
    void segundaAvaliacaoRejeitadaNaoSubstituiAAvaliacaoExistente() {
        AvaliacaoOcorrencia primeira = avaliacao(AVALIADA_EM);
        Ocorrencia avaliada = recebida().avaliar(primeira);

        assertThrows(OcorrenciaJaAvaliadaException.class,
                () -> avaliada.avaliar(avaliacao(AVALIADA_EM.plusSeconds(60))));

        assertAll(
                () -> assertEquals(StatusOcorrencia.AVALIADA, avaliada.status()),
                () -> assertSame(primeira, avaliada.avaliacao().orElseThrow()));
    }

    @Test
    void segundaAvaliacaoIdenticaTambemERejeitada() {
        AvaliacaoOcorrencia avaliacao = avaliacao(AVALIADA_EM);
        Ocorrencia avaliada = recebida().avaliar(avaliacao);

        assertThrows(OcorrenciaJaAvaliadaException.class, () -> avaliada.avaliar(avaliacao));
    }

    @Test
    void rejeitaAvaliacaoNula() {
        Ocorrencia original = recebida();

        assertInvalida("avaliacao", "OBRIGATORIO", () -> original.avaliar(null));
        assertEquals(StatusOcorrencia.RECEBIDA, original.status());
    }

    @Test
    void aceitaAvaliacaoNoMesmoInstanteDoRegistro() {
        Ocorrencia avaliada = recebida().avaliar(avaliacao(REGISTRADA_EM));

        assertAll(
                () -> assertEquals(StatusOcorrencia.AVALIADA, avaliada.status()),
                () -> assertEquals(REGISTRADA_EM, avaliada.avaliacao().orElseThrow().avaliadaEm()));
    }

    @Test
    void aceitaAvaliacaoUmNanossegundoAposORegistro() {
        Ocorrencia avaliada = recebida().avaliar(avaliacao(REGISTRADA_EM.plusNanos(1)));

        assertEquals(REGISTRADA_EM.plusNanos(1), avaliada.avaliacao().orElseThrow().avaliadaEm());
    }

    @Test
    void rejeitaAvaliacaoUmNanossegundoAntesDoRegistro() {
        Ocorrencia original = recebida();

        assertInvalida("avaliadaEm", "ANTERIOR_AO_REGISTRO",
                () -> original.avaliar(avaliacao(REGISTRADA_EM.minusNanos(1))));
        assertAll(
                () -> assertEquals(StatusOcorrencia.RECEBIDA, original.status()),
                () -> assertEquals(Optional.empty(), original.avaliacao()));
    }

    @Test
    void rejeitaAvaliacaoMuitoAnteriorAoRegistro() {
        assertInvalida("avaliadaEm", "ANTERIOR_AO_REGISTRO",
                () -> recebida().avaliar(avaliacao(REGISTRADA_EM.minusSeconds(3600))));
    }

    @Test
    void preservaPrecisaoTemporalDaAvaliacaoSemTruncar() {
        Instant comNanos = Instant.parse("2026-01-01T12:30:00.123456789Z");

        Ocorrencia avaliada = recebida().avaliar(avaliacao(comNanos));

        assertEquals(comNanos, avaliada.avaliacao().orElseThrow().avaliadaEm());
    }

    @Test
    void novasOcorrenciasContinuamNascendoRecebidas() {
        assertEquals(StatusOcorrencia.RECEBIDA, recebida().status());
    }

    @Test
    void exceptionDeSegundaAvaliacaoNaoEHerdeiraDeOcorrenciaInvalida() {
        assertFalse(OcorrenciaInvalidaException.class.isAssignableFrom(OcorrenciaJaAvaliadaException.class));
        assertTrue(RuntimeException.class.isAssignableFrom(OcorrenciaJaAvaliadaException.class));
    }

    @Test
    void avaliarNaoExpoeMutadores() {
        for (var metodo : Ocorrencia.class.getDeclaredMethods()) {
            assertFalse(metodo.getName().startsWith("set"), metodo.getName());
            if (metodo.getName().equals("avaliar")) {
                assertEquals(Ocorrencia.class, metodo.getReturnType());
                assertTrue(Modifier.isPublic(metodo.getModifiers()));
            }
        }
    }
}
