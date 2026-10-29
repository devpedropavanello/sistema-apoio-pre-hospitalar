package br.com.pavanello.prehospitalar.ocorrencia.application.service;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ListarOcorrenciasUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaResumoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaConsultaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ListarOcorrenciasServiceTest {

    private static final PaginacaoOcorrencias PAGINACAO = new PaginacaoOcorrencias(0, 20);
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");

    @Mock
    private OcorrenciaConsultaRepository consultaRepository;

    private ListarOcorrenciasService service;

    @BeforeEach
    void setUp() {
        service = new ListarOcorrenciasService(consultaRepository);
    }

    private static OcorrenciaResumoResult resumo(int ordem) {
        return new OcorrenciaResumoResult(
                new OcorrenciaId(new UUID(0L, ordem)),
                StatusOcorrencia.RECEBIDA,
                REGISTRADA_EM.minusSeconds(ordem));
    }

    private static List<OcorrenciaResumoResult> resumos(int quantidade) {
        return IntStream.range(0, quantidade).mapToObj(ListarOcorrenciasServiceTest::resumo).toList();
    }

    @Test
    void retornaAPaginaVaziaFornecidaPelaPorta() {
        PaginaOcorrenciasResult persistida = new PaginaOcorrenciasResult(List.of(), 0, 20, 0L);
        when(consultaRepository.listar(PAGINACAO)).thenReturn(persistida);

        PaginaOcorrenciasResult result = service.listar(PAGINACAO);

        assertAll(
                () -> assertSame(persistida, result),
                () -> assertTrue(result.itens().isEmpty()),
                () -> assertEquals(0L, result.totalElementos()));
    }

    @Test
    void retornaAsOcorrenciasFornecidasPelaPortaSemAlterarOConteudo() {
        List<OcorrenciaResumoResult> itens = resumos(3);
        PaginaOcorrenciasResult persistida = new PaginaOcorrenciasResult(itens, 0, 20, 3L);
        when(consultaRepository.listar(PAGINACAO)).thenReturn(persistida);

        PaginaOcorrenciasResult result = service.listar(PAGINACAO);

        assertAll(
                () -> assertSame(persistida, result),
                () -> assertEquals(itens, result.itens()),
                () -> assertEquals(3L, result.totalElementos()));
    }

    @Test
    void preservaAOrdemRecebidaDaPortaSemReordenarEmMemoria() {
        List<OcorrenciaResumoResult> itensEmOrdemDecrescenteDeRegistro = resumos(5);
        when(consultaRepository.listar(PAGINACAO))
                .thenReturn(new PaginaOcorrenciasResult(itensEmOrdemDecrescenteDeRegistro, 0, 20, 5L));

        List<OcorrenciaResumoResult> result = service.listar(PAGINACAO).itens();

        assertEquals(itensEmOrdemDecrescenteDeRegistro, result);
    }

    @Test
    void delegaExatamenteAPaginacaoRecebida() {
        PaginacaoOcorrencias paginacao = new PaginacaoOcorrencias(2, 50);
        when(consultaRepository.listar(paginacao)).thenReturn(new PaginaOcorrenciasResult(List.of(), 2, 50, 10L));
        ArgumentCaptor<PaginacaoOcorrencias> capturada = ArgumentCaptor.forClass(PaginacaoOcorrencias.class);

        service.listar(paginacao);

        verify(consultaRepository).listar(capturada.capture());
        assertAll(
                () -> assertSame(paginacao, capturada.getValue()),
                () -> assertEquals(2, capturada.getValue().page()),
                () -> assertEquals(50, capturada.getValue().size()),
                () -> assertEquals(100L, capturada.getValue().offset()));
        verifyNoMoreInteractions(consultaRepository);
    }

    @Test
    void preservaOsMetadadosDePaginacaoFornecidosPelaPorta() {
        when(consultaRepository.listar(PAGINACAO)).thenReturn(new PaginaOcorrenciasResult(resumos(20), 0, 20, 45L));

        PaginaOcorrenciasResult result = service.listar(PAGINACAO);

        assertAll(
                () -> assertEquals(0, result.page()),
                () -> assertEquals(20, result.size()),
                () -> assertEquals(45L, result.totalElementos()),
                () -> assertEquals(3L, result.totalPaginas()));
    }

    @Test
    void naoRejeitaPaginaValidaAlemDoTotal() {
        PaginacaoOcorrencias paginacao = new PaginacaoOcorrencias(10, 20);
        when(consultaRepository.listar(paginacao)).thenReturn(new PaginaOcorrenciasResult(List.of(), 10, 20, 5L));

        PaginaOcorrenciasResult result = service.listar(paginacao);

        assertAll(
                () -> assertTrue(result.itens().isEmpty()),
                () -> assertEquals(10, result.page()),
                () -> assertEquals(5L, result.totalElementos()));
    }

    @Test
    void rejeitaPaginacaoNulaSemConsultarAPorta() {
        NullPointerException e = assertThrows(NullPointerException.class, () -> service.listar(null));

        assertEquals("Paginação da consulta de ocorrências não pode ser nula", e.getMessage());
        verifyNoInteractions(consultaRepository);
    }

    @Test
    void propagaFalhaTecnicaDaPortaSemConverterEmPaginaVazia() {
        IllegalStateException falha = new IllegalStateException("falha técnica simulada");
        when(consultaRepository.listar(PAGINACAO)).thenThrow(falha);

        RuntimeException propagada = assertThrows(RuntimeException.class, () -> service.listar(PAGINACAO));

        assertSame(falha, propagada);
    }

    @Test
    void listagemEhExecutadaEmTransacaoSomenteLeitura() throws NoSuchMethodException {
        Transactional transacional = ListarOcorrenciasService.class
                .getMethod("listar", PaginacaoOcorrencias.class)
                .getAnnotation(Transactional.class);

        assertNotNull(transacional);
        assertTrue(transacional.readOnly());
    }

    @Test
    void rejeitaPortaDeConsultaNula() {
        NullPointerException e = assertThrows(NullPointerException.class, () -> new ListarOcorrenciasService(null));

        assertEquals("Repositório de consulta de ocorrências não pode ser nulo", e.getMessage());
    }

    @Test
    void naoDependeDePortaDeEscritaNemDeIaNemDePreAvaliacao() {
        Class<?>[] parametrosDoConstrutor = ListarOcorrenciasService.class.getConstructors()[0].getParameterTypes();
        Set<Class<?>> tiposDosCampos = Arrays.stream(ListarOcorrenciasService.class.getDeclaredFields())
                .map(Field::getType)
                .collect(Collectors.toSet());

        assertAll(
                () -> assertEquals(1, ListarOcorrenciasService.class.getConstructors().length),
                () -> assertArrayEquals(new Class<?>[] {OcorrenciaConsultaRepository.class}, parametrosDoConstrutor),
                () -> assertEquals(Set.of(OcorrenciaConsultaRepository.class), tiposDosCampos),
                () -> assertFalse(OcorrenciaRepository.class.isAssignableFrom(OcorrenciaConsultaRepository.class)),
                () -> assertInstanceOf(ListarOcorrenciasUseCase.class, service));
    }

    @Test
    void naoEscreveOcorrenciasAoListar() {
        when(consultaRepository.listar(PAGINACAO)).thenReturn(new PaginaOcorrenciasResult(resumos(2), 0, 20, 2L));

        service.listar(PAGINACAO);

        verify(consultaRepository).listar(PAGINACAO);
        verifyNoMoreInteractions(consultaRepository);
    }

    @Test
    void casoDeUsoExpoeSomenteAListagemPaginada() {
        Set<String> operacoes = Arrays.stream(ListarOcorrenciasUseCase.class.getDeclaredMethods())
                .map(metodo -> metodo.getName())
                .collect(Collectors.toSet());

        assertEquals(Set.of("listar"), operacoes);
    }
}
