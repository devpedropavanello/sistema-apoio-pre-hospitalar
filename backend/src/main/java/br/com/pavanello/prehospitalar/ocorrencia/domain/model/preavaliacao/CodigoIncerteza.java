package br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao;

public enum CodigoIncerteza {
    SEM_ACHADOS_ESTRUTURADOS(CodigoVerificacaoTecnica.PRESENCA_ACHADOS),
    ACHADO_DESCONHECIDO(CodigoVerificacaoTecnica.ESTADOS_ACHADOS),
    ACHADO_NAO_INFORMADO(CodigoVerificacaoTecnica.ESTADOS_ACHADOS),
    PENDENCIA_DECLARADA_NA_ENTRADA(CodigoVerificacaoTecnica.PRESENCA_PENDENCIAS),
    POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES(CodigoVerificacaoTecnica.COEXISTENCIA_AFIRMACAO_NEGACAO);

    private final CodigoVerificacaoTecnica verificacaoDeOrigem;

    CodigoIncerteza(CodigoVerificacaoTecnica verificacaoDeOrigem) {
        this.verificacaoDeOrigem = verificacaoDeOrigem;
    }

    public CodigoVerificacaoTecnica verificacaoDeOrigem() {
        return verificacaoDeOrigem;
    }
}
