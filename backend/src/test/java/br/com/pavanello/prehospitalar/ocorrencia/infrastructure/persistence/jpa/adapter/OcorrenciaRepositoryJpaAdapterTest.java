package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.OcorrenciaJpaMapper;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OcorrenciaRepositoryJpaAdapterTest {

    private static final UUID UUID_FIXO = UUID.fromString("0198a5f0-1111-7222-8333-444455556666");
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");
    private static final Instant AVALIADA_EM = Instant.parse("2026-01-01T12:30:00.654321Z");
    private static final String OBSERVACOES = "Observação sigilosa sintética 😀";
    private static final String ISSUER = " https://Emissor.Sigiloso/Realm ";
    private static final String SUBJECT = " Sujeito Sigiloso\t😀 ";

    @Mock
    private SpringDataOcorrenciaRepository repository;

    @Mock
    private EntityManager entityManager;

    private OcorrenciaRepositoryJpaAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new OcorrenciaRepositoryJpaAdapter(repository, new OcorrenciaJpaMapper(), entityManager);
    }

    @Test
    void rejeitaDependenciasNulas() {
        OcorrenciaJpaMapper mapper = new OcorrenciaJpaMapper();

        assertThrows(NullPointerException.class,
                () -> new OcorrenciaRepositoryJpaAdapter(null, mapper, entityManager));
        assertThrows(NullPointerException.class,
                () -> new OcorrenciaRepositoryJpaAdapter(repository, null, entityManager));
        assertThrows(NullPointerException.class,
                () -> new OcorrenciaRepositoryJpaAdapter(repository, mapper, null));
    }

    @Test
    void atualizacaoEnviaIdentificadorEAvaliacaoExatosEDesanexaSomenteAOcorrenciaAfetada() {
        OcorrenciaJpaEntity referencia = mock(OcorrenciaJpaEntity.class);
        when(entityManager.getReference(OcorrenciaJpaEntity.class, UUID_FIXO)).thenReturn(referencia);
        when(repository.atualizarAvaliacaoSeRecebida(UUID_FIXO, OBSERVACOES, AVALIADA_EM, ISSUER, SUBJECT))
                .thenReturn(1);

        assertTrue(adapter.atualizarAvaliacaoSeRecebida(avaliada(AVALIADA_EM)));

        InOrder ordem = inOrder(repository, entityManager);
        ordem.verify(repository).atualizarAvaliacaoSeRecebida(UUID_FIXO, OBSERVACOES, AVALIADA_EM, ISSUER, SUBJECT);
        ordem.verify(entityManager).getReference(OcorrenciaJpaEntity.class, UUID_FIXO);
        ordem.verify(entityManager).detach(referencia);
        verifyNoMoreInteractions(repository, entityManager);
    }

    @Test
    void atualizacaoRetornaFalsoQuandoNenhumaLinhaSatisfazACondicaoEDesanexaPossivelEntidadeObsoleta() {
        OcorrenciaJpaEntity referencia = mock(OcorrenciaJpaEntity.class);
        when(entityManager.getReference(OcorrenciaJpaEntity.class, UUID_FIXO)).thenReturn(referencia);
        when(repository.atualizarAvaliacaoSeRecebida(UUID_FIXO, OBSERVACOES, AVALIADA_EM, ISSUER, SUBJECT))
                .thenReturn(0);

        assertFalse(adapter.atualizarAvaliacaoSeRecebida(avaliada(AVALIADA_EM)));

        verify(entityManager).detach(referencia);
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, -1, Integer.MAX_VALUE})
    void atualizacaoTrataContagemInesperadaComoFalhaTecnicaSemExporDados(int linhas) {
        when(entityManager.getReference(OcorrenciaJpaEntity.class, UUID_FIXO))
                .thenReturn(mock(OcorrenciaJpaEntity.class));
        when(repository.atualizarAvaliacaoSeRecebida(UUID_FIXO, OBSERVACOES, AVALIADA_EM, ISSUER, SUBJECT))
                .thenReturn(linhas);

        IllegalStateException erro = assertThrows(IllegalStateException.class,
                () -> adapter.atualizarAvaliacaoSeRecebida(avaliada(AVALIADA_EM)));

        assertMensagemSemDadosSensiveis(erro);
    }

    @Test
    void atualizacaoRejeitaAgregadoSemAvaliacaoAntesDaEscrita() {
        Ocorrencia recebida = Ocorrencia.create(new OcorrenciaId(UUID_FIXO), "Descrição", "+5511999990000",
                Localizacao.create(null, null, "Rua Sintética, 100"), REGISTRADA_EM);

        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class,
                () -> adapter.atualizarAvaliacaoSeRecebida(recebida));

        assertMensagemSemDadosSensiveis(erro);
        verifyNoInteractions(repository, entityManager);
    }

    @Test
    void atualizacaoRejeitaInstanteComPrecisaoSuperiorAMicrossegundosAntesDaEscrita() {
        Instant comNanossegundos = AVALIADA_EM.plusNanos(1);

        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class,
                () -> adapter.atualizarAvaliacaoSeRecebida(avaliada(comNanossegundos)));

        assertMensagemSemDadosSensiveis(erro);
        verifyNoInteractions(repository, entityManager);
    }

    @Test
    void atualizacaoAceitaInstanteExatamenteEmMicrossegundosSemTruncar() {
        Instant limite = Instant.parse("2026-01-01T12:30:00.999999Z");
        when(entityManager.getReference(OcorrenciaJpaEntity.class, UUID_FIXO))
                .thenReturn(mock(OcorrenciaJpaEntity.class));
        when(repository.atualizarAvaliacaoSeRecebida(UUID_FIXO, OBSERVACOES, limite, ISSUER, SUBJECT))
                .thenReturn(1);

        assertTrue(adapter.atualizarAvaliacaoSeRecebida(avaliada(limite)));

        verify(repository).atualizarAvaliacaoSeRecebida(UUID_FIXO, OBSERVACOES, limite, ISSUER, SUBJECT);
    }

    @Test
    void atualizacaoPropagaFalhaTecnicaDoRepositorioSemConverterEmResultado() {
        DataAccessResourceFailureException falha = new DataAccessResourceFailureException("indisponível");
        when(repository.atualizarAvaliacaoSeRecebida(any(), any(), any(), any(), any())).thenThrow(falha);

        DataAccessResourceFailureException erro = assertThrows(DataAccessResourceFailureException.class,
                () -> adapter.atualizarAvaliacaoSeRecebida(avaliada(AVALIADA_EM)));

        assertSame(falha, erro);
        verifyNoInteractions(entityManager);
    }

    @Test
    void atualizacaoRejeitaAgregadoNulo() {
        assertThrows(NullPointerException.class, () -> adapter.atualizarAvaliacaoSeRecebida(null));
        verifyNoInteractions(repository, entityManager);
    }

    private static Ocorrencia avaliada(Instant avaliadaEm) {
        Ocorrencia ocorrencia = Ocorrencia.reconstituir(new OcorrenciaId(UUID_FIXO), "Descrição", "+5511999990000",
                Localizacao.create(null, null, "Rua Sintética, 100"), StatusOcorrencia.AVALIADA, REGISTRADA_EM,
                AvaliacaoOcorrencia.create(OBSERVACOES, AutorAvaliacao.create(ISSUER, SUBJECT), avaliadaEm));
        assertEquals(avaliadaEm, ocorrencia.avaliacao().orElseThrow().avaliadaEm());
        return ocorrencia;
    }

    private static void assertMensagemSemDadosSensiveis(RuntimeException erro) {
        String mensagem = String.valueOf(erro.getMessage());
        for (String sensivel : new String[]{"Sigilos", UUID_FIXO.toString(), "Emissor", "Sujeito"}) {
            assertFalse(mensagem.contains(sensivel), mensagem);
        }
    }
}
