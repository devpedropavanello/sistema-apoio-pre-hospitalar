package br.com.pavanello.prehospitalar.ocorrencia.domain.service;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.AchadoEstruturado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoVerificacaoTecnica;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.DadosPreAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.ResultadoPreAvaliacao;

/**
 * Motor determinístico de pré-avaliação.
 *
 * <p>Nesta versão não existem critérios clínicos aprovados: o motor apenas inspeciona a completude
 * e a consistência técnica dos dados estruturados recebidos e sempre devolve indicação
 * indeterminada. Ausência de informação nunca é interpretada como baixa urgência.
 */
public final class MotorPreAvaliacao {

    public static final String CAMPO_DADOS = "dados";
    public static final String OBRIGATORIO = "OBRIGATORIO";

    public ResultadoPreAvaliacao avaliar(DadosPreAvaliacao dados) {
        if (dados == null) {
            throw new OcorrenciaInvalidaException(CAMPO_DADOS, OBRIGATORIO);
        }

        Set<CodigoIncerteza> incertezas = EnumSet.noneOf(CodigoIncerteza.class);
        List<CodigoVerificacaoTecnica> verificacoes = new ArrayList<>();

        verificarPresencaDeAchados(dados, incertezas, verificacoes);
        verificarEstadosDosAchados(dados, incertezas, verificacoes);
        verificarPresencaDePendencias(dados, incertezas, verificacoes);
        verificarCoexistenciaDeAfirmacaoENegativa(dados, incertezas, verificacoes);

        return new ResultadoPreAvaliacao(List.copyOf(incertezas), verificacoes, dados);
    }

    private static void verificarPresencaDeAchados(
            DadosPreAvaliacao dados, Set<CodigoIncerteza> incertezas, List<CodigoVerificacaoTecnica> verificacoes) {
        if (dados.achados().isEmpty()) {
            incertezas.add(CodigoIncerteza.SEM_ACHADOS_ESTRUTURADOS);
        }
        verificacoes.add(CodigoVerificacaoTecnica.PRESENCA_ACHADOS);
    }

    private static void verificarEstadosDosAchados(
            DadosPreAvaliacao dados, Set<CodigoIncerteza> incertezas, List<CodigoVerificacaoTecnica> verificacoes) {
        for (AchadoEstruturado achado : dados.achados()) {
            if (achado.estado() == EstadoAchado.DESCONHECIDO) {
                incertezas.add(CodigoIncerteza.ACHADO_DESCONHECIDO);
            } else if (achado.estado() == EstadoAchado.NAO_INFORMADO) {
                incertezas.add(CodigoIncerteza.ACHADO_NAO_INFORMADO);
            }
        }
        verificacoes.add(CodigoVerificacaoTecnica.ESTADOS_ACHADOS);
    }

    private static void verificarPresencaDePendencias(
            DadosPreAvaliacao dados, Set<CodigoIncerteza> incertezas, List<CodigoVerificacaoTecnica> verificacoes) {
        if (!dados.pendencias().isEmpty()) {
            incertezas.add(CodigoIncerteza.PENDENCIA_DECLARADA_NA_ENTRADA);
        }
        verificacoes.add(CodigoVerificacaoTecnica.PRESENCA_PENDENCIAS);
    }

    private static void verificarCoexistenciaDeAfirmacaoENegativa(
            DadosPreAvaliacao dados, Set<CodigoIncerteza> incertezas, List<CodigoVerificacaoTecnica> verificacoes) {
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
        if (!afirmados.isEmpty()) {
            incertezas.add(CodigoIncerteza.POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES);
        }
        verificacoes.add(CodigoVerificacaoTecnica.COEXISTENCIA_AFIRMACAO_NEGACAO);
    }
}
