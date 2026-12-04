package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web;

import java.util.Collections;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ChaveIdempotenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.ChaveIdempotencia;

final class LeitorChaveIdempotencia {

    static final String CABECALHO = "Idempotency-Key";

    private LeitorChaveIdempotencia() {
    }

    static ChaveIdempotencia ler(HttpServletRequest requisicao) {
        List<String> valores = Collections.list(requisicao.getHeaders(CABECALHO));
        if (valores.isEmpty()) {
            return null;
        }
        if (valores.size() > 1) {
            throw new ChaveIdempotenciaInvalidaException();
        }
        return ChaveIdempotencia.de(valores.getFirst());
    }
}
