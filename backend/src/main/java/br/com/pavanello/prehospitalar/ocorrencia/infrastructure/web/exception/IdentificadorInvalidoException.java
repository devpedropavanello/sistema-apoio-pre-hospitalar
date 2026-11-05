package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception;

public class IdentificadorInvalidoException extends RuntimeException {

    public IdentificadorInvalidoException() {
        super("Identificador de ocorrência fora do formato UUID canônico");
    }
}
