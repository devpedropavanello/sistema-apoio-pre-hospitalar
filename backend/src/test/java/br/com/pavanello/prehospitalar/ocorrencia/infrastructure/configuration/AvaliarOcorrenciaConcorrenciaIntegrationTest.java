package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.AvaliarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.AvaliarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AvaliarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaJaAvaliadaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AvaliarOcorrenciaConcorrenciaIntegrationTest {

    private static final Logger LOG = LoggerFactory.getLogger(AvaliarOcorrenciaConcorrenciaIntegrationTest.class);

    private static final long TIMEOUT_SEGUNDOS = 30;
    private static final String LOCK_TIMEOUT = "20s";
    private static final String THREAD_A = "avaliacao-concorrente-A";
    private static final String THREAD_B = "avaliacao-concorrente-B";
    private static final String NOME_TRANSACAO_A = "transacao-externa-da-avaliacao-A";

    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");
    private static final Instant RELOGIO_A = Instant.parse("2026-01-01T12:30:00.111111999Z");
    private static final Instant RELOGIO_B = Instant.parse("2026-01-01T12:31:00.222222999Z");
    private static final Instant AVALIADA_EM_A = Instant.parse("2026-01-01T12:30:00.111111Z");
    private static final Instant AVALIADA_EM_B = Instant.parse("2026-01-01T12:31:00.222222Z");
    private static final String DESCRICAO = "Descrição sintética da disputa de avaliação";
    private static final String TELEFONE = "+5511999990000";
    private static final AvaliacaoOcorrencia AVALIACAO_A = AvaliacaoOcorrencia.create("Avaliação sintética de A",
            AutorAvaliacao.create("https://emissor-a.teste/realms/sintetico", "sujeito-a"), AVALIADA_EM_A);
    private static final AvaliacaoOcorrencia AVALIACAO_B = AvaliacaoOcorrencia.create("Avaliação sintética de B",
            AutorAvaliacao.create("https://emissor-b.teste/realms/sintetico", "sujeito-b"), AVALIADA_EM_B);

    private static final String SESSAO_DA_TRANSACAO = """
            SELECT pg_backend_pid(), current_setting('transaction_isolation'), set_config('lock_timeout', ?, true)
            """;
    private static final String ESPERA_DA_SESSAO = """
            SELECT pg_blocking_pids(a.pid), a.state, a.wait_event_type, a.wait_event,
                   (SELECT b.state FROM pg_stat_activity b WHERE b.pid = ?)
            FROM pg_stat_activity a WHERE a.pid = ?
            """;
    private static final String SELECT_COMPLETO = """
            SELECT id, descricao, telefone_contato, latitude, longitude, endereco_informado, status, registrada_em,
                   avaliacao_observacoes, avaliada_em, avaliador_issuer, avaliador_subject, avaliador_papel
            FROM ocorrencias WHERE id = ?
            """;

    private static final RelogioCoordenado RELOGIO = new RelogioCoordenado();

    @TestBean(name = "ocorrenciaClock", methodName = "clockDeTeste", enforceOverride = true)
    private Clock ocorrenciaClock;

    @Autowired
    private AvaliarOcorrenciaUseCase useCase;

    @Autowired
    private OcorrenciaRepository ocorrenciaRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PostgreSQLContainer container;

    private final List<UUID> idsCriados = new ArrayList<>();

    static Clock clockDeTeste() {
        return RELOGIO;
    }

    record Sessao(int pid, String isolamentoNoServidor, Integer isolamentoDeclarado, Boolean transacaoNova) {
    }

    record Espera(Set<Integer> bloqueadores, String estado, String tipoEspera, String evento, String estadoBloqueador) {
    }

    record Linha(List<Object> dadosOriginais, String status, String observacoes, Instant avaliadaEm, String issuer,
            String subject, String papel) {
    }

    @BeforeEach
    void prepararBancoDescartavelERelogio() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        RELOGIO.reiniciar(dataSource, Map.of(THREAD_A, RELOGIO_A, THREAD_B, RELOGIO_B));
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    @AfterEach
    void removerRegistrosCriados() throws SQLException {
        RELOGIO.reiniciar(null, Map.of());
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
    void concorrenteAguardaEPerdeQuandoAPrimeiraAvaliacaoConfirma() throws Exception {
        OcorrenciaId id = criarRecebidaConfirmada();
        Linha antes = lerLinhaIndependente(id.value());

        Disputa disputa = disputar(id, true);

        assertEquals(AVALIADA_EM_A, disputa.resultadoA().avaliadaEm());
        assertEquals(StatusOcorrencia.AVALIADA, disputa.resultadoA().status());
        assertNull(disputa.resultadoB());
        OcorrenciaJaAvaliadaException conflito = assertInstanceOf(OcorrenciaJaAvaliadaException.class,
                disputa.falhaB());
        assertEquals(id, conflito.getOcorrenciaId());
        assertAvaliacaoExclusiva(id, antes, AVALIACAO_A, AVALIACAO_B);
    }

    @Test
    void concorrenteAguardaEVenceQuandoAPrimeiraAvaliacaoSofreRollback() throws Exception {
        OcorrenciaId id = criarRecebidaConfirmada();
        Linha antes = lerLinhaIndependente(id.value());

        Disputa disputa = disputar(id, false);

        assertEquals(AVALIADA_EM_A, disputa.resultadoA().avaliadaEm());
        assertNull(disputa.falhaB());
        assertNotNull(disputa.resultadoB());
        assertEquals(id, disputa.resultadoB().id());
        assertEquals(StatusOcorrencia.AVALIADA, disputa.resultadoB().status());
        assertEquals(AVALIADA_EM_B, disputa.resultadoB().avaliadaEm());
        assertAvaliacaoExclusiva(id, antes, AVALIACAO_B, AVALIACAO_A);
    }

    record Disputa(AvaliarOcorrenciaResult resultadoA, AvaliarOcorrenciaResult resultadoB, Throwable falhaB) {
    }

    private Disputa disputar(OcorrenciaId id, boolean confirmarA) throws Exception {
        CyclicBarrier ambasLeramRecebida = new CyclicBarrier(2);
        CountDownLatch aAtualizou = new CountDownLatch(1);
        CountDownLatch liberarA = new CountDownLatch(1);
        RELOGIO.coordenarCom(thread -> {
            aguardar(ambasLeramRecebida);
            if (THREAD_B.equals(thread)) {
                aguardar(aAtualizou);
            }
        });
        ExecutorService executorA = Executors.newSingleThreadExecutor(tarefa -> new Thread(tarefa, THREAD_A));
        ExecutorService executorB = Executors.newSingleThreadExecutor(tarefa -> new Thread(tarefa, THREAD_B));
        try {
            TransactionTemplate transacaoA = new TransactionTemplate(transactionManager);
            transacaoA.setName(NOME_TRANSACAO_A);
            transacaoA.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            Future<AvaliarOcorrenciaResult> futuroA = executorA.submit(() -> transacaoA.execute(status -> {
                AvaliarOcorrenciaResult resultado = useCase.avaliar(comando(id, AVALIACAO_A));
                aAtualizou.countDown();
                aguardar(liberarA);
                if (!confirmarA) {
                    status.setRollbackOnly();
                }
                return resultado;
            }));
            Future<AvaliarOcorrenciaResult> futuroB = executorB.submit(() -> useCase.avaliar(comando(id, AVALIACAO_B)));

            Sessao a = RELOGIO.sessao(THREAD_A).get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            Sessao b = RELOGIO.sessao(THREAD_B).get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            assertAll(
                    () -> assertNotEquals(a.pid(), b.pid()),
                    () -> assertEquals("read committed", a.isolamentoNoServidor()),
                    () -> assertEquals("read committed", b.isolamentoNoServidor()),
                    () -> assertEquals(Integer.valueOf(Connection.TRANSACTION_READ_COMMITTED), a.isolamentoDeclarado()),
                    () -> assertEquals(Integer.valueOf(Connection.TRANSACTION_READ_COMMITTED), b.isolamentoDeclarado()),
                    () -> assertEquals(Boolean.FALSE, a.transacaoNova()),
                    () -> assertEquals(Boolean.TRUE, b.transacaoNova()));
            assertTrue(aAtualizou.await(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS));

            Espera espera = aguardarBloqueio(b.pid(), a.pid());
            assertEquals(Set.of(a.pid()), espera.bloqueadores());
            assertEquals("active", espera.estado());
            assertEquals("Lock", espera.tipoEspera());
            assertEquals("idle in transaction", espera.estadoBloqueador());
            assertFalse(futuroA.isDone());
            assertFalse(futuroB.isDone());
            int pidLeitor = observarRecebidaEmTerceiraSessao(id.value(), a, b);
            LOG.info("Disputa do caso de uso ({}): A pid={}, B pid={}, leitor pid={}, bloqueadores de B={}, espera={}/{}/{}",
                    confirmarA ? "A confirma" : "A desfaz", a.pid(), b.pid(), pidLeitor, espera.bloqueadores(),
                    espera.estado(), espera.tipoEspera(), espera.evento());

            liberarA.countDown();
            AvaliarOcorrenciaResult resultadoA = futuroA.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            AvaliarOcorrenciaResult resultadoB = null;
            Throwable falhaB = null;
            try {
                resultadoB = futuroB.get(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
            } catch (ExecutionException erro) {
                falhaB = erro.getCause();
            }
            LOG.info("Disputa do caso de uso ({}): resultado de B={}, falha de B={}",
                    confirmarA ? "A confirma" : "A desfaz", resultadoB,
                    falhaB == null ? null : falhaB.getClass().getName());
            return new Disputa(resultadoA, resultadoB, falhaB);
        } finally {
            liberarA.countDown();
            RELOGIO.coordenarCom(thread -> {
            });
            executorA.shutdownNow();
            executorB.shutdownNow();
            assertTrue(executorA.awaitTermination(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS));
            assertTrue(executorB.awaitTermination(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS));
        }
    }

    private static AvaliarOcorrenciaCommand comando(OcorrenciaId id, AvaliacaoOcorrencia avaliacao) {
        return new AvaliarOcorrenciaCommand(id, avaliacao.observacoes(), avaliacao.autor());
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

    private static void aguardar(CyclicBarrier barreira) {
        try {
            barreira.await(TIMEOUT_SEGUNDOS, TimeUnit.SECONDS);
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(erro);
        } catch (BrokenBarrierException | TimeoutException erro) {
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

    private int observarRecebidaEmTerceiraSessao(UUID id, Sessao a, Sessao b) throws SQLException {
        try (Connection leitor = conexaoIndependente()) {
            int pid;
            try (PreparedStatement statement = leitor.prepareStatement("SELECT pg_backend_pid()");
                 ResultSet resultado = statement.executeQuery()) {
                assertTrue(resultado.next());
                pid = resultado.getInt(1);
            }
            assertNotEquals(a.pid(), pid);
            assertNotEquals(b.pid(), pid);
            Linha linha = lerLinha(leitor, id);
            assertEquals("RECEBIDA", linha.status());
            assertNull(linha.observacoes());
            assertNull(linha.avaliadaEm());
            assertNull(linha.issuer());
            assertNull(linha.subject());
            assertNull(linha.papel());
            return pid;
        }
    }

    private void assertAvaliacaoExclusiva(OcorrenciaId id, Linha antes, AvaliacaoOcorrencia vencedora,
            AvaliacaoOcorrencia descartada) throws SQLException {
        Linha depois = lerLinhaIndependente(id.value());
        assertAll(
                () -> assertEquals(antes.dadosOriginais(), depois.dadosOriginais()),
                () -> assertEquals("AVALIADA", depois.status()),
                () -> assertEquals(vencedora.observacoes(), depois.observacoes()),
                () -> assertEquals(vencedora.avaliadaEm(), depois.avaliadaEm()),
                () -> assertEquals(vencedora.autor().issuer(), depois.issuer()),
                () -> assertEquals(vencedora.autor().subject(), depois.subject()),
                () -> assertEquals("REGULADOR", depois.papel()),
                () -> assertNotEquals(descartada.observacoes(), depois.observacoes()),
                () -> assertNotEquals(descartada.avaliadaEm(), depois.avaliadaEm()),
                () -> assertNotEquals(descartada.autor().issuer(), depois.issuer()),
                () -> assertNotEquals(descartada.autor().subject(), depois.subject()));
        Ocorrencia reconstituida = new TransactionTemplate(transactionManager)
                .execute(status -> ocorrenciaRepository.buscarPorId(id).orElseThrow());
        assertNotNull(reconstituida);
        assertEquals(vencedora, reconstituida.avaliacao().orElseThrow());
    }

    private OcorrenciaId criarRecebidaConfirmada() throws SQLException {
        Ocorrencia recebida = Ocorrencia.create(OcorrenciaId.generate(), DESCRICAO, TELEFONE,
                Localizacao.create(-23.55052, -46.633308, "Rua Sintética, 100"), REGISTRADA_EM);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> ocorrenciaRepository.save(recebida));
        idsCriados.add(recebida.id().value());
        assertEquals("RECEBIDA", lerLinhaIndependente(recebida.id().value()).status());
        return recebida.id();
    }

    private Linha lerLinhaIndependente(UUID id) throws SQLException {
        try (Connection connection = conexaoIndependente()) {
            return lerLinha(connection, id);
        }
    }

    private static Linha lerLinha(Connection connection, UUID id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT_COMPLETO)) {
            statement.setObject(1, id);
            try (ResultSet resultado = statement.executeQuery()) {
                assertTrue(resultado.next());
                OffsetDateTime avaliadaEm = resultado.getObject("avaliada_em", OffsetDateTime.class);
                Linha linha = new Linha(
                        List.of(resultado.getObject("id", UUID.class), resultado.getString("descricao"),
                                resultado.getString("telefone_contato"), resultado.getBigDecimal("latitude"),
                                resultado.getBigDecimal("longitude"), resultado.getString("endereco_informado"),
                                resultado.getObject("registrada_em", OffsetDateTime.class).toInstant()),
                        resultado.getString("status"),
                        resultado.getString("avaliacao_observacoes"),
                        avaliadaEm == null ? null : avaliadaEm.toInstant(),
                        resultado.getString("avaliador_issuer"),
                        resultado.getString("avaliador_subject"),
                        resultado.getString("avaliador_papel"));
                assertFalse(resultado.next());
                return linha;
            }
        }
    }

    private Connection conexaoIndependente() throws SQLException {
        Connection connection = DriverManager.getConnection(
                container.getJdbcUrl(), container.getUsername(), container.getPassword());
        try {
            TestcontainersConfiguration.verificarConexao(container, connection);
        } catch (RuntimeException erro) {
            connection.close();
            throw erro;
        }
        return connection;
    }

    static final class RelogioCoordenado extends Clock {

        private final Map<String, CompletableFuture<Sessao>> sessoes = new ConcurrentHashMap<>();
        private volatile Map<String, Instant> instantesPorThread = Map.of();
        private volatile DataSource dataSource;
        private volatile Consumer<String> coordenacao = thread -> {
        };

        void reiniciar(DataSource dataSource, Map<String, Instant> instantesPorThread) {
            this.dataSource = dataSource;
            this.instantesPorThread = Map.copyOf(instantesPorThread);
            this.coordenacao = thread -> {
            };
            sessoes.clear();
        }

        void coordenarCom(Consumer<String> coordenacao) {
            this.coordenacao = coordenacao;
        }

        CompletableFuture<Sessao> sessao(String thread) {
            return sessoes.computeIfAbsent(thread, nome -> new CompletableFuture<>());
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException("Relógio coordenado não altera o fuso");
        }

        @Override
        public Instant instant() {
            String thread = Thread.currentThread().getName();
            Instant instante = instantesPorThread.get(thread);
            if (instante == null) {
                throw new IllegalStateException("Thread sem instante configurado: " + thread);
            }
            sessao(thread).complete(identificarSessao());
            coordenacao.accept(thread);
            return instante;
        }

        private Sessao identificarSessao() {
            Boolean nova;
            try {
                nova = TransactionAspectSupport.currentTransactionStatus().isNewTransaction();
            } catch (RuntimeException semTransacaoGerenciada) {
                nova = null;
            }
            DataSource fonte = dataSource;
            Connection connection = DataSourceUtils.getConnection(fonte);
            try {
                if (!DataSourceUtils.isConnectionTransactional(connection, fonte)) {
                    throw new IllegalStateException("Relógio consultado fora da conexão transacional do caso de uso");
                }
                try (PreparedStatement statement = connection.prepareStatement(SESSAO_DA_TRANSACAO)) {
                    statement.setString(1, LOCK_TIMEOUT);
                    try (ResultSet resultado = statement.executeQuery()) {
                        if (!resultado.next()) {
                            throw new IllegalStateException("Sessão PostgreSQL não identificada");
                        }
                        return new Sessao(resultado.getInt(1), resultado.getString(2),
                                TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(), nova);
                    }
                }
            } catch (SQLException erro) {
                throw new IllegalStateException(erro);
            } finally {
                DataSourceUtils.releaseConnection(connection, fonte);
            }
        }
    }
}
