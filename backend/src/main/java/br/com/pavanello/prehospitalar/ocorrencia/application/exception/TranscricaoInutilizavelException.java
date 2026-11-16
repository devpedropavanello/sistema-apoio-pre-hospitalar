package br.com.pavanello.prehospitalar.ocorrencia.application.exception;

public class TranscricaoInutilizavelException extends RuntimeException {

    public TranscricaoInutilizavelException() {
        super("Transcrição sem conteúdo utilizável");
    }
}
