package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command;

import java.util.Arrays;
import java.util.Set;

import org.junit.jupiter.api.Test;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TranscreverAudioCommandTest {

    private static final String FORMATO = "audio/webm";

    @Test
    void definePorContratoOLimiteDeDoisMebibytesEOsTresFormatosAprovados() {
        assertAll(
                () -> assertEquals(2_097_152, TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES),
                () -> assertEquals(
                        Set.of("audio/webm", "audio/mp4", "audio/ogg"),
                        TranscreverAudioCommand.FORMATOS_ACEITOS));
    }

    @Test
    void transportaConteudoEFormatoDeclarado() {
        byte[] conteudo = {1, 2, 3};

        TranscreverAudioCommand command = new TranscreverAudioCommand(conteudo, FORMATO);

        assertAll(
                () -> assertArrayEquals(new byte[] {1, 2, 3}, command.conteudo()),
                () -> assertEquals(FORMATO, command.formatoMidia()));
    }

    @Test
    void naoSofreAlteracaoQuandoOArrayOriginalEModificadoDepoisDaCriacao() {
        byte[] conteudo = {1, 2, 3};
        TranscreverAudioCommand command = new TranscreverAudioCommand(conteudo, FORMATO);

        conteudo[0] = 9;

        assertArrayEquals(new byte[] {1, 2, 3}, command.conteudo());
    }

    @Test
    void naoSofreAlteracaoQuandoOArrayObtidoPeloAcessorEModificado() {
        TranscreverAudioCommand command = new TranscreverAudioCommand(new byte[] {1, 2, 3}, FORMATO);

        byte[] obtido = command.conteudo();
        obtido[0] = 9;

        assertArrayEquals(new byte[] {1, 2, 3}, command.conteudo());
    }

    @Test
    void cadaLeituraDoConteudoDevolveUmaCopiaIndependente() {
        TranscreverAudioCommand command = new TranscreverAudioCommand(new byte[] {1, 2, 3}, FORMATO);

        assertNotSame(command.conteudo(), command.conteudo());
    }

    @Test
    void preservaConteudoEFormatoAusentesParaQueOServicoOsRejeite() {
        TranscreverAudioCommand command = new TranscreverAudioCommand(null, null);

        assertAll(
                () -> assertNull(command.conteudo()),
                () -> assertNull(command.formatoMidia()));
    }

    @Test
    void preservaConteudoVazioParaQueOServicoORejeite() {
        TranscreverAudioCommand command = new TranscreverAudioCommand(new byte[0], FORMATO);

        assertEquals(0, command.conteudo().length);
    }

    @Test
    void aceitaConteudoComExatamenteOTamanhoMaximoPreservandoIntegridadeEIsolamento() {
        byte[] conteudo = new byte[TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES];
        conteudo[0] = 7;
        conteudo[conteudo.length - 1] = 9;

        TranscreverAudioCommand command = new TranscreverAudioCommand(conteudo, FORMATO);
        conteudo[0] = 0;
        byte[] obtido = command.conteudo();

        assertAll(
                () -> assertEquals(TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES, obtido.length),
                () -> assertEquals(7, obtido[0]),
                () -> assertEquals(9, obtido[obtido.length - 1]),
                () -> assertNotSame(conteudo, obtido));
    }

    @Test
    void rejeitaNaConstrucaoConteudoUmByteAcimaDoLimite() {
        byte[] conteudo = new byte[TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES + 1];

        AudioInvalidoException erro = assertThrows(
                AudioInvalidoException.class,
                () -> new TranscreverAudioCommand(conteudo, FORMATO));

        assertAll(
                () -> assertEquals(AudioInvalidoException.CAMPO_CONTEUDO, erro.getCampo()),
                () -> assertEquals(AudioInvalidoException.TAMANHO_EXCEDIDO, erro.getCodigo()));
    }

    @Test
    void rejeitaNaConstrucaoConteudoMuitoMaiorQueOLimite() {
        byte[] conteudo = new byte[8 * 1024 * 1024];

        AudioInvalidoException erro = assertThrows(
                AudioInvalidoException.class,
                () -> new TranscreverAudioCommand(conteudo, FORMATO));

        assertEquals(AudioInvalidoException.TAMANHO_EXCEDIDO, erro.getCodigo());
    }

    @Test
    void rejeitaConteudoExcedenteMesmoComFormatoAusenteOuInvalido() {
        byte[] conteudo = new byte[TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES + 1];

        AudioInvalidoException erro = assertThrows(
                AudioInvalidoException.class,
                () -> new TranscreverAudioCommand(conteudo, null));

        assertEquals(AudioInvalidoException.TAMANHO_EXCEDIDO, erro.getCodigo());
    }

    @Test
    void naoReproduzConteudoNemFormatoNaMensagemDaRejeicaoPorTamanho() {
        byte[] conteudo = new byte[TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES + 1];
        Arrays.fill(conteudo, (byte) 'Z');

        AudioInvalidoException erro = assertThrows(
                AudioInvalidoException.class,
                () -> new TranscreverAudioCommand(conteudo, "audio/segredo-do-usuario"));

        assertAll(
                () -> assertFalse(erro.getMessage().contains("ZZZZ")),
                () -> assertFalse(erro.getMessage().contains("segredo-do-usuario")));
    }
}
