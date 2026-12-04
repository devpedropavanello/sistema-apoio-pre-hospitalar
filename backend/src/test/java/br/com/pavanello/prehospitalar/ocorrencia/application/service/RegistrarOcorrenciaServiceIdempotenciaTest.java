package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ConflitoIdempotenciaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.ChaveIdempotencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.LocalizacaoInput;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.HashComando;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.RegistroIdempotente;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.RegistroIdempotenteRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegistrarOcorrenciaServiceIdempotenciaTest {

    private static final Instant INSTANTE = Instant.parse("2026-01-01T12:00:00Z");
    private static final String TELEFONE = "+5511999999999";
    private static final ChaveIdempotencia CHAVE = ChaveIdempotencia.de(UUID.randomUUID().toString());

    @Mock
    private OcorrenciaRepository ocorrenciaRepository;

    @Mock
    private RegistroIdempotenteRepository registroIdempotenteRepository;

    private RegistrarOcorrenciaService service;

    @BeforeEach
    void setUp() {
        service = new RegistrarOcorrenciaService(
                ocorrenciaRepository, registroIdempotenteRepository, Clock.fixed(INSTANTE, ZoneOffset.UTC));
    }

    private static RegistrarOcorrenciaCommand comando(String descricao, ChaveIdempotencia chave) {
        return new RegistrarOcorrenciaCommand(
                descricao, TELEFONE, new LocalizacaoInput(-23.55, -46.63, "Rua Sintética, 100"), chave);
    }

    private static HashComando hashDe(String descricao) {
        return CanonicalizadorRegistroOcorrencia.hashDe(Ocorrencia.create(
                OcorrenciaId.generate(), descricao, TELEFONE,
                Localizacao.create(-23.55, -46.63, "Rua Sintética, 100"), INSTANTE));
    }

    private Ocorrencia salva() {
        ArgumentCaptor<Ocorrencia> captor = ArgumentCaptor.forClass(Ocorrencia.class);
        verify(ocorrenciaRepository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void semChaveMantemOComportamentoLegadoSemTocarNaPortaDeIdempotencia() {
        RegistrarOcorrenciaResult resultado = service.registrar(comando("Queda de moto", null));

        assertEquals(salva().id(), resultado.id());
        assertEquals(StatusOcorrencia.RECEBIDA, resultado.status());
        verifyNoInteractions(registroIdempotenteRepository);
    }

    @Test
    void utf16MalformadoComChaveEhRejeitadoAntesDeReservarOuPersistir() {
        OcorrenciaInvalidaException erro = assertThrows(OcorrenciaInvalidaException.class,
                () -> service.registrar(comando("Relato \uD800", CHAVE)));

        assertEquals(Ocorrencia.CAMPO_DESCRICAO, erro.getCampo());
        assertEquals(Ocorrencia.FORMATO_INVALIDO, erro.getCodigo());
        verifyNoInteractions(registroIdempotenteRepository, ocorrenciaRepository);
    }

    @Test
    void utf16MalformadoSemChaveMantemOComportamentoLegado() {
        service.registrar(comando("Relato \uD800", null));

        verifyNoInteractions(registroIdempotenteRepository);
        salva();
    }

    @Test
    void comandoDeTresArgumentosEquivaleASemChave() {
        service.registrar(new RegistrarOcorrenciaCommand(
                "Queda de moto", TELEFONE, new LocalizacaoInput(-23.55, -46.63, "Rua Sintética, 100")));

        verifyNoInteractions(registroIdempotenteRepository);
        salva();
    }

    @Test
    void chaveInedita_reservaAntesDePersistirEDevolveOComprovanteDaNovaOcorrencia() {
        when(registroIdempotenteRepository.reservar(any(), any(), any())).thenReturn(true);

        RegistrarOcorrenciaResult resultado = service.registrar(comando("Queda de moto", CHAVE));

        Ocorrencia ocorrencia = salva();
        InOrder ordem = inOrder(registroIdempotenteRepository, ocorrenciaRepository);
        ordem.verify(registroIdempotenteRepository).reservar(CHAVE, hashDe("Queda de moto"), ocorrencia.id());
        ordem.verify(ocorrenciaRepository).save(ocorrencia);
        verifyNoMoreInteractions(registroIdempotenteRepository);
        assertEquals(ocorrencia.id(), resultado.id());
        assertEquals(StatusOcorrencia.RECEBIDA, resultado.status());
        assertEquals(ocorrencia.registradaEm(), resultado.registradaEm());
    }

    @Test
    void repeticaoEquivalente_devolveOComprovanteOriginalSemNovaGravacao() {
        OcorrenciaId idOriginal = OcorrenciaId.generate();
        Instant registradaOriginalmenteEm = Instant.parse("2025-12-31T23:59:59.123456Z");
        when(registroIdempotenteRepository.reservar(any(), any(), any())).thenReturn(false);
        when(registroIdempotenteRepository.buscarPorChave(CHAVE)).thenReturn(Optional.of(
                new RegistroIdempotente(hashDe("Queda de moto"), idOriginal, registradaOriginalmenteEm)));

        RegistrarOcorrenciaResult resultado = service.registrar(comando("Queda de moto", CHAVE));

        assertEquals(idOriginal, resultado.id());
        assertEquals(StatusOcorrencia.RECEBIDA, resultado.status());
        assertEquals(registradaOriginalmenteEm, resultado.registradaEm());
        verify(ocorrenciaRepository, never()).save(any());
    }

    @Test
    void repeticaoComConteudoDiferente_lancaConflitoSemNovaGravacao() {
        when(registroIdempotenteRepository.reservar(any(), any(), any())).thenReturn(false);
        when(registroIdempotenteRepository.buscarPorChave(CHAVE)).thenReturn(Optional.of(
                new RegistroIdempotente(hashDe("Outra descrição"), OcorrenciaId.generate(), INSTANTE)));

        assertThrows(ConflitoIdempotenciaException.class,
                () -> service.registrar(comando("Queda de moto", CHAVE)));

        verifyNoInteractions(ocorrenciaRepository);
    }

    @Test
    void repeticaoComVersaoDeHashDiferente_lancaConflito() {
        HashComando mesmoValorOutraVersao = new HashComando(2, hashDe("Queda de moto").valor());
        when(registroIdempotenteRepository.reservar(any(), any(), any())).thenReturn(false);
        when(registroIdempotenteRepository.buscarPorChave(CHAVE)).thenReturn(Optional.of(
                new RegistroIdempotente(mesmoValorOutraVersao, OcorrenciaId.generate(), INSTANTE)));

        assertThrows(ConflitoIdempotenciaException.class,
                () -> service.registrar(comando("Queda de moto", CHAVE)));

        verifyNoInteractions(ocorrenciaRepository);
    }

    @Test
    void reservaExistenteSemRegistroConsultavel_falhaSemMascararComoSucesso() {
        when(registroIdempotenteRepository.reservar(any(), any(), any())).thenReturn(false);
        when(registroIdempotenteRepository.buscarPorChave(CHAVE)).thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class, () -> service.registrar(comando("Queda de moto", CHAVE)));

        verifyNoInteractions(ocorrenciaRepository);
    }

    @Test
    void comandoInvalidoComChave_naoReservaNemPersiste() {
        OcorrenciaInvalidaException erro = assertThrows(OcorrenciaInvalidaException.class,
                () -> service.registrar(comando("   ", CHAVE)));

        assertEquals(Ocorrencia.CAMPO_DESCRICAO, erro.getCampo());
        verifyNoInteractions(registroIdempotenteRepository, ocorrenciaRepository);
    }

    @Test
    void falhaAoPersistirDepoisDaReserva_propagaOErroOriginalParaDesfazerATransacao() {
        IllegalStateException falha = new IllegalStateException("falha sintética de persistência");
        when(registroIdempotenteRepository.reservar(any(), any(), any())).thenReturn(true);
        doThrow(falha).when(ocorrenciaRepository).save(any());

        IllegalStateException propagada = assertThrows(IllegalStateException.class,
                () -> service.registrar(comando("Queda de moto", CHAVE)));

        assertSame(falha, propagada);
    }

    @Test
    void falhaNaReserva_naoPersisteAOcorrencia() {
        IllegalStateException falha = new IllegalStateException("falha sintética de reserva");
        when(registroIdempotenteRepository.reservar(any(), any(), any())).thenThrow(falha);

        assertSame(falha, assertThrows(IllegalStateException.class,
                () -> service.registrar(comando("Queda de moto", CHAVE))));

        verifyNoInteractions(ocorrenciaRepository);
    }

    @Test
    void rejeitaPortaDeIdempotenciaNula() {
        assertThrows(NullPointerException.class, () -> new RegistrarOcorrenciaService(
                ocorrenciaRepository, null, Clock.fixed(INSTANTE, ZoneOffset.UTC)));
    }

    @Test
    void comandoSemChaveTemChaveNula() {
        assertNull(new RegistrarOcorrenciaCommand("x", TELEFONE, null).chaveIdempotencia());
    }
}
