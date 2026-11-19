package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

final class FalhaEstruturacaoGemini extends RuntimeException {

    enum Categoria {
        REQUISICAO_REJEITADA,
        CREDENCIAL_REJEITADA,
        LIMITE_EXCEDIDO,
        FORNECEDOR_INDISPONIVEL,
        REDIRECIONAMENTO_NAO_AUTORIZADO,
        RESPOSTA_INVALIDA,
        RESPOSTA_EXCESSIVA,
        TEMPO_ESGOTADO,
        CONEXAO,
        INTERROMPIDA,
        ERRO_INESPERADO
    }

    private final Categoria categoria;

    FalhaEstruturacaoGemini(Categoria categoria) {
        this(categoria, null, null);
    }

    FalhaEstruturacaoGemini(Categoria categoria, Integer statusHttp, String tipoDaCausa) {
        super("Falha na integração de estruturação de relato: " + categoria
                + (statusHttp == null ? "" : " (HTTP " + statusHttp + ")")
                + (tipoDaCausa == null ? "" : " [" + tipoDaCausa + "]"), null, false, true);
        this.categoria = categoria;
    }

    Categoria categoria() {
        return categoria;
    }
}
