package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OcorrenciaReconstituicaoTest {

    private static final OcorrenciaId ID = new OcorrenciaId(UUID.fromString("00000000-0000-4000-8000-000000000032"));
    private static final String DESCRICAO = " \tDescrição histórica 😀 \n";
    private static final String TELEFONE = "+5511999990000";
    private static final Localizacao LOCALIZACAO = Localizacao.create(-23.55, -46.63, "Rua Sintética, 100");
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456789Z");

    @Test
    void reconstituiRecebidaPreservandoDadosHistoricosENanossegundos() {
        Ocorrencia ocorrencia = Ocorrencia.reconstituir(
                ID, DESCRICAO, TELEFONE, LOCALIZACAO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM, null);

        assertAll(
                () -> assertSame(ID, ocorrencia.id()),
                () -> assertEquals(DESCRICAO, ocorrencia.descricao()),
                () -> assertEquals(TELEFONE, ocorrencia.telefoneContato()),
                () -> assertSame(LOCALIZACAO, ocorrencia.localizacao()),
                () -> assertEquals(REGISTRADA_EM, ocorrencia.registradaEm()),
                () -> assertEquals(StatusOcorrencia.RECEBIDA, ocorrencia.status()),
                () -> assertTrue(ocorrencia.avaliacao().isEmpty()));
    }

    @Test
    void avaliarPreservaDadosReconstituidosSemReaplicarNormalizacaoDaCriacao() {
        Ocorrencia original = Ocorrencia.reconstituir(
                ID, DESCRICAO, TELEFONE, LOCALIZACAO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM, null);
        AvaliacaoOcorrencia avaliacao = AvaliacaoOcorrencia.create("Observação sintética",
                AutorAvaliacao.create(" Emissor 😀 ", " Sujeito ABC "), REGISTRADA_EM.plusNanos(1));

        Ocorrencia avaliada = original.avaliar(avaliacao);

        assertAll(
                () -> assertNotSame(original, avaliada),
                () -> assertEquals(DESCRICAO, avaliada.descricao()),
                () -> assertEquals(TELEFONE, avaliada.telefoneContato()),
                () -> assertSame(ID, avaliada.id()),
                () -> assertSame(LOCALIZACAO, avaliada.localizacao()),
                () -> assertEquals(REGISTRADA_EM, avaliada.registradaEm()),
                () -> assertEquals(StatusOcorrencia.AVALIADA, avaliada.status()),
                () -> assertSame(avaliacao, avaliada.avaliacao().orElseThrow()),
                () -> assertEquals(StatusOcorrencia.RECEBIDA, original.status()),
                () -> assertEquals(DESCRICAO, original.descricao()),
                () -> assertTrue(original.avaliacao().isEmpty()),
                () -> assertEquals("Descrição histórica 😀", Ocorrencia.create(
                        ID, DESCRICAO, " " + TELEFONE + " ", LOCALIZACAO, REGISTRADA_EM).descricao()));
    }

    @Test
    void reconstituiAvaliadaComAutoriaENanossegundosSemPermitirSegundaAvaliacao() {
        AvaliacaoOcorrencia avaliacao = avaliacao(REGISTRADA_EM.plusNanos(1));

        Ocorrencia ocorrencia = reconstituir(StatusOcorrencia.AVALIADA, avaliacao);

        assertAll(
                () -> assertEquals(DESCRICAO, ocorrencia.descricao()),
                () -> assertSame(avaliacao, ocorrencia.avaliacao().orElseThrow()),
                () -> assertEquals(REGISTRADA_EM.plusNanos(1), ocorrencia.avaliacao().orElseThrow().avaliadaEm()),
                () -> assertThrows(OcorrenciaJaAvaliadaException.class, () -> ocorrencia.avaliar(avaliacao)),
                () -> assertSame(avaliacao, ocorrencia.avaliacao().orElseThrow()));
    }

    @Test
    void rejeitaStatusAusente() {
        assertInvalida("status", "OBRIGATORIO", () -> reconstituir(null, null));
    }

    @Test
    void rejeitaAvaliadaSemAvaliacao() {
        assertInvalida("avaliacao", "INCOMPATIVEL_COM_STATUS", () -> reconstituir(StatusOcorrencia.AVALIADA, null));
    }

    @Test
    void rejeitaRecebidaComAvaliacao() {
        assertInvalida("avaliacao", "INCOMPATIVEL_COM_STATUS",
                () -> reconstituir(StatusOcorrencia.RECEBIDA, avaliacao(REGISTRADA_EM)));
    }

    @Test
    void rejeitaAvaliacaoAnteriorAoRegistroSemTruncarNanossegundos() {
        assertInvalida("avaliadaEm", "ANTERIOR_AO_REGISTRO",
                () -> reconstituir(StatusOcorrencia.AVALIADA, avaliacao(REGISTRADA_EM.minusNanos(1))));
    }

    @Test
    void aceitaAvaliacaoNoInstanteExatoDoRegistro() {
        assertEquals(REGISTRADA_EM, reconstituir(StatusOcorrencia.AVALIADA, avaliacao(REGISTRADA_EM))
                .avaliacao().orElseThrow().avaliadaEm());
    }

    @Test
    void rejeitaDadosObrigatoriosAusentes() {
        assertAll(
                () -> assertInvalida("id", "OBRIGATORIO", () -> Ocorrencia.reconstituir(
                        null, DESCRICAO, TELEFONE, LOCALIZACAO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM, null)),
                () -> assertInvalida("localizacao", "OBRIGATORIO", () -> Ocorrencia.reconstituir(
                        ID, DESCRICAO, TELEFONE, null, StatusOcorrencia.RECEBIDA, REGISTRADA_EM, null)),
                () -> assertInvalida("registradaEm", "OBRIGATORIO", () -> Ocorrencia.reconstituir(
                        ID, DESCRICAO, TELEFONE, LOCALIZACAO, StatusOcorrencia.RECEBIDA, null, null)));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t\n", "a\0b"})
    void rejeitaDescricaoNaoRepresentavelNoDominio(String descricao) {
        assertThrows(OcorrenciaInvalidaException.class, () -> Ocorrencia.reconstituir(
                ID, descricao, TELEFONE, LOCALIZACAO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM, null));
    }

    @Test
    void tamanhoDaDescricaoHistoricaIncluiBordasSemNormalizar() {
        String limite = " " + "😀".repeat(3998) + "\n";
        Ocorrencia ocorrencia = Ocorrencia.reconstituir(
                ID, limite, TELEFONE, LOCALIZACAO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM, null);

        assertEquals(limite, ocorrencia.descricao());
        assertInvalida("descricao", "TAMANHO_EXCEDIDO", () -> Ocorrencia.reconstituir(
                ID, limite + " ", TELEFONE, LOCALIZACAO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM, null));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", " +5511999990000 ", "5511999990000", "+1", "+1234567890123456"})
    void rejeitaTelefoneInvalidoSemCorrigirNaLeitura(String telefone) {
        assertThrows(OcorrenciaInvalidaException.class, () -> Ocorrencia.reconstituir(
                ID, DESCRICAO, telefone, LOCALIZACAO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM, null));
    }

    private static Ocorrencia reconstituir(StatusOcorrencia status, AvaliacaoOcorrencia avaliacao) {
        return Ocorrencia.reconstituir(ID, DESCRICAO, TELEFONE, LOCALIZACAO, status, REGISTRADA_EM, avaliacao);
    }

    private static AvaliacaoOcorrencia avaliacao(Instant instante) {
        return AvaliacaoOcorrencia.create("Observação sintética", AutorAvaliacao.create(" Emissor 😀 ", " Sujeito ABC "),
                instante);
    }

    private static void assertInvalida(String campo, String codigo, Runnable acao) {
        OcorrenciaInvalidaException erro = assertThrows(OcorrenciaInvalidaException.class, acao::run);
        assertEquals(campo, erro.getCampo());
        assertEquals(codigo, erro.getCodigo());
    }
}
