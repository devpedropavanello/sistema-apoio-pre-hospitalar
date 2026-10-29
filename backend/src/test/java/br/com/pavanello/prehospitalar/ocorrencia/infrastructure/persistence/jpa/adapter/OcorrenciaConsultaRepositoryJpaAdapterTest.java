package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaResumoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.OcorrenciaJpaMapper;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.OcorrenciaResumoProjecao;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OcorrenciaConsultaRepositoryJpaAdapterTest {

    private static final UUID UUID_FIXO = UUID.fromString("0198a5f0-1111-7222-8333-444455556666");

    @Mock
    private SpringDataOcorrenciaRepository repository;

    private OcorrenciaConsultaRepositoryJpaAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new OcorrenciaConsultaRepositoryJpaAdapter(repository, new OcorrenciaJpaMapper());
    }

    @Test
    void rejeitaDependenciasNulas() {
        assertThrows(NullPointerException.class,
                () -> new OcorrenciaConsultaRepositoryJpaAdapter(null, new OcorrenciaJpaMapper()));
        assertThrows(NullPointerException.class,
                () -> new OcorrenciaConsultaRepositoryJpaAdapter(repository, null));
    }

    @Test
    void buscarPorIdConsultaPelaChaveUuidEMapeiaOResultado() {
        OcorrenciaJpaEntity entity = new OcorrenciaJpaEntity(
                UUID_FIXO, "Descrição", "+5511999990000", null, null, "Rua Sintética, 100",
                StatusOcorrencia.RECEBIDA, Instant.parse("2026-01-01T12:00:00.123456Z"));
        when(repository.findById(UUID_FIXO)).thenReturn(Optional.of(entity));

        Optional<OcorrenciaDetalheResult> resultado = adapter.buscarPorId(new OcorrenciaId(UUID_FIXO));

        assertTrue(resultado.isPresent());
        assertEquals(new OcorrenciaId(UUID_FIXO), resultado.get().id());
        verify(repository).findById(UUID_FIXO);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void buscarPorIdRetornaVazioSomenteQuandoORepositorioNaoEncontra() {
        when(repository.findById(UUID_FIXO)).thenReturn(Optional.empty());

        assertTrue(adapter.buscarPorId(new OcorrenciaId(UUID_FIXO)).isEmpty());
    }

    @Test
    void buscarPorIdPropagaFalhaTecnicaSemConverterEmVazio() {
        DataAccessResourceFailureException falha = new DataAccessResourceFailureException("falha sintética");
        when(repository.findById(UUID_FIXO)).thenThrow(falha);

        DataAccessResourceFailureException propagada = assertThrows(
                DataAccessResourceFailureException.class,
                () -> adapter.buscarPorId(new OcorrenciaId(UUID_FIXO)));

        assertSame(falha, propagada);
    }

    @Test
    void buscarPorIdRejeitaIdentificadorNulo() {
        assertThrows(NullPointerException.class, () -> adapter.buscarPorId(null));
    }

    @Test
    void listarSolicitaPaginaComOrdenacaoFixaPorRegistradaEmEIdDecrescentes() {
        when(repository.findAllBy(any(Pageable.class))).thenReturn(Page.empty());

        adapter.listar(new PaginacaoOcorrencias(3, 20));

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findAllBy(captor.capture());
        verifyNoMoreInteractions(repository);
        Pageable pageable = captor.getValue();
        assertEquals(3, pageable.getPageNumber());
        assertEquals(20, pageable.getPageSize());
        assertEquals(60L, pageable.getOffset());
        assertEquals(
                Sort.by(Sort.Order.desc("registradaEm"), Sort.Order.desc("id")),
                pageable.getSort());
    }

    @Test
    void listarMapeiaItensNaMesmaOrdemEUsaOTotalDaPagina() {
        UUID primeiro = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID segundo = UUID.fromString("00000000-0000-0000-0000-000000000001");
        Instant instante = Instant.parse("2026-01-01T12:00:00.123456Z");
        PageRequest pageable = PageRequest.of(1, 2);
        when(repository.findAllBy(any(Pageable.class))).thenReturn(new PageImpl<>(
                List.of(
                        new OcorrenciaResumoProjecao(primeiro, StatusOcorrencia.RECEBIDA, instante),
                        new OcorrenciaResumoProjecao(segundo, StatusOcorrencia.RECEBIDA, instante)),
                pageable,
                7));

        PaginaOcorrenciasResult pagina = adapter.listar(new PaginacaoOcorrencias(1, 2));

        assertEquals(
                List.of(
                        new OcorrenciaResumoResult(new OcorrenciaId(primeiro), StatusOcorrencia.RECEBIDA, instante),
                        new OcorrenciaResumoResult(new OcorrenciaId(segundo), StatusOcorrencia.RECEBIDA, instante)),
                pagina.itens());
        assertEquals(1, pagina.page());
        assertEquals(2, pagina.size());
        assertEquals(7L, pagina.totalElementos());
        assertEquals(4L, pagina.totalPaginas());
    }

    @Test
    void listarPropagaFalhaTecnicaSemConverterEmPaginaVazia() {
        DataAccessResourceFailureException falha = new DataAccessResourceFailureException("falha sintética");
        when(repository.findAllBy(any(Pageable.class))).thenThrow(falha);

        DataAccessResourceFailureException propagada = assertThrows(
                DataAccessResourceFailureException.class,
                () -> adapter.listar(new PaginacaoOcorrencias(0, 20)));

        assertSame(falha, propagada);
    }

    @Test
    void listarRejeitaPaginacaoNula() {
        assertThrows(NullPointerException.class, () -> adapter.listar(null));
    }
}
