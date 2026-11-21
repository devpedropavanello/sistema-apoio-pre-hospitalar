package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.io.IOException;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeitorDeCorpoLimitadoTest {

    private static final int LIMITE = TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES;

    private final LeitorDeCorpoLimitado leitor = new LeitorDeCorpoLimitado();

    @Test
    void oLimiteDaBordaCoincideComOInvariantDoCommand() {
        assertEquals(2_097_152, LIMITE);
        assertEquals(LIMITE, AudiosSinteticos.LIMITE);
    }

    @Test
    void aceitaExatamenteODoisMebibytesRecebidosEmVariasEtapas() {
        byte[] original = AudiosSinteticos.webm(LIMITE);
        FluxoDeCorpoControlado fluxo = new FluxoDeCorpoControlado();

        for (int inicio = 0; inicio < original.length; inicio += 300_000) {
            fluxo.disponibilizar(Arrays.copyOfRange(original, inicio, Math.min(original.length, inicio + 300_000)));
            leitor.lerDisponivel(fluxo);
        }
        fluxo.encerrar();
        leitor.lerDisponivel(fluxo);

        assertArrayEquals(original, leitor.concluir());
    }

    @Test
    void rejeitaUmByteAcimaDoLimite() {
        FluxoDeCorpoControlado fluxo = FluxoDeCorpoControlado.completo(AudiosSinteticos.webm(LIMITE + 1));

        AudioInvalidoException falha = assertThrows(AudioInvalidoException.class, () -> leitor.lerDisponivel(fluxo));

        assertAll(
                () -> assertEquals(AudioInvalidoException.CAMPO_CONTEUDO, falha.getCampo()),
                () -> assertEquals(AudioInvalidoException.TAMANHO_EXCEDIDO, falha.getCodigo()));
    }

    @Test
    void naoConsomeMaisDoQueOLimiteMaisUmByteDeUmFluxoSemFim() {
        FluxoDeCorpoControlado infinito = new FluxoDeCorpoControlado();
        infinito.gerarSemFim();

        AudioInvalidoException falha = assertThrows(AudioInvalidoException.class, () -> leitor.lerDisponivel(infinito));

        assertEquals(AudioInvalidoException.TAMANHO_EXCEDIDO, falha.getCodigo());
        assertTrue(infinito.consumidos() <= LIMITE + 1L, "consumidos: " + infinito.consumidos());
    }

    @Test
    void naoLeQuandoOFluxoNaoTemDadosProntos() {
        FluxoDeCorpoControlado fluxo = new FluxoDeCorpoControlado();

        leitor.lerDisponivel(fluxo);

        assertEquals(0, fluxo.leituras());
        assertFalse(fluxo.isFinished());
    }

    @Test
    void rejeitaCorpoVazio() {
        leitor.lerDisponivel(FluxoDeCorpoControlado.completo(new byte[0]));

        AudioInvalidoException falha = assertThrows(AudioInvalidoException.class, leitor::concluir);

        assertAll(
                () -> assertEquals(AudioInvalidoException.CAMPO_CONTEUDO, falha.getCampo()),
                () -> assertEquals(AudioInvalidoException.VAZIO, falha.getCodigo()));
    }

    @Test
    void traduzFalhaDeLeituraParaRejeicaoGenericaSemDetalhesDoErroOriginal() {
        FluxoDeCorpoControlado quebrado = new FluxoDeCorpoControlado();
        quebrado.falharNaProximaLeitura(new IOException("detalhe interno SEGREDO-4417"));

        AudioRejeitadoException falha =
                assertThrows(AudioRejeitadoException.class, () -> leitor.lerDisponivel(quebrado));

        assertAll(
                () -> assertEquals(HttpStatus.BAD_REQUEST, falha.status()),
                () -> assertEquals(AudioRejeitadoException.CODIGO_CORPO_ILEGIVEL, falha.codigo()),
                () -> assertFalse(falha.getMessage().contains("SEGREDO-4417")));
    }

    @Test
    void rejeitaAntecipadamenteContentLengthDeclaradoAcimaDoLimite() {
        AudioInvalidoException falha = assertThrows(
                AudioInvalidoException.class, () -> LeitorDeCorpoLimitado.verificarTamanhoDeclarado(LIMITE + 1L));

        assertEquals(AudioInvalidoException.TAMANHO_EXCEDIDO, falha.getCodigo());
        assertThrows(
                AudioInvalidoException.class,
                () -> LeitorDeCorpoLimitado.verificarTamanhoDeclarado(Long.MAX_VALUE));
    }

    @Test
    void aceitaContentLengthNoLimiteAusenteOuZero() {
        assertDoesNotThrow(() -> LeitorDeCorpoLimitado.verificarTamanhoDeclarado(LIMITE));
        assertDoesNotThrow(() -> LeitorDeCorpoLimitado.verificarTamanhoDeclarado(-1));
        assertDoesNotThrow(() -> LeitorDeCorpoLimitado.verificarTamanhoDeclarado(0));
    }
}
