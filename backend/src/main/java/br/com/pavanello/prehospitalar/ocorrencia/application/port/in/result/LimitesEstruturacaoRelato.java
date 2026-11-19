package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;

public final class LimitesEstruturacaoRelato {

    public static final int MAX_PONTOS_CODIGO_DESCRICAO = Ocorrencia.TAMANHO_MAXIMO_DESCRICAO;
    public static final int MAX_CITACOES_POR_ITEM = 3;
    public static final int MAX_PONTOS_CODIGO_CITACAO = 400;
    public static final int LIMITE_JSON_CANDIDATO_BYTES = 64 * 1024;
    public static final int MAX_EVIDENCIAS_CONFLITO = 2 * MAX_CITACOES_POR_ITEM;

    private LimitesEstruturacaoRelato() {
    }
}
