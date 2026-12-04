package br.com.pavanello.prehospitalar.ocorrencia.application.exception;

public class ChaveIdempotenciaInvalidaException extends RuntimeException {

    public ChaveIdempotenciaInvalidaException() {
        super("Chave de idempotência fora do formato UUID v4 canônico");
    }
}
