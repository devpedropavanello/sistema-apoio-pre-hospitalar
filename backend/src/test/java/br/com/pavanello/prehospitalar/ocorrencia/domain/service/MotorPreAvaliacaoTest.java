package br.com.pavanello.prehospitalar.ocorrencia.domain.service;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.AchadoEstruturado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoJustificativaPreAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoVerificacaoTecnica;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.DadosPreAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EstadoAchado;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.EvidenciaRef;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.IndicacaoPreliminar;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.MotivoPendencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.PendenciaDados;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.ResultadoPreAvaliacao;
import org.junit.jupiter.api.Test;

import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza.ACHADO_DESCONHECIDO;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza.ACHADO_NAO_INFORMADO;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza.PENDENCIA_DECLARADA_NA_ENTRADA;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza.POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza.SEM_ACHADOS_ESTRUTURADOS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MotorPreAvaliacaoTest {

    private static final UUID FONTE_A = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
    private static final UUID FONTE_B = UUID.fromString("00000000-0000-0000-0000-0000000000f2");
    private static final UUID FONTE_C = UUID.fromString("00000000-0000-0000-0000-0000000000f3");

    private static final EvidenciaRef EVIDENCIA_A = new EvidenciaRef(FONTE_A, 1);
    private static final EvidenciaRef EVIDENCIA_B = new EvidenciaRef(FONTE_B, 1);
    private static final EvidenciaRef EVIDENCIA_C = new EvidenciaRef(FONTE_C, 2);

    private static final List<CodigoVerificacaoTecnica> TODAS_AS_VERIFICACOES = List.of(
            CodigoVerificacaoTecnica.PRESENCA_ACHADOS,
            CodigoVerificacaoTecnica.ESTADOS_ACHADOS,
            CodigoVerificacaoTecnica.PRESENCA_PENDENCIAS,
            CodigoVerificacaoTecnica.COEXISTENCIA_AFIRMACAO_NEGACAO);

    private final MotorPreAvaliacao motor = new MotorPreAvaliacao();

    private static AchadoEstruturado achado(CodigoAchado codigo, EstadoAchado estado) {
        List<EvidenciaRef> evidencias = estado == EstadoAchado.NAO_INFORMADO ? List.of() : List.of(EVIDENCIA_A);
        return new AchadoEstruturado(codigo, estado, evidencias);
    }

    private static DadosPreAvaliacao dados(List<AchadoEstruturado> achados, List<PendenciaDados> pendencias) {
        return new DadosPreAvaliacao(achados, pendencias);
    }

    private static PendenciaDados pendencia(MotivoPendencia motivo) {
        return new PendenciaDados(motivo, List.of(EVIDENCIA_B));
    }

    private ResultadoPreAvaliacao avaliar(AchadoEstruturado... achados) {
        return motor.avaliar(dados(List.of(achados), List.of()));
    }

    // --- entrada ---

    @Test
    void rejeitaEntradaNula() {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, () -> motor.avaliar(null));
        assertAll(
                () -> assertEquals("dados", e.getCampo()),
                () -> assertEquals("OBRIGATORIO", e.getCodigo()));
    }

    @Test
    void entradaVaziaValidaGeraIncertezaDeAusenciaDeAchadosEIndicacaoIndeterminada() {
        DadosPreAvaliacao vazios = dados(List.of(), List.of());
        ResultadoPreAvaliacao resultado = motor.avaliar(vazios);
        assertAll(
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultado.indicacao()),
                () -> assertEquals(List.of(SEM_ACHADOS_ESTRUTURADOS), resultado.incertezas()),
                () -> assertEquals(TODAS_AS_VERIFICACOES, resultado.verificacoesTecnicasExecutadas()),
                () -> assertEquals(vazios, resultado.dadosConsiderados()));
    }

    // --- estados dos achados ---

    @Test
    void achadoAfirmadoNaoGeraUrgenciaNemIncertezaTecnica() {
        ResultadoPreAvaliacao resultado = avaliar(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO));
        assertAll(
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultado.indicacao()),
                () -> assertEquals(List.of(), resultado.incertezas()),
                () -> assertEquals(CodigoJustificativaPreAvaliacao.SEM_CRITERIOS_CLINICOS_ATIVOS,
                        resultado.codigoJustificativa()));
    }

    @Test
    void achadoNegadoExplicitamenteNaoEhConvertidoEmBaixaUrgencia() {
        ResultadoPreAvaliacao resultado = avaliar(
                achado(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.NEGADO_EXPLICITAMENTE));
        assertAll(
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultado.indicacao()),
                () -> assertEquals(List.of(), resultado.incertezas()),
                () -> assertEquals(EstadoAchado.NEGADO_EXPLICITAMENTE,
                        resultado.dadosConsiderados().achados().get(0).estado()));
    }

    @Test
    void achadoDesconhecidoGeraIncerteza() {
        ResultadoPreAvaliacao resultado = avaliar(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.DESCONHECIDO));
        assertAll(
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultado.indicacao()),
                () -> assertEquals(List.of(ACHADO_DESCONHECIDO), resultado.incertezas()));
    }

    @Test
    void achadoNaoInformadoGeraIncertezaEnaoSignificaBaixaUrgencia() {
        ResultadoPreAvaliacao resultado = avaliar(
                achado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.NAO_INFORMADO));
        assertAll(
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultado.indicacao()),
                () -> assertEquals(List.of(ACHADO_NAO_INFORMADO), resultado.incertezas()));
    }

    @Test
    void desconhecidoENaoInformadoSaoIncertezasDistintas() {
        ResultadoPreAvaliacao resultado = avaliar(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.DESCONHECIDO),
                achado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.NAO_INFORMADO));
        assertEquals(List.of(ACHADO_DESCONHECIDO, ACHADO_NAO_INFORMADO), resultado.incertezas());
    }

    // --- pendências ---

    @Test
    void pendenciaExplicitaGeraIncertezaEEPreservadaNosDadosConsiderados() {
        PendenciaDados pendencia = pendencia(MotivoPendencia.AMBIGUIDADE);
        DadosPreAvaliacao entrada = dados(
                List.of(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO)), List.of(pendencia));
        ResultadoPreAvaliacao resultado = motor.avaliar(entrada);
        assertAll(
                () -> assertEquals(List.of(PENDENCIA_DECLARADA_NA_ENTRADA), resultado.incertezas()),
                () -> assertEquals(List.of(pendencia), resultado.dadosConsiderados().pendencias()),
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultado.indicacao()));
    }

    @Test
    void multiplasPendenciasSaoPreservadasNaOrdemSemDuplicarAIncerteza() {
        List<PendenciaDados> pendencias = List.of(
                pendencia(MotivoPendencia.AMBIGUIDADE),
                pendencia(MotivoPendencia.CONFLITO),
                new PendenciaDados(MotivoPendencia.CONTEUDO_NAO_REPRESENTAVEL, List.of()));
        ResultadoPreAvaliacao resultado = motor.avaliar(dados(List.of(), pendencias));
        assertAll(
                () -> assertEquals(pendencias, resultado.dadosConsiderados().pendencias()),
                () -> assertEquals(List.of(SEM_ACHADOS_ESTRUTURADOS, PENDENCIA_DECLARADA_NA_ENTRADA),
                        resultado.incertezas()));
    }

    @Test
    void naoAdicionaPendenciasAutomaticamenteNaEntrada() {
        ResultadoPreAvaliacao resultado = avaliar(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.DESCONHECIDO),
                achado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.NAO_INFORMADO));
        assertEquals(List.of(), resultado.dadosConsiderados().pendencias());
    }

    // --- coexistência de afirmação e negativa ---

    @Test
    void coexistenciaDeAfirmacaoENegativaDoMesmoCodigoSinalizaPossivelDivergenciaPreservandoEvidencias() {
        AchadoEstruturado afirmado = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(EVIDENCIA_A));
        AchadoEstruturado negado = new AchadoEstruturado(
                CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE, List.of(EVIDENCIA_B, EVIDENCIA_C));
        ResultadoPreAvaliacao resultado = avaliar(afirmado, negado);
        assertAll(
                () -> assertEquals(List.of(POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES), resultado.incertezas()),
                () -> assertEquals(List.of(afirmado, negado), resultado.dadosConsiderados().achados()),
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultado.indicacao()));
    }

    @Test
    void divergenciaIndependeDaOrdemDeEntrada() {
        AchadoEstruturado afirmado = achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO);
        AchadoEstruturado negado = achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE);
        ResultadoPreAvaliacao afirmacaoPrimeiro = avaliar(afirmado, negado);
        ResultadoPreAvaliacao negativaPrimeiro = avaliar(negado, afirmado);
        assertAll(
                () -> assertEquals(afirmacaoPrimeiro.incertezas(), negativaPrimeiro.incertezas()),
                () -> assertEquals(List.of(negado, afirmado), negativaPrimeiro.dadosConsiderados().achados()));
    }

    @Test
    void afirmacaoENegativaDeCodigosDiferentesNaoSinalizamDivergencia() {
        ResultadoPreAvaliacao resultado = avaliar(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO),
                achado(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.NEGADO_EXPLICITAMENTE));
        assertEquals(List.of(), resultado.incertezas());
    }

    @Test
    void afirmacaoComDesconhecidoDoMesmoCodigoNaoSinalizaDivergencia() {
        ResultadoPreAvaliacao resultado = avaliar(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO),
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.DESCONHECIDO));
        assertEquals(List.of(ACHADO_DESCONHECIDO), resultado.incertezas());
    }

    // --- duplicados e evidências ---

    @Test
    void achadosDuplicadosSaoPreservadosESemIncertezasRepetidas() {
        AchadoEstruturado desconhecido = achado(CodigoAchado.SANGRAMENTO, EstadoAchado.DESCONHECIDO);
        ResultadoPreAvaliacao resultado = avaliar(desconhecido, desconhecido, desconhecido);
        assertAll(
                () -> assertEquals(List.of(desconhecido, desconhecido, desconhecido),
                        resultado.dadosConsiderados().achados()),
                () -> assertEquals(List.of(ACHADO_DESCONHECIDO), resultado.incertezas()));
    }

    @Test
    void variasEvidenciasSaoPreservadasSemPerdaNemReordenacao() {
        AchadoEstruturado achado = new AchadoEstruturado(
                CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.AFIRMADO,
                List.of(EVIDENCIA_C, EVIDENCIA_A, EVIDENCIA_B));
        ResultadoPreAvaliacao resultado = avaliar(achado);
        assertEquals(List.of(EVIDENCIA_C, EVIDENCIA_A, EVIDENCIA_B),
                resultado.dadosConsiderados().achados().get(0).evidencias());
    }

    // --- ordem canônica e repetibilidade ---

    @Test
    void incertezasSaoEmitidasEmOrdemCanonicaIndependenteDaOrdemDaEntrada() {
        List<AchadoEstruturado> achados = List.of(
                achado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.NAO_INFORMADO),
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE),
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO),
                achado(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.DESCONHECIDO));
        ResultadoPreAvaliacao resultado = motor.avaliar(
                dados(achados, List.of(pendencia(MotivoPendencia.CONFLITO))));
        assertEquals(
                List.of(ACHADO_DESCONHECIDO, ACHADO_NAO_INFORMADO, PENDENCIA_DECLARADA_NA_ENTRADA,
                        POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES),
                resultado.incertezas());
    }

    @Test
    void mesmaEntradaProduzResultadoIgualEmExecucoesRepetidas() {
        DadosPreAvaliacao entrada = dados(
                List.of(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO),
                        achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE),
                        achado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.NAO_INFORMADO)),
                List.of(pendencia(MotivoPendencia.CONFLITO)));
        ResultadoPreAvaliacao primeiro = motor.avaliar(entrada);
        for (int i = 0; i < 5; i++) {
            assertEquals(primeiro, new MotorPreAvaliacao().avaliar(entrada));
        }
    }

    @Test
    void entradasEquivalentesProduzemResultadosIguais() {
        ResultadoPreAvaliacao primeiro = motor.avaliar(dados(
                List.of(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.DESCONHECIDO)), List.of()));
        ResultadoPreAvaliacao segundo = motor.avaliar(dados(
                new ArrayList<>(List.of(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.DESCONHECIDO))),
                new ArrayList<>()));
        assertAll(
                () -> assertEquals(primeiro, segundo),
                () -> assertEquals(primeiro.hashCode(), segundo.hashCode()));
    }

    // --- imutabilidade da entrada e do resultado ---

    @Test
    void avaliacaoNaoAlteraAEntradaEPreservaOSnapshot() {
        List<AchadoEstruturado> achados = List.of(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO),
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE));
        List<PendenciaDados> pendencias = List.of(pendencia(MotivoPendencia.CONFLITO));
        DadosPreAvaliacao entrada = dados(achados, pendencias);
        DadosPreAvaliacao copiaDaEntrada = dados(achados, pendencias);
        ResultadoPreAvaliacao resultado = motor.avaliar(entrada);
        assertAll(
                () -> assertEquals(copiaDaEntrada, entrada),
                () -> assertEquals(achados, entrada.achados()),
                () -> assertEquals(pendencias, entrada.pendencias()),
                () -> assertSame(entrada, resultado.dadosConsiderados()));
    }

    @Test
    void colecoesDoResultadoNaoPodemSerModificadas() {
        ResultadoPreAvaliacao resultado = motor.avaliar(dados(List.of(), List.of()));
        assertAll(
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> resultado.incertezas().add(ACHADO_DESCONHECIDO)),
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> resultado.verificacoesTecnicasExecutadas().clear()));
    }

    // --- ausência de classificação ---

    @Test
    void ausenciaDeDadosNaoResultaEmBaixaNemEmOutraPrioridade() {
        ResultadoPreAvaliacao resultado = motor.avaliar(dados(List.of(), List.of()));
        assertAll(
                () -> assertNotEquals(IndicacaoPreliminar.BAIXA, resultado.indicacao()),
                () -> assertNotEquals(IndicacaoPreliminar.MODERADA, resultado.indicacao()),
                () -> assertNotEquals(IndicacaoPreliminar.ALTA, resultado.indicacao()),
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultado.indicacao()));
    }

    @Test
    void todosOsAchadosNaoInformadosNaoResultamEmBaixa() {
        ResultadoPreAvaliacao resultado = avaliar(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.NAO_INFORMADO),
                achado(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.NAO_INFORMADO),
                achado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.NAO_INFORMADO));
        assertAll(
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultado.indicacao()),
                () -> assertEquals(List.of(ACHADO_NAO_INFORMADO), resultado.incertezas()));
    }

    @Test
    void todosOsAchadosAfirmadosNaoResultamEmAlta() {
        ResultadoPreAvaliacao resultado = avaliar(
                achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO),
                achado(CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.AFIRMADO),
                achado(CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.AFIRMADO));
        assertAll(
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultado.indicacao()),
                () -> assertEquals(CodigoJustificativaPreAvaliacao.SEM_CRITERIOS_CLINICOS_ATIVOS,
                        resultado.codigoJustificativa()));
    }

    @Test
    void nenhumaCombinacaoDeAchadosEPendenciasProduzPrioridadeClinica() {
        List<AchadoEstruturado> pool = new ArrayList<>();
        for (CodigoAchado codigo : CodigoAchado.values()) {
            for (EstadoAchado estado : EstadoAchado.values()) {
                pool.add(achado(codigo, estado));
            }
        }
        List<List<PendenciaDados>> opcoesDePendencias = List.of(
                List.of(), List.of(pendencia(MotivoPendencia.AMBIGUIDADE)));
        List<List<AchadoEstruturado>> sequencias = new ArrayList<>();
        sequencias.add(List.of());
        for (AchadoEstruturado primeiro : pool) {
            sequencias.add(List.of(primeiro));
            for (AchadoEstruturado segundo : pool) {
                sequencias.add(List.of(primeiro, segundo));
                for (AchadoEstruturado terceiro : pool) {
                    sequencias.add(List.of(primeiro, segundo, terceiro));
                }
            }
        }
        int avaliadas = 0;
        for (List<AchadoEstruturado> achados : sequencias) {
            for (List<PendenciaDados> pendencias : opcoesDePendencias) {
                DadosPreAvaliacao entrada = dados(achados, pendencias);
                ResultadoPreAvaliacao resultado = motor.avaliar(entrada);
                assertEquals(IndicacaoPreliminar.INDETERMINADA, resultado.indicacao(), entrada.toString());
                assertEquals(CodigoJustificativaPreAvaliacao.SEM_CRITERIOS_CLINICOS_ATIVOS,
                        resultado.codigoJustificativa(), entrada.toString());
                assertEquals(esperadas(entrada), Set.copyOf(resultado.incertezas()), entrada.toString());
                assertEquals(TODAS_AS_VERIFICACOES, resultado.verificacoesTecnicasExecutadas(), entrada.toString());
                assertSame(entrada, resultado.dadosConsiderados());
                avaliadas++;
            }
        }
        assertEquals(2 * (1 + 12 + 144 + 1728), avaliadas);
    }

    /** Oráculo independente do motor, escrito de forma literal a partir das definições das incertezas. */
    private static Set<CodigoIncerteza> esperadas(DadosPreAvaliacao entrada) {
        Set<CodigoIncerteza> esperadas = EnumSet.noneOf(CodigoIncerteza.class);
        if (entrada.achados().isEmpty()) {
            esperadas.add(SEM_ACHADOS_ESTRUTURADOS);
        }
        for (AchadoEstruturado achado : entrada.achados()) {
            if (achado.estado() == EstadoAchado.DESCONHECIDO) {
                esperadas.add(ACHADO_DESCONHECIDO);
            }
            if (achado.estado() == EstadoAchado.NAO_INFORMADO) {
                esperadas.add(ACHADO_NAO_INFORMADO);
            }
            for (AchadoEstruturado outro : entrada.achados()) {
                if (achado.codigo() == outro.codigo()
                        && achado.estado() == EstadoAchado.AFIRMADO
                        && outro.estado() == EstadoAchado.NEGADO_EXPLICITAMENTE) {
                    esperadas.add(POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES);
                }
            }
        }
        if (!entrada.pendencias().isEmpty()) {
            esperadas.add(PENDENCIA_DECLARADA_NA_ENTRADA);
        }
        return esperadas;
    }

    // --- metadados, verificações e ausência de execução clínica ---

    @Test
    void resultadoCarregaVersoesCaraterEMarcadorExperimental() {
        ResultadoPreAvaliacao resultado = motor.avaliar(dados(List.of(), List.of()));
        assertAll(
                () -> assertEquals("0.1.0", resultado.versaoMotor()),
                () -> assertEquals("SEM_REGRAS_CLINICAS", resultado.versaoRegras()),
                () -> assertEquals("PRELIMINAR", resultado.carater()),
                () -> assertTrue(resultado.experimental()),
                () -> assertEquals("Não há critérios clínicos ativos para produzir uma indicação preliminar.",
                        resultado.justificativa()));
    }

    @Test
    void registraSomenteAsVerificacoesTecnicasEfetivamenteExecutadasNaOrdemDeExecucao() {
        ResultadoPreAvaliacao comAchados = avaliar(achado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO));
        ResultadoPreAvaliacao semAchados = motor.avaliar(dados(List.of(), List.of()));
        assertAll(
                () -> assertEquals(TODAS_AS_VERIFICACOES, comAchados.verificacoesTecnicasExecutadas()),
                () -> assertEquals(TODAS_AS_VERIFICACOES, semAchados.verificacoesTecnicasExecutadas()),
                () -> assertEquals(Set.copyOf(Arrays.asList(CodigoVerificacaoTecnica.values())),
                        Set.copyOf(comAchados.verificacoesTecnicasExecutadas())));
    }

    @Test
    void justificativaNaoReproduzDadosDaEntrada() {
        ResultadoPreAvaliacao resultado = avaliar(
                new AchadoEstruturado(CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(EVIDENCIA_A)));
        assertAll(
                () -> assertFalse(resultado.justificativa().contains(FONTE_A.toString())),
                () -> assertFalse(resultado.justificativa().contains(CodigoAchado.SANGRAMENTO.name())));
    }

    @Test
    void motorEUmServicoDeDominioPuroSemEstadoNemDependencias() {
        Set<String> metodosPublicos = Arrays.stream(MotorPreAvaliacao.class.getDeclaredMethods())
                .filter(metodo -> Modifier.isPublic(metodo.getModifiers()))
                .map(metodo -> metodo.getName())
                .collect(Collectors.toSet());
        assertAll(
                () -> assertTrue(Modifier.isFinal(MotorPreAvaliacao.class.getModifiers())),
                () -> assertEquals(0, MotorPreAvaliacao.class.getAnnotations().length),
                () -> assertEquals(Set.of("avaliar"), metodosPublicos),
                () -> assertTrue(Arrays.stream(MotorPreAvaliacao.class.getDeclaredFields())
                        .allMatch(campo -> Modifier.isStatic(campo.getModifiers()))),
                () -> assertEquals(0, MotorPreAvaliacao.class.getConstructors()[0].getParameterCount()));
    }
}
