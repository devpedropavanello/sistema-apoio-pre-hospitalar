package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaginaOcorrenciasResultTest {

    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");

    private static OcorrenciaResumoResult resumo(int ordem) {
        return new OcorrenciaResumoResult(
                new OcorrenciaId(new UUID(0L, ordem)),
                StatusOcorrencia.RECEBIDA,
                REGISTRADA_EM.minusSeconds(ordem));
    }

    private static List<OcorrenciaResumoResult> resumos(int quantidade) {
        return IntStream.range(0, quantidade).mapToObj(PaginaOcorrenciasResultTest::resumo).toList();
    }

    @Test
    void representaPaginaVaziaSemTotal() {
        PaginaOcorrenciasResult pagina = new PaginaOcorrenciasResult(List.of(), 0, 20, 0L);

        assertAll(
                () -> assertTrue(pagina.itens().isEmpty()),
                () -> assertEquals(0, pagina.page()),
                () -> assertEquals(20, pagina.size()),
                () -> assertEquals(0L, pagina.totalElementos()),
                () -> assertEquals(0L, pagina.totalPaginas()));
    }

    @Test
    void representaPaginaComUmItem() {
        PaginaOcorrenciasResult pagina = new PaginaOcorrenciasResult(resumos(1), 0, 20, 1L);

        assertAll(
                () -> assertEquals(1, pagina.itens().size()),
                () -> assertEquals(resumo(0), pagina.itens().get(0)),
                () -> assertEquals(1L, pagina.totalElementos()),
                () -> assertEquals(1L, pagina.totalPaginas()));
    }

    @Test
    void representaPaginaCheiaPreservandoAOrdemRecebida() {
        List<OcorrenciaResumoResult> itens = resumos(20);

        PaginaOcorrenciasResult pagina = new PaginaOcorrenciasResult(itens, 0, 20, 45L);

        assertAll(
                () -> assertEquals(20, pagina.itens().size()),
                () -> assertEquals(itens, pagina.itens()),
                () -> assertEquals(3L, pagina.totalPaginas()));
    }

    @Test
    void aceitaPaginaValidaAlemDoTotalRetornandoListaVazia() {
        PaginaOcorrenciasResult pagina = new PaginaOcorrenciasResult(List.of(), 5, 20, 10L);

        assertAll(
                () -> assertTrue(pagina.itens().isEmpty()),
                () -> assertEquals(5, pagina.page()),
                () -> assertEquals(10L, pagina.totalElementos()),
                () -> assertEquals(1L, pagina.totalPaginas()));
    }

    @Test
    void calculaTotalDePaginasArredondandoParaCima() {
        assertAll(
                () -> assertEquals(0L, new PaginaOcorrenciasResult(List.of(), 0, 20, 0L).totalPaginas()),
                () -> assertEquals(1L, new PaginaOcorrenciasResult(List.of(), 0, 20, 1L).totalPaginas()),
                () -> assertEquals(1L, new PaginaOcorrenciasResult(List.of(), 0, 20, 20L).totalPaginas()),
                () -> assertEquals(2L, new PaginaOcorrenciasResult(List.of(), 0, 20, 21L).totalPaginas()),
                () -> assertEquals(3L, new PaginaOcorrenciasResult(List.of(), 0, 20, 41L).totalPaginas()));
    }

    @Test
    void calculaTotalDePaginasSemOverflowParaTotaisMuitoGrandes() {
        PaginaOcorrenciasResult pagina = new PaginaOcorrenciasResult(List.of(), 0, 20, Long.MAX_VALUE);

        assertAll(
                () -> assertTrue(pagina.totalPaginas() > 0L),
                () -> assertEquals(Math.ceilDiv(Long.MAX_VALUE, 20), pagina.totalPaginas()));
    }

    @Test
    void copiaDefensivamenteAListaRecebida() {
        List<OcorrenciaResumoResult> original = new ArrayList<>(resumos(2));

        PaginaOcorrenciasResult pagina = new PaginaOcorrenciasResult(original, 0, 20, 2L);
        original.clear();

        assertEquals(2, pagina.itens().size());
    }

    @Test
    void naoPermiteAlterarAListaExposta() {
        PaginaOcorrenciasResult pagina = new PaginaOcorrenciasResult(resumos(1), 0, 20, 1L);

        assertThrows(UnsupportedOperationException.class, () -> pagina.itens().add(resumo(9)));
    }

    @Test
    void rejeitaListaNula() {
        assertThrows(NullPointerException.class, () -> new PaginaOcorrenciasResult(null, 0, 20, 0L));
    }

    @Test
    void rejeitaElementosNulos() {
        List<OcorrenciaResumoResult> comNulo = Arrays.asList(resumo(0), null);

        assertThrows(NullPointerException.class, () -> new PaginaOcorrenciasResult(comNulo, 0, 20, 2L));
    }

    @Test
    void rejeitaPaginaNegativa() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new PaginaOcorrenciasResult(List.of(), -1, 20, 0L));
    }

    @Test
    void rejeitaTamanhoForaDoIntervaloSuportado() {
        assertAll(
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new PaginaOcorrenciasResult(List.of(), 0, 0, 0L)),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new PaginaOcorrenciasResult(List.of(), 0, 51, 0L)),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new PaginaOcorrenciasResult(List.of(), 0, -1, 0L)));
    }

    @Test
    void rejeitaTotalDeElementosNegativo() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new PaginaOcorrenciasResult(List.of(), 0, 20, -1L));
    }

    @Test
    void rejeitaMaisItensDoQueOTamanhoDaPagina() {
        List<OcorrenciaResumoResult> itens = resumos(21);

        assertThrows(IllegalArgumentException.class, () -> new PaginaOcorrenciasResult(itens, 0, 20, 21L));
    }

    @Test
    void expoeSomenteOsMetadadosDaPaginacao() {
        Set<String> componentes = Arrays.stream(PaginaOcorrenciasResult.class.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(Collectors.toSet());

        assertEquals(Set.of("itens", "page", "size", "totalElementos"), componentes);
    }

    @Test
    void comparaPorConteudo() {
        PaginaOcorrenciasResult umaPagina = new PaginaOcorrenciasResult(resumos(2), 0, 20, 2L);
        PaginaOcorrenciasResult outraPagina = new PaginaOcorrenciasResult(resumos(2), 0, 20, 2L);

        assertAll(
                () -> assertEquals(umaPagina, outraPagina),
                () -> assertEquals(umaPagina.hashCode(), outraPagina.hashCode()));
    }
}
