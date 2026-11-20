package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeitorDeCorpoLimitadoTest {

    private static final int LIMITE = TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES;

    private static AudioInvalidoException rejeicaoDe(InputStream corpo) {
        return assertThrows(AudioInvalidoException.class, () -> LeitorDeCorpoLimitado.ler(corpo));
    }

    @Test
    void oLimiteDaBordaCoincideComOInvariantDoCommand() {
        assertEquals(2_097_152, LIMITE);
        assertEquals(LIMITE, AudiosSinteticos.LIMITE);
    }

    @Test
    void aceitaExatamenteODoisMebibytes() {
        byte[] original = AudiosSinteticos.webm(LIMITE);

        byte[] lido = LeitorDeCorpoLimitado.ler(new ByteArrayInputStream(original));

        assertArrayEquals(original, lido);
    }

    @Test
    void rejeitaUmByteAcimaDoLimite() {
        AudioInvalidoException falha = rejeicaoDe(new ByteArrayInputStream(AudiosSinteticos.webm(LIMITE + 1)));

        assertAll(
                () -> assertEquals(AudioInvalidoException.CAMPO_CONTEUDO, falha.getCampo()),
                () -> assertEquals(AudioInvalidoException.TAMANHO_EXCEDIDO, falha.getCodigo()));
    }

    @Test
    void naoConsomeMaisDoQueOLimiteMaisUmByteDeUmFluxoSemFim() {
        AtomicLong consumidos = new AtomicLong();
        InputStream infinito = new InputStream() {
            @Override
            public int read() {
                consumidos.incrementAndGet();
                return 7;
            }

            @Override
            public int read(byte[] destino, int deslocamento, int tamanho) {
                consumidos.addAndGet(tamanho);
                java.util.Arrays.fill(destino, deslocamento, deslocamento + tamanho, (byte) 7);
                return tamanho;
            }
        };

        AudioInvalidoException falha = rejeicaoDe(infinito);

        assertEquals(AudioInvalidoException.TAMANHO_EXCEDIDO, falha.getCodigo());
        assertTrue(consumidos.get() <= LIMITE + 1L, "consumidos: " + consumidos.get());
    }

    @Test
    void rejeitaCorpoVazio() {
        AudioInvalidoException falha = rejeicaoDe(new ByteArrayInputStream(new byte[0]));

        assertAll(
                () -> assertEquals(AudioInvalidoException.CAMPO_CONTEUDO, falha.getCampo()),
                () -> assertEquals(AudioInvalidoException.VAZIO, falha.getCodigo()));
    }

    @Test
    void traduzFalhaDeLeituraParaRejeicaoGenericaSemDetalhesDoErroOriginal() {
        InputStream quebrado = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("detalhe interno SEGREDO-4417");
            }
        };

        AudioRejeitadoException falha =
                assertThrows(AudioRejeitadoException.class, () -> LeitorDeCorpoLimitado.ler(quebrado));

        assertAll(
                () -> assertEquals(HttpStatus.BAD_REQUEST, falha.status()),
                () -> assertEquals(AudioRejeitadoException.CODIGO_CORPO_ILEGIVEL, falha.codigo()),
                () -> assertTrue(!falha.getMessage().contains("SEGREDO-4417")));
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
