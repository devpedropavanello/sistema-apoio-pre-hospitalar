package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query;

import org.junit.jupiter.api.Test;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ParametrosConsultaInvalidosException;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaginacaoOcorrenciasTest {

    private static ParametrosConsultaInvalidosException rejeicaoDe(int page, int size) {
        return assertThrows(
                ParametrosConsultaInvalidosException.class,
                () -> new PaginacaoOcorrencias(page, size));
    }

    @Test
    void aceitaAPrimeiraPagina() {
        PaginacaoOcorrencias paginacao = new PaginacaoOcorrencias(0, 20);

        assertAll(
                () -> assertEquals(0, paginacao.page()),
                () -> assertEquals(20, paginacao.size()),
                () -> assertEquals(0L, paginacao.offset()));
    }

    @Test
    void aceitaPaginaPositiva() {
        PaginacaoOcorrencias paginacao = new PaginacaoOcorrencias(3, 20);

        assertAll(
                () -> assertEquals(3, paginacao.page()),
                () -> assertEquals(20, paginacao.size()));
    }

    @Test
    void rejeitaPaginaNegativaSemAjustarSilenciosamente() {
        ParametrosConsultaInvalidosException e = rejeicaoDe(-1, 20);

        assertAll(
                () -> assertEquals("page", e.getParametro()),
                () -> assertEquals("PAGE_NEGATIVA", e.getCodigo()));
    }

    @Test
    void aceitaOMenorTamanhoDePagina() {
        assertEquals(1, new PaginacaoOcorrencias(0, 1).size());
    }

    @Test
    void aceitaOTamanhoPadraoDaApi() {
        assertEquals(20, new PaginacaoOcorrencias(0, 20).size());
    }

    @Test
    void aceitaOMaiorTamanhoDePagina() {
        assertEquals(50, new PaginacaoOcorrencias(0, 50).size());
    }

    @Test
    void rejeitaTamanhoZeroSemAjustarSilenciosamente() {
        ParametrosConsultaInvalidosException e = rejeicaoDe(0, 0);

        assertAll(
                () -> assertEquals("size", e.getParametro()),
                () -> assertEquals("SIZE_FORA_DO_INTERVALO", e.getCodigo()));
    }

    @Test
    void rejeitaTamanhoAcimaDoLimiteSemTruncarSilenciosamente() {
        ParametrosConsultaInvalidosException e = rejeicaoDe(0, 51);

        assertAll(
                () -> assertEquals("size", e.getParametro()),
                () -> assertEquals("SIZE_FORA_DO_INTERVALO", e.getCodigo()));
    }

    @Test
    void rejeitaTamanhoNegativo() {
        ParametrosConsultaInvalidosException e = rejeicaoDe(0, -1);

        assertAll(
                () -> assertEquals("size", e.getParametro()),
                () -> assertEquals("SIZE_FORA_DO_INTERVALO", e.getCodigo()));
    }

    @Test
    void naoPermiteListagemIlimitadaPeloTamanhoMaximoDeUmInteiro() {
        ParametrosConsultaInvalidosException e = rejeicaoDe(0, Integer.MAX_VALUE);

        assertEquals("SIZE_FORA_DO_INTERVALO", e.getCodigo());
    }

    @Test
    void calculaOOffsetMultiplicandoPaginaPorTamanho() {
        assertEquals(60L, new PaginacaoOcorrencias(3, 20).offset());
    }

    @Test
    void aceitaOMaiorOffsetSuportadoPelaIntegracaoFutura() {
        PaginacaoOcorrencias paginacao = new PaginacaoOcorrencias(42_949_672, 50);

        assertAll(
                () -> assertEquals(2_147_483_600L, paginacao.offset()),
                () -> assertTrue(paginacao.offset() <= Integer.MAX_VALUE));
    }

    @Test
    void rejeitaOffsetAcimaDoLimiteSuportadoPelaIntegracaoFutura() {
        ParametrosConsultaInvalidosException e = rejeicaoDe(42_949_673, 50);

        assertAll(
                () -> assertEquals("page", e.getParametro()),
                () -> assertEquals("OFFSET_NAO_SUPORTADO", e.getCodigo()));
    }

    @Test
    void naoTransformaOffsetEstouradoEmValorNegativoPorOverflow() {
        int pageQueEstouraEmAritmeticaDeInteiros = Integer.MAX_VALUE;

        ParametrosConsultaInvalidosException e = rejeicaoDe(pageQueEstouraEmAritmeticaDeInteiros, 50);

        assertAll(
                () -> assertEquals("page", e.getParametro()),
                () -> assertEquals("OFFSET_NAO_SUPORTADO", e.getCodigo()),
                () -> assertTrue((long) pageQueEstouraEmAritmeticaDeInteiros * 50 > Integer.MAX_VALUE),
                () -> assertTrue(pageQueEstouraEmAritmeticaDeInteiros * 50 < 0));
    }

    @Test
    void calculaOffsetEmLongMesmoNoLimiteDoTipoInteiro() {
        PaginacaoOcorrencias paginacao = new PaginacaoOcorrencias(Integer.MAX_VALUE, 1);

        assertEquals(2_147_483_647L, paginacao.offset());
    }

    @Test
    void mensagemDaRejeicaoIdentificaOParametroEOCodigo() {
        ParametrosConsultaInvalidosException e = rejeicaoDe(-1, 20);

        assertAll(
                () -> assertTrue(e.getMessage().contains("page")),
                () -> assertTrue(e.getMessage().contains("PAGE_NEGATIVA")));
    }
}
