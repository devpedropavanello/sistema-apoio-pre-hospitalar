package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ParametrosConsultaInvalidosException;

public record PaginacaoOcorrencias(int page, int size) {

    public static final int SIZE_MINIMO = 1;
    public static final int SIZE_MAXIMO = 50;
    public static final long OFFSET_MAXIMO = Integer.MAX_VALUE;

    public PaginacaoOcorrencias {
        if (page < 0) {
            throw new ParametrosConsultaInvalidosException("page", "PAGE_NEGATIVA");
        }
        if (size < SIZE_MINIMO || size > SIZE_MAXIMO) {
            throw new ParametrosConsultaInvalidosException("size", "SIZE_FORA_DO_INTERVALO");
        }
        if ((long) page * size > OFFSET_MAXIMO) {
            throw new ParametrosConsultaInvalidosException("page", "OFFSET_NAO_SUPORTADO");
        }
    }

    public long offset() {
        return (long) page * size;
    }
}
