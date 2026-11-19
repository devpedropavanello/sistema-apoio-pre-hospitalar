package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.util.List;
import java.util.Objects;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;

final class ListaDeEvidencias {

    static final String OBRIGATORIO = "OBRIGATORIO";
    static final String TAMANHO_EXCEDIDO = "TAMANHO_EXCEDIDO";
    static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";

    private ListaDeEvidencias() {
    }

    static List<TrechoEvidencia> validar(String campo, List<TrechoEvidencia> evidencias, int maximo) {
        if (evidencias == null || evidencias.stream().anyMatch(Objects::isNull)) {
            throw new OcorrenciaInvalidaException(campo, OBRIGATORIO);
        }
        if (evidencias.size() > maximo) {
            throw new OcorrenciaInvalidaException(campo, TAMANHO_EXCEDIDO);
        }
        for (int i = 1; i < evidencias.size(); i++) {
            if (TrechoEvidencia.ORDEM_NO_TEXTO.compare(evidencias.get(i - 1), evidencias.get(i)) >= 0) {
                throw new OcorrenciaInvalidaException(campo, FORMATO_INVALIDO);
            }
        }
        return List.copyOf(evidencias);
    }
}
