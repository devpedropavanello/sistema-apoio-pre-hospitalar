package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.EstadoInformacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.InformacaoRelatada;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemInformacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.RelatoEstruturado;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RelatoEstruturadoResultTest {

    private static final OcorrenciaId ID = new OcorrenciaId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
    private static final Instant PROCESSADO_EM = Instant.parse("2026-10-25T00:00:00Z");
    private static final RelatoEstruturado INFORMACOES = RelatoEstruturado.create(
            InformacaoRelatada.create(
                    EstadoInformacao.INFORMADO, "Relato sintético", OrigemInformacao.ESTRUTURACAO_MANUAL));

    private static void assertInvalida(String campo, Executable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao);
        assertEquals(campo, e.getCampo());
        assertEquals("OBRIGATORIO", e.getCodigo());
    }

    @Test
    void aceitaResultadoValidoPreservandoOsDados() {
        RelatoEstruturadoResult resultado = new RelatoEstruturadoResult(
                ID, OrigemRelato.DESCRICAO_OCORRENCIA, PROCESSADO_EM, INFORMACOES);
        assertAll(
                () -> assertSame(ID, resultado.ocorrenciaId()),
                () -> assertEquals(OrigemRelato.DESCRICAO_OCORRENCIA, resultado.origemRelato()),
                () -> assertSame(PROCESSADO_EM, resultado.processadoEm()),
                () -> assertSame(INFORMACOES, resultado.informacoes()));
    }

    @Test
    void rejeitaIdentificadorNulo() {
        assertInvalida("ocorrenciaId", () -> new RelatoEstruturadoResult(
                null, OrigemRelato.DESCRICAO_OCORRENCIA, PROCESSADO_EM, INFORMACOES));
    }

    @Test
    void rejeitaOrigemDoRelatoNula() {
        assertInvalida("origemRelato", () -> new RelatoEstruturadoResult(
                ID, null, PROCESSADO_EM, INFORMACOES));
    }

    @Test
    void rejeitaInstanteDeProcessamentoNulo() {
        assertInvalida("processadoEm", () -> new RelatoEstruturadoResult(
                ID, OrigemRelato.DESCRICAO_OCORRENCIA, null, INFORMACOES));
    }

    @Test
    void rejeitaInformacoesNulas() {
        assertInvalida("informacoes", () -> new RelatoEstruturadoResult(
                ID, OrigemRelato.DESCRICAO_OCORRENCIA, PROCESSADO_EM, null));
    }

    @Test
    void preservaPrecisaoDeMicrossegundosSemAlterarOInstante() {
        Instant comMicrossegundos = Instant.parse("2026-10-25T00:00:00.123456Z");
        RelatoEstruturadoResult resultado = new RelatoEstruturadoResult(
                ID, OrigemRelato.DESCRICAO_OCORRENCIA, comMicrossegundos, INFORMACOES);
        assertAll(
                () -> assertEquals(comMicrossegundos, resultado.processadoEm()),
                () -> assertEquals(123_456_000, resultado.processadoEm().getNano()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2026-10-25T00:00:00Z",
            "2026-10-25T00:00:00.1Z",
            "2026-10-25T00:00:00.123Z",
            "2026-10-25T00:00:00.123456Z",
            "2026-10-25T00:00:00.000001Z",
            "2026-10-25T00:00:00.999999Z",
            "2026-10-25T00:00:00.123456000Z" })
    void aceitaInstanteComPrecisaoAteMicrossegundosPreservandoOValor(String texto) {
        Instant instante = Instant.parse(texto);
        RelatoEstruturadoResult resultado = new RelatoEstruturadoResult(
                ID, OrigemRelato.DESCRICAO_OCORRENCIA, instante, INFORMACOES);
        assertAll(
                () -> assertSame(instante, resultado.processadoEm()),
                () -> assertEquals(0, resultado.processadoEm().getNano() % 1_000));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "2026-10-25T00:00:00.123456789Z",
            "2026-10-25T00:00:00.000000001Z",
            "2026-10-25T00:00:00.000000999Z",
            "2026-10-25T00:00:00.123456001Z",
            "2026-10-25T00:00:00.000001500Z",
            "2026-10-25T00:00:00.999999999Z" })
    void rejeitaInstanteComPrecisaoSuperiorAMicrossegundos(String texto) {
        Instant instante = Instant.parse(texto);
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> new RelatoEstruturadoResult(
                        ID, OrigemRelato.DESCRICAO_OCORRENCIA, instante, INFORMACOES));
        assertAll(
                () -> assertEquals("processadoEm", e.getCampo()),
                () -> assertEquals("FORMATO_INVALIDO", e.getCodigo()));
    }

    @Test
    void naoArredondaNemTruncaInstanteComPrecisaoSuperiorAMicrossegundos() {
        Instant instante = Instant.parse("2026-10-25T00:00:00.123456789Z");
        assertThrows(OcorrenciaInvalidaException.class, () -> new RelatoEstruturadoResult(
                ID, OrigemRelato.DESCRICAO_OCORRENCIA, instante, INFORMACOES));
        assertEquals(123_456_789, instante.getNano());
    }

    @Test
    void resultadosComOsMesmosDadosSaoIguais() {
        RelatoEstruturadoResult primeiro = new RelatoEstruturadoResult(
                ID, OrigemRelato.DESCRICAO_OCORRENCIA, PROCESSADO_EM, INFORMACOES);
        RelatoEstruturadoResult segundo = new RelatoEstruturadoResult(
                ID, OrigemRelato.DESCRICAO_OCORRENCIA, PROCESSADO_EM, INFORMACOES);
        RelatoEstruturadoResult outroInstante = new RelatoEstruturadoResult(
                ID, OrigemRelato.DESCRICAO_OCORRENCIA, PROCESSADO_EM.plusSeconds(1), INFORMACOES);
        assertAll(
                () -> assertEquals(primeiro, segundo),
                () -> assertEquals(primeiro.hashCode(), segundo.hashCode()),
                () -> assertNotEquals(primeiro, outroInstante));
    }

    @Test
    void eImutavelPoisTemApenasCamposFinais() {
        assertAll(
                () -> assertTrue(RelatoEstruturadoResult.class.isRecord()),
                () -> assertTrue(Modifier.isFinal(RelatoEstruturadoResult.class.getModifiers())),
                () -> assertTrue(Arrays.stream(RelatoEstruturadoResult.class.getDeclaredFields())
                        .filter(campo -> !Modifier.isStatic(campo.getModifiers()))
                        .allMatch(campo -> Modifier.isFinal(campo.getModifiers()))));
    }

    @Test
    void origemDoRelatoPossuiSomenteDescricaoDaOcorrencia() {
        assertEquals(
                List.of("DESCRICAO_OCORRENCIA"),
                Arrays.stream(OrigemRelato.values()).map(Enum::name).toList());
    }
}
