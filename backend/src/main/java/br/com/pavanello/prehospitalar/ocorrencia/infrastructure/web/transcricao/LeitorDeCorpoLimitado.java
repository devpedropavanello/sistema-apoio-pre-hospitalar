package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.io.IOException;
import java.io.InputStream;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;

final class LeitorDeCorpoLimitado {

    private static final int LIMITE = TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES;

    private LeitorDeCorpoLimitado() {
    }

    static void verificarTamanhoDeclarado(long tamanhoDeclarado) {
        if (tamanhoDeclarado > LIMITE) {
            throw tamanhoExcedido();
        }
    }

    static byte[] ler(InputStream corpo) {
        byte[] lido;
        try {
            lido = corpo.readNBytes(LIMITE + 1);
        } catch (IOException erro) {
            throw AudioRejeitadoException.corpoIlegivel();
        }
        if (lido.length > LIMITE) {
            throw tamanhoExcedido();
        }
        if (lido.length == 0) {
            throw new AudioInvalidoException(AudioInvalidoException.CAMPO_CONTEUDO, AudioInvalidoException.VAZIO);
        }
        return lido;
    }

    private static AudioInvalidoException tamanhoExcedido() {
        return new AudioInvalidoException(AudioInvalidoException.CAMPO_CONTEUDO, AudioInvalidoException.TAMANHO_EXCEDIDO);
    }
}
