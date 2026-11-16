package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command;

import java.util.Set;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;

public record TranscreverAudioCommand(byte[] conteudo, String formatoMidia) {

    public static final int TAMANHO_MAXIMO_BYTES = 2_097_152;
    public static final Set<String> FORMATOS_ACEITOS = Set.of("audio/webm", "audio/mp4", "audio/ogg");

    public TranscreverAudioCommand {
        validarTamanho(conteudo);
        conteudo = copiar(conteudo);
    }

    @Override
    public byte[] conteudo() {
        return copiar(conteudo);
    }

    private static void validarTamanho(byte[] origem) {
        if (origem != null && origem.length > TAMANHO_MAXIMO_BYTES) {
            throw new AudioInvalidoException(
                    AudioInvalidoException.CAMPO_CONTEUDO,
                    AudioInvalidoException.TAMANHO_EXCEDIDO);
        }
    }

    private static byte[] copiar(byte[] origem) {
        return origem == null ? null : origem.clone();
    }
}
