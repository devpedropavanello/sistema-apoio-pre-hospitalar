package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ConflitoIdempotenciaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.AvaliarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.AvaliarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.ChaveIdempotencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.LocalizacaoInput;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.HashComando;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.RegistroIdempotenteRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RegistrarOcorrenciaLockTimeoutIntegrationTest {

    private static final String TELEFONE = "+5511999990004";
    private static final String ENDERECO = "Rua Sintética, 500";
    private static final String SQLSTATE_LOCK_NAO_DISPONIVEL = "55P03";
    private static final String LIMITE_PADRAO = "3s";
    private static final String SEM_LIMITE = "0";
    private static final Duration LIMITE_DE_ESPERA = Duration.ofSeconds(20);
    private static final Duration TETO_DA_INTERRUPCAO = Duration.ofSeconds(8);
    private static final Duration PISO_DA_INTERRUPCAO = Duration.ofMillis(2_500);

    @Autowired
    private RegistrarOcorrenciaUseCase useCase;

    @Autowired
    private AvaliarOcorrenciaUseCase avaliarOcorrenciaUseCase;

    @Autowired
    private RegistroIdempotenteRepository registroIdempotenteRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager entityManager;

    private final List<UUID> idsRastreados = new ArrayList<>();
    private final List<Bloqueador> bloqueadores = new ArrayList<>();
    private String marcador;
    private ExecutorService executor;

    @BeforeEach
    void prepararBancoDescartavel() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        marcador = "lock-timeout-" + UUID.randomUUID();
        executor = Executors.newFixedThreadPool(3);
    }

    @AfterEach
    void liberarBloqueadoresERemoverRegistros() throws SQLException {
        bloqueadores.forEach(Bloqueador::liberar);
        executor.shutdown();
        try {
            executor.awaitTermination(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
        }
        executor.shutdownNow();
        try (Connection conexao = abrirConexaoIndependente()) {
            for (UUID id : idsRastreados) {
                executar(conexao, "DELETE FROM ocorrencia_idempotencias WHERE ocorrencia_id = ?", id);
                executar(conexao, "DELETE FROM ocorrencias WHERE id = ?", id);
            }
        }
        idsRastreados.clear();
        bloqueadores.clear();
    }

    @Test
    void esperaPorLockEInterrompidaPeloPostgresComSqlState55P03SemGravacaoParcial()
            throws Exception {
        ChaveIdempotencia chave = novaChave();
        Bloqueador bloqueador = iniciarBloqueador(chave, "A", false);
        int conexoesAtivasComBloqueador = conexoesAtivas();

        long inicio = System.nanoTime();
        Future<RegistrarOcorrenciaResult> segunda = executor.submit(() -> useCase.registrar(comando("A", chave)));
        aguardarBloqueioPorLock();
        ExecutionException falha = aguardarFalha(segunda);
        Duration espera = Duration.ofNanos(System.nanoTime() - inicio);

        assertEquals(SQLSTATE_LOCK_NAO_DISPONIVEL, sqlStateDaCausa(falha));
        assertTrue(espera.compareTo(PISO_DA_INTERRUPCAO) >= 0, "Interrupção antes do limite: " + espera);
        assertTrue(espera.compareTo(TETO_DA_INTERRUPCAO) < 0, "Interrupção após o teto: " + espera);
        assertEquals(conexoesAtivasComBloqueador, conexoesAtivas());
        assertEquals(0, contarSessoesAguardandoLock());

        bloqueador.liberar();
        idsRastreados.add(bloqueador.resultado().id().value());
        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void reenvioAposTimeoutDevolveOComprovanteOriginalQuandoOBloqueadorConfirmaConteudoEquivalente()
            throws Exception {
        ChaveIdempotencia chave = novaChave();
        Bloqueador bloqueador = iniciarBloqueador(chave, "A", false);
        provocarTimeout(chave, "A");

        bloqueador.liberar();
        RegistrarOcorrenciaResult original = bloqueador.resultado();
        idsRastreados.add(original.id().value());
        RegistrarOcorrenciaResult reenvio = useCase.registrar(comando("A", chave));

        assertEquals(original, reenvio);
        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void reenvioAposTimeoutDevolveConflitoQuandoOBloqueadorConfirmaConteudoDivergente() throws Exception {
        ChaveIdempotencia chave = novaChave();
        Bloqueador bloqueador = iniciarBloqueador(chave, "A", false);
        provocarTimeout(chave, "B");

        bloqueador.liberar();
        idsRastreados.add(bloqueador.resultado().id().value());

        assertThrows(ConflitoIdempotenciaException.class,
                () -> useCase.registrar(comando("B", chave)));
        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void reenvioAposTimeoutRegistraNormalmenteQuandoOBloqueadorEhDesfeito() throws Exception {
        ChaveIdempotencia chave = novaChave();
        Bloqueador bloqueador = iniciarBloqueador(chave, "A", true);
        provocarTimeout(chave, "A");

        bloqueador.liberar();
        bloqueador.resultado();
        assertEquals(0, contarReservas(chave));
        assertEquals(0, contarOcorrencias());

        RegistrarOcorrenciaResult reenvio = useCase.registrar(comando("A", chave));
        idsRastreados.add(reenvio.id().value());

        assertNotEquals(bloqueador.idRegistrado(), reenvio.id());
        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void esperaCurtaPorLockAindaDevolveOComprovanteOriginalSemTimeout() throws Exception {
        ChaveIdempotencia chave = novaChave();
        Bloqueador bloqueador = iniciarBloqueador(chave, "A", false);

        Future<RegistrarOcorrenciaResult> segunda = executor.submit(() -> useCase.registrar(comando("A", chave)));
        aguardarBloqueioPorLock();
        bloqueador.liberar();

        RegistrarOcorrenciaResult repeticao = segunda.get(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS);
        RegistrarOcorrenciaResult original = bloqueador.resultado();
        idsRastreados.add(original.id().value());

        assertEquals(original, repeticao);
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void esperaCurtaPorLockDivergenteAindaDevolveConflitoSemTimeout() throws Exception {
        ChaveIdempotencia chave = novaChave();
        Bloqueador bloqueador = iniciarBloqueador(chave, "A", false);

        Future<RegistrarOcorrenciaResult> segunda = executor.submit(() -> useCase.registrar(comando("B", chave)));
        aguardarBloqueioPorLock();
        bloqueador.liberar();
        idsRastreados.add(bloqueador.resultado().id().value());

        ExecutionException falha = assertThrows(ExecutionException.class,
                () -> segunda.get(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS));

        assertInstanceOf(ConflitoIdempotenciaException.class, falha.getCause());
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void esperaCurtaPorLockRegistraQuandoOBloqueadorEhDesfeito() throws Exception {
        ChaveIdempotencia chave = novaChave();
        Bloqueador bloqueador = iniciarBloqueador(chave, "A", true);

        Future<RegistrarOcorrenciaResult> segunda = executor.submit(() -> useCase.registrar(comando("A", chave)));
        aguardarBloqueioPorLock();
        bloqueador.liberar();

        RegistrarOcorrenciaResult efetivada = segunda.get(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS);
        idsRastreados.add(efetivada.id().value());
        bloqueador.resultado();

        assertNotEquals(bloqueador.idRegistrado(), efetivada.id());
        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void registroComChaveAplicaOLimiteDentroDaTransacaoNaMesmaConexaoDaReserva() {
        ChaveIdempotencia chave = novaChave();
        TransactionTemplate template = new TransactionTemplate(transactionManager);

        EstadoDaConexao dentro = template.execute(status -> {
            String antes = lockTimeoutEfetivo();
            registroIdempotenteRepository.reservar(chave, hashSintetico(), OcorrenciaId.generate());
            EstadoDaConexao observado = new EstadoDaConexao(antes, lockTimeoutEfetivo(), pidViaJdbc(), pidViaJpa());
            status.setRollbackOnly();
            return observado;
        });

        assertEquals(SEM_LIMITE, dentro.antes());
        assertEquals(LIMITE_PADRAO, dentro.depois());
        assertEquals(dentro.pidJdbc(), dentro.pidJpa());
    }

    @Test
    void limiteVoltaAoValorAnteriorAposCommitSemVazarParaTransacaoSeguinteNaMesmaConexaoFisica() {
        ChaveIdempotencia chave = novaChave();
        TransactionTemplate template = new TransactionTemplate(transactionManager);

        EstadoDaConexao dentro = template.execute(status -> {
            RegistrarOcorrenciaResult resultado = useCase.registrar(comando("A", chave));
            idsRastreados.add(resultado.id().value());
            return new EstadoDaConexao(SEM_LIMITE, lockTimeoutEfetivo(), pidViaJdbc(), pidViaJpa());
        });
        EstadoDaConexao depois = template.execute(status ->
                new EstadoDaConexao(SEM_LIMITE, lockTimeoutEfetivo(), pidViaJdbc(), pidViaJpa()));

        assertEquals(LIMITE_PADRAO, dentro.depois());
        assertEquals(dentro.pidJdbc(), depois.pidJdbc());
        assertEquals(SEM_LIMITE, depois.depois());
    }

    @Test
    void limiteVoltaAoValorAnteriorAposRollbackSemVazarParaTransacaoSeguinteNaMesmaConexaoFisica() {
        ChaveIdempotencia chave = novaChave();
        TransactionTemplate template = new TransactionTemplate(transactionManager);

        EstadoDaConexao dentro = template.execute(status -> {
            registroIdempotenteRepository.reservar(chave, hashSintetico(), OcorrenciaId.generate());
            EstadoDaConexao observado = new EstadoDaConexao(SEM_LIMITE, lockTimeoutEfetivo(), pidViaJdbc(), pidViaJpa());
            status.setRollbackOnly();
            return observado;
        });
        EstadoDaConexao depois = template.execute(status ->
                new EstadoDaConexao(SEM_LIMITE, lockTimeoutEfetivo(), pidViaJdbc(), pidViaJpa()));

        assertEquals(LIMITE_PADRAO, dentro.depois());
        assertEquals(dentro.pidJdbc(), depois.pidJdbc());
        assertEquals(SEM_LIMITE, depois.depois());
    }

    @Test
    void limiteMaisRestritivoJaConfiguradoNaTransacaoNaoEhEnfraquecido() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);

        String efetivo = template.execute(status -> {
            jdbc.execute("SET LOCAL lock_timeout = '1s'");
            registroIdempotenteRepository.reservar(novaChave(), hashSintetico(), OcorrenciaId.generate());
            String valor = lockTimeoutEfetivo();
            status.setRollbackOnly();
            return valor;
        });

        assertEquals("1s", efetivo);
    }

    @Test
    void limiteMenosRestritivoJaConfiguradoNaTransacaoEReduzidoAoLimitePadrao() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);

        String efetivo = template.execute(status -> {
            jdbc.execute("SET LOCAL lock_timeout = '30s'");
            registroIdempotenteRepository.reservar(novaChave(), hashSintetico(), OcorrenciaId.generate());
            String valor = lockTimeoutEfetivo();
            status.setRollbackOnly();
            return valor;
        });

        assertEquals(LIMITE_PADRAO, efetivo);
    }

    @Test
    void registroLegadoSemChaveEOperacaoProfissionalNaoRecebemLimiteDeLock() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);

        String efetivo = template.execute(status -> {
            RegistrarOcorrenciaResult legado = useCase.registrar(comando("A", null));
            idsRastreados.add(legado.id().value());
            String aposRegistroLegado = lockTimeoutEfetivo();
            avaliarOcorrenciaUseCase.avaliar(new AvaliarOcorrenciaCommand(
                    legado.id(),
                    "Observação sintética da avaliação",
                    AutorAvaliacao.create("https://emissor.teste.invalid/realms/sintetico", "sujeito-sintetico")));
            return aposRegistroLegado + "|" + lockTimeoutEfetivo();
        });

        assertEquals(SEM_LIMITE + "|" + SEM_LIMITE, efetivo);
    }

    private void provocarTimeout(ChaveIdempotencia chave, String variante) throws Exception {
        Future<RegistrarOcorrenciaResult> tentativa = executor.submit(
                () -> useCase.registrar(comando(variante, chave)));
        aguardarBloqueioPorLock();
        ExecutionException falha = aguardarFalha(tentativa);
        assertEquals(SQLSTATE_LOCK_NAO_DISPONIVEL, sqlStateDaCausa(falha));
    }

    private ExecutionException aguardarFalha(Future<RegistrarOcorrenciaResult> tentativa) throws Exception {
        try {
            tentativa.get(TETO_DA_INTERRUPCAO.toSeconds(), TimeUnit.SECONDS);
        } catch (ExecutionException falha) {
            return falha;
        } catch (TimeoutException erro) {
            throw new AssertionError("A espera por lock não foi interrompida em " + TETO_DA_INTERRUPCAO, erro);
        }
        throw new AssertionError("O registro concorrente deveria ter falhado por timeout de lock");
    }

    private Bloqueador iniciarBloqueador(ChaveIdempotencia chave, String variante, boolean desfazer)
            throws Exception {
        Bloqueador bloqueador = new Bloqueador();
        bloqueadores.add(bloqueador);
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        bloqueador.futuro = executor.submit(() -> {
            try {
                return template.execute(status -> {
                    RegistrarOcorrenciaResult resultado = useCase.registrar(comando(variante, chave));
                    bloqueador.idRegistrado = resultado.id();
                    bloqueador.reservada.countDown();
                    try {
                        assertTrue(bloqueador.liberada.await(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS));
                    } catch (InterruptedException erro) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(erro);
                    }
                    if (desfazer) {
                        status.setRollbackOnly();
                    }
                    return resultado;
                });
            } finally {
                bloqueador.reservada.countDown();
            }
        });
        assertTrue(bloqueador.reservada.await(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS));
        return bloqueador;
    }

    private void aguardarBloqueioPorLock() throws Exception {
        long limite = System.nanoTime() + LIMITE_DE_ESPERA.toNanos();
        try (Connection conexao = abrirConexaoIndependente()) {
            while (System.nanoTime() < limite) {
                if (contarSessoesAguardandoLock(conexao) >= 1) {
                    return;
                }
                Thread.onSpinWait();
            }
        }
        throw new AssertionError("Nenhuma sessão bloqueada por lock foi observada no PostgreSQL");
    }

    private int contarSessoesAguardandoLock() throws SQLException {
        try (Connection conexao = abrirConexaoIndependente()) {
            return contarSessoesAguardandoLock(conexao);
        }
    }

    private static int contarSessoesAguardandoLock(Connection conexao) throws SQLException {
        try (PreparedStatement consulta = conexao.prepareStatement("""
                SELECT COUNT(*) FROM pg_stat_activity
                 WHERE datname = current_database()
                   AND pid <> pg_backend_pid()
                   AND wait_event_type = 'Lock'
                """)) {
            return lerContagem(consulta);
        }
    }

    private int conexoesAtivas() {
        HikariDataSource hikari = assertInstanceOf(HikariDataSource.class, dataSource);
        return hikari.getHikariPoolMXBean().getActiveConnections();
    }

    private String lockTimeoutEfetivo() {
        return jdbc.queryForObject("SELECT current_setting('lock_timeout')", String.class);
    }

    private int pidViaJdbc() {
        return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private int pidViaJpa() {
        return ((Number) entityManager.createNativeQuery("SELECT pg_backend_pid()").getSingleResult()).intValue();
    }

    private RegistrarOcorrenciaCommand comando(String variante, ChaveIdempotencia chave) {
        return new RegistrarOcorrenciaCommand(
                marcador + " " + variante, TELEFONE, new LocalizacaoInput(null, null, ENDERECO), chave);
    }

    private static ChaveIdempotencia novaChave() {
        return ChaveIdempotencia.de(UUID.randomUUID().toString());
    }

    private static HashComando hashSintetico() {
        return new HashComando(1, "b".repeat(64));
    }

    private static String sqlStateDaCausa(Throwable erro) {
        for (Throwable atual = erro; atual != null; atual = atual.getCause()) {
            if (atual instanceof SQLException sql) {
                return sql.getSQLState();
            }
        }
        throw new AssertionError("Nenhuma SQLException na cadeia de causas de " + erro, erro);
    }

    private int contarReservas(ChaveIdempotencia chave) throws SQLException {
        try (Connection conexao = abrirConexaoIndependente();
             PreparedStatement consulta = conexao.prepareStatement(
                     "SELECT COUNT(*) FROM ocorrencia_idempotencias WHERE chave = ?")) {
            consulta.setObject(1, chave.valor());
            return lerContagem(consulta);
        }
    }

    private int contarOcorrencias() throws SQLException {
        try (Connection conexao = abrirConexaoIndependente();
             PreparedStatement consulta = conexao.prepareStatement(
                     "SELECT COUNT(*) FROM ocorrencias WHERE descricao LIKE ?")) {
            consulta.setString(1, marcador + "%");
            return lerContagem(consulta);
        }
    }

    private static int lerContagem(PreparedStatement consulta) throws SQLException {
        try (ResultSet resultado = consulta.executeQuery()) {
            assertTrue(resultado.next());
            return resultado.getInt(1);
        }
    }

    private static void executar(Connection conexao, String sql, UUID parametro) throws SQLException {
        try (PreparedStatement comando = conexao.prepareStatement(sql)) {
            comando.setObject(1, parametro);
            comando.executeUpdate();
        }
    }

    private Connection abrirConexaoIndependente() throws SQLException {
        Connection conexao = DriverManager.getConnection(
                container.getJdbcUrl(), container.getUsername(), container.getPassword());
        try {
            TestcontainersConfiguration.verificarConexao(container, conexao);
        } catch (RuntimeException erro) {
            conexao.close();
            throw erro;
        }
        return conexao;
    }

    private record EstadoDaConexao(String antes, String depois, int pidJdbc, int pidJpa) {
    }

    private static final class Bloqueador {

        private final CountDownLatch reservada = new CountDownLatch(1);
        private final CountDownLatch liberada = new CountDownLatch(1);
        private Future<RegistrarOcorrenciaResult> futuro;
        private volatile OcorrenciaId idRegistrado;

        void liberar() {
            liberada.countDown();
        }

        OcorrenciaId idRegistrado() {
            return idRegistrado;
        }

        RegistrarOcorrenciaResult resultado() throws Exception {
            return futuro.get(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS);
        }
    }
}
