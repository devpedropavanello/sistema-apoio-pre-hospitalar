package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.time.Instant;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.RelatoEstruturado;

public record RelatoEstruturadoResult(
        OcorrenciaId ocorrenciaId,
        OrigemRelato origemRelato,
        Instant processadoEm,
        RelatoEstruturado informacoes) {

    public static final String CAMPO_OCORRENCIA_ID = "ocorrenciaId";
    public static final String CAMPO_ORIGEM_RELATO = "origemRelato";
    public static final String CAMPO_PROCESSADO_EM = "processadoEm";
    public static final String CAMPO_INFORMACOES = "informacoes";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";

    private static final int NANOS_POR_MICROSSEGUNDO = 1_000;

    public RelatoEstruturadoResult {
        obrigatorio(CAMPO_OCORRENCIA_ID, ocorrenciaId);
        obrigatorio(CAMPO_ORIGEM_RELATO, origemRelato);
        obrigatorio(CAMPO_PROCESSADO_EM, processadoEm);
        obrigatorio(CAMPO_INFORMACOES, informacoes);
        if (processadoEm.getNano() % NANOS_POR_MICROSSEGUNDO != 0) {
            throw new OcorrenciaInvalidaException(CAMPO_PROCESSADO_EM, FORMATO_INVALIDO);
        }
    }

    private static void obrigatorio(String campo, Object valor) {
        if (valor == null) {
            throw new OcorrenciaInvalidaException(campo, OBRIGATORIO);
        }
    }
}
