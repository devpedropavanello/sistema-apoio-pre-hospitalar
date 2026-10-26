package br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;

public record ResultadoPreAvaliacao(
        List<CodigoIncerteza> incertezas,
        List<CodigoVerificacaoTecnica> verificacoesTecnicasExecutadas,
        DadosPreAvaliacao dadosConsiderados) {

    public static final String VERSAO_MOTOR = "0.1.0";
    public static final String VERSAO_REGRAS = "SEM_REGRAS_CLINICAS";
    public static final String CARATER = "PRELIMINAR";

    public static final String CAMPO_INCERTEZAS = "incertezas";
    public static final String CAMPO_VERIFICACOES = "verificacoesTecnicasExecutadas";
    public static final String CAMPO_DADOS = "dadosConsiderados";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String COMBINACAO_INVALIDA = "COMBINACAO_INVALIDA";

    private static final List<CodigoVerificacaoTecnica> VERIFICACOES_EXECUTADAS = List.of(
            CodigoVerificacaoTecnica.PRESENCA_ACHADOS,
            CodigoVerificacaoTecnica.ESTADOS_ACHADOS,
            CodigoVerificacaoTecnica.PRESENCA_PENDENCIAS,
            CodigoVerificacaoTecnica.COEXISTENCIA_AFIRMACAO_NEGACAO);

    public ResultadoPreAvaliacao {
        incertezas = copiarSemNulos(CAMPO_INCERTEZAS, incertezas);
        verificacoesTecnicasExecutadas = copiarSemNulos(CAMPO_VERIFICACOES, verificacoesTecnicasExecutadas);
        if (dadosConsiderados == null) {
            throw new OcorrenciaInvalidaException(CAMPO_DADOS, OBRIGATORIO);
        }
        rejeitarDuplicados(CAMPO_INCERTEZAS, incertezas);
        rejeitarDuplicados(CAMPO_VERIFICACOES, verificacoesTecnicasExecutadas);
        if (!new HashSet<>(incertezas).equals(incertezasPresentesEm(dadosConsiderados))) {
            throw new OcorrenciaInvalidaException(CAMPO_INCERTEZAS, COMBINACAO_INVALIDA);
        }
        if (!verificacoesTecnicasExecutadas.equals(VERIFICACOES_EXECUTADAS)) {
            throw new OcorrenciaInvalidaException(CAMPO_VERIFICACOES, COMBINACAO_INVALIDA);
        }
    }

    public IndicacaoPreliminar indicacao() {
        return IndicacaoPreliminar.INDETERMINADA;
    }

    public CodigoJustificativaPreAvaliacao codigoJustificativa() {
        return CodigoJustificativaPreAvaliacao.SEM_CRITERIOS_CLINICOS_ATIVOS;
    }

    public String justificativa() {
        return codigoJustificativa().descricao();
    }

    public String versaoMotor() {
        return VERSAO_MOTOR;
    }

    public String versaoRegras() {
        return VERSAO_REGRAS;
    }

    public String carater() {
        return CARATER;
    }

    public boolean experimental() {
        return true;
    }

    private static <T> List<T> copiarSemNulos(String campo, List<T> itens) {
        if (itens == null || itens.stream().anyMatch(Objects::isNull)) {
            throw new OcorrenciaInvalidaException(campo, OBRIGATORIO);
        }
        return List.copyOf(itens);
    }

    private static void rejeitarDuplicados(String campo, List<?> itens) {
        if (new HashSet<>(itens).size() != itens.size()) {
            throw new OcorrenciaInvalidaException(campo, COMBINACAO_INVALIDA);
        }
    }

    private static Set<CodigoIncerteza> incertezasPresentesEm(DadosPreAvaliacao dados) {
        Set<CodigoIncerteza> presentes = EnumSet.noneOf(CodigoIncerteza.class);
        if (dados.achados().isEmpty()) {
            presentes.add(CodigoIncerteza.SEM_ACHADOS_ESTRUTURADOS);
        }
        if (existeAchadoNoEstado(dados, EstadoAchado.DESCONHECIDO)) {
            presentes.add(CodigoIncerteza.ACHADO_DESCONHECIDO);
        }
        if (existeAchadoNoEstado(dados, EstadoAchado.NAO_INFORMADO)) {
            presentes.add(CodigoIncerteza.ACHADO_NAO_INFORMADO);
        }
        if (!dados.pendencias().isEmpty()) {
            presentes.add(CodigoIncerteza.PENDENCIA_DECLARADA_NA_ENTRADA);
        }
        if (existeAfirmacaoENegativaDoMesmoCodigo(dados)) {
            presentes.add(CodigoIncerteza.POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES);
        }
        return presentes;
    }

    private static boolean existeAchadoNoEstado(DadosPreAvaliacao dados, EstadoAchado estado) {
        return dados.achados().stream().anyMatch(achado -> achado.estado() == estado);
    }

    private static boolean existeAfirmacaoENegativaDoMesmoCodigo(DadosPreAvaliacao dados) {
        Set<CodigoAchado> afirmados = EnumSet.noneOf(CodigoAchado.class);
        Set<CodigoAchado> negados = EnumSet.noneOf(CodigoAchado.class);
        for (AchadoEstruturado achado : dados.achados()) {
            if (achado.estado() == EstadoAchado.AFIRMADO) {
                afirmados.add(achado.codigo());
            } else if (achado.estado() == EstadoAchado.NEGADO_EXPLICITAMENTE) {
                negados.add(achado.codigo());
            }
        }
        afirmados.retainAll(negados);
        return !afirmados.isEmpty();
    }
}
