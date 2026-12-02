package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.time.Instant;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.HashComando;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemCoordenadas;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemEndereco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CanonicalizadorRegistroOcorrenciaTest {

    private static final Instant INSTANTE = Instant.parse("2026-01-01T12:00:00Z");
    private static final String DESCRICAO = "Queda de moto";
    private static final String TELEFONE = "+5511999999999";

    private static Ocorrencia ocorrencia(String descricao, String telefone, Localizacao localizacao) {
        return Ocorrencia.create(OcorrenciaId.generate(), descricao, telefone, localizacao, INSTANTE);
    }

    private static Localizacao completa() {
        return Localizacao.create(-23.55, -46.63, "Rua Sintética, 100", 12.5,
                OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.SUGESTAO, true, true);
    }

    private static HashComando hash(String descricao, String telefone, Localizacao localizacao) {
        return CanonicalizadorRegistroOcorrencia.hashDe(ocorrencia(descricao, telefone, localizacao));
    }

    @Test
    void produzSha256EmHexadecimalMinusculoNaVersao1() {
        HashComando hash = hash(DESCRICAO, TELEFONE, completa());

        assertEquals(1, hash.versao());
        assertEquals(64, hash.valor().length());
        assertTrue(hash.valor().matches("[0-9a-f]{64}"));
    }

    @Test
    void ehDeterministicoEIndependenteDeIdentidadeEInstante() {
        Ocorrencia primeira = Ocorrencia.create(
                OcorrenciaId.generate(), DESCRICAO, TELEFONE, completa(), INSTANTE);
        Ocorrencia segunda = Ocorrencia.create(
                OcorrenciaId.generate(), DESCRICAO, TELEFONE, completa(), INSTANTE.plusSeconds(3600));

        assertEquals(CanonicalizadorRegistroOcorrencia.hashDe(primeira),
                CanonicalizadorRegistroOcorrencia.hashDe(segunda));
    }

    @Test
    void aplicaAMesmaNormalizacaoDoDominio() {
        HashComando comBordas = hash("  Queda de moto \n", " +5511999999999 ",
                Localizacao.create(1.0, 2.0, "  Rua  "));
        HashComando limpo = hash(DESCRICAO, TELEFONE, Localizacao.create(1.0, 2.0, "Rua"));

        assertEquals(limpo, comBordas);
    }

    @Test
    void enderecoEmBrancoEquivaleAEnderecoAusente() {
        assertEquals(
                hash(DESCRICAO, TELEFONE, Localizacao.create(1.0, 2.0, null)),
                hash(DESCRICAO, TELEFONE, Localizacao.create(1.0, 2.0, "   ")));
    }

    @Test
    void zeroNegativoEquivaleAZero() {
        assertEquals(
                hash(DESCRICAO, TELEFONE, Localizacao.create(0.0, 0.0, null)),
                hash(DESCRICAO, TELEFONE, Localizacao.create(-0.0, -0.0, null)));
    }

    @Test
    void preservaDiferencasInternasDeEspacamento() {
        assertNotEquals(
                hash("Queda de moto", TELEFONE, completa()),
                hash("Queda  de moto", TELEFONE, completa()));
    }

    @Test
    void diferenciaCaixaDoTexto() {
        assertNotEquals(
                hash("Queda de moto", TELEFONE, completa()),
                hash("queda de moto", TELEFONE, completa()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("variacoesDeCadaCampo")
    void campoRelevanteAlteradoProduzHashDiferente(String campo, Ocorrencia variada) {
        HashComando base = CanonicalizadorRegistroOcorrencia.hashDe(
                ocorrencia(DESCRICAO, TELEFONE, completa()));

        assertNotEquals(base, CanonicalizadorRegistroOcorrencia.hashDe(variada));
    }

    static Stream<Arguments> variacoesDeCadaCampo() {
        return Stream.of(
                Arguments.of("descricao", ocorrencia("Queda de bicicleta", TELEFONE, completa())),
                Arguments.of("telefoneContato", ocorrencia(DESCRICAO, "+5511999999998", completa())),
                Arguments.of("latitude", ocorrencia(DESCRICAO, TELEFONE, Localizacao.create(-23.56, -46.63,
                        "Rua Sintética, 100", 12.5, OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.SUGESTAO,
                        true, true))),
                Arguments.of("longitude", ocorrencia(DESCRICAO, TELEFONE, Localizacao.create(-23.55, -46.64,
                        "Rua Sintética, 100", 12.5, OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.SUGESTAO,
                        true, true))),
                Arguments.of("enderecoInformado", ocorrencia(DESCRICAO, TELEFONE, Localizacao.create(-23.55, -46.63,
                        "Rua Sintética, 101", 12.5, OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.SUGESTAO,
                        true, true))),
                Arguments.of("precisaoMetros", ocorrencia(DESCRICAO, TELEFONE, Localizacao.create(-23.55, -46.63,
                        "Rua Sintética, 100", 12.6, OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.SUGESTAO,
                        true, true))),
                Arguments.of("origemEndereco", ocorrencia(DESCRICAO, TELEFONE, Localizacao.create(-23.55, -46.63,
                        "Rua Sintética, 100", 12.5, OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.MANUAL,
                        true, true))),
                Arguments.of("enderecoConfirmado", ocorrencia(DESCRICAO, TELEFONE, Localizacao.create(-23.55, -46.63,
                        "Rua Sintética, 100", 12.5, OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.SUGESTAO,
                        false, true))),
                Arguments.of("enderecoConfirmado ausente", ocorrencia(DESCRICAO, TELEFONE, Localizacao.create(
                        -23.55, -46.63, "Rua Sintética, 100", 12.5, OrigemCoordenadas.DISPOSITIVO,
                        OrigemEndereco.SUGESTAO, null, true))),
                Arguments.of("dispositivoNoLocal ausente", ocorrencia(DESCRICAO, TELEFONE, Localizacao.create(
                        -23.55, -46.63, "Rua Sintética, 100", null, null, OrigemEndereco.SUGESTAO, true, null))),
                Arguments.of("origemCoordenadas e precisaoMetros ausentes", ocorrencia(DESCRICAO, TELEFONE,
                        Localizacao.create(-23.55, -46.63, "Rua Sintética, 100", null, null,
                                OrigemEndereco.SUGESTAO, true, true))),
                Arguments.of("metadados ausentes", ocorrencia(DESCRICAO, TELEFONE, Localizacao.create(
                        -23.55, -46.63, "Rua Sintética, 100")))
        );
    }

    @Test
    void naoConfundeFronteirasEntreCamposAdjacentes() {
        assertNotEquals(
                hash("ab", TELEFONE, Localizacao.create(null, null, "c")),
                hash("a", TELEFONE, Localizacao.create(null, null, "bc")));
    }

    @Test
    void diferenciaCoordenadasDeEnderecoComOMesmoTexto() {
        assertNotEquals(
                hash(DESCRICAO, TELEFONE, Localizacao.create(1.0, 2.0, null)),
                hash(DESCRICAO, TELEFONE, Localizacao.create(null, null, "1.0,2.0")));
    }

    @Test
    void diferenciaEnderecoAusenteDeEnderecoComTextoReservado() {
        assertNotEquals(
                hash(DESCRICAO, TELEFONE, Localizacao.create(1.0, 2.0, null)),
                hash(DESCRICAO, TELEFONE, Localizacao.create(1.0, 2.0, "null")));
    }

    @Test
    void diferenciaCaracteresSuplementaresDeSuasSubstituicoes() {
        String suplementar = Character.toString(0x1F600);

        assertNotEquals(
                hash(DESCRICAO + suplementar, TELEFONE, completa()),
                hash(DESCRICAO + "?", TELEFONE, completa()));
    }

    @Test
    void mantemOHashDeUmaEntradaConhecida() {
        HashComando hash = hash(DESCRICAO, TELEFONE, Localizacao.create(-23.55, -46.63, "Rua Sintética, 100"));

        assertEquals("9086725a36d6b86682859a9bd086a295e0e766a9864c9b41e1c51c212b72777c", hash.valor());
    }

    @Test
    void mantemOHashDeUmaEntradaComParesUtf16ValidosEAcentos() {
        HashComando hash = hash("Socorro \uD83D\uDE00 ação", TELEFONE,
                Localizacao.create(-23.55, -46.63, "Rua \uD83D\uDE00 Sintética, 100"));

        assertEquals("818269a80e9df03b1bf408357a5a50d686afe68f3a9dc9b6c387c33165b70d0b", hash.valor());
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"\uD800", "\uDC00", "\uDC00\uD800", "x\uD83D", "\uD83Dx", "\uD83D\uD83D\uDE00"})
    void rejeitaUtf16MalformadoNaDescricao(String malformado) {
        Ocorrencia ocorrencia = ocorrencia("Relato " + malformado, TELEFONE, completa());

        OcorrenciaInvalidaException erro = assertThrows(OcorrenciaInvalidaException.class,
                () -> CanonicalizadorRegistroOcorrencia.hashDe(ocorrencia));

        assertEquals(Ocorrencia.CAMPO_DESCRICAO, erro.getCampo());
        assertEquals(Ocorrencia.FORMATO_INVALIDO, erro.getCodigo());
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"\uD800", "\uDC00", "\uDC00\uD800", "x\uD83D", "\uD83Dx"})
    void rejeitaUtf16MalformadoNoEndereco(String malformado) {
        Ocorrencia ocorrencia = ocorrencia(DESCRICAO, TELEFONE, Localizacao.create(null, null, "Rua " + malformado));

        OcorrenciaInvalidaException erro = assertThrows(OcorrenciaInvalidaException.class,
                () -> CanonicalizadorRegistroOcorrencia.hashDe(ocorrencia));

        assertEquals(Localizacao.CAMPO_ENDERECO, erro.getCampo());
        assertEquals(Localizacao.FORMATO_INVALIDO, erro.getCodigo());
    }
}
