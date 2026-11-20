package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

final class CorpoNaoPermitidoException extends RuntimeException {

    CorpoNaoPermitidoException() {
        super("A estruturação de relato não aceita corpo na requisição", null, false, false);
    }
}
