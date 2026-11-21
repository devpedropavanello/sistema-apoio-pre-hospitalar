package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import jakarta.servlet.ServletInputStream;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;

final class LeitorDeCorpoLimitado {

    private static final int LIMITE = TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES;
    private static final int TAMANHO_DO_BLOCO = 16 * 1024;

    private final ByteArrayOutputStream lido = new ByteArrayOutputStream();
    private final byte[] bloco = new byte[TAMANHO_DO_BLOCO];

    static void verificarTamanhoDeclarado(long tamanhoDeclarado) {
        if (tamanhoDeclarado > LIMITE) {
            throw tamanhoExcedido();
        }
    }

    void lerDisponivel(ServletInputStream corpo) {
        try {
            while (corpo.isReady()) {
                int lidos = corpo.read(bloco, 0, Math.min(bloco.length, LIMITE + 1 - lido.size()));
                if (lidos == -1) {
                    return;
                }
                lido.write(bloco, 0, lidos);
                if (lido.size() > LIMITE) {
                    throw tamanhoExcedido();
                }
            }
        } catch (IOException erro) {
            throw AudioRejeitadoException.corpoIlegivel();
        }
    }

    byte[] concluir() {
        if (lido.size() == 0) {
            throw new AudioInvalidoException(AudioInvalidoException.CAMPO_CONTEUDO, AudioInvalidoException.VAZIO);
        }
        return lido.toByteArray();
    }

    private static AudioInvalidoException tamanhoExcedido() {
        return new AudioInvalidoException(AudioInvalidoException.CAMPO_CONTEUDO, AudioInvalidoException.TAMANHO_EXCEDIDO);
    }
}
