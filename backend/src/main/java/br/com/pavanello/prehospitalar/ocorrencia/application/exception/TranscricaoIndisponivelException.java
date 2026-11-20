package br.com.pavanello.prehospitalar.ocorrencia.application.exception;

public class TranscricaoIndisponivelException extends RuntimeException {

    public TranscricaoIndisponivelException(Throwable causa) {
        super("Serviço de transcrição indisponível", causa);
    }
}
