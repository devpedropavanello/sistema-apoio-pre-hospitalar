package br.com.pavanello.prehospitalar.ocorrencia.application.exception;

public class EstruturacaoRelatoIndisponivelException extends RuntimeException {

    public EstruturacaoRelatoIndisponivelException(Throwable causa) {
        super("Serviço de estruturação de relato indisponível", causa);
    }
}
