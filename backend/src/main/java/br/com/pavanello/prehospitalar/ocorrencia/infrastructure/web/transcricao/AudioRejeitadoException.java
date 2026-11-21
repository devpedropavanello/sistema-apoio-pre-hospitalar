package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import org.springframework.http.HttpStatus;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;

final class AudioRejeitadoException extends RuntimeException {

    static final String CODIGO_CONTEUDO_INCOMPATIVEL = "CONTEUDO_INCOMPATIVEL";
    static final String CODIGO_CORPO_ILEGIVEL = "CORPO_ILEGIVEL";
    static final String CODIGO_ENVIO_EXPIRADO = "ENVIO_EXPIRADO";

    private final HttpStatus status;
    private final String campo;
    private final String codigo;

    private AudioRejeitadoException(HttpStatus status, String campo, String codigo) {
        super("Áudio rejeitado na borda HTTP: " + codigo, null, false, false);
        this.status = status;
        this.campo = campo;
        this.codigo = codigo;
    }

    static AudioRejeitadoException conteudoIncompativel() {
        return new AudioRejeitadoException(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE, AudioInvalidoException.CAMPO_CONTEUDO, CODIGO_CONTEUDO_INCOMPATIVEL);
    }

    static AudioRejeitadoException corpoIlegivel() {
        return new AudioRejeitadoException(
                HttpStatus.BAD_REQUEST, AudioInvalidoException.CAMPO_CONTEUDO, CODIGO_CORPO_ILEGIVEL);
    }

    static AudioRejeitadoException envioExpirado() {
        return new AudioRejeitadoException(
                HttpStatus.REQUEST_TIMEOUT, AudioInvalidoException.CAMPO_CONTEUDO, CODIGO_ENVIO_EXPIRADO);
    }

    HttpStatus status() {
        return status;
    }

    String campo() {
        return campo;
    }

    String codigo() {
        return codigo;
    }
}
