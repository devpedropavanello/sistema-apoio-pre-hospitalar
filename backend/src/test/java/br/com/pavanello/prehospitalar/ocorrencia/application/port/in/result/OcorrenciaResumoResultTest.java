package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OcorrenciaResumoResultTest {

    private static final OcorrenciaId ID = new OcorrenciaId(UUID.fromString("11111111-2222-3333-4444-555555555555"));
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");

    @Test
    void expoeOsDadosMinimosDaListagem() {
        OcorrenciaResumoResult resumo = new OcorrenciaResumoResult(ID, StatusOcorrencia.RECEBIDA, REGISTRADA_EM);

        assertAll(
                () -> assertEquals(ID, resumo.id()),
                () -> assertEquals(StatusOcorrencia.RECEBIDA, resumo.status()),
                () -> assertEquals(REGISTRADA_EM, resumo.registradaEm()));
    }

    @Test
    void preservaOInstanteDeRegistroComPrecisaoDeMicrossegundos() {
        OcorrenciaResumoResult resumo = new OcorrenciaResumoResult(ID, StatusOcorrencia.RECEBIDA, REGISTRADA_EM);

        assertEquals(123_456_000, resumo.registradaEm().getNano());
    }

    @Test
    void rejeitaIdentificadorNulo() {
        assertThrows(
                NullPointerException.class,
                () -> new OcorrenciaResumoResult(null, StatusOcorrencia.RECEBIDA, REGISTRADA_EM));
    }

    @Test
    void rejeitaStatusNulo() {
        assertThrows(NullPointerException.class, () -> new OcorrenciaResumoResult(ID, null, REGISTRADA_EM));
    }

    @Test
    void rejeitaInstanteDeRegistroNulo() {
        assertThrows(
                NullPointerException.class,
                () -> new OcorrenciaResumoResult(ID, StatusOcorrencia.RECEBIDA, null));
    }

    @Test
    void comparaPorConteudo() {
        OcorrenciaResumoResult umResumo = new OcorrenciaResumoResult(ID, StatusOcorrencia.RECEBIDA, REGISTRADA_EM);
        OcorrenciaResumoResult outroResumo = new OcorrenciaResumoResult(ID, StatusOcorrencia.RECEBIDA, REGISTRADA_EM);

        assertAll(
                () -> assertEquals(umResumo, outroResumo),
                () -> assertEquals(umResumo.hashCode(), outroResumo.hashCode()));
    }

    @Test
    void diferenciaResumosDeOcorrenciasDistintas() {
        OcorrenciaResumoResult umResumo = new OcorrenciaResumoResult(ID, StatusOcorrencia.RECEBIDA, REGISTRADA_EM);
        OcorrenciaResumoResult outroResumo = new OcorrenciaResumoResult(
                new OcorrenciaId(UUID.fromString("99999999-8888-7777-6666-555555555555")),
                StatusOcorrencia.RECEBIDA,
                REGISTRADA_EM);

        assertNotEquals(umResumo, outroResumo);
    }

    @Test
    void naoExpoeRelatoContatoLocalizacaoNemDadosDePreAvaliacao() {
        Set<String> componentes = Arrays.stream(OcorrenciaResumoResult.class.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(Collectors.toSet());

        assertEquals(Set.of("id", "status", "registradaEm"), componentes);
    }

    @Test
    void naoExpoeTiposDeInfraestruturaNemDoMotorDePreAvaliacao() {
        List<String> pacotesDosComponentes = Arrays.stream(OcorrenciaResumoResult.class.getRecordComponents())
                .map(componente -> componente.getType().getPackageName())
                .toList();

        assertAll(
                () -> assertFalse(pacotesDosComponentes.stream().anyMatch(p -> p.contains(".infrastructure."))),
                () -> assertFalse(pacotesDosComponentes.stream().anyMatch(p -> p.contains(".preavaliacao"))));
    }

    @Test
    void representacaoTextualNaoRevelaDadosSensiveis() {
        String texto = new OcorrenciaResumoResult(ID, StatusOcorrencia.RECEBIDA, REGISTRADA_EM).toString();

        assertAll(
                () -> assertFalse(texto.contains("telefone")),
                () -> assertFalse(texto.contains("descricao")),
                () -> assertFalse(texto.contains("localizacao")));
    }
}
