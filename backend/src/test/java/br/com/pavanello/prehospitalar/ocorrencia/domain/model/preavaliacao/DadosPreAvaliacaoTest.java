package br.com.pavanello.prehospitalar.ocorrencia.domain.model.preavaliacao;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DadosPreAvaliacaoTest {

    private static final EvidenciaRef EVIDENCIA_A =
            new EvidenciaRef(UUID.fromString("00000000-0000-0000-0000-0000000000d1"), 1);
    private static final EvidenciaRef EVIDENCIA_B =
            new EvidenciaRef(UUID.fromString("00000000-0000-0000-0000-0000000000d2"), 1);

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
    private static final PendenciaDados NAO_REPRESENTAVEL = new PendenciaDados(
            MotivoPendencia.CONTEUDO_NAO_REPRESENTAVEL, List.of());

    private static void assertInvalida(String campo, String codigo, Executable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao);
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    @Test
    void aceitaEntradaVazia() {
        DadosPreAvaliacao dados = new DadosPreAvaliacao(List.of(), List.of());
        assertAll(
                () -> assertTrue(dados.achados().isEmpty()),
                () -> assertTrue(dados.pendencias().isEmpty()));
    }

    @Test
    void preservaTodosOsEstadosDeAchadoNaOrdemInformada() {
        List<AchadoEstruturado> achados = List.of(
                SANGRAMENTO_AFIRMADO, SANGRAMENTO_NEGADO, RESPIRACAO_DESCONHECIDA, RESPONSIVIDADE_NAO_INFORMADA);
        DadosPreAvaliacao dados = new DadosPreAvaliacao(achados, List.of(CONFLITO, NAO_REPRESENTAVEL));
        assertAll(
                () -> assertEquals(achados, dados.achados()),
                () -> assertEquals(List.of(CONFLITO, NAO_REPRESENTAVEL), dados.pendencias()));
    }

    @Test
    void preservaAfirmacaoENegativaDoMesmoCodigoSemSobrescrever() {
        DadosPreAvaliacao dados = new DadosPreAvaliacao(
                List.of(SANGRAMENTO_AFIRMADO, SANGRAMENTO_NEGADO), List.of());
        assertAll(
                () -> assertEquals(2, dados.achados().size()),
                () -> assertEquals(EstadoAchado.AFIRMADO, dados.achados().get(0).estado()),
                () -> assertEquals(EstadoAchado.NEGADO_EXPLICITAMENTE, dados.achados().get(1).estado()));
    }

    @Test
    void preservaAchadosConflitantesNaOrdemDeEntrada() {
        DadosPreAvaliacao afirmacaoPrimeiro = new DadosPreAvaliacao(
                List.of(SANGRAMENTO_AFIRMADO, SANGRAMENTO_NEGADO), List.of());
        DadosPreAvaliacao negativaPrimeiro = new DadosPreAvaliacao(
                List.of(SANGRAMENTO_NEGADO, SANGRAMENTO_AFIRMADO), List.of());
        assertAll(
                () -> assertEquals(List.of(SANGRAMENTO_AFIRMADO, SANGRAMENTO_NEGADO),
                        afirmacaoPrimeiro.achados()),
                () -> assertEquals(List.of(SANGRAMENTO_NEGADO, SANGRAMENTO_AFIRMADO),
                        negativaPrimeiro.achados()));
    }

    @Test
    void preservaAchadosRepetidosSemEliminarDuplicatas() {
        DadosPreAvaliacao dados = new DadosPreAvaliacao(
                List.of(SANGRAMENTO_AFIRMADO, SANGRAMENTO_AFIRMADO), List.of());
        assertEquals(2, dados.achados().size());
    }

    @Test
    void preservaPendenciasMesmoSemAchados() {
        DadosPreAvaliacao dados = new DadosPreAvaliacao(List.of(), List.of(CONFLITO));
        assertEquals(List.of(CONFLITO), dados.pendencias());
    }

    @Test
    void versaoDoEsquemaInternoEFixaEmUm() {
        assertAll(
                () -> assertEquals(1, DadosPreAvaliacao.VERSAO_ESQUEMA),
                () -> assertEquals(1, new DadosPreAvaliacao(List.of(), List.of()).versaoEsquema()),
                () -> assertEquals(1, new DadosPreAvaliacao(List.of(SANGRAMENTO_AFIRMADO), List.of(CONFLITO))
                        .versaoEsquema()));
    }

    @Test
    void chamadorNaoPodeInformarVersaoDoEsquema() {
        var componentes = Arrays.stream(DadosPreAvaliacao.class.getRecordComponents())
                .map(componente -> componente.getName())
                .toList();
        assertEquals(List.of("achados", "pendencias"), componentes);
    }

    @Test
    void rejeitaAchadosNulos() {
        assertInvalida("achados", "OBRIGATORIO", () -> new DadosPreAvaliacao(null, List.of()));
    }

    @Test
    void rejeitaPendenciasNulas() {
        assertInvalida("pendencias", "OBRIGATORIO", () -> new DadosPreAvaliacao(List.of(), null));
    }

    @Test
    void rejeitaAchadoNuloNaColecao() {
        List<AchadoEstruturado> comNulo = new ArrayList<>();
        comNulo.add(SANGRAMENTO_AFIRMADO);
        comNulo.add(null);
        assertInvalida("achados", "OBRIGATORIO", () -> new DadosPreAvaliacao(comNulo, List.of()));
    }

    @Test
    void rejeitaPendenciaNulaNaColecao() {
        List<PendenciaDados> comNulo = new ArrayList<>();
        comNulo.add(null);
        assertInvalida("pendencias", "OBRIGATORIO", () -> new DadosPreAvaliacao(List.of(), comNulo));
    }

    @Test
    void colecoesExpostasNaoPodemSerModificadas() {
        DadosPreAvaliacao dados = new DadosPreAvaliacao(List.of(SANGRAMENTO_AFIRMADO), List.of(CONFLITO));
        assertAll(
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> dados.achados().add(SANGRAMENTO_NEGADO)),
                () -> assertThrows(UnsupportedOperationException.class,
                        () -> dados.pendencias().add(NAO_REPRESENTAVEL)),
                () -> assertThrows(UnsupportedOperationException.class, () -> dados.achados().clear()),
                () -> assertThrows(UnsupportedOperationException.class, () -> dados.pendencias().clear()));
    }

    @Test
    void alteracaoPosteriorNasColecoesOriginaisNaoAfetaOsDados() {
        List<AchadoEstruturado> achados = new ArrayList<>(List.of(SANGRAMENTO_AFIRMADO));
        List<PendenciaDados> pendencias = new ArrayList<>(List.of(CONFLITO));
        DadosPreAvaliacao dados = new DadosPreAvaliacao(achados, pendencias);
        achados.add(SANGRAMENTO_NEGADO);
        pendencias.clear();
        assertAll(
                () -> assertEquals(List.of(SANGRAMENTO_AFIRMADO), dados.achados()),
                () -> assertEquals(List.of(CONFLITO), dados.pendencias()));
    }

    @Test
    void comparaPorConteudoEPossuiMesmoHashCode() {
        DadosPreAvaliacao primeiro = new DadosPreAvaliacao(List.of(SANGRAMENTO_AFIRMADO), List.of(CONFLITO));
        DadosPreAvaliacao segundo = new DadosPreAvaliacao(
                new ArrayList<>(List.of(SANGRAMENTO_AFIRMADO)), new ArrayList<>(List.of(CONFLITO)));
        assertAll(
                () -> assertEquals(primeiro, segundo),
                () -> assertEquals(primeiro.hashCode(), segundo.hashCode()));
    }

    @Test
    void dadosDiferentesNaoSaoEquivalentes() {
        DadosPreAvaliacao base = new DadosPreAvaliacao(List.of(SANGRAMENTO_AFIRMADO), List.of(CONFLITO));
        assertAll(
                () -> assertNotEquals(base, new DadosPreAvaliacao(List.of(SANGRAMENTO_NEGADO), List.of(CONFLITO))),
                () -> assertNotEquals(base, new DadosPreAvaliacao(List.of(SANGRAMENTO_AFIRMADO), List.of())),
                () -> assertNotEquals(base, null));
    }

    @Test
    void construcaoComAsMesmasEntradasEhRepetivel() {
        List<DadosPreAvaliacao> resultados = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            resultados.add(new DadosPreAvaliacao(
                    List.of(SANGRAMENTO_AFIRMADO, SANGRAMENTO_NEGADO, RESPONSIVIDADE_NAO_INFORMADA),
                    List.of(CONFLITO)));
        }
        assertTrue(resultados.stream().allMatch(resultado -> resultado.equals(resultados.get(0))));
    }

    @Test
    void naoContemTextoLivreNemDadosDoCidadao() {
        for (var componente : DadosPreAvaliacao.class.getRecordComponents()) {
            assertFalse(CharSequence.class.isAssignableFrom(componente.getType()), componente.getName());
        }
        for (var campo : DadosPreAvaliacao.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertFalse(CharSequence.class.isAssignableFrom(campo.getType()), campo.getName());
            }
        }
    }

    @Test
    void eImutavel() {
        assertTrue(Modifier.isFinal(DadosPreAvaliacao.class.getModifiers()));
        for (var campo : DadosPreAvaliacao.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertTrue(Modifier.isPrivate(campo.getModifiers()) && Modifier.isFinal(campo.getModifiers()),
                        campo.getName());
            }
        }
    }
}
