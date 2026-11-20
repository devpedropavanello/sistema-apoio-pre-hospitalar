package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.TranscricaoResult;

public record TranscricaoResponse(String texto) {

    static TranscricaoResponse fromResult(TranscricaoResult resultado) {
        return new TranscricaoResponse(resultado.texto());
    }
}
