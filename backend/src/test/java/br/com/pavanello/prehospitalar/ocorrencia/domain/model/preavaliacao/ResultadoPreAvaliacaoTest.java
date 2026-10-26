package br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza.ACHADO_DESCONHECIDO;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza.ACHADO_NAO_INFORMADO;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza.PENDENCIA_DECLARADA_NA_ENTRADA;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza.POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoIncerteza.SEM_ACHADOS_ESTRUTURADOS;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoVerificacaoTecnica.COEXISTENCIA_AFIRMACAO_NEGACAO;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoVerificacaoTecnica.ESTADOS_ACHADOS;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoVerificacaoTecnica.PRESENCA_ACHADOS;
import static br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao.CodigoVerificacaoTecnica.PRESENCA_PENDENCIAS;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResultadoPreAvaliacaoTest {

    private static final EvidenciaRef EVIDENCIA_A =
            new EvidenciaRef(UUID.fromString("00000000-0000-0000-0000-0000000000e1"), 1);
    private static final EvidenciaRef EVIDENCIA_B =
            new EvidenciaRef(UUID.fromString("00000000-0000-0000-0000-0000000000e2"), 1);

    private static final AchadoEstruturado SANGRAMENTO_AFIRMADO = new AchadoEstruturado(
            CodigoAchado.SANGRAMENTO, EstadoAchado.AFIRMADO, List.of(EVIDENCIA_A));
    private static final AchadoEstruturado SANGRAMENTO_NEGADO = new AchadoEstruturado(
            CodigoAchado.SANGRAMENTO, EstadoAchado.NEGADO_EXPLICITAMENTE, List.of(EVIDENCIA_B));
    private static final AchadoEstruturado RESPIRACAO_DESCONHECIDA = new AchadoEstruturado(
            CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.DESCONHECIDO, List.of(EVIDENCIA_A));
    private static final AchadoEstruturado RESPONSIVIDADE_NAO_INFORMADA = new AchadoEstruturado(
            CodigoAchado.ALTERACAO_RESPONSIVIDADE, EstadoAchado.NAO_INFORMADO, List.of());
    private static final PendenciaDados CONFLITO = new PendenciaDados(
            MotivoPendencia.CONFLITO, List.of(EVIDENCIA_A, EVIDENCIA_B));

    private static final DadosPreAvaliacao DADOS_VAZIOS = new DadosPreAvaliacao(List.of(), List.of());
    private static final DadosPreAvaliacao DADOS_SO_AFIRMADO =
            new DadosPreAvaliacao(List.of(SANGRAMENTO_AFIRMADO), List.of());

    private static final List<CodigoVerificacaoTecnica> TODAS_AS_VERIFICACOES =
            List.of(PRESENCA_ACHADOS, ESTADOS_ACHADOS, PRESENCA_PENDENCIAS, COEXISTENCIA_AFIRMACAO_NEGACAO);

    private static void assertInvalida(String campo, String codigo, Executable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao);
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    private static ResultadoPreAvaliacao resultadoVazio() {
        return new ResultadoPreAvaliacao(
                List.of(SEM_ACHADOS_ESTRUTURADOS), TODAS_AS_VERIFICACOES, DADOS_VAZIOS);
    }

    private static ResultadoPreAvaliacao resultadoSemIncertezas() {
        return new ResultadoPreAvaliacao(List.of(), TODAS_AS_VERIFICACOES, DADOS_SO_AFIRMADO);
    }

    // --- catálogos ---

    @Test
    void indicacaoPreliminarPrevaOsQuatroValoresNaOrdemEsperada() {
        assertEquals(List.of("ALTA", "MODERADA", "BAIXA", "INDETERMINADA"),
                Arrays.stream(IndicacaoPreliminar.values()).map(Enum::name).toList());
    }

    @Test
    void justificativaPossuiSomenteSemCriteriosClinicosAtivos() {
        assertEquals(List.of("SEM_CRITERIOS_CLINICOS_ATIVOS"),
                Arrays.stream(CodigoJustificativaPreAvaliacao.values()).map(Enum::name).toList());
    }

    @Test
    void catalogoDeIncertezasEFechadoESemSignificadoClinico() {
        assertEquals(
                List.of("SEM_ACHADOS_ESTRUTURADOS", "ACHADO_DESCONHECIDO", "ACHADO_NAO_INFORMADO",
                        "PENDENCIA_DECLARADA_NA_ENTRADA", "POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES"),
                Arrays.stream(CodigoIncerteza.values()).map(Enum::name).toList());
    }

    @Test
    void catalogoDeVerificacoesTecnicasContemSomenteAsImplementadas() {
        assertEquals(
                List.of("PRESENCA_ACHADOS", "ESTADOS_ACHADOS", "PRESENCA_PENDENCIAS",
                        "COEXISTENCIA_AFIRMACAO_NEGACAO"),
                Arrays.stream(CodigoVerificacaoTecnica.values()).map(Enum::name).toList());
    }

    // --- construção válida e metadados fixos ---

    @Test
    void construcaoValidaPreservaOsComponentes() {
        ResultadoPreAvaliacao resultado = resultadoVazio();
        assertAll(
                () -> assertEquals(List.of(SEM_ACHADOS_ESTRUTURADOS), resultado.incertezas()),
                () -> assertEquals(TODAS_AS_VERIFICACOES, resultado.verificacoesTecnicasExecutadas()),
                () -> assertEquals(DADOS_VAZIOS, resultado.dadosConsiderados()));
    }

    @Test
    void indicacaoEsempreIndeterminada() {
        assertAll(
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultadoVazio().indicacao()),
                () -> assertEquals(IndicacaoPreliminar.INDETERMINADA, resultadoSemIncertezas().indicacao()));
    }

    @Test
    void codigoEJustificativaSaoFixosEDefinidosPeloCodigo() {
        ResultadoPreAvaliacao resultado = resultadoVazio();
        assertAll(
                () -> assertEquals(CodigoJustificativaPreAvaliacao.SEM_CRITERIOS_CLINICOS_ATIVOS,
                        resultado.codigoJustificativa()),
                () -> assertEquals("Não há critérios clínicos ativos para produzir uma indicação preliminar.",
                        resultado.justificativa()),
                () -> assertEquals(resultado.codigoJustificativa().descricao(), resultado.justificativa()));
    }

    @Test
    void caraterEMarcadorExperimentalSaoFixos() {
        ResultadoPreAvaliacao resultado = resultadoVazio();
        assertAll(
                () -> assertEquals("PRELIMINAR", resultado.carater()),
                () -> assertTrue(resultado.experimental()),
                () -> assertEquals("PRELIMINAR", resultadoSemIncertezas().carater()),
                () -> assertTrue(resultadoSemIncertezas().experimental()));
    }

    @Test
    void versoesDoMotorEDasRegrasSaoFixas() {
        ResultadoPreAvaliacao resultado = resultadoVazio();
        assertAll(
                () -> assertEquals("0.1.0", ResultadoPreAvaliacao.VERSAO_MOTOR),
                () -> assertEquals("0.1.0", resultado.versaoMotor()),
                () -> assertEquals("SEM_REGRAS_CLINICAS", ResultadoPreAvaliacao.VERSAO_REGRAS),
                () -> assertEquals("SEM_REGRAS_CLINICAS", resultado.versaoRegras()));
    }

    @Test
    void chamadorSoPodeInformarIncertezasVerificacoesEDados() {
        var componentes = Arrays.stream(ResultadoPreAvaliacao.class.getRecordComponents())
                .map(componente -> componente.getName())
                .toList();
        assertEquals(List.of("incertezas", "verificacoesTecnicasExecutadas", "dadosConsiderados"), componentes);
    }

    @Test
    void naoExpoeRegrasClinicasNemHistoricoDeExecucaoDeRegras() {
        var metodosPublicos = Arrays.stream(ResultadoPreAvaliacao.class.getDeclaredMethods())
                .filter(metodo -> Modifier.isPublic(metodo.getModifiers()))
                .filter(metodo -> !Modifier.isStatic(metodo.getModifiers()))
                .map(metodo -> metodo.getName())
                .filter(nome -> !nome.equals("equals") && !nome.equals("hashCode") && !nome.equals("toString"))
                .collect(Collectors.toSet());
        assertEquals(
                Set.of("incertezas", "verificacoesTecnicasExecutadas", "dadosConsiderados", "indicacao",
                        "codigoJustificativa", "justificativa", "versaoMotor", "versaoRegras", "carater",
                        "experimental"),
                metodosPublicos);
    }

    // --- imutabilidade e coleções ---

    @Test
    void colecoesExpostasNaoPodemSerModificadas() {
        ResultadoPreAvaliacao resultado = resultadoVazio();
        assertAll(
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> resultado.incertezas().add(ACHADO_DESCONHECIDO)),
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> resultado.incertezas().clear()),
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> resultado.verificacoesTecnicasExecutadas().add(PRESENCA_ACHADOS)),
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> resultado.verificacoesTecnicasExecutadas().clear()));
    }

    @Test
    void alteracaoPosteriorNasListasOriginaisNaoAfetaOResultado() {
        List<CodigoIncerteza> incertezas = new ArrayList<>(List.of(SEM_ACHADOS_ESTRUTURADOS));
        List<CodigoVerificacaoTecnica> verificacoes = new ArrayList<>(TODAS_AS_VERIFICACOES);
        ResultadoPreAvaliacao resultado = new ResultadoPreAvaliacao(incertezas, verificacoes, DADOS_VAZIOS);
        incertezas.clear();
        verificacoes.clear();
        assertAll(
                () -> assertEquals(List.of(SEM_ACHADOS_ESTRUTURADOS), resultado.incertezas()),
                () -> assertEquals(TODAS_AS_VERIFICACOES, resultado.verificacoesTecnicasExecutadas()));
    }

    @Test
    void eImutavel() {
        assertTrue(Modifier.isFinal(ResultadoPreAvaliacao.class.getModifiers()));
        for (var campo : ResultadoPreAvaliacao.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertTrue(Modifier.isPrivate(campo.getModifiers()) && Modifier.isFinal(campo.getModifiers()),
                        campo.getName());
            }
        }
    }

    @Test
    void naoContemTextoLivreNemDadosPessoais() {
        for (var componente : ResultadoPreAvaliacao.class.getRecordComponents()) {
            assertFalse(CharSequence.class.isAssignableFrom(componente.getType()), componente.getName());
        }
        for (var campo : ResultadoPreAvaliacao.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertFalse(CharSequence.class.isAssignableFrom(campo.getType()), campo.getName());
            }
        }
    }

    // --- nulos ---

    @Test
    void rejeitaListasNulas() {
        assertAll(
                () -> assertInvalida("incertezas", "OBRIGATORIO",
                        () -> new ResultadoPreAvaliacao(null, TODAS_AS_VERIFICACOES, DADOS_SO_AFIRMADO)),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "OBRIGATORIO",
                        () -> new ResultadoPreAvaliacao(List.of(), null, DADOS_SO_AFIRMADO)));
    }

    @Test
    void rejeitaDadosNulos() {
        assertInvalida("dadosConsiderados", "OBRIGATORIO",
                () -> new ResultadoPreAvaliacao(List.of(), TODAS_AS_VERIFICACOES, null));
    }

    @Test
    void rejeitaElementosNulosNasListas() {
        List<CodigoIncerteza> incertezasComNulo = new ArrayList<>();
        incertezasComNulo.add(SEM_ACHADOS_ESTRUTURADOS);
        incertezasComNulo.add(null);
        List<CodigoVerificacaoTecnica> verificacoesComNulo = new ArrayList<>(TODAS_AS_VERIFICACOES);
        verificacoesComNulo.add(null);
        assertAll(
                () -> assertInvalida("incertezas", "OBRIGATORIO",
                        () -> new ResultadoPreAvaliacao(incertezasComNulo, TODAS_AS_VERIFICACOES, DADOS_VAZIOS)),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "OBRIGATORIO",
                        () -> new ResultadoPreAvaliacao(List.of(SEM_ACHADOS_ESTRUTURADOS), verificacoesComNulo,
                                DADOS_VAZIOS)));
    }

    // --- duplicidade ---

    @Test
    void rejeitaCodigosDuplicados() {
        assertAll(
                () -> assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(SEM_ACHADOS_ESTRUTURADOS, SEM_ACHADOS_ESTRUTURADOS),
                                TODAS_AS_VERIFICACOES, DADOS_VAZIOS)),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(SEM_ACHADOS_ESTRUTURADOS),
                                List.of(PRESENCA_ACHADOS, PRESENCA_ACHADOS), DADOS_VAZIOS)));
    }

    // --- estados contraditórios ---

    @Test
    void rejeitaSemAchadosEstruturadosQuandoHaAchados() {
        assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                () -> new ResultadoPreAvaliacao(
                        List.of(SEM_ACHADOS_ESTRUTURADOS), TODAS_AS_VERIFICACOES, DADOS_SO_AFIRMADO));
    }

    @Test
    void rejeitaOcultarAusenciaDeAchados() {
        assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                () -> new ResultadoPreAvaliacao(List.of(), TODAS_AS_VERIFICACOES, DADOS_VAZIOS));
    }

    @Test
    void rejeitaOcultarAchadoDesconhecido() {
        DadosPreAvaliacao dados = new DadosPreAvaliacao(List.of(RESPIRACAO_DESCONHECIDA), List.of());
        assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                () -> new ResultadoPreAvaliacao(List.of(), TODAS_AS_VERIFICACOES, dados));
    }

    @Test
    void rejeitarAchadoDesconhecidoDeclaradoSemExistirNosDados() {
        assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                () -> new ResultadoPreAvaliacao(
                        List.of(ACHADO_DESCONHECIDO), TODAS_AS_VERIFICACOES, DADOS_SO_AFIRMADO));
    }

    @Test
    void rejeitaOcultarAchadoNaoInformado() {
        DadosPreAvaliacao dados = new DadosPreAvaliacao(List.of(RESPONSIVIDADE_NAO_INFORMADA), List.of());
        assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                () -> new ResultadoPreAvaliacao(List.of(), TODAS_AS_VERIFICACOES, dados));
    }

    @Test
    void rejeitaAchadoNaoInformadoDeclaradoSemExistirNosDados() {
        assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                () -> new ResultadoPreAvaliacao(
                        List.of(ACHADO_NAO_INFORMADO), TODAS_AS_VERIFICACOES, DADOS_SO_AFIRMADO));
    }

    @Test
    void rejeitaOcultarPendenciaDeclarada() {
        DadosPreAvaliacao dados = new DadosPreAvaliacao(List.of(SANGRAMENTO_AFIRMADO), List.of(CONFLITO));
        assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                () -> new ResultadoPreAvaliacao(List.of(), TODAS_AS_VERIFICACOES, dados));
    }

    @Test
    void rejeitaPendenciaDeclaradaSemExistirNosDados() {
        assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                () -> new ResultadoPreAvaliacao(
                        List.of(PENDENCIA_DECLARADA_NA_ENTRADA), TODAS_AS_VERIFICACOES, DADOS_SO_AFIRMADO));
    }

    @Test
    void rejeitaOcultarPossivelDivergenciaEntreDeclaracoes() {
        DadosPreAvaliacao dados = new DadosPreAvaliacao(
                List.of(SANGRAMENTO_AFIRMADO, SANGRAMENTO_NEGADO), List.of());
        assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                () -> new ResultadoPreAvaliacao(List.of(), TODAS_AS_VERIFICACOES, dados));
    }

    @Test
    void rejeitaDivergenciaDeclaradaSemExistirNosDados() {
        assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                () -> new ResultadoPreAvaliacao(
                        List.of(POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES), TODAS_AS_VERIFICACOES, DADOS_SO_AFIRMADO));
    }

    @Test
    void afirmacaoENegativaDeCodigosDiferentesNaoSaoDivergencia() {
        AchadoEstruturado respiracaoNegada = new AchadoEstruturado(
                CodigoAchado.DIFICULDADE_RESPIRATORIA, EstadoAchado.NEGADO_EXPLICITAMENTE, List.of(EVIDENCIA_B));
        DadosPreAvaliacao dados = new DadosPreAvaliacao(List.of(SANGRAMENTO_AFIRMADO, respiracaoNegada), List.of());
        assertInvalida("incertezas", "COMBINACAO_INVALIDA",
                () -> new ResultadoPreAvaliacao(
                        List.of(POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES), TODAS_AS_VERIFICACOES, dados));
    }

    @Test
    void aceitaTodasAsIncertezasQuandoConsistentesComOsDados() {
        DadosPreAvaliacao dados = new DadosPreAvaliacao(
                List.of(SANGRAMENTO_AFIRMADO, SANGRAMENTO_NEGADO, RESPIRACAO_DESCONHECIDA,
                        RESPONSIVIDADE_NAO_INFORMADA),
                List.of(CONFLITO));
        ResultadoPreAvaliacao resultado = new ResultadoPreAvaliacao(
                List.of(ACHADO_DESCONHECIDO, ACHADO_NAO_INFORMADO, PENDENCIA_DECLARADA_NA_ENTRADA,
                        POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES),
                TODAS_AS_VERIFICACOES, dados);
        assertEquals(4, resultado.incertezas().size());
    }

    @Test
    void rejeitaIncertezaSemAVerificacaoTecnicaQueAOrigina() {
        assertAll(
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(SEM_ACHADOS_ESTRUTURADOS), List.of(ESTADOS_ACHADOS), DADOS_VAZIOS)),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(ACHADO_DESCONHECIDO), List.of(PRESENCA_ACHADOS),
                                new DadosPreAvaliacao(List.of(RESPIRACAO_DESCONHECIDA), List.of()))),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(ACHADO_NAO_INFORMADO), List.of(PRESENCA_ACHADOS),
                                new DadosPreAvaliacao(List.of(RESPONSIVIDADE_NAO_INFORMADA), List.of()))),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(PENDENCIA_DECLARADA_NA_ENTRADA), List.of(PRESENCA_ACHADOS),
                                new DadosPreAvaliacao(List.of(SANGRAMENTO_AFIRMADO), List.of(CONFLITO)))),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES), List.of(PRESENCA_ACHADOS),
                                new DadosPreAvaliacao(List.of(SANGRAMENTO_AFIRMADO, SANGRAMENTO_NEGADO),
                                        List.of()))));
    }

    // --- sequência completa de verificações técnicas ---

    @Test
    void aceitaSomenteASequenciaCompletaDeVerificacoesNaOrdemExecutada() {
        assertAll(
                () -> assertEquals(
                        List.of(PRESENCA_ACHADOS, ESTADOS_ACHADOS, PRESENCA_PENDENCIAS,
                                COEXISTENCIA_AFIRMACAO_NEGACAO),
                        resultadoVazio().verificacoesTecnicasExecutadas()),
                () -> assertEquals(
                        List.of(PRESENCA_ACHADOS, ESTADOS_ACHADOS, PRESENCA_PENDENCIAS,
                                COEXISTENCIA_AFIRMACAO_NEGACAO),
                        resultadoSemIncertezas().verificacoesTecnicasExecutadas()));
    }

    @Test
    void rejeitaListaVaziaDeVerificacoesComOuSemIncertezas() {
        assertAll(
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(List.of(), List.of(), DADOS_SO_AFIRMADO)),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(List.of(SEM_ACHADOS_ESTRUTURADOS), List.of(), DADOS_VAZIOS)));
    }

    @Test
    void rejeitaListaParcialDeVerificacoes() {
        assertAll(
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(), List.of(PRESENCA_ACHADOS), DADOS_SO_AFIRMADO)),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(), List.of(PRESENCA_ACHADOS, ESTADOS_ACHADOS), DADOS_SO_AFIRMADO)),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(), List.of(PRESENCA_ACHADOS, ESTADOS_ACHADOS, PRESENCA_PENDENCIAS),
                                DADOS_SO_AFIRMADO)));
    }

    @Test
    void rejeitaOmissaoDeVerificacaoNaoRelacionadaAIncertezaPresente() {
        // A incerteza SEM_ACHADOS_ESTRUTURADOS só depende de PRESENCA_ACHADOS,
        // mas as demais verificações também são obrigatórias.
        assertAll(
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(SEM_ACHADOS_ESTRUTURADOS),
                                List.of(PRESENCA_ACHADOS, ESTADOS_ACHADOS, PRESENCA_PENDENCIAS), DADOS_VAZIOS)),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(SEM_ACHADOS_ESTRUTURADOS),
                                List.of(PRESENCA_ACHADOS, ESTADOS_ACHADOS, COEXISTENCIA_AFIRMACAO_NEGACAO),
                                DADOS_VAZIOS)),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(SEM_ACHADOS_ESTRUTURADOS),
                                List.of(ESTADOS_ACHADOS, PRESENCA_PENDENCIAS, COEXISTENCIA_AFIRMACAO_NEGACAO),
                                DADOS_VAZIOS)));
    }

    @Test
    void rejeitaOrdemDivergenteDeVerificacoes() {
        assertAll(
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(SEM_ACHADOS_ESTRUTURADOS),
                                List.of(ESTADOS_ACHADOS, PRESENCA_ACHADOS, PRESENCA_PENDENCIAS,
                                        COEXISTENCIA_AFIRMACAO_NEGACAO),
                                DADOS_VAZIOS)),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(),
                                List.of(COEXISTENCIA_AFIRMACAO_NEGACAO, PRESENCA_PENDENCIAS, ESTADOS_ACHADOS,
                                        PRESENCA_ACHADOS),
                                DADOS_SO_AFIRMADO)));
    }

    @Test
    void rejeitaVerificacaoDuplicadaMesmoComTodasPresentes() {
        assertAll(
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(SEM_ACHADOS_ESTRUTURADOS),
                                List.of(PRESENCA_ACHADOS, ESTADOS_ACHADOS, PRESENCA_PENDENCIAS,
                                        COEXISTENCIA_AFIRMACAO_NEGACAO, COEXISTENCIA_AFIRMACAO_NEGACAO),
                                DADOS_VAZIOS)),
                () -> assertInvalida("verificacoesTecnicasExecutadas", "COMBINACAO_INVALIDA",
                        () -> new ResultadoPreAvaliacao(
                                List.of(SEM_ACHADOS_ESTRUTURADOS),
                                List.of(PRESENCA_ACHADOS, PRESENCA_ACHADOS, ESTADOS_ACHADOS, PRESENCA_PENDENCIAS,
                                        COEXISTENCIA_AFIRMACAO_NEGACAO),
                                DADOS_VAZIOS)));
    }

    // --- snapshot, igualdade ---

    @Test
    void dadosConsideradosSaoOSnapshotRecebido() {
        DadosPreAvaliacao dados = new DadosPreAvaliacao(
                List.of(SANGRAMENTO_AFIRMADO, SANGRAMENTO_NEGADO), List.of());
        ResultadoPreAvaliacao resultado = new ResultadoPreAvaliacao(
                List.of(POSSIVEL_DIVERGENCIA_ENTRE_DECLARACOES), TODAS_AS_VERIFICACOES, dados);
        assertAll(
                () -> assertSame(dados, resultado.dadosConsiderados()),
                () -> assertEquals(List.of(EVIDENCIA_A),
                        resultado.dadosConsiderados().achados().get(0).evidencias()),
                () -> assertEquals(List.of(EVIDENCIA_B),
                        resultado.dadosConsiderados().achados().get(1).evidencias()));
    }

    @Test
    void comparaPorConteudoEPossuiMesmoHashCode() {
        ResultadoPreAvaliacao primeiro = resultadoVazio();
        ResultadoPreAvaliacao segundo = new ResultadoPreAvaliacao(
                new ArrayList<>(List.of(SEM_ACHADOS_ESTRUTURADOS)),
                new ArrayList<>(TODAS_AS_VERIFICACOES),
                new DadosPreAvaliacao(new ArrayList<>(), new ArrayList<>()));
        assertAll(
                () -> assertEquals(primeiro, segundo),
                () -> assertEquals(primeiro.hashCode(), segundo.hashCode()));
    }

    @Test
    void resultadosDiferentesNaoSaoEquivalentes() {
        ResultadoPreAvaliacao base = resultadoVazio();
        assertAll(
                () -> assertNotEquals(base, resultadoSemIncertezas()),
                () -> assertNotEquals(base, new ResultadoPreAvaliacao(
                        List.of(ACHADO_DESCONHECIDO), TODAS_AS_VERIFICACOES,
                        new DadosPreAvaliacao(List.of(RESPIRACAO_DESCONHECIDA), List.of()))),
                () -> assertNotEquals(base, null));
    }
}
