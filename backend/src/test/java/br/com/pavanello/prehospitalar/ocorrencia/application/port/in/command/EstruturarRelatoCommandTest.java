package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoEntradaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EstruturarRelatoCommandTest {

    private static EstruturacaoRelatoEntradaInvalidaException rejeicaoDe(String descricao) {
        return assertThrows(
                EstruturacaoRelatoEntradaInvalidaException.class,
                () -> new EstruturarRelatoCommand(descricao));
    }

    private static void assertRejeitaCom(String codigo, String descricao) {
        EstruturacaoRelatoEntradaInvalidaException erro = rejeicaoDe(descricao);
        assertAll(
                () -> assertEquals(EstruturacaoRelatoEntradaInvalidaException.CAMPO_DESCRICAO, erro.getCampo()),
                () -> assertEquals(codigo, erro.getCodigo()));
    }

    @Test
    void usaOMesmoLimiteDeDescricaoDaOcorrencia() {
        assertEquals(Ocorrencia.TAMANHO_MAXIMO_DESCRICAO, EstruturarRelatoCommand.TAMANHO_MAXIMO_DESCRICAO);
        assertEquals(4000, EstruturarRelatoCommand.TAMANHO_MAXIMO_DESCRICAO);
    }

    @Test
    void transportaADescricaoInformada() {
        assertEquals("Homem caiu da moto.", new EstruturarRelatoCommand("Homem caiu da moto.").descricao());
    }

    @Test
    void normalizaRemovendoEspacosEQuebrasDeLinhaDasExtremidadesComoORegistroDaOcorrencia() {
        EstruturarRelatoCommand command = new EstruturarRelatoCommand("  \n Homem caiu\nda moto.\t ");

        assertEquals("Homem caiu\nda moto.", command.descricao());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "   ", "\n\t\r\n", "   "})
    void rejeitaDescricaoAusenteOuEmBranco(String descricao) {
        assertRejeitaCom(EstruturacaoRelatoEntradaInvalidaException.OBRIGATORIO, descricao);
    }

    @Test
    void aceitaDescricaoComExatamenteQuatroMilPontosDeCodigo() {
        String descricao = "a".repeat(4000);

        assertEquals(descricao, new EstruturarRelatoCommand(descricao).descricao());
    }

    @Test
    void rejeitaDescricaoComQuatroMilEUmPontosDeCodigo() {
        assertRejeitaCom(EstruturacaoRelatoEntradaInvalidaException.TAMANHO_EXCEDIDO, "a".repeat(4001));
    }

    @Test
    void contaPontosDeCodigoENaoUnidadesUtf16AoAceitarOLimite() {
        String descricao = "🚑".repeat(4000);

        assertAll(
                () -> assertEquals(8000, descricao.length()),
                () -> assertEquals(descricao, new EstruturarRelatoCommand(descricao).descricao()));
    }

    @Test
    void contaPontosDeCodigoENaoUnidadesUtf16AoRejeitarOExcesso() {
        assertRejeitaCom(EstruturacaoRelatoEntradaInvalidaException.TAMANHO_EXCEDIDO, "🚑".repeat(4001));
    }

    @Test
    void aplicaOLimiteDepoisDeRemoverEspacosDasExtremidades() {
        String descricao = "  " + "a".repeat(4000) + "  ";

        assertEquals("a".repeat(4000), new EstruturarRelatoCommand(descricao).descricao());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\0Homem caiu", "Homem\0caiu", "Homem caiu\0"})
    void rejeitaCaractereNuloEmQualquerPosicao(String descricao) {
        assertRejeitaCom(EstruturacaoRelatoEntradaInvalidaException.FORMATO_INVALIDO, descricao);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Homem \uD83D caiu", "Homem \uDE91 caiu", "Homem caiu \uD83D"})
    void rejeitaUnidadeUtf16SubstitutaIsoladaPorNaoSerTextoUnicodeValido(String descricao) {
        assertRejeitaCom(EstruturacaoRelatoEntradaInvalidaException.FORMATO_INVALIDO, descricao);
    }

    @Test
    void naoReproduzADescricaoNaMensagemDeErro() {
        EstruturacaoRelatoEntradaInvalidaException erro = rejeicaoDe("relato-sigiloso\0");

        assertFalse(erro.getMessage().contains("relato-sigiloso"));
    }
}
