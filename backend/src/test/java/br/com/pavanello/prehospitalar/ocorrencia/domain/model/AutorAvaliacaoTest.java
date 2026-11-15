package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutorAvaliacaoTest {

    private static final String ISSUER = "https://identidade.exemplo.test/realms/profissionais";
    private static final String SUBJECT = "f3c1a9d2-0000-4000-8000-000000000001";
    private static final String PONTO_SUPLEMENTAR = Character.toString(0x1F600);
    private static final String NUL = Character.toString(0);
    private static final String HIGH_ISOLADO = String.valueOf('\uD83D');
    private static final String LOW_ISOLADO = String.valueOf('\uDE00');

    private static void assertInvalido(String campo, String codigo, Executable acao) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class, acao);
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    @Test
    void aceitaIssuerESubjectValidos() {
        AutorAvaliacao autor = AutorAvaliacao.create(ISSUER, SUBJECT);
        assertAll(
                () -> assertEquals(ISSUER, autor.issuer()),
                () -> assertEquals(SUBJECT, autor.subject()));
    }

    @ParameterizedTest
    @ValueSource(strings = { "operador-01", "auth0|abc123", "12345", "usuário@exemplo", "a b" })
    void aceitaSubjectOpacoNaoUuid(String subject) {
        assertEquals(subject, AutorAvaliacao.create(ISSUER, subject).subject());
    }

    @Test
    void preservaIdentificadoresExatamenteComoRecebidos() {
        AutorAvaliacao autor = AutorAvaliacao.create(" " + ISSUER + " ", " " + SUBJECT + "\n");
        assertAll(
                () -> assertEquals(" " + ISSUER + " ", autor.issuer()),
                () -> assertEquals(" " + SUBJECT + "\n", autor.subject()));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "   ", "\t\n" })
    void rejeitaIssuerAusenteOuEmBranco(String issuer) {
        assertInvalido("issuer", "OBRIGATORIO", () -> AutorAvaliacao.create(issuer, SUBJECT));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = { "   ", "\t\n" })
    void rejeitaSubjectAusenteOuEmBranco(String subject) {
        assertInvalido("subject", "OBRIGATORIO", () -> AutorAvaliacao.create(ISSUER, subject));
    }

    static Stream<String> valoresComNul() {
        return Stream.of(NUL, NUL + "abc", "abc" + NUL + "def", "abc" + NUL);
    }

    @ParameterizedTest(name = "caso {index}")
    @MethodSource("valoresComNul")
    void rejeitaIssuerComCaractereNul(String issuer) {
        assertInvalido("issuer", "FORMATO_INVALIDO", () -> AutorAvaliacao.create(issuer, SUBJECT));
    }

    @ParameterizedTest(name = "caso {index}")
    @MethodSource("valoresComNul")
    void rejeitaSubjectComCaractereNul(String subject) {
        assertInvalido("subject", "FORMATO_INVALIDO", () -> AutorAvaliacao.create(ISSUER, subject));
    }

    @Test
    void respeitaLimiteDeTamanhoDoSubjectEmPontosDeCodigo() {
        assertAll(
                () -> assertEquals(255, AutorAvaliacao.create(ISSUER, "a".repeat(255)).subject().length()),
                () -> assertEquals(PONTO_SUPLEMENTAR.repeat(255),
                        AutorAvaliacao.create(ISSUER, PONTO_SUPLEMENTAR.repeat(255)).subject()),
                () -> assertInvalido("subject", "TAMANHO_EXCEDIDO",
                        () -> AutorAvaliacao.create(ISSUER, "a".repeat(256))),
                () -> assertInvalido("subject", "TAMANHO_EXCEDIDO",
                        () -> AutorAvaliacao.create(ISSUER, PONTO_SUPLEMENTAR.repeat(256))));
    }

    @Test
    void naoLimitaTamanhoDoIssuer() {
        String longo = "https://identidade.exemplo.test/" + "a".repeat(1000);
        String longoSuplementar = PONTO_SUPLEMENTAR.repeat(1000);
        assertAll(
                () -> assertEquals("a".repeat(255), AutorAvaliacao.create("a".repeat(255), SUBJECT).issuer()),
                () -> assertEquals("a".repeat(256), AutorAvaliacao.create("a".repeat(256), SUBJECT).issuer()),
                () -> assertEquals(longo, AutorAvaliacao.create(longo, SUBJECT).issuer()),
                () -> assertEquals(longoSuplementar, AutorAvaliacao.create(longoSuplementar, SUBJECT).issuer()));
    }

    @Test
    void limiteDoSubjectNaoSeAplicaAoIssuerNemViceVersa() {
        String issuerLongo = "a".repeat(300);
        assertAll(
                () -> assertInvalido("subject", "TAMANHO_EXCEDIDO",
                        () -> AutorAvaliacao.create(issuerLongo, "a".repeat(256))),
                () -> assertEquals(issuerLongo, AutorAvaliacao.create(issuerLongo, SUBJECT).issuer()));
    }

    static Stream<String> valoresUtf16Malformados() {
        return Stream.of(
                HIGH_ISOLADO,
                LOW_ISOLADO,
                HIGH_ISOLADO + "a",
                LOW_ISOLADO + HIGH_ISOLADO,
                HIGH_ISOLADO + HIGH_ISOLADO + LOW_ISOLADO,
                HIGH_ISOLADO + "abc",
                LOW_ISOLADO + "abc",
                "abc" + HIGH_ISOLADO + "def",
                "abc" + LOW_ISOLADO + "def",
                "abc" + HIGH_ISOLADO,
                "abc" + LOW_ISOLADO,
                PONTO_SUPLEMENTAR + HIGH_ISOLADO,
                LOW_ISOLADO + PONTO_SUPLEMENTAR,
                PONTO_SUPLEMENTAR + LOW_ISOLADO + PONTO_SUPLEMENTAR);
    }

    @ParameterizedTest(name = "caso {index}")
    @MethodSource("valoresUtf16Malformados")
    void rejeitaIssuerComUtf16Malformado(String issuer) {
        assertInvalido("issuer", "FORMATO_INVALIDO", () -> AutorAvaliacao.create(issuer, SUBJECT));
    }

    @ParameterizedTest(name = "caso {index}")
    @MethodSource("valoresUtf16Malformados")
    void rejeitaSubjectComUtf16Malformado(String subject) {
        assertInvalido("subject", "FORMATO_INVALIDO", () -> AutorAvaliacao.create(ISSUER, subject));
    }

    @Test
    void rejeitaIssuerLongoComUtf16MalformadoNoFinal() {
        assertInvalido("issuer", "FORMATO_INVALIDO",
                () -> AutorAvaliacao.create("a".repeat(1000) + HIGH_ISOLADO, SUBJECT));
    }

    @Test
    void preservaParesSurrogatesValidosEmIssuerESubject() {
        String emoji = "\uD83D\uDE00";
        String issuer = "https://" + emoji + ".exemplo.test/" + PONTO_SUPLEMENTAR;
        String subject = emoji + "operador" + PONTO_SUPLEMENTAR;
        AutorAvaliacao autor = AutorAvaliacao.create(issuer, subject);
        assertAll(
                () -> assertEquals(issuer, autor.issuer()),
                () -> assertEquals(subject, autor.subject()),
                () -> assertEquals(PONTO_SUPLEMENTAR, emoji));
    }

    @Test
    void utf16MalformadoTemPrecedenciaMenorQueObrigatorioETamanho() {
        assertAll(
                () -> assertInvalido("subject", "TAMANHO_EXCEDIDO",
                        () -> AutorAvaliacao.create(ISSUER, "a".repeat(256) + HIGH_ISOLADO)),
                () -> assertInvalido("issuer", "OBRIGATORIO",
                        () -> AutorAvaliacao.create("", HIGH_ISOLADO)));
    }

    @Test
    void mensagemDeRejeicaoNaoContemValorRejeitado() {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> AutorAvaliacao.create(ISSUER, "subject-sensivel" + NUL));
        assertAll(
                () -> assertEquals("Campo 'subject' inválido: FORMATO_INVALIDO", e.getMessage()),
                () -> assertFalse(e.getMessage().contains("subject-sensivel")));
    }

    @Test
    void mensagemDeRejeicaoDeUtf16MalformadoNaoContemValorRejeitado() {
        OcorrenciaInvalidaException subject = assertThrows(OcorrenciaInvalidaException.class,
                () -> AutorAvaliacao.create(ISSUER, "subject-sensivel" + HIGH_ISOLADO));
        OcorrenciaInvalidaException issuer = assertThrows(OcorrenciaInvalidaException.class,
                () -> AutorAvaliacao.create("issuer-sensivel" + LOW_ISOLADO, SUBJECT));
        assertAll(
                () -> assertEquals("Campo 'subject' inválido: FORMATO_INVALIDO", subject.getMessage()),
                () -> assertEquals("Campo 'issuer' inválido: FORMATO_INVALIDO", issuer.getMessage()),
                () -> assertFalse(subject.getMessage().contains("subject-sensivel")),
                () -> assertFalse(issuer.getMessage().contains("issuer-sensivel")));
    }

    @Test
    void diferencaApenasDeCaixaNoIssuerProduzIdentidadeDistinta() {
        AutorAvaliacao minusculo = AutorAvaliacao.create("https://identidade.exemplo.test/realm", SUBJECT);
        AutorAvaliacao maiusculo = AutorAvaliacao.create("https://IDENTIDADE.exemplo.test/Realm", SUBJECT);
        assertAll(
                () -> assertNotEquals(minusculo, maiusculo),
                () -> assertEquals("https://identidade.exemplo.test/realm", minusculo.issuer()),
                () -> assertEquals("https://IDENTIDADE.exemplo.test/Realm", maiusculo.issuer()));
    }

    @Test
    void diferencaApenasDeCaixaNoSubjectProduzIdentidadeDistinta() {
        AutorAvaliacao minusculo = AutorAvaliacao.create(ISSUER, "operador-abc");
        AutorAvaliacao maiusculo = AutorAvaliacao.create(ISSUER, "OPERADOR-ABC");
        assertAll(
                () -> assertNotEquals(minusculo, maiusculo),
                () -> assertEquals("operador-abc", minusculo.subject()),
                () -> assertEquals("OPERADOR-ABC", maiusculo.subject()));
    }

    @Test
    void igualdadeDoParCompletoPermaneceCorretaComCaixaIgual() {
        assertAll(
                () -> assertEquals(AutorAvaliacao.create("Emissor", "Sujeito"),
                        AutorAvaliacao.create("Emissor", "Sujeito")),
                () -> assertEquals(AutorAvaliacao.create("Emissor", "Sujeito").hashCode(),
                        AutorAvaliacao.create("Emissor", "Sujeito").hashCode()));
    }

    @Test
    void igualdadeConsideraIssuerESubjectJuntos() {
        AutorAvaliacao base = AutorAvaliacao.create(ISSUER, SUBJECT);
        assertAll(
                () -> assertEquals(base, AutorAvaliacao.create(ISSUER, SUBJECT)),
                () -> assertEquals(base.hashCode(), AutorAvaliacao.create(ISSUER, SUBJECT).hashCode()),
                () -> assertNotEquals(base, AutorAvaliacao.create(ISSUER + "/outro", SUBJECT)),
                () -> assertNotEquals(base, AutorAvaliacao.create(ISSUER, SUBJECT + "x")),
                () -> assertNotEquals(base, null),
                () -> assertNotEquals(base, SUBJECT));
    }

    @Test
    void preservaEncapsulamentoEImutabilidade() {
        assertTrue(Modifier.isFinal(AutorAvaliacao.class.getModifiers()));
        for (var campo : AutorAvaliacao.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertTrue(Modifier.isPrivate(campo.getModifiers()) && Modifier.isFinal(campo.getModifiers()),
                        campo.getName());
            }
        }
        for (var metodo : AutorAvaliacao.class.getDeclaredMethods()) {
            assertFalse(metodo.getName().startsWith("set"), metodo.getName());
        }
        for (Constructor<?> construtor : AutorAvaliacao.class.getDeclaredConstructors()) {
            assertTrue(Modifier.isPrivate(construtor.getModifiers()), construtor.toString());
        }
    }
}
