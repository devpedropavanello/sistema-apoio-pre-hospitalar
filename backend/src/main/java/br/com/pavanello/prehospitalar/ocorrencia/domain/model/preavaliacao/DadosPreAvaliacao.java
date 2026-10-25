package br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao;

import java.util.List;
import java.util.Objects;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;

public record DadosPreAvaliacao(List<AchadoEstruturado> achados, List<PendenciaDados> pendencias) {

    public static final int VERSAO_ESQUEMA = 1;

    public static final String CAMPO_ACHADOS = "achados";
    public static final String CAMPO_PENDENCIAS = "pendencias";

    public static final String OBRIGATORIO = "OBRIGATORIO";

    public DadosPreAvaliacao {
        achados = copiarSemNulos(CAMPO_ACHADOS, achados);
        pendencias = copiarSemNulos(CAMPO_PENDENCIAS, pendencias);
    }

    public int versaoEsquema() {
        return VERSAO_ESQUEMA;
    }

    private static <T> List<T> copiarSemNulos(String campo, List<T> itens) {
        if (itens == null || itens.stream().anyMatch(Objects::isNull)) {
            throw new OcorrenciaInvalidaException(campo, OBRIGATORIO);
        }
        return List.copyOf(itens);
    }
}
