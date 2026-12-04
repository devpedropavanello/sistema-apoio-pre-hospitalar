package br.com.pavanello.prehospitalar.ocorrencia.application.exception;

public class ConflitoIdempotenciaException extends RuntimeException {

    public ConflitoIdempotenciaException() {
        super("Chave de idempotência já associada a um registro com conteúdo diferente");
    }
}
