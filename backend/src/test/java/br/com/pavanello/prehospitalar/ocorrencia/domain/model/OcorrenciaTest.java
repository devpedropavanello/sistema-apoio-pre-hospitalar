package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OcorrenciaTest {

    private static final OcorrenciaId ID = new OcorrenciaId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
    private static final Instant INSTANTE = Instant.parse("2026-01-01T12:00:00Z");
    private static final Localizacao LOCALIZACAO = Localizacao.create(-23.55, -46.63, null);
    private static final String TELEFONE = "+5511999999999";
    private static final String PONTO_SUPLEMENTAR = Character.toString(0x1F600);
    private static final String NUL = Character.toString(0);

    private static Ocorrencia criar(String descricao, String telefone) {
        return Ocorrencia.create(ID, descricao, telefone, LOCALIZACAO, INSTANTE);
    }

    private static void assertInvalida(String campo, String codigo, Runnable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao::run);
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    @Test
    void constroiOcorrenciaValida() {
        Ocorrencia o = criar("Queda de moto", TELEFONE);
        assertEquals("Queda de moto", o.descricao());
        assertEquals(TELEFONE, o.telefoneContato());
        assertSame(LOCALIZACAO, o.localizacao());
    }

    @Test
    void fabricaExpoTodosOsAcessores() {
        Ocorrencia o = Ocorrencia.create(ID, "Queda de moto", TELEFONE, LOCALIZACAO, INSTANTE);
        assertAll(
                () -> assertSame(ID, o.id()),
                () -> assertEquals("Queda de moto", o.descricao()),
                () -> assertEquals(TELEFONE, o.telefoneContato()),
                () -> assertSame(LOCALIZACAO, o.localizacao()),
                () -> assertEquals(StatusOcorrencia.RECEBIDA, o.status()),
                () -> assertEquals(INSTANTE, o.registradaEm()));
    }

    @Test
    void preservaIdentificadorEInstante() {
        Ocorrencia o = criar("x", TELEFONE);
        assertEquals(ID, o.id());
        assertEquals(INSTANTE, o.registradaEm());
    }

    @Test
    void usaIdentidadeTipadaSemGerarIdentificador() {
        OcorrenciaId outro = OcorrenciaId.generate();
        Ocorrencia primeira = Ocorrencia.create(outro, "x", TELEFONE, LOCALIZACAO, INSTANTE);
        Ocorrencia segunda = Ocorrencia.create(outro, "x", TELEFONE, LOCALIZACAO, INSTANTE);
        assertAll(
                () -> assertSame(outro, primeira.id()),
                () -> assertEquals(primeira.id(), segunda.id()),
                () -> assertEquals(OcorrenciaId.class, primeira.id().getClass()));
    }

    @Test
    void statusInicialERecebida() {
        assertEquals(StatusOcorrencia.RECEBIDA, criar("x", TELEFONE).status());
    }

    @Test
    void rejeitaIdNulo() {
        assertInvalida("id", "OBRIGATORIO",
                () -> Ocorrencia.create(null, "x", TELEFONE, LOCALIZACAO, INSTANTE));
    }

    @Test
    void rejeitaValorNuloNoIdentificadorTipado() {
        assertThrows(NullPointerException.class, () -> new OcorrenciaId(null));
    }

    @Test
    void rejeitaInstanteNulo() {
        assertInvalida("registradaEm", "OBRIGATORIO",
                () -> Ocorrencia.create(ID, "x", TELEFONE, LOCALIZACAO, null));
    }

    @Test
    void rejeitaLocalizacaoNula() {
        assertInvalida("localizacao", "OBRIGATORIO",
                () -> Ocorrencia.create(ID, "x", TELEFONE, null, INSTANTE));
    }

    @Test
    void rejeitaDescricaoNula() {
        assertInvalida("descricao", "OBRIGATORIO", () -> criar(null, TELEFONE));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   ", "\t\n " })
    void rejeitaDescricaoVaziaOuEmBranco(String descricao) {
        assertInvalida("descricao", "OBRIGATORIO", () -> criar(descricao, TELEFONE));
    }

    @Test
    void aceitaDescricaoCom4000Caracteres() {
        assertEquals(4000, criar("a".repeat(4000), TELEFONE).descricao().length());
    }

    @Test
    void rejeitaDescricaoCom4001Caracteres() {
        assertInvalida("descricao", "TAMANHO_EXCEDIDO", () -> criar("a".repeat(4001), TELEFONE));
    }

    @Test
    void aceitaDescricaoCom4000PontosDeCodigoSuplementares() {
        String descricao = PONTO_SUPLEMENTAR.repeat(4000);
        String armazenada = criar(descricao, TELEFONE).descricao();
        assertAll(
                () -> assertEquals(descricao, armazenada),
                () -> assertEquals(4000, armazenada.codePointCount(0, armazenada.length())),
                () -> assertEquals(8000, armazenada.length()));
    }

    @Test
    void rejeitaDescricaoCom4001PontosDeCodigoSuplementares() {
        assertInvalida("descricao", "TAMANHO_EXCEDIDO",
                () -> criar(PONTO_SUPLEMENTAR.repeat(4001), TELEFONE));
    }

    @Test
    void limiteDaDescricaoConsideraTextoNormalizado() {
        assertEquals(4000, criar(" " + "a".repeat(4000) + " ", TELEFONE).descricao().length());
    }

    @Test
    void limiteDaDescricaoSuplementarConsideraTextoNormalizado() {
        String descricao = " " + PONTO_SUPLEMENTAR.repeat(4000) + " ";
        assertEquals(PONTO_SUPLEMENTAR.repeat(4000), criar(descricao, TELEFONE).descricao());
    }

    @Test
    void removeEspacosDasExtremidadesDaDescricaoPreservandoConteudoInterno() {
        assertEquals("a  b\nc", criar("  a  b\nc \n", TELEFONE).descricao());
    }

    @Test
    void rejeitaTelefoneNulo() {
        assertInvalida("telefoneContato", "OBRIGATORIO", () -> criar("x", null));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   " })
    void rejeitaTelefoneVazioOuEmBranco(String telefone) {
        assertInvalida("telefoneContato", "OBRIGATORIO", () -> criar("x", telefone));
    }

    @ParameterizedTest
    @ValueSource(strings = { "+14155552671", "+442071838750", "+5511999999999" })
    void aceitaTelefoneInternacionalValido(String telefone) {
        assertEquals(telefone, criar("x", telefone).telefoneContato());
    }

    @ParameterizedTest
    @ValueSource(strings = { "11999999999", "5511999999999", "+0123456789", "+", "+1", "+55 11 99999-9999",
            "+55(11)999999999", "+55119999a9999", "++5511999999999", "+5511999999999\n+1", "+٣٣٣٣" })
    void rejeitaFormatosInvalidos(String telefone) {
        assertInvalida("telefoneContato", "FORMATO_INVALIDO", () -> criar("x", telefone));
    }

    @Test
    void respeitaLimitesDoPadraoTelefonico() {
        assertEquals("+12", criar("x", "+12").telefoneContato());
        assertEquals("+" + "1".repeat(15), criar("x", "+" + "1".repeat(15)).telefoneContato());
        assertInvalida("telefoneContato", "FORMATO_INVALIDO", () -> criar("x", "+1"));
        assertInvalida("telefoneContato", "FORMATO_INVALIDO", () -> criar("x", "+" + "1".repeat(16)));
    }

    static Stream<String> descricoesComNul() {
        return Stream.of(
                NUL,
                NUL + "Queda de moto",
                "Queda" + NUL + "de moto",
                "Queda de moto" + NUL,
                " \t\n" + NUL + "\n\t ",
                "  Queda" + NUL + "de moto  ",
                PONTO_SUPLEMENTAR + NUL + PONTO_SUPLEMENTAR);
    }

    @ParameterizedTest(name = "caso {index}")
    @MethodSource("descricoesComNul")
    void rejeitaDescricaoComCaractereNul(String descricao) {
        assertInvalida("descricao", "FORMATO_INVALIDO", () -> criar(descricao, TELEFONE));
    }

    @Test
    void mensagemDeDescricaoComNulNaoContemValorRejeitado() {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> criar("descricao-sensivel" + NUL + "restante", TELEFONE));
        assertAll(
                () -> assertEquals("Campo 'descricao' inválido: FORMATO_INVALIDO", e.getMessage()),
                () -> assertFalse(e.getMessage().contains("descricao-sensivel")),
                () -> assertFalse(e.getMessage().contains(NUL)));
    }

    @Test
    void aceitaDescricaoComSequenciaLiteralDeEscapeUnicodeSemModificar() {
        String literal = "Queda \\u0000 de moto";
        Ocorrencia o = criar(literal, TELEFONE);
        assertAll(
                () -> assertEquals(6, "\\u0000".length()),
                () -> assertEquals(literal, o.descricao()),
                () -> assertEquals(-1, o.descricao().indexOf('\0')));
    }

    @Test
    void limiteDeTamanhoDaDescricaoTemPrecedenciaSobreCaractereNul() {
        assertInvalida("descricao", "TAMANHO_EXCEDIDO", () -> criar(NUL + "a".repeat(4000), TELEFONE));
    }

    @ParameterizedTest(name = "caso {index}")
    @MethodSource("telefonesComNul")
    void rejeitaTelefoneComCaractereNul(String telefone) {
        assertInvalida("telefoneContato", "FORMATO_INVALIDO", () -> criar("x", telefone));
    }

    static Stream<String> telefonesComNul() {
        return Stream.of(
                NUL,
                NUL + TELEFONE,
                "+5511" + NUL + "999999999",
                TELEFONE + NUL);
    }

    @Test
    void normalizaTelefone() {
        assertEquals(TELEFONE, criar("x", "  " + TELEFONE + " \n").telefoneContato());
    }

    @Test
    void naoExpoeMutacaoNemValorRejeitadoNaMensagem() {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> criar("x", "telefone-secreto"));
        assertFalse(e.getMessage().contains("telefone-secreto"));
    }

    @Test
    void mensagemDeDescricaoExcedidaNaoContemValorRejeitado() {
        String descricaoExcedida = "descricao-sensivel-".repeat(300);
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> criar(descricaoExcedida, TELEFONE));
        assertEquals("Campo 'descricao' inválido: TAMANHO_EXCEDIDO", e.getMessage());
    }

    @Test
    void preservaEncapsulamento() {
        assertTrue(Modifier.isFinal(Ocorrencia.class.getModifiers()));
        for (var campo : Ocorrencia.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertTrue(Modifier.isPrivate(campo.getModifiers()) && Modifier.isFinal(campo.getModifiers()),
                        campo.getName());
            }
        }
        for (var metodo : Ocorrencia.class.getDeclaredMethods()) {
            assertFalse(metodo.getName().startsWith("set"), metodo.getName());
        }
        for (Constructor<?> construtor : Ocorrencia.class.getDeclaredConstructors()) {
            assertTrue(Modifier.isPrivate(construtor.getModifiers()), construtor.toString());
        }
    }
}
