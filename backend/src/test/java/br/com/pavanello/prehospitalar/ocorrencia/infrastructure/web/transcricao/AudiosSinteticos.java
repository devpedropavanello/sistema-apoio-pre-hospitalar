package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class AudiosSinteticos {

    static final int LIMITE = 2_097_152;
    static final String SENTINELA = "SENTINELA-AUDIO-5521";

    private AudiosSinteticos() {
    }

    static byte[] webm(int tamanho) {
        return comPrefixo(new byte[] {0x1A, 0x45, (byte) 0xDF, (byte) 0xA3}, tamanho);
    }

    static byte[] ogg(int tamanho) {
        return comPrefixo("OggS".getBytes(StandardCharsets.US_ASCII), tamanho);
    }

    static byte[] mp4(int tamanho) {
        return comPrefixo(new byte[] {0, 0, 0, 0x20, 'f', 't', 'y', 'p'}, tamanho);
    }

    static byte[] aleatorio(int tamanho) {
        byte[] conteudo = new byte[tamanho];
        Arrays.fill(conteudo, (byte) 0x7F);
        return conteudo;
    }

    private static byte[] comPrefixo(byte[] prefixo, int tamanho) {
        byte[] conteudo = new byte[Math.max(tamanho, prefixo.length)];
        byte[] sentinela = SENTINELA.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(prefixo, 0, conteudo, 0, prefixo.length);
        if (conteudo.length >= prefixo.length + sentinela.length) {
            System.arraycopy(sentinela, 0, conteudo, prefixo.length, sentinela.length);
        }
        return conteudo;
    }
}
