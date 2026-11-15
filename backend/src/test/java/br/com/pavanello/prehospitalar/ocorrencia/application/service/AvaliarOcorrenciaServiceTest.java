package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.lang.reflect.RecordComponent;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.OcorrenciaNaoEncontradaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.AvaliarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AvaliarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaJaAvaliadaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AvaliarOcorrenciaServiceTest {

    private static final OcorrenciaId ID = new OcorrenciaId(
            UUID.fromString("4b9f3a52-7f3c-4d55-9a1e-2f7f3c0b8e11"));
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");
    private static final Instant AVALIADA_EM = Instant.parse("2026-01-01T12:30:00.654321Z");
    private static final String DESCRICAO = "Descrição sintética da ocorrência";
    private static final String TELEFONE = "+5511999990000";
    private static final String OBSERVACOES = "Observação sintética do regulador";
    private static final AutorAvaliacao AUTOR = AutorAvaliacao.create(
            "https://emissor.teste/realms/sintetico", "sujeito-sintetico");
    private static final String NUL = Character.toString(0);

    @Mock
    private OcorrenciaRepository ocorrenciaRepository;

    private static Ocorrencia recebida() {
        return Ocorrencia.create(ID, DESCRICAO, TELEFONE,
                Localizacao.create(-23.55052, -46.633308, "Rua Sintética, 100"), REGISTRADA_EM);
    }

    private static Ocorrencia avaliadaAnteriormente() {
        return recebida().avaliar(AvaliacaoOcorrencia.create(
                "Avaliação já confirmada", AutorAvaliacao.create("https://outro-emissor", "outro-sujeito"),
                REGISTRADA_EM.plusSeconds(60)));
    }

    private static AvaliarOcorrenciaCommand comando(String observacoes) {
        return new AvaliarOcorrenciaCommand(ID, observacoes, AUTOR);
    }

    private AvaliarOcorrenciaService servico(RelogioContador relogio) {
        return new AvaliarOcorrenciaService(ocorrenciaRepository, relogio);
    }

    private Ocorrencia enviadaAoRepositorio() {
        ArgumentCaptor<Ocorrencia> captor = ArgumentCaptor.forClass(Ocorrencia.class);
        verify(ocorrenciaRepository, times(1)).atualizarAvaliacaoSeRecebida(captor.capture());
        return captor.getValue();
    }

    private void verificarSemEscrita() {
        verify(ocorrenciaRepository, never()).atualizarAvaliacaoSeRecebida(any());
        verify(ocorrenciaRepository, never()).save(any());
    }

    @Test
    void avaliaOcorrenciaRecebidaEDevolveResultadoMinimo() {
        RelogioContador relogio = new RelogioContador(AVALIADA_EM);
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(true);

        AvaliarOcorrenciaResult resultado = servico(relogio).avaliar(comando(OBSERVACOES));

        assertAll(
                () -> assertEquals(ID, resultado.id()),
                () -> assertEquals(StatusOcorrencia.AVALIADA, resultado.status()),
                () -> assertEquals(AVALIADA_EM, resultado.avaliadaEm()));
    }

    @Test
    void enviaAoRepositorioNovoAgregadoAvaliadoPreservandoDadosOriginais() {
        Ocorrencia original = recebida();
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(original));
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(true);

        servico(new RelogioContador(AVALIADA_EM)).avaliar(comando(OBSERVACOES));

        Ocorrencia enviada = enviadaAoRepositorio();
        AvaliacaoOcorrencia avaliacao = enviada.avaliacao().orElseThrow();
        assertAll(
                () -> assertNotSame(original, enviada),
                () -> assertEquals(StatusOcorrencia.AVALIADA, enviada.status()),
                () -> assertEquals(ID, enviada.id()),
                () -> assertEquals(original.descricao(), enviada.descricao()),
                () -> assertEquals(original.telefoneContato(), enviada.telefoneContato()),
                () -> assertSame(original.localizacao(), enviada.localizacao()),
                () -> assertEquals(REGISTRADA_EM, enviada.registradaEm()),
                () -> assertEquals(OBSERVACOES, avaliacao.observacoes()),
                () -> assertEquals(AVALIADA_EM, avaliacao.avaliadaEm()),
                () -> assertEquals(StatusOcorrencia.RECEBIDA, original.status()),
                () -> assertTrue(original.avaliacao().isEmpty()));
    }

    @Test
    void preservaAutoriaRecebidaNoComando() {
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(true);

        servico(new RelogioContador(AVALIADA_EM)).avaliar(comando(OBSERVACOES));

        AutorAvaliacao autor = enviadaAoRepositorio().avaliacao().orElseThrow().autor();
        assertAll(
                () -> assertSame(AUTOR, autor),
                () -> assertEquals("https://emissor.teste/realms/sintetico", autor.issuer()),
                () -> assertEquals("sujeito-sintetico", autor.subject()));
    }

    @Test
    void delegaNormalizacaoDasObservacoesAoDominio() {
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(true);

        servico(new RelogioContador(AVALIADA_EM)).avaliar(comando("  \n Observação com bordas \t "));

        assertEquals("Observação com bordas", enviadaAoRepositorio().avaliacao().orElseThrow().observacoes());
    }

    @Test
    void recuperaAntesDeConsultarORelogioEAtualizaUmaUnicaVezSemSave() {
        RelogioContador relogio = new RelogioContador(AVALIADA_EM);
        when(ocorrenciaRepository.buscarPorId(ID)).thenAnswer(invocacao -> {
            assertEquals(0, relogio.leituras());
            return Optional.of(recebida());
        });
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(true);

        servico(relogio).avaliar(comando(OBSERVACOES));

        InOrder ordem = inOrder(ocorrenciaRepository);
        ordem.verify(ocorrenciaRepository).buscarPorId(ID);
        ordem.verify(ocorrenciaRepository).atualizarAvaliacaoSeRecebida(any());
        verifyNoMoreInteractions(ocorrenciaRepository);
        assertEquals(1, relogio.leituras());
    }

    @Test
    void truncaInstanteDoRelogioParaMicrossegundos() {
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(true);

        AvaliarOcorrenciaResult resultado = servico(
                new RelogioContador(Instant.parse("2026-01-01T12:30:00.654321789Z"))).avaliar(comando(OBSERVACOES));

        assertAll(
                () -> assertEquals(AVALIADA_EM, resultado.avaliadaEm()),
                () -> assertEquals(AVALIADA_EM, enviadaAoRepositorio().avaliacao().orElseThrow().avaliadaEm()));
    }

    @Test
    void truncaSemArredondarParaOSegundoSeguinte() {
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(true);

        AvaliarOcorrenciaResult resultado = servico(
                new RelogioContador(Instant.parse("2026-01-01T12:30:00.999999999Z"))).avaliar(comando(OBSERVACOES));

        assertEquals(Instant.parse("2026-01-01T12:30:00.999999Z"), resultado.avaliadaEm());
    }

    @Test
    void aceitaAvaliacaoNoMesmoInstanteDoRegistro() {
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(true);

        AvaliarOcorrenciaResult resultado = servico(new RelogioContador(REGISTRADA_EM)).avaliar(comando(OBSERVACOES));

        assertEquals(REGISTRADA_EM, resultado.avaliadaEm());
    }

    @Test
    void aceitaInstanteQueAposTruncamentoIgualaORegistro() {
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(true);

        AvaliarOcorrenciaResult resultado = servico(
                new RelogioContador(REGISTRADA_EM.plusNanos(999))).avaliar(comando(OBSERVACOES));

        assertEquals(REGISTRADA_EM, resultado.avaliadaEm());
    }

    @Test
    void sinalizaFalhaTecnicaQuandoRelogioDoServidorEAnteriorAoRegistro() {
        RelogioContador relogio = new RelogioContador(REGISTRADA_EM.minusNanos(1_000));
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));

        IllegalStateException erro = assertThrows(IllegalStateException.class,
                () -> servico(relogio).avaliar(comando(OBSERVACOES)));

        OcorrenciaInvalidaException causa = assertInstanceOf(OcorrenciaInvalidaException.class, erro.getCause());
        assertAll(
                () -> assertEquals(AvaliacaoOcorrencia.CAMPO_AVALIADA_EM, causa.getCampo()),
                () -> assertEquals(Ocorrencia.ANTERIOR_AO_REGISTRO, causa.getCodigo()),
                () -> assertEquals(1, relogio.leituras()));
        verificarSemEscrita();
    }

    @Test
    void naoAjustaInstanteQueAposTruncamentoFicaAnteriorAoRegistro() {
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));

        IllegalStateException erro = assertThrows(IllegalStateException.class,
                () -> servico(new RelogioContador(REGISTRADA_EM.minusNanos(1))).avaliar(comando(OBSERVACOES)));

        assertInstanceOf(OcorrenciaInvalidaException.class, erro.getCause());
        verificarSemEscrita();
    }

    @Test
    void rejeitaOcorrenciaInexistenteSemConsultarRelogioNemEscrever() {
        RelogioContador relogio = new RelogioContador(AVALIADA_EM);
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.empty());

        OcorrenciaNaoEncontradaException erro = assertThrows(OcorrenciaNaoEncontradaException.class,
                () -> servico(relogio).avaliar(comando(OBSERVACOES)));

        assertEquals(ID, erro.getOcorrenciaId());
        assertEquals(0, relogio.leituras());
        verificarSemEscrita();
    }

    @Test
    void rejeitaPelaRegraDoDominioOcorrenciaJaAvaliadaNaPrimeiraLeitura() {
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(avaliadaAnteriormente()));

        OcorrenciaJaAvaliadaException erro = assertThrows(OcorrenciaJaAvaliadaException.class,
                () -> servico(new RelogioContador(AVALIADA_EM)).avaliar(comando(OBSERVACOES)));

        assertEquals(ID, erro.getOcorrenciaId());
        verify(ocorrenciaRepository, times(1)).buscarPorId(ID);
        verificarSemEscrita();
    }

    @Test
    void rejeitaObservacoesBrancasSemEscrever() {
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));

        OcorrenciaInvalidaException erro = assertThrows(OcorrenciaInvalidaException.class,
                () -> servico(new RelogioContador(AVALIADA_EM)).avaliar(comando(" \n\t ")));

        assertEquals(AvaliacaoOcorrencia.CAMPO_OBSERVACOES, erro.getCampo());
        assertEquals(AvaliacaoOcorrencia.OBRIGATORIO, erro.getCodigo());
        verificarSemEscrita();
    }

    @Test
    void rejeitaObservacoesNulasPeloDominioSemEscrever() {
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));

        OcorrenciaInvalidaException erro = assertThrows(OcorrenciaInvalidaException.class,
                () -> servico(new RelogioContador(AVALIADA_EM)).avaliar(comando(null)));

        assertEquals(AvaliacaoOcorrencia.CAMPO_OBSERVACOES, erro.getCampo());
        assertEquals(AvaliacaoOcorrencia.OBRIGATORIO, erro.getCodigo());
        verificarSemEscrita();
    }

    @Test
    void rejeitaObservacoesComNulSemEscrever() {
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));

        OcorrenciaInvalidaException erro = assertThrows(OcorrenciaInvalidaException.class,
                () -> servico(new RelogioContador(AVALIADA_EM)).avaliar(comando("antes" + NUL + "depois")));

        assertEquals(AvaliacaoOcorrencia.CAMPO_OBSERVACOES, erro.getCampo());
        assertEquals(AvaliacaoOcorrencia.FORMATO_INVALIDO, erro.getCodigo());
        verificarSemEscrita();
    }

    @Test
    void classificaComoJaAvaliadaQuandoAtualizacaoRecusadaEReleituraEncontraAvaliada() {
        when(ocorrenciaRepository.buscarPorId(ID))
                .thenReturn(Optional.of(recebida()))
                .thenReturn(Optional.of(avaliadaAnteriormente()));
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(false);

        OcorrenciaJaAvaliadaException erro = assertThrows(OcorrenciaJaAvaliadaException.class,
                () -> servico(new RelogioContador(AVALIADA_EM)).avaliar(comando(OBSERVACOES)));

        assertEquals(ID, erro.getOcorrenciaId());
        InOrder ordem = inOrder(ocorrenciaRepository);
        ordem.verify(ocorrenciaRepository).buscarPorId(ID);
        ordem.verify(ocorrenciaRepository).atualizarAvaliacaoSeRecebida(any());
        ordem.verify(ocorrenciaRepository).buscarPorId(ID);
        verifyNoMoreInteractions(ocorrenciaRepository);
    }

    @Test
    void classificaComoNaoEncontradaQuandoAtualizacaoRecusadaEReleituraNaoEncontra() {
        when(ocorrenciaRepository.buscarPorId(ID))
                .thenReturn(Optional.of(recebida()))
                .thenReturn(Optional.empty());
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(false);

        OcorrenciaNaoEncontradaException erro = assertThrows(OcorrenciaNaoEncontradaException.class,
                () -> servico(new RelogioContador(AVALIADA_EM)).avaliar(comando(OBSERVACOES)));

        assertEquals(ID, erro.getOcorrenciaId());
        verify(ocorrenciaRepository, times(2)).buscarPorId(ID);
        verify(ocorrenciaRepository, times(1)).atualizarAvaliacaoSeRecebida(any());
        verify(ocorrenciaRepository, never()).save(any());
    }

    @Test
    void sinalizaFalhaTecnicaQuandoAtualizacaoRecusadaEReleituraContinuaRecebida() {
        when(ocorrenciaRepository.buscarPorId(ID))
                .thenReturn(Optional.of(recebida()))
                .thenReturn(Optional.of(recebida()));
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(false);

        IllegalStateException erro = assertThrows(IllegalStateException.class,
                () -> servico(new RelogioContador(AVALIADA_EM)).avaliar(comando(OBSERVACOES)));

        assertEquals(IllegalStateException.class, erro.getClass());
        assertNull(erro.getCause());
        verify(ocorrenciaRepository, times(2)).buscarPorId(ID);
        verify(ocorrenciaRepository, times(1)).atualizarAvaliacaoSeRecebida(any());
        verify(ocorrenciaRepository, never()).save(any());
    }

    @Test
    void propagaFalhaTecnicaDaLeituraSemConsultarRelogioNemEscrever() {
        RelogioContador relogio = new RelogioContador(AVALIADA_EM);
        RuntimeException falha = new RuntimeException("falha técnica sintética na leitura");
        when(ocorrenciaRepository.buscarPorId(ID)).thenThrow(falha);

        RuntimeException erro = assertThrows(RuntimeException.class,
                () -> servico(relogio).avaliar(comando(OBSERVACOES)));

        assertSame(falha, erro);
        assertEquals(0, relogio.leituras());
        verificarSemEscrita();
    }

    @Test
    void propagaFalhaTecnicaDaAtualizacaoSemReleituraNemConversaoEmConflito() {
        RuntimeException falha = new RuntimeException("falha técnica sintética na atualização");
        when(ocorrenciaRepository.buscarPorId(ID)).thenReturn(Optional.of(recebida()));
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenThrow(falha);

        RuntimeException erro = assertThrows(RuntimeException.class,
                () -> servico(new RelogioContador(AVALIADA_EM)).avaliar(comando(OBSERVACOES)));

        assertSame(falha, erro);
        verify(ocorrenciaRepository, times(1)).buscarPorId(ID);
        verify(ocorrenciaRepository, times(1)).atualizarAvaliacaoSeRecebida(any());
        verify(ocorrenciaRepository, never()).save(any());
    }

    @Test
    void propagaFalhaTecnicaDaReleituraSemConversaoEmConflito() {
        RuntimeException falha = new RuntimeException("falha técnica sintética na releitura");
        when(ocorrenciaRepository.buscarPorId(ID))
                .thenReturn(Optional.of(recebida()))
                .thenThrow(falha);
        when(ocorrenciaRepository.atualizarAvaliacaoSeRecebida(any())).thenReturn(false);

        RuntimeException erro = assertThrows(RuntimeException.class,
                () -> servico(new RelogioContador(AVALIADA_EM)).avaliar(comando(OBSERVACOES)));

        assertSame(falha, erro);
        verify(ocorrenciaRepository, times(2)).buscarPorId(ID);
        verify(ocorrenciaRepository, never()).save(any());
    }

    @Test
    void rejeitaComandoNuloSemInteragirComRepositorio() {
        RelogioContador relogio = new RelogioContador(AVALIADA_EM);

        assertThrows(NullPointerException.class, () -> servico(relogio).avaliar(null));

        verifyNoInteractions(ocorrenciaRepository);
        assertEquals(0, relogio.leituras());
    }

    @Test
    void comandoExigeIdentificadorEAutoria() {
        assertThrows(NullPointerException.class, () -> new AvaliarOcorrenciaCommand(null, OBSERVACOES, AUTOR));
        assertThrows(NullPointerException.class, () -> new AvaliarOcorrenciaCommand(ID, OBSERVACOES, null));
    }

    @Test
    void comandoNaoValidaNemNormalizaObservacoes() {
        AvaliarOcorrenciaCommand comando = new AvaliarOcorrenciaCommand(ID, "  texto  ", AUTOR);

        assertEquals("  texto  ", comando.observacoes());
        assertNull(new AvaliarOcorrenciaCommand(ID, null, AUTOR).observacoes());
    }

    @Test
    void comandoEResultadoExpoemSomenteOsCamposAprovados() {
        assertAll(
                () -> assertEquals(List.of("id", "observacoes", "autor"),
                        nomes(AvaliarOcorrenciaCommand.class.getRecordComponents())),
                () -> assertEquals(List.of("id", "status", "avaliadaEm"),
                        nomes(AvaliarOcorrenciaResult.class.getRecordComponents())));
    }

    @Test
    void resultadoExigeAgregadoAvaliado() {
        assertThrows(NullPointerException.class, () -> AvaliarOcorrenciaResult.from(null));
        assertThrows(IllegalArgumentException.class, () -> AvaliarOcorrenciaResult.from(recebida()));
    }

    @Test
    void resultadoDerivaDoAgregadoAvaliado() {
        Ocorrencia avaliada = avaliadaAnteriormente();

        AvaliarOcorrenciaResult resultado = AvaliarOcorrenciaResult.from(avaliada);

        assertAll(
                () -> assertEquals(ID, resultado.id()),
                () -> assertEquals(StatusOcorrencia.AVALIADA, resultado.status()),
                () -> assertEquals(avaliada.avaliacao().orElseThrow().avaliadaEm(), resultado.avaliadaEm()));
    }

    @Test
    void rejeitaDependenciasNulas() {
        RelogioContador relogio = new RelogioContador(AVALIADA_EM);

        assertThrows(NullPointerException.class, () -> new AvaliarOcorrenciaService(null, relogio));
        assertThrows(NullPointerException.class, () -> new AvaliarOcorrenciaService(ocorrenciaRepository, null));
    }

    private static List<String> nomes(RecordComponent[] componentes) {
        return Arrays.stream(componentes).map(RecordComponent::getName).toList();
    }

    static final class RelogioContador extends Clock {

        private final Clock delegado;
        private final AtomicInteger leituras = new AtomicInteger();

        RelogioContador(Instant instante) {
            this.delegado = Clock.fixed(instante, ZoneOffset.UTC);
        }

        int leituras() {
            return leituras.get();
        }

        @Override
        public ZoneId getZone() {
            return delegado.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return delegado.withZone(zone);
        }

        @Override
        public Instant instant() {
            leituras.incrementAndGet();
            return delegado.instant();
        }
    }
}
