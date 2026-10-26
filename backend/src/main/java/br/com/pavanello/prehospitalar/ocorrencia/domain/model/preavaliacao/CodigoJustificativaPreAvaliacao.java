package br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao;

public enum CodigoJustificativaPreAvaliacao {
    SEM_CRITERIOS_CLINICOS_ATIVOS(
            "Não há critérios clínicos ativos para produzir uma indicação preliminar.");

    private final String descricao;

    CodigoJustificativaPreAvaliacao(String descricao) {
        this.descricao = descricao;
    }

    public String descricao() {
        return descricao;
    }
}
