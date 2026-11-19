package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.LimitesEstruturacaoRelato;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;

final class LimitesCandidatoGemini {

    static final int MAX_BYTES_DO_JSON_CANDIDATO = LimitesEstruturacaoRelato.LIMITE_JSON_CANDIDATO_BYTES;
    static final int MAX_BYTES_DA_RESPOSTA_HTTP = 4 * MAX_BYTES_DO_JSON_CANDIDATO;
    static final int MAX_ACHADOS = 3 * CodigoAchado.values().length;
    static final int MAX_AMBIGUIDADES = CodigoAchado.values().length;
    static final int MAX_CITACOES = LimitesEstruturacaoRelato.MAX_CITACOES_POR_ITEM;
    static final int MAX_PONTOS_CODIGO_CITACAO = LimitesEstruturacaoRelato.MAX_PONTOS_CODIGO_CITACAO;
    static final int MAX_CARACTERES_POR_CITACAO_LIDA = 4 * MAX_PONTOS_CODIGO_CITACAO;
    static final int PROFUNDIDADE_MAXIMA = 4;

    private LimitesCandidatoGemini() {
    }
}
