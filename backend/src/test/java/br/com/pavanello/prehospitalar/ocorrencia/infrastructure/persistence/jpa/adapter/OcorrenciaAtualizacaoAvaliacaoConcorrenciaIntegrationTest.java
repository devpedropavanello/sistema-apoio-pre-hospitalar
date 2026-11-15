package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaAtualizacaoAvaliacaoIntegrationTest.Linha;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.FlushModeType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaAtualizacaoAvaliacaoIntegrationTest.assertRecebidaSemAvaliacao;
import static br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaAtualizacaoAvaliacaoIntegrationTest.avaliar;
import static br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaAtualizacaoAvaliacaoIntegrationTest.comDescricao;
import static br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaAtualizacaoAvaliacaoIntegrationTest.lerLinha;
import static br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaAtualizacaoAvaliacaoIntegrationTest.lerLinhaSemFecharConexao;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OcorrenciaAtualizacaoAvaliacaoConcorrenciaIntegrationTest {

    private static final Logger LOG = LoggerFactory.getLogger(OcorrenciaAtualizacaoAvaliacaoConcorrenciaIntegrationTest.class);

    private static final long TIMEOUT_SEGUNDOS = 30;
    private static final String LOCK_TIMEOUT = "20s";
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");
    private static final Instant AVALIADA_EM_A = Instant.parse("2026-01-01T12:30:00.111111Z");
    private static final Instant AVALIADA_EM_B = Instant.parse("2026-01-01T12:31:00.222222Z");
    private static final String DESCRICAO_ORIGINAL = "Descrição sintética da disputa";
    private static final String DESCRICAO_PENDENTE_B = "Descrição pendente sintética da transação B";

    private static final String IDENTIDADE_DA_SESSAO = """
            SELECT pg_backend_pid(), pg_current_xact_id()::text, current_setting('transaction_isolation'),
                   set_config('lock_timeout', :lockTimeout, true)
            """;
    private static final String ESPERA_DA_SESSAO = """
            SELECT pg_blocking_pids(a.pid), a.state, a.wait_event_type, a.wait_event,
                   (SELECT b.state FROM pg_stat_activity b WHERE b.pid = ?)
            FROM pg_stat_activity a WHERE a.pid = ?
            """;

    @Autowired
    private OcorrenciaRepository adapter;

    @Autowired
    private SpringDataOcorrenciaRepository repository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PostgreSQLContainer container;

    private final List<UUID> idsCriados = new ArrayList<>();

    record Sessao(int pid, String transacao, String isolamento) {
    }

    record Tentativa(Sessao sessao, StatusOcorrencia statusObservado, boolean atualizou, Ocorrencia relida) {
    }

    record Espera(Set<Integer> bloqueadores, String estado, String tipoEspera, String evento, String estadoBloqueador) {
    }

    @AfterEach
    void removerRegistrosCriados() throws SQLException {
        try (Connection connection = conexaoIndependente()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM ocorrencias WHERE id = ?")) {
                for (UUID id : idsCriados) {
                    statement.setObject(1, id);
                    statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException erro) {
                connection.rollback();
                throw erro;
            }
        }
        idsCriados.clear();
    }

    @Test
    void segundaTransacaoAguardaOBloqueioENaoSobrescreveAvaliacaoConfirmadaPelaPrimeira() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        AvaliacaoOcorrencia avaliacaoA = avaliacao(recebida, "Avaliação da transação A", "https://emissor-a",
                "sujeito-a", AVALIADA_EM_A);
        AvaliacaoOcorrencia avaliacaoB = avaliacao(recebida, "Avaliação da transação B", "https://emissor-b",
                "sujeito-b", AVALIADA_EM_B);
        Linha antes = lerLinhaIndependente(recebida.id().value());

        Disputa disputa = disputar(recebida.id(), avaliacaoA, avaliacaoB, true);

        assertTrue(disputa.tentativaA().atualizou());
        assertFalse(disputa.tentativaB().atualizou());
        assertEquals(StatusOcorrencia.AVALIADA, disputa.tentativaB().relida().status());
        assertEquals(avaliacaoA, disputa.tentativaB().relida().avaliacao().orElseThrow());
        assertAvaliacaoExclusiva(recebida.id().value(), antes, avaliacaoA, avaliacaoB);
    }

    @Test
    void segundaTransacaoProssegueAposRollbackDaPrimeiraSemResiduoDaTentativaDesfeita() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        AvaliacaoOcorrencia avaliacaoA = avaliacao(recebida, "Avaliação desfeita de A", "https://emissor-a",
                "sujeito-a", AVALIADA_EM_A);
        AvaliacaoOcorrencia avaliacaoB = avaliacao(recebida, "Avaliação vencedora de B", "https://emissor-b",
                "sujeito-b", AVALIADA_EM_B);
        Linha antes = lerLinhaIndependente(recebida.id().value());

        Disputa disputa = disputar(recebida.id(), avaliacaoA, avaliacaoB, false);

        assertTrue(disputa.tentativaA().atualizou());
        assertTrue(disputa.tentativaB().atualizou());
        assertEquals(avaliacaoB, disputa.tentativaB().relida().avaliacao().orElseThrow());
        assertAvaliacaoExclusiva(recebida.id().value(), antes, avaliacaoB, avaliacaoA);
    }

    record Disputa(Tentativa tentativaA, Tentativa tentativaB) {
    }

    record TentativaObsoleta(Sessao sessao, boolean atualizou, Linha linhaNaTransacao) {
    }

    static Stream<Arguments> modosDeFlushEDesfechos() {
        return Stream.of(FlushModeType.values())
                .flatMap(modo -> Stream.of(Arguments.of(modo, true), Arguments.of(modo, false)));
    }

    @ParameterizedTest(name = "flush {0}, B confirma = {1}")
    @MethodSource("modosDeFlushEDesfechos")
    void entidadeObsoletaComDescricaoPendenteNaoRestauraNemSubstituiAvaliacaoJaConfirmada(FlushModeType modo,
            boolean confirmarB) throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        AvaliacaoOcorrencia avaliacaoA = avaliacao(recebida, "Avaliação confirmada de A", "https://emissor-a",
                "sujeito-a", AVALIADA_EM_A);
        AvaliacaoOcorrencia avaliacaoB = avaliacao(recebida, "Avaliação obsoleta de B", "https://emissor-b",
                "sujeito-b", AVALIADA_EM_B);
        Linha antes = lerLinhaIndependente(uuid);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        CompletableFuture<Sessao> sessaoA = new CompletableFuture<>();
        try {
            TentativaObsoleta tentativaB = new TransactionTemplate(transactionManager).execute(status ->
                    comModoDeFlush(modo, () -> {
                        Sessao sessao = identificarSessao(new CompletableFuture<>());
                        OcorrenciaJpaEntity obsoleta = carregarComDescricaoPendente(uuid);

                        confirmarAvaliacaoEmOutraSessao(executor, sessaoA, recebida, avaliacaoA);
                        Linha confirmadaPorA = lerLinhaSemExcecaoVerificada(uuid);
                        assertAvaliacao(confirmadaPorA, avaliacaoA, DESCRICAO_ORIGINAL);
                        assertTrue(entityManager.contains(obsoleta));
                        assertEquals(StatusOcorrencia.RECEBIDA, obsoleta.getStatus());
                        assertNull(obsoleta.getAvaliacaoObservacoes());

                        boolean atualizou = adapter.atualizarAvaliacaoSeRecebida(recebida.avaliar(avaliacaoB));
                        Linha linhaNaTransacao = linhaNaTransacaoCorrente(uuid);
                        concluir(status, confirmarB);
                        return new TentativaObsoleta(sessao, atualizou, linhaNaTransacao);
                    }));

            Sessao a = sessaoA.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            assertNotEquals(a.pid(), tentativaB.sessao().pid());
            assertNotEquals(a.transacao(), tentativaB.sessao().transacao());
            assertEquals("read committed", a.isolamento());
            assertEquals("read committed", tentativaB.sessao().isolamento());
            LOG.info("Entidade obsoleta após commit de A (flush {}, B confirma={}): A pid={} xid={}, B pid={} xid={}, "
                            + "B atualizou={}, linha vista por B={}", modo, confirmarB, a.pid(), a.transacao(),
                    tentativaB.sessao().pid(), tentativaB.sessao().transacao(), tentativaB.atualizou(),
                    tentativaB.linhaNaTransacao());

            assertFalse(tentativaB.atualizou());
            assertAvaliacao(tentativaB.linhaNaTransacao(), avaliacaoA, DESCRICAO_PENDENTE_B);
            Linha depois = lerLinhaIndependente(uuid);
            assertAvaliacao(depois, avaliacaoA, confirmarB ? DESCRICAO_PENDENTE_B : DESCRICAO_ORIGINAL);
            assertEquals(antes.telefoneContato(), depois.telefoneContato());
            assertEquals(antes.registradaEm(), depois.registradaEm());
            assertAvaliacaoReconstituida(uuid, avaliacaoA);
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS));
        }
    }

    @ParameterizedTest(name = "flush {0}, A confirma = {1}")
    @MethodSource("modosDeFlushEDesfechos")
    void entidadeObsoletaAguardaAvaliacaoNaoConfirmadaENaoSobrescreveAVencedora(FlushModeType modo,
            boolean confirmarA) throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        AvaliacaoOcorrencia avaliacaoA = avaliacao(recebida, "Avaliação em aberto de A", "https://emissor-a",
                "sujeito-a", AVALIADA_EM_A);
        AvaliacaoOcorrencia avaliacaoB = avaliacao(recebida, "Avaliação obsoleta de B", "https://emissor-b",
                "sujeito-b", AVALIADA_EM_B);
        CompletableFuture<Sessao> sessaoA = new CompletableFuture<>();
        CompletableFuture<Sessao> sessaoB = new CompletableFuture<>();
        CountDownLatch bCarregou = new CountDownLatch(1);
        CountDownLatch aAtualizou = new CountDownLatch(1);
        CountDownLatch liberarA = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> futuroA = executor.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
                identificarSessao(sessaoA);
                aguardar(bCarregou);
                boolean atualizou = adapter.atualizarAvaliacaoSeRecebida(recebida.avaliar(avaliacaoA));
                aAtualizou.countDown();
                aguardar(liberarA);
                concluir(status, confirmarA);
                return atualizou;
            }));
            Future<TentativaObsoleta> futuroB = executor.submit(() -> new TransactionTemplate(transactionManager)
                    .execute(status -> comModoDeFlush(modo, () -> {
                        Sessao sessao = identificarSessao(sessaoB);
                        OcorrenciaJpaEntity obsoleta = carregarComDescricaoPendente(uuid);
                        bCarregou.countDown();
                        aguardar(aAtualizou);
                        assertEquals(StatusOcorrencia.RECEBIDA, obsoleta.getStatus());
                        boolean atualizou = adapter.atualizarAvaliacaoSeRecebida(recebida.avaliar(avaliacaoB));
                        return new TentativaObsoleta(sessao, atualizou, linhaNaTransacaoCorrente(uuid));
                    })));

            Sessao a = sessaoA.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            Sessao b = sessaoB.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            assertNotEquals(a.pid(), b.pid());
            assertEquals("read committed", a.isolamento());
            assertEquals("read committed", b.isolamento());
            assertTrue(aAtualizou.await(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS));

            Espera espera = aguardarBloqueio(b.pid(), a.pid());
            assertEquals(Set.of(a.pid()), espera.bloqueadores());
            assertEquals("Lock", espera.tipoEspera());
            assertEquals("idle in transaction", espera.estadoBloqueador());
            assertFalse(futuroB.isDone());
            int pidLeitor = observarRecebidaSemAvaliacaoEmTerceiraSessao(uuid, a, b);

            liberarA.countDown();
            boolean aAtualizouLinha = futuroA.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            TentativaObsoleta tentativaB = futuroB.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            LOG.info("Entidade obsoleta durante avaliação aberta (flush {}, A confirma={}): A pid={} xid={}, B pid={} "
                            + "xid={}, leitor pid={}, bloqueadores de B={}, A atualizou={}, B atualizou={}", modo,
                    confirmarA, a.pid(), a.transacao(), b.pid(), b.transacao(), pidLeitor, espera.bloqueadores(),
                    aAtualizouLinha, tentativaB.atualizou());

            assertTrue(aAtualizouLinha);
            AvaliacaoOcorrencia vencedora = confirmarA ? avaliacaoA : avaliacaoB;
            assertEquals(!confirmarA, tentativaB.atualizou());
            assertAvaliacao(tentativaB.linhaNaTransacao(), vencedora, DESCRICAO_PENDENTE_B);
            assertAvaliacao(lerLinhaIndependente(uuid), vencedora, DESCRICAO_PENDENTE_B);
            assertAvaliacaoReconstituida(uuid, vencedora);
        } finally {
            liberarA.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS));
        }
    }

    private <T> T comModoDeFlush(FlushModeType modo, Supplier<T> acao) {
        FlushModeType original = entityManager.getFlushMode();
        try {
            entityManager.setFlushMode(modo);
            assertEquals(modo, entityManager.getFlushMode());
            return acao.get();
        } finally {
            entityManager.setFlushMode(original);
        }
    }

    private OcorrenciaJpaEntity carregarComDescricaoPendente(UUID uuid) {
        OcorrenciaJpaEntity carregada = repository.findById(uuid).orElseThrow();
        assertEquals(StatusOcorrencia.RECEBIDA, carregada.getStatus());
        assertSame(carregada, entityManager.merge(comDescricao(carregada, DESCRICAO_PENDENTE_B)));
        assertEquals(DESCRICAO_PENDENTE_B, carregada.getDescricao());
        return carregada;
    }

    private void confirmarAvaliacaoEmOutraSessao(ExecutorService executor, CompletableFuture<Sessao> sessao,
            Ocorrencia recebida, AvaliacaoOcorrencia avaliacao) {
        Future<Boolean> futuro = executor.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
            identificarSessao(sessao);
            return adapter.atualizarAvaliacaoSeRecebida(recebida.avaliar(avaliacao));
        }));
        try {
            assertEquals(Boolean.TRUE, futuro.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS));
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(erro);
        } catch (Exception erro) {
            throw new IllegalStateException(erro);
        }
    }

    private static void concluir(TransactionStatus status, boolean confirmar) {
        if (!confirmar) {
            status.setRollbackOnly();
        }
    }

    private Linha linhaNaTransacaoCorrente(UUID uuid) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            assertTrue(DataSourceUtils.isConnectionTransactional(connection, dataSource));
            return lerLinhaSemFecharConexao(connection, uuid);
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private Linha lerLinhaSemExcecaoVerificada(UUID uuid) {
        try {
            return lerLinhaIndependente(uuid);
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        }
    }

    private static void assertAvaliacao(Linha linha, AvaliacaoOcorrencia esperada, String descricao) {
        assertEquals("AVALIADA", linha.status());
        assertEquals(esperada.observacoes(), linha.avaliacaoObservacoes());
        assertEquals(esperada.avaliadaEm(), linha.avaliadaEm());
        assertEquals(esperada.autor().issuer(), linha.avaliadorIssuer());
        assertEquals(esperada.autor().subject(), linha.avaliadorSubject());
        assertEquals("REGULADOR", linha.avaliadorPapel());
        assertEquals(descricao, linha.descricao());
    }

    private void assertAvaliacaoReconstituida(UUID uuid, AvaliacaoOcorrencia esperada) {
        Ocorrencia reconstituida = new TransactionTemplate(transactionManager)
                .execute(status -> adapter.buscarPorId(new OcorrenciaId(uuid)).orElseThrow());
        assertEquals(StatusOcorrencia.AVALIADA, reconstituida == null ? null : reconstituida.status());
        assertEquals(esperada, reconstituida.avaliacao().orElseThrow());
    }

    private Disputa disputar(OcorrenciaId id, AvaliacaoOcorrencia avaliacaoA, AvaliacaoOcorrencia avaliacaoB,
            boolean confirmarA) throws Exception {
        CompletableFuture<Sessao> sessaoA = new CompletableFuture<>();
        CompletableFuture<Sessao> sessaoB = new CompletableFuture<>();
        CyclicBarrier ambasObservaramRecebida = new CyclicBarrier(2);
        CountDownLatch aAtualizou = new CountDownLatch(1);
        CountDownLatch liberarA = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Tentativa> futuroA = executor.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
                Sessao sessao = identificarSessao(sessaoA);
                Ocorrencia observada = observarRecebida(id, ambasObservaramRecebida);
                boolean atualizou = adapter.atualizarAvaliacaoSeRecebida(observada.avaliar(avaliacaoA));
                aAtualizou.countDown();
                aguardar(liberarA);
                if (!confirmarA) {
                    status.setRollbackOnly();
                }
                return new Tentativa(sessao, observada.status(), atualizou, null);
            }));
            Future<Tentativa> futuroB = executor.submit(() -> new TransactionTemplate(transactionManager).execute(status -> {
                Sessao sessao = identificarSessao(sessaoB);
                Ocorrencia observada = observarRecebida(id, ambasObservaramRecebida);
                aguardar(aAtualizou);
                boolean atualizou = adapter.atualizarAvaliacaoSeRecebida(observada.avaliar(avaliacaoB));
                return new Tentativa(sessao, observada.status(), atualizou, adapter.buscarPorId(id).orElseThrow());
            }));

            Sessao a = sessaoA.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            Sessao b = sessaoB.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            assertNotEquals(a.pid(), b.pid());
            assertNotEquals(a.transacao(), b.transacao());
            assertEquals("read committed", a.isolamento());
            assertEquals("read committed", b.isolamento());
            assertTrue(aAtualizou.await(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS));

            Espera espera = aguardarBloqueio(b.pid(), a.pid());
            assertEquals(Set.of(a.pid()), espera.bloqueadores());
            assertEquals("active", espera.estado());
            assertEquals("Lock", espera.tipoEspera());
            assertEquals("idle in transaction", espera.estadoBloqueador());
            assertFalse(futuroB.isDone());
            assertFalse(futuroA.isDone());

            int pidLeitor = observarRecebidaSemAvaliacaoEmTerceiraSessao(id.value(), a, b);
            LOG.info("Disputa {}: A pid={} xid={}, B pid={} xid={}, leitor pid={}, bloqueadores de B={}, espera de B={}/{}/{}",
                    confirmarA ? "commit" : "rollback", a.pid(), a.transacao(), b.pid(), b.transacao(), pidLeitor,
                    espera.bloqueadores(), espera.estado(), espera.tipoEspera(), espera.evento());

            liberarA.countDown();
            Tentativa tentativaA = futuroA.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            Tentativa tentativaB = futuroB.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            assertEquals(StatusOcorrencia.RECEBIDA, tentativaA.statusObservado());
            assertEquals(StatusOcorrencia.RECEBIDA, tentativaB.statusObservado());
            assertEquals(a, tentativaA.sessao());
            assertEquals(b, tentativaB.sessao());
            LOG.info("Disputa {}: A atualizou={}, B atualizou={}", confirmarA ? "commit" : "rollback",
                    tentativaA.atualizou(), tentativaB.atualizou());
            return new Disputa(tentativaA, tentativaB);
        } finally {
            liberarA.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS));
        }
    }

    private Sessao identificarSessao(CompletableFuture<Sessao> destino) {
        Object[] linha = (Object[]) entityManager.createNativeQuery(IDENTIDADE_DA_SESSAO)
                .setParameter("lockTimeout", LOCK_TIMEOUT)
                .getSingleResult();
        Sessao sessao = new Sessao(((Number) linha[0]).intValue(), (String) linha[1], (String) linha[2]);
        destino.complete(sessao);
        return sessao;
    }

    private Ocorrencia observarRecebida(OcorrenciaId id, CyclicBarrier barreira) {
        Ocorrencia observada = adapter.buscarPorId(id).orElseThrow();
        try {
            barreira.await(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(erro);
        } catch (BrokenBarrierException | TimeoutException erro) {
            throw new IllegalStateException(erro);
        }
        return observada;
    }

    private static void aguardar(CountDownLatch sinal) {
        try {
            if (!sinal.await(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Sinal de coordenação não recebido no prazo");
            }
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(erro);
        }
    }

    private Espera aguardarBloqueio(int pidAguardando, int pidBloqueador) throws Exception {
        long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SEGUNDOS);
        try (Connection monitor = conexaoIndependente();
             PreparedStatement statement = monitor.prepareStatement(ESPERA_DA_SESSAO)) {
            statement.setInt(1, pidBloqueador);
            statement.setInt(2, pidAguardando);
            while (true) {
                try (ResultSet resultado = statement.executeQuery()) {
                    assertTrue(resultado.next());
                    Array bloqueadores = resultado.getArray(1);
                    Set<Integer> pids = Set.copyOf(Arrays.asList((Integer[]) bloqueadores.getArray()));
                    if (pids.contains(pidBloqueador) && "Lock".equals(resultado.getString(3))) {
                        return new Espera(pids, resultado.getString(2), resultado.getString(3),
                                resultado.getString(4), resultado.getString(5));
                    }
                }
                if (System.nanoTime() > limite) {
                    throw new TimeoutException("Bloqueio da sessão concorrente não observado no prazo");
                }
                TimeUnit.MILLISECONDS.sleep(10);
            }
        }
    }

    private int observarRecebidaSemAvaliacaoEmTerceiraSessao(UUID uuid, Sessao a, Sessao b) throws SQLException {
        try (Connection leitor = conexaoIndependente()) {
            int pid;
            try (PreparedStatement statement = leitor.prepareStatement("SELECT pg_backend_pid()");
                 ResultSet resultado = statement.executeQuery()) {
                assertTrue(resultado.next());
                pid = resultado.getInt(1);
            }
            assertNotEquals(a.pid(), pid);
            assertNotEquals(b.pid(), pid);
            assertRecebidaSemAvaliacao(lerLinha(leitor, uuid));
            return pid;
        }
    }

    private void assertAvaliacaoExclusiva(UUID uuid, Linha antes, AvaliacaoOcorrencia vencedora,
            AvaliacaoOcorrencia descartada) throws SQLException {
        Linha depois = lerLinhaIndependente(uuid);
        assertEquals(antes.dadosOriginais(), depois.dadosOriginais());
        assertEquals("AVALIADA", depois.status());
        assertEquals(vencedora.observacoes(), depois.avaliacaoObservacoes());
        assertEquals(vencedora.avaliadaEm(), depois.avaliadaEm());
        assertEquals(vencedora.autor().issuer(), depois.avaliadorIssuer());
        assertEquals(vencedora.autor().subject(), depois.avaliadorSubject());
        assertEquals("REGULADOR", depois.avaliadorPapel());
        assertNotEquals(descartada.observacoes(), depois.avaliacaoObservacoes());
        assertNotEquals(descartada.avaliadaEm(), depois.avaliadaEm());
        assertNotEquals(descartada.autor().issuer(), depois.avaliadorIssuer());
        assertNotEquals(descartada.autor().subject(), depois.avaliadorSubject());
        Ocorrencia reconstituida = new TransactionTemplate(transactionManager)
                .execute(status -> adapter.buscarPorId(new OcorrenciaId(uuid)).orElseThrow());
        assertEquals(vencedora, reconstituida == null ? null : reconstituida.avaliacao().orElseThrow());
    }

    private static AvaliacaoOcorrencia avaliacao(Ocorrencia recebida, String observacoes, String issuer,
            String subject, Instant avaliadaEm) {
        return avaliar(recebida, observacoes, issuer, subject, avaliadaEm).avaliacao().orElseThrow();
    }

    private Ocorrencia criarRecebidaConfirmada() throws SQLException {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        Ocorrencia recebida = Ocorrencia.create(OcorrenciaId.generate(), DESCRICAO_ORIGINAL,
                "+5511999990000", Localizacao.create(-23.55052, -46.633308, "Rua Sintética, 100"), REGISTRADA_EM);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> adapter.save(recebida));
        idsCriados.add(recebida.id().value());
        assertRecebidaSemAvaliacao(lerLinhaIndependente(recebida.id().value()));
        return recebida;
    }

    private Linha lerLinhaIndependente(UUID uuid) throws SQLException {
        return lerLinha(conexaoIndependente(), uuid);
    }

    private Connection conexaoIndependente() throws SQLException {
        Connection connection = dataSource.getConnection();
        TestcontainersConfiguration.verificarConexao(container, connection);
        return connection;
    }
}
