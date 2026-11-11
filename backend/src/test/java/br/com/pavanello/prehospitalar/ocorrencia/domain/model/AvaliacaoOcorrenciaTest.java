package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AvaliacaoOcorrenciaTest {

    private static final AutorAvaliacao AUTOR = AutorAvaliacao.create("https://identidade.exemplo.test", "operador-01");
    private static final Instant INSTANTE = Instant.parse("2026-01-01T12:30:00Z");
    private static final String PONTO_SUPLEMENTAR = Character.toString(0x1F600);
    private static final String NUL = Character.toString(0);
    private static final String HIGH_ISOLADO = String.valueOf('\uD83D');
    private static final String LOW_ISOLADO = String.valueOf('\uDE00');

    private static AvaliacaoOcorrencia criar(String observacoes) {
        return AvaliacaoOcorrencia.create(observacoes, AUTOR, INSTANTE);
    }

    private static void assertInvalida(String campo, String codigo, Executable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao);
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    @Test
    void expoObservacoesAutorEInstante() {
        AvaliacaoOcorrencia avaliacao = criar("Paciente consciente");
        assertAll(
                () -> assertEquals("Paciente consciente", avaliacao.observacoes()),
                () -> assertSame(AUTOR, avaliacao.autor()),
                () -> assertEquals(INSTANTE, avaliacao.avaliadaEm()));
    }

    @Test
    void rejeitaObservacoesNulas() {
        assertInvalida("observacoes", "OBRIGATORIO", () -> criar(null));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "   ", "\t\n " })
    void rejeitaObservacoesVaziasOuEmBranco(String observacoes) {
        assertInvalida("observacoes", "OBRIGATORIO", () -> criar(observacoes));
    }

    @Test
    void aceitaObservacoesNosLimitesDe3999E4000PontosDeCodigo() {
        assertAll(
                () -> assertEquals(3999, criar("a".repeat(3999)).observacoes().length()),
                () -> assertEquals(4000, criar("a".repeat(4000)).observacoes().length()));
    }

    @Test
    void rejeitaObservacoesCom4001PontosDeCodigo() {
        assertInvalida("observacoes", "TAMANHO_EXCEDIDO", () -> criar("a".repeat(4001)));
    }

    @Test
    void contaPontosDeCodigoSuplementaresEmVezDeUnidadesUtf16() {
        String limite = PONTO_SUPLEMENTAR.repeat(4000);
        String armazenada = criar(limite).observacoes();
        assertAll(
                () -> assertEquals(limite, armazenada),
                () -> assertEquals(4000, armazenada.codePointCount(0, armazenada.length())),
                () -> assertEquals(8000, armazenada.length()),
                () -> assertEquals(PONTO_SUPLEMENTAR.repeat(3999),
                        criar(PONTO_SUPLEMENTAR.repeat(3999)).observacoes()),
                () -> assertInvalida("observacoes", "TAMANHO_EXCEDIDO",
                        () -> criar(PONTO_SUPLEMENTAR.repeat(4001))));
    }

    @Test
    void limiteConsideraTextoNormalizado() {
        assertAll(
                () -> assertEquals("a".repeat(4000), criar(" " + "a".repeat(4000) + " ").observacoes()),
                () -> assertEquals(PONTO_SUPLEMENTAR.repeat(4000),
                        criar(" " + PONTO_SUPLEMENTAR.repeat(4000) + " ").observacoes()));
    }

    @Test
    void removeEspacosDasExtremidadesPreservandoConteudoInterno() {
        assertEquals("a  b\nc\td", criar("  a  b\nc\td \n").observacoes());
    }

    static Stream<String> observacoesComNul() {
        return Stream.of(
                NUL,
                NUL + "texto",
                "texto" + NUL + "texto",
                "texto" + NUL,
                " \t\n" + NUL + "\n\t ",
                "  texto" + NUL + "texto  ",
                PONTO_SUPLEMENTAR + NUL + PONTO_SUPLEMENTAR);
    }

    @ParameterizedTest(name = "caso {index}")
    @MethodSource("observacoesComNul")
    void rejeitaObservacoesComCaractereNul(String observacoes) {
        assertInvalida("observacoes", "FORMATO_INVALIDO", () -> criar(observacoes));
    }

    @Test
    void limiteDeTamanhoTemPrecedenciaSobreCaractereNul() {
        assertInvalida("observacoes", "TAMANHO_EXCEDIDO", () -> criar(NUL + "a".repeat(4000)));
    }

    @Test
    void aceitaSequenciaLiteralDeEscapeUnicodeSemModificar() {
        String literal = "Sequência \\u0000 literal";
        assertEquals(literal, criar(literal).observacoes());
    }

    @Test
    void mensagensDeRejeicaoNaoContemObservacoes() {
        OcorrenciaInvalidaException nulo = assertThrows(OcorrenciaInvalidaException.class,
                () -> criar("observacao-sensivel" + NUL));
        OcorrenciaInvalidaException excedido = assertThrows(OcorrenciaInvalidaException.class,
                () -> criar("observacao-sensivel-".repeat(300)));
        assertAll(
                () -> assertEquals("Campo 'observacoes' inválido: FORMATO_INVALIDO", nulo.getMessage()),
                () -> assertEquals("Campo 'observacoes' inválido: TAMANHO_EXCEDIDO", excedido.getMessage()));
    }

    static Stream<String> observacoesComUtf16Malformado() {
        return Stream.of(
                HIGH_ISOLADO,
                LOW_ISOLADO,
                HIGH_ISOLADO + "a",
                LOW_ISOLADO + HIGH_ISOLADO,
                HIGH_ISOLADO + HIGH_ISOLADO + LOW_ISOLADO,
                HIGH_ISOLADO + "texto",
                LOW_ISOLADO + "texto",
                "texto" + HIGH_ISOLADO + "texto",
                "texto" + LOW_ISOLADO + "texto",
                "texto" + HIGH_ISOLADO,
                "texto" + LOW_ISOLADO,
                "  texto" + HIGH_ISOLADO + "  ",
                " " + LOW_ISOLADO + " ",
                PONTO_SUPLEMENTAR + HIGH_ISOLADO,
                LOW_ISOLADO + PONTO_SUPLEMENTAR,
                PONTO_SUPLEMENTAR + LOW_ISOLADO + PONTO_SUPLEMENTAR);
    }

    @ParameterizedTest(name = "caso {index}")
    @MethodSource("observacoesComUtf16Malformado")
    void rejeitaObservacoesComUtf16Malformado(String observacoes) {
        assertInvalida("observacoes", "FORMATO_INVALIDO", () -> criar(observacoes));
    }

    @Test
    void preservaParesSurrogatesValidosNasObservacoes() {
        String emoji = "\uD83D\uDE00";
        String texto = "Paciente " + emoji + " estável " + PONTO_SUPLEMENTAR + PONTO_SUPLEMENTAR;
        assertAll(
                () -> assertEquals(texto, criar(texto).observacoes()),
                () -> assertEquals(texto, criar("  " + texto + " \n").observacoes()),
                () -> assertEquals(PONTO_SUPLEMENTAR, emoji));
    }

    @Test
    void limiteDeTamanhoTemPrecedenciaSobreUtf16Malformado() {
        assertInvalida("observacoes", "TAMANHO_EXCEDIDO", () -> criar(HIGH_ISOLADO + "a".repeat(4000)));
    }

    @Test
    void mensagemDeRejeicaoDeUtf16MalformadoNaoContemObservacoes() {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> criar("observacao-sensivel" + HIGH_ISOLADO));
        assertAll(
                () -> assertEquals("Campo 'observacoes' inválido: FORMATO_INVALIDO", e.getMessage()),
                () -> assertFalse(e.getMessage().contains("observacao-sensivel")));
    }

    @Test
    void rejeitaAutorNulo() {
        assertInvalida("autor", "OBRIGATORIO", () -> AvaliacaoOcorrencia.create("x", null, INSTANTE));
    }

    @Test
    void rejeitaInstanteNulo() {
        assertInvalida("avaliadaEm", "OBRIGATORIO", () -> AvaliacaoOcorrencia.create("x", AUTOR, null));
    }

    @Test
    void preservaPrecisaoTemporalRecebida() {
        Instant comNanos = Instant.parse("2026-01-01T12:30:00.123456789Z");
        assertEquals(comNanos, AvaliacaoOcorrencia.create("x", AUTOR, comNanos).avaliadaEm());
    }

    @Test
    void igualdadeConsideraTodosOsCampos() {
        AvaliacaoOcorrencia base = criar("x");
        assertAll(
                () -> assertEquals(base, criar("x")),
                () -> assertEquals(base.hashCode(), criar("x").hashCode()),
                () -> assertNotEquals(base, criar("y")),
                () -> assertNotEquals(base, AvaliacaoOcorrencia.create("x",
                        AutorAvaliacao.create("https://identidade.exemplo.test", "operador-02"), INSTANTE)),
                () -> assertNotEquals(base, AvaliacaoOcorrencia.create("x", AUTOR, INSTANTE.plusNanos(1))),
                () -> assertNotEquals(base, null),
                () -> assertNotEquals(base, "x"));
    }

    @Test
    void preservaEncapsulamentoEImutabilidade() {
        assertTrue(Modifier.isFinal(AvaliacaoOcorrencia.class.getModifiers()));
        for (var campo : AvaliacaoOcorrencia.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertTrue(Modifier.isPrivate(campo.getModifiers()) && Modifier.isFinal(campo.getModifiers()),
                        campo.getName());
            }
        }
        for (var metodo : AvaliacaoOcorrencia.class.getDeclaredMethods()) {
            assertFalse(metodo.getName().startsWith("set"), metodo.getName());
        }
        for (Constructor<?> construtor : AvaliacaoOcorrencia.class.getDeclaredConstructors()) {
            assertTrue(Modifier.isPrivate(construtor.getModifiers()), construtor.toString());
        }
    }
}
