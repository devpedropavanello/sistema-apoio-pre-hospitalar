package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalizacaoTest {

    private static final String PONTO_SUPLEMENTAR = Character.toString(0x1F600);
    private static final String NUL = Character.toString(0);

    private static void assertInvalida(String campo, String codigo, Double lat, Double lon, String endereco) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> Localizacao.create(lat, lon, endereco));
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    @Test
    void aceitaCoordenadasValidas() {
        Localizacao l = Localizacao.create(-23.55, -46.63, null);
        assertEquals(Optional.of(-23.55), l.latitude());
        assertEquals(Optional.of(-46.63), l.longitude());
        assertEquals(Optional.empty(), l.enderecoInformado());
    }

    @Test
    void aceitaZeroEmAmbasAsCoordenadas() {
        Localizacao l = Localizacao.create(0.0, 0.0, null);
        assertEquals(Optional.of(0.0), l.latitude());
        assertEquals(Optional.of(0.0), l.longitude());
    }

    @ParameterizedTest
    @ValueSource(doubles = { -90.0, 90.0 })
    void aceitaLimitesDeLatitude(double lat) {
        assertEquals(Optional.of(lat), Localizacao.create(lat, 0.0, null).latitude());
    }

    @ParameterizedTest
    @ValueSource(doubles = { -180.0, 180.0 })
    void aceitaLimitesDeLongitude(double lon) {
        assertEquals(Optional.of(lon), Localizacao.create(0.0, lon, null).longitude());
    }

    @ParameterizedTest
    @ValueSource(doubles = { -90.0001, 90.0001, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY })
    void rejeitaLatitudeInvalida(double lat) {
        assertInvalida("latitude", "FORA_DO_INTERVALO", lat, 0.0, null);
    }

    @ParameterizedTest
    @ValueSource(doubles = { -180.0001, 180.0001, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY })
    void rejeitaLongitudeInvalida(double lon) {
        assertInvalida("longitude", "FORA_DO_INTERVALO", 0.0, lon, null);
    }

    @Test
    void rejeitaLatitudeIsolada() {
        assertInvalida("localizacao", "COORDENADAS_INCOMPLETAS", 10.0, null, null);
    }

    @Test
    void rejeitaLongitudeIsolada() {
        assertInvalida("localizacao", "COORDENADAS_INCOMPLETAS", null, 10.0, null);
    }

    @Test
    void rejeitaCoordenadasParciaisMesmoComEndereco() {
        assertInvalida("localizacao", "COORDENADAS_INCOMPLETAS", 10.0, null, "Rua A, 1");
        assertInvalida("localizacao", "COORDENADAS_INCOMPLETAS", null, 10.0, "Rua A, 1");
    }

    @Test
    void rejeitaCoordenadasInvalidasMesmoComEndereco() {
        assertInvalida("latitude", "FORA_DO_INTERVALO", 91.0, 0.0, "Rua A, 1");
        assertInvalida("longitude", "FORA_DO_INTERVALO", 0.0, 181.0, "Rua A, 1");
        assertInvalida("latitude", "FORA_DO_INTERVALO", Double.NaN, 0.0, "Rua A, 1");
    }

    @Test
    void aceitaEnderecoSemCoordenadas() {
        Localizacao l = Localizacao.create(null, null, "Rua A, 1");
        assertEquals(Optional.empty(), l.latitude());
        assertEquals(Optional.empty(), l.longitude());
        assertEquals(Optional.of("Rua A, 1"), l.enderecoInformado());
    }

    @Test
    void aceitaCoordenadasCompletasEEndereco() {
        Localizacao l = Localizacao.create(1.0, 2.0, "Rua A, 1");
        assertEquals(Optional.of(1.0), l.latitude());
        assertEquals(Optional.of(2.0), l.longitude());
        assertEquals(Optional.of("Rua A, 1"), l.enderecoInformado());
    }

    @Test
    void rejeitaAusenciaDeCoordenadasEEndereco() {
        assertInvalida("localizacao", "LOCALIZACAO_INSUFICIENTE", null, null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   ", "\t\n" })
    void enderecoVazioOuEmBrancoEquivaleAAusente(String endereco) {
        assertInvalida("localizacao", "LOCALIZACAO_INSUFICIENTE", null, null, endereco);
        assertEquals(Optional.empty(), Localizacao.create(1.0, 2.0, endereco).enderecoInformado());
    }

    @Test
    void aceitaEnderecoCom500Caracteres() {
        assertEquals(500, Localizacao.create(null, null, "a".repeat(500)).enderecoInformado().orElseThrow().length());
    }

    @Test
    void rejeitaEnderecoCom501Caracteres() {
        assertInvalida("enderecoInformado", "TAMANHO_EXCEDIDO", null, null, "a".repeat(501));
        assertInvalida("enderecoInformado", "TAMANHO_EXCEDIDO", 1.0, 2.0, "a".repeat(501));
    }

    @Test
    void aceitaEnderecoCom500PontosDeCodigoSuplementares() {
        String endereco = PONTO_SUPLEMENTAR.repeat(500);
        String armazenado = Localizacao.create(null, null, endereco).enderecoInformado().orElseThrow();
        assertAll(
                () -> assertEquals(endereco, armazenado),
                () -> assertEquals(500, armazenado.codePointCount(0, armazenado.length())),
                () -> assertEquals(1000, armazenado.length()));
    }

    @Test
    void rejeitaEnderecoCom501PontosDeCodigoSuplementares() {
        String endereco = PONTO_SUPLEMENTAR.repeat(501);
        assertInvalida("enderecoInformado", "TAMANHO_EXCEDIDO", null, null, endereco);
        assertInvalida("enderecoInformado", "TAMANHO_EXCEDIDO", 1.0, 2.0, endereco);
    }

    @Test
    void limiteContaPontosDeCodigoEmTextoMisto() {
        String aceito = "a".repeat(499) + PONTO_SUPLEMENTAR;
        String excedido = "a".repeat(500) + PONTO_SUPLEMENTAR;
        assertEquals(Optional.of(aceito), Localizacao.create(null, null, aceito).enderecoInformado());
        assertInvalida("enderecoInformado", "TAMANHO_EXCEDIDO", null, null, excedido);
    }

    static Stream<String> enderecosComNul() {
        return Stream.of(
                NUL,
                NUL + "Rua A, 1",
                "Rua A," + NUL + " 1",
                "Rua A, 1" + NUL,
                " \t\n" + NUL + "\n\t ",
                "  Rua A," + NUL + " 1  ",
                PONTO_SUPLEMENTAR + NUL + PONTO_SUPLEMENTAR);
    }

    @ParameterizedTest(name = "caso {index}")
    @MethodSource("enderecosComNul")
    void rejeitaEnderecoComCaractereNulSemCoordenadas(String endereco) {
        assertInvalida("enderecoInformado", "FORMATO_INVALIDO", null, null, endereco);
    }

    @ParameterizedTest(name = "caso {index}")
    @MethodSource("enderecosComNul")
    void rejeitaEnderecoComCaractereNulMesmoComCoordenadasValidas(String endereco) {
        assertInvalida("enderecoInformado", "FORMATO_INVALIDO", -23.55, -46.63, endereco);
        assertInvalida("enderecoInformado", "FORMATO_INVALIDO", 0.0, 0.0, endereco);
    }

    @Test
    void mensagemDeEnderecoComNulNaoContemValorRejeitado() {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> Localizacao.create(null, null, "endereco-sensivel" + NUL + "restante"));
        assertAll(
                () -> assertEquals("Campo 'enderecoInformado' inválido: FORMATO_INVALIDO", e.getMessage()),
                () -> assertFalse(e.getMessage().contains("endereco-sensivel")),
                () -> assertFalse(e.getMessage().contains(NUL)));
    }

    @Test
    void enderecoAusenteOuEmBrancoContinuaValidoComCoordenadas() {
        assertAll(
                () -> assertEquals(Optional.empty(), Localizacao.create(1.0, 2.0, null).enderecoInformado()),
                () -> assertEquals(Optional.empty(), Localizacao.create(1.0, 2.0, " \t ").enderecoInformado()));
    }

    @Test
    void errosDeCoordenadasTemPrecedenciaSobreEnderecoComNul() {
        assertInvalida("localizacao", "COORDENADAS_INCOMPLETAS", 10.0, null, "Rua" + NUL);
        assertInvalida("localizacao", "COORDENADAS_INCOMPLETAS", null, 10.0, "Rua" + NUL);
        assertInvalida("latitude", "FORA_DO_INTERVALO", 91.0, 0.0, "Rua" + NUL);
        assertInvalida("longitude", "FORA_DO_INTERVALO", 0.0, 181.0, "Rua" + NUL);
    }

    @Test
    void limiteDeTamanhoDoEnderecoTemPrecedenciaSobreCaractereNul() {
        assertInvalida("enderecoInformado", "TAMANHO_EXCEDIDO", null, null, NUL + "a".repeat(500));
        assertInvalida("enderecoInformado", "TAMANHO_EXCEDIDO", 1.0, 2.0, NUL + "a".repeat(500));
    }

    @Test
    void aceitaEnderecoComSequenciaLiteralDeEscapeUnicodeSemModificar() {
        String literal = "Rua \\u0000 A";
        String armazenado = Localizacao.create(null, null, literal).enderecoInformado().orElseThrow();
        assertAll(
                () -> assertEquals(6, "\\u0000".length()),
                () -> assertEquals(literal, armazenado),
                () -> assertEquals(-1, armazenado.indexOf('\0')));
    }

    @Test
    void normalizaEnderecoPreservandoConteudoInterno() {
        assertEquals(Optional.of("Rua  A,  1"),
                Localizacao.create(null, null, "  Rua  A,  1 \n").enderecoInformado());
    }

    @Test
    void limiteDeEnderecoConsideraTextoNormalizado() {
        String endereco = "  " + "a".repeat(500) + "  ";
        assertEquals(500, Localizacao.create(null, null, endereco).enderecoInformado().orElseThrow().length());
    }

    @Test
    void limiteDeEnderecoSuplementarConsideraTextoNormalizado() {
        String endereco = "  " + PONTO_SUPLEMENTAR.repeat(500) + "  ";
        assertEquals(Optional.of(PONTO_SUPLEMENTAR.repeat(500)),
                Localizacao.create(null, null, endereco).enderecoInformado());
    }

    @Test
    void mensagemDaExcecaoNaoContemValorRejeitado() {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> Localizacao.create(null, null, "x".repeat(501)));
        assertEquals("Campo 'enderecoInformado' inválido: TAMANHO_EXCEDIDO", e.getMessage());
    }

    @Test
    void valoresIguaisSaoEquivalentes() {
        assertEquals(Localizacao.create(1.0, 2.0, " Rua "), Localizacao.create(1.0, 2.0, "Rua"));
    }

    @Test
    void valoresIguaisPossuemMesmoHashCode() {
        assertEquals(Localizacao.create(1.0, 2.0, " Rua ").hashCode(),
                Localizacao.create(1.0, 2.0, "Rua").hashCode());
        assertEquals(Localizacao.create(null, null, "Rua").hashCode(),
                Localizacao.create(null, null, "  Rua").hashCode());
    }

    @Test
    void valoresDiferentesNaoSaoEquivalentes() {
        Localizacao base = Localizacao.create(1.0, 2.0, "Rua");
        assertAll(
                () -> assertNotEquals(base, Localizacao.create(1.5, 2.0, "Rua")),
                () -> assertNotEquals(base, Localizacao.create(1.0, 2.5, "Rua")),
                () -> assertNotEquals(base, Localizacao.create(1.0, 2.0, "Rua B")),
                () -> assertNotEquals(base, Localizacao.create(1.0, 2.0, null)),
                () -> assertNotEquals(base, Localizacao.create(null, null, "Rua")),
                () -> assertNotEquals(base, null),
                () -> assertNotEquals(base, "Rua"));
    }

    @Test
    void naoAplicaToleranciaGeograficaNaComparacao() {
        assertNotEquals(Localizacao.create(1.0, 2.0, null), Localizacao.create(1.0000000001, 2.0, null));
    }

    private static Localizacao comMetadados(Double lat, Double lon, String endereco, Double precisao,
            OrigemCoordenadas origemCoordenadas, OrigemEndereco origemEndereco, Boolean confirmado,
            Boolean dispositivoNoLocal) {
        return Localizacao.create(lat, lon, endereco, precisao, origemCoordenadas, origemEndereco, confirmado,
                dispositivoNoLocal);
    }

    private static void assertMetadadosInvalidos(String campo, String codigo, Double lat, Double lon,
            String endereco, Double precisao, OrigemCoordenadas origemCoordenadas, OrigemEndereco origemEndereco,
            Boolean confirmado, Boolean dispositivoNoLocal) {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> comMetadados(lat, lon, endereco, precisao, origemCoordenadas, origemEndereco, confirmado,
                        dispositivoNoLocal));
        assertEquals(campo, e.getCampo());
        assertEquals(codigo, e.getCodigo());
    }

    @Test
    void fabricaLegadaNaoRegistraMetadados() {
        Localizacao l = Localizacao.create(-23.55, -46.63, "Rua");
        assertAll(
                () -> assertEquals(Optional.empty(), l.precisaoMetros()),
                () -> assertEquals(Optional.empty(), l.origemCoordenadas()),
                () -> assertEquals(Optional.empty(), l.origemEndereco()),
                () -> assertEquals(Optional.empty(), l.enderecoConfirmado()),
                () -> assertEquals(Optional.empty(), l.dispositivoNoLocal()));
    }

    @Test
    void fabricaLegadaEquivaleAFabricaCompletaSemMetadados() {
        assertEquals(Localizacao.create(1.0, 2.0, "Rua"),
                comMetadados(1.0, 2.0, "Rua", null, null, null, null, null));
        assertEquals(Localizacao.create(1.0, 2.0, "Rua").hashCode(),
                comMetadados(1.0, 2.0, "Rua", null, null, null, null, null).hashCode());
    }

    @Test
    void vocabulariosDeOrigemSaoFechados() {
        assertEquals(java.util.List.of("DISPOSITIVO"),
                java.util.Arrays.stream(OrigemCoordenadas.values()).map(Enum::name).toList());
        assertEquals(java.util.List.of("MANUAL", "SUGESTAO", "SUGESTAO_CORRIGIDA"),
                java.util.Arrays.stream(OrigemEndereco.values()).map(Enum::name).toList());
    }

    @Test
    void aceitaCoordenadasDoDispositivoComPrecisao() {
        Localizacao l = comMetadados(-23.55, -46.63, null, 12.5, OrigemCoordenadas.DISPOSITIVO, null, null, true);
        assertAll(
                () -> assertEquals(Optional.of(12.5), l.precisaoMetros()),
                () -> assertEquals(Optional.of(OrigemCoordenadas.DISPOSITIVO), l.origemCoordenadas()),
                () -> assertEquals(Optional.of(true), l.dispositivoNoLocal()),
                () -> assertEquals(Optional.empty(), l.enderecoConfirmado()),
                () -> assertEquals(Optional.empty(), l.origemEndereco()));
    }

    @Test
    void preservaPrecisaoZeroECoordenadasZero() {
        Localizacao l = comMetadados(0.0, 0.0, null, 0.0, OrigemCoordenadas.DISPOSITIVO, null, null, true);
        assertAll(
                () -> assertEquals(Optional.of(0.0), l.precisaoMetros()),
                () -> assertEquals(Optional.of(0.0), l.latitude()),
                () -> assertEquals(Optional.of(0.0), l.longitude()));
    }

    @Test
    void aceitaOrigemDoDispositivoSemPrecisao() {
        Localizacao l = comMetadados(1.0, 2.0, null, null, OrigemCoordenadas.DISPOSITIVO, null, null, true);
        assertEquals(Optional.empty(), l.precisaoMetros());
        assertEquals(Optional.of(OrigemCoordenadas.DISPOSITIVO), l.origemCoordenadas());
    }

    @ParameterizedTest
    @ValueSource(doubles = { -0.0001, -1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY })
    void rejeitaPrecisaoNegativaOuNaoFinita(double precisao) {
        assertMetadadosInvalidos("precisaoMetros", "FORA_DO_INTERVALO", 1.0, 2.0, null, precisao,
                OrigemCoordenadas.DISPOSITIVO, null, null, true);
    }

    @Test
    void rejeitaPrecisaoSemCoordenadas() {
        assertMetadadosInvalidos("precisaoMetros", "METADADOS_INCOMPATIVEIS", null, null, "Rua", 5.0, null, null,
                null, null);
    }

    @Test
    void rejeitaPrecisaoSemOrigemDoDispositivo() {
        assertMetadadosInvalidos("precisaoMetros", "METADADOS_INCOMPATIVEIS", 1.0, 2.0, null, 5.0, null, null,
                null, null);
    }

    @Test
    void rejeitaOrigemDasCoordenadasSemCoordenadas() {
        assertMetadadosInvalidos("origemCoordenadas", "METADADOS_INCOMPATIVEIS", null, null, "Rua", null,
                OrigemCoordenadas.DISPOSITIVO, null, null, true);
    }

    @Test
    void rejeitaOrigemDoDispositivoSemDeclaracaoDeDispositivoNoLocal() {
        assertMetadadosInvalidos("origemCoordenadas", "METADADOS_INCOMPATIVEIS", 1.0, 2.0, null, null,
                OrigemCoordenadas.DISPOSITIVO, null, null, null);
    }

    @Test
    void rejeitaDispositivoForaDoLocalComCoordenadas() {
        assertMetadadosInvalidos("dispositivoNoLocal", "METADADOS_INCOMPATIVEIS", 1.0, 2.0, "Rua", null, null,
                null, null, false);
    }

    @Test
    void rejeitaDispositivoForaDoLocalComOrigemEPrecisao() {
        assertMetadadosInvalidos("dispositivoNoLocal", "METADADOS_INCOMPATIVEIS", 1.0, 2.0, "Rua", 5.0,
                OrigemCoordenadas.DISPOSITIVO, null, null, false);
    }

    @Test
    void rejeitaDispositivoForaDoLocalSemEndereco() {
        assertInvalida("localizacao", "LOCALIZACAO_INSUFICIENTE", null, null, null);
        assertMetadadosInvalidos("localizacao", "LOCALIZACAO_INSUFICIENTE", null, null, "   ", null, null, null,
                null, false);
    }

    @Test
    void aceitaDispositivoForaDoLocalComEnderecoSemCoordenadas() {
        Localizacao l = comMetadados(null, null, "Rua", null, null, OrigemEndereco.MANUAL, null, false);
        assertEquals(Optional.of(false), l.dispositivoNoLocal());
        assertEquals(Optional.empty(), l.latitude());
    }

    @Test
    void dispositivoNoLocalVerdadeiroNaoConfirmaEndereco() {
        Localizacao l = comMetadados(null, null, "Rua", null, null, null, null, true);
        assertEquals(Optional.of(true), l.dispositivoNoLocal());
        assertEquals(Optional.empty(), l.enderecoConfirmado());
    }

    @ParameterizedTest
    @EnumSource(OrigemEndereco.class)
    void aceitaQualquerOrigemDeEnderecoComEndereco(OrigemEndereco origem) {
        assertEquals(Optional.of(origem),
                comMetadados(null, null, "Rua", null, null, origem, null, null).origemEndereco());
    }

    @Test
    void procedenciaDoEnderecoNaoImplicaConfirmacao() {
        Localizacao l = comMetadados(null, null, "Rua", null, null, OrigemEndereco.SUGESTAO, null, null);
        assertEquals(Optional.of(OrigemEndereco.SUGESTAO), l.origemEndereco());
        assertEquals(Optional.empty(), l.enderecoConfirmado());
    }

    @Test
    void procedenciaEConfirmacaoSaoIndependentes() {
        assertAll(
                () -> assertEquals(Optional.of(false), comMetadados(null, null, "Rua", null, null,
                        OrigemEndereco.SUGESTAO, false, null).enderecoConfirmado()),
                () -> assertEquals(Optional.of(true), comMetadados(null, null, "Rua", null, null,
                        OrigemEndereco.MANUAL, true, null).enderecoConfirmado()));
    }

    @Test
    void preservaConfirmacaoFalsaDistintaDeAusente() {
        Localizacao falso = comMetadados(null, null, "Rua", null, null, null, false, null);
        Localizacao ausente = Localizacao.create(null, null, "Rua");
        assertEquals(Optional.of(false), falso.enderecoConfirmado());
        assertNotEquals(falso, ausente);
    }

    @Test
    void rejeitaOrigemDoEnderecoSemEndereco() {
        assertMetadadosInvalidos("origemEndereco", "METADADOS_INCOMPATIVEIS", 1.0, 2.0, null, null, null,
                OrigemEndereco.MANUAL, null, null);
        assertMetadadosInvalidos("origemEndereco", "METADADOS_INCOMPATIVEIS", 1.0, 2.0, "   ", null, null,
                OrigemEndereco.SUGESTAO, null, null);
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void rejeitaConfirmacaoDoEnderecoSemEndereco(boolean confirmado) {
        assertMetadadosInvalidos("enderecoConfirmado", "METADADOS_INCOMPATIVEIS", 1.0, 2.0, null, null, null,
                null, confirmado, null);
    }

    @Test
    void preservaRegrasAntigasComMetadados() {
        assertMetadadosInvalidos("localizacao", "COORDENADAS_INCOMPLETAS", 1.0, null, "Rua", null, null, null,
                null, null);
        assertMetadadosInvalidos("latitude", "FORA_DO_INTERVALO", 91.0, 2.0, null, 5.0,
                OrigemCoordenadas.DISPOSITIVO, null, null, true);
        assertMetadadosInvalidos("enderecoInformado", "TAMANHO_EXCEDIDO", null, null, "a".repeat(501), null, null,
                OrigemEndereco.MANUAL, null, null);
    }

    @Test
    void igualdadeEHashCodeConsideramMetadados() {
        Localizacao base = comMetadados(1.0, 2.0, "Rua", 5.0, OrigemCoordenadas.DISPOSITIVO,
                OrigemEndereco.SUGESTAO, true, true);
        Localizacao igual = comMetadados(1.0, 2.0, " Rua ", 5.0, OrigemCoordenadas.DISPOSITIVO,
                OrigemEndereco.SUGESTAO, true, true);
        assertEquals(base, igual);
        assertEquals(base.hashCode(), igual.hashCode());
        assertAll(
                () -> assertNotEquals(base, comMetadados(1.0, 2.0, "Rua", 6.0, OrigemCoordenadas.DISPOSITIVO,
                        OrigemEndereco.SUGESTAO, true, true)),
                () -> assertNotEquals(base, comMetadados(1.0, 2.0, "Rua", null, OrigemCoordenadas.DISPOSITIVO,
                        OrigemEndereco.SUGESTAO, true, true)),
                () -> assertNotEquals(base, comMetadados(1.0, 2.0, "Rua", 5.0, OrigemCoordenadas.DISPOSITIVO,
                        OrigemEndereco.MANUAL, true, true)),
                () -> assertNotEquals(base, comMetadados(1.0, 2.0, "Rua", 5.0, OrigemCoordenadas.DISPOSITIVO,
                        OrigemEndereco.SUGESTAO, false, true)),
                () -> assertNotEquals(base, comMetadados(1.0, 2.0, "Rua", null, null,
                        OrigemEndereco.SUGESTAO, true, true)),
                () -> assertNotEquals(
                        comMetadados(null, null, "Rua", null, null, null, null, true),
                        comMetadados(null, null, "Rua", null, null, null, null, false)),
                () -> assertNotEquals(
                        comMetadados(null, null, "Rua", null, null, null, null, true),
                        comMetadados(null, null, "Rua", null, null, null, null, null)));
    }

    @Test
    void preservaEncapsulamento() {
        assertTrue(Modifier.isFinal(Localizacao.class.getModifiers()));
        for (var campo : Localizacao.class.getDeclaredFields()) {
            if (!Modifier.isStatic(campo.getModifiers())) {
                assertTrue(Modifier.isPrivate(campo.getModifiers()) && Modifier.isFinal(campo.getModifiers()),
                        campo.getName());
            }
        }
        for (Constructor<?> construtor : Localizacao.class.getDeclaredConstructors()) {
            assertTrue(Modifier.isPrivate(construtor.getModifiers()), construtor.toString());
        }
    }
}
