package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ConflitoIdempotenciaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.ChaveIdempotencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.LocalizacaoInput;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.HashComando;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.RegistroIdempotenteRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RegistrarOcorrenciaIdempotenciaTransactionIntegrationTest {

    private static final String TELEFONE = "+5511999990003";
    private static final String ENDERECO = "Rua Sintética, 400";
    private static final String SQLSTATE_VIOLACAO_DE_CHAVE_ESTRANGEIRA = "23503";
    private static final Duration LIMITE_DE_ESPERA = Duration.ofSeconds(20);

    @MockitoSpyBean
    private OcorrenciaRepository ocorrenciaRepository;

    @Autowired
    private RegistrarOcorrenciaUseCase useCase;

    @Autowired
    private RegistroIdempotenteRepository registroIdempotenteRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private PostgreSQLContainer container;

    private final List<UUID> idsRastreados = new ArrayList<>();
    private String marcador;
    private ExecutorService executor;

    @BeforeEach
    void prepararBancoDescartavel() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        marcador = "idem-tx-" + UUID.randomUUID();
        executor = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void removerRegistrosRastreados() throws SQLException {
        executor.shutdownNow();
        try (Connection conexao = abrirConexaoIndependente()) {
            for (UUID id : idsRastreados) {
                executar(conexao, "DELETE FROM ocorrencia_idempotencias WHERE ocorrencia_id = ?", id);
                executar(conexao, "DELETE FROM ocorrencias WHERE id = ?", id);
            }
        }
        idsRastreados.clear();
    }

    @Test
    void reversaoPeloChamadorDesfazReservaEOcorrenciaEPermiteNovoRegistroComAMesmaChave() throws Exception {
        ChaveIdempotencia chave = novaChave();
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        IllegalStateException falha = new IllegalStateException("falha sintética após a reserva");

        IllegalStateException propagada = assertThrows(IllegalStateException.class,
                () -> template.executeWithoutResult(status -> {
                    useCase.registrar(comando("A", chave));
                    throw falha;
                }));

        assertEquals(falha, propagada);
        assertEquals(0, contarReservas(chave));
        assertEquals(0, contarOcorrencias());

        RegistrarOcorrenciaResult novo = registrar(comando("A", chave));

        assertEquals(StatusOcorrencia.RECEBIDA, novo.status());
        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void falhaAoPersistirAOcorrenciaDesfazAReservaNaMesmaTransacao() throws Exception {
        ChaveIdempotencia chave = novaChave();
        IllegalStateException falha = new IllegalStateException("falha sintética de persistência");
        Mockito.doThrow(falha).when(ocorrenciaRepository).save(any());

        IllegalStateException propagada = assertThrows(IllegalStateException.class,
                () -> useCase.registrar(comando("A", chave)));

        assertEquals(falha, propagada);
        assertEquals(0, contarReservas(chave));
        assertEquals(0, contarOcorrencias());

        Mockito.reset(ocorrenciaRepository);
        RegistrarOcorrenciaResult novo = registrar(comando("A", chave));

        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
        assertNotNull(novo.id());
    }

    @Test
    void falhaNoCommitPorOcorrenciaNaoGravadaDesfazAReservaPelaChaveEstrangeiraDiferida() throws Exception {
        ChaveIdempotencia chave = novaChave();
        Mockito.doNothing().when(ocorrenciaRepository).save(any());

        Exception falhaNoCommit = assertThrows(Exception.class, () -> useCase.registrar(comando("A", chave)));

        assertEquals(SQLSTATE_VIOLACAO_DE_CHAVE_ESTRANGEIRA, sqlStateDaCausa(falhaNoCommit));
        assertEquals(0, contarReservas(chave));
        assertEquals(0, contarOcorrencias());

        Mockito.reset(ocorrenciaRepository);
        registrar(comando("A", chave));

        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void reservaSemOcorrenciaCorrespondenteEhRejeitadaPeloBancoNoCommit() throws Exception {
        ChaveIdempotencia chave = novaChave();
        HashComando hash = new HashComando(1, "a".repeat(64));
        TransactionTemplate template = new TransactionTemplate(transactionManager);

        Exception falhaNoCommit = assertThrows(Exception.class, () -> template.executeWithoutResult(status -> {
            assertTrue(registroIdempotenteRepository.reservar(chave, hash, OcorrenciaId.generate()));
            assertEquals(0, contarReservasSemFalhar(chave));
        }));

        assertEquals(SQLSTATE_VIOLACAO_DE_CHAVE_ESTRANGEIRA, sqlStateDaCausa(falhaNoCommit));
        assertEquals(0, contarReservas(chave));
    }

    @Test
    void reservaEOcorrenciaSoFicamVisiveisParaOutrasConexoesAposOCommitConjunto() throws Exception {
        ChaveIdempotencia chave = novaChave();
        TransactionTemplate template = new TransactionTemplate(transactionManager);

        RegistrarOcorrenciaResult resultado = template.execute(status -> {
            RegistrarOcorrenciaResult interno = useCase.registrar(comando("A", chave));
            assertEquals(0, contarReservasSemFalhar(chave));
            assertEquals(0, contarOcorrenciasSemFalhar());
            return interno;
        });
        idsRastreados.add(resultado.id().value());

        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void segundaRequisicaoComAMesmaChaveAguardaAPrimeiraEDevolveOComprovanteOriginalAposOCommit() throws Exception {
        ChaveIdempotencia chave = novaChave();
        Disputa disputa = iniciarPrimeiraTransacaoSemConcluir(chave, "A", false);

        Future<RegistrarOcorrenciaResult> segunda = executor.submit(() -> useCase.registrar(comando("A", chave)));
        aguardarBloqueioPorLock();
        assertFalse(segunda.isDone());
        disputa.liberar();

        RegistrarOcorrenciaResult primeira = disputa.resultadoDaPrimeira();
        RegistrarOcorrenciaResult repeticao = segunda.get(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS);
        idsRastreados.add(primeira.id().value());

        assertEquals(primeira, repeticao);
        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void segundaRequisicaoDivergenteAguardaAPrimeiraEDevolveConflitoSemGravar() throws Exception {
        ChaveIdempotencia chave = novaChave();
        Disputa disputa = iniciarPrimeiraTransacaoSemConcluir(chave, "A", false);

        Future<RegistrarOcorrenciaResult> segunda = executor.submit(() -> useCase.registrar(comando("B", chave)));
        aguardarBloqueioPorLock();
        disputa.liberar();

        idsRastreados.add(disputa.resultadoDaPrimeira().id().value());
        ExecutionException falha = assertThrows(ExecutionException.class,
                () -> segunda.get(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS));

        assertInstanceOf(ConflitoIdempotenciaException.class, falha.getCause());
        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void segundaRequisicaoProsseguePorContaPropriaQuandoAPrimeiraEhDesfeita() throws Exception {
        ChaveIdempotencia chave = novaChave();
        Disputa disputa = iniciarPrimeiraTransacaoSemConcluir(chave, "A", true);

        Future<RegistrarOcorrenciaResult> segunda = executor.submit(() -> useCase.registrar(comando("A", chave)));
        aguardarBloqueioPorLock();
        disputa.liberar();

        RegistrarOcorrenciaResult efetivada = segunda.get(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS);
        idsRastreados.add(efetivada.id().value());

        assertNotEquals(disputa.idDaPrimeiraDesfeita(), efetivada.id());
        assertEquals(1, contarReservas(chave));
        assertEquals(1, contarOcorrencias());
    }

    private Disputa iniciarPrimeiraTransacaoSemConcluir(
            ChaveIdempotencia chave, String variante, boolean desfazer) throws Exception {
        Disputa disputa = new Disputa();
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        disputa.futuro = executor.submit(() -> {
            try {
                return template.execute(status -> {
                    RegistrarOcorrenciaResult resultado = useCase.registrar(comando(variante, chave));
                    disputa.idDaPrimeiraDesfeita = resultado.id();
                    disputa.reservada.countDown();
                    try {
                        assertTrue(disputa.liberada.await(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS));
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
                disputa.reservada.countDown();
            }
        });
        assertTrue(disputa.reservada.await(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS));
        return disputa;
    }

    private void aguardarBloqueioPorLock() throws Exception {
        long limite = System.nanoTime() + LIMITE_DE_ESPERA.toNanos();
        try (Connection conexao = abrirConexaoIndependente();
             PreparedStatement consulta = conexao.prepareStatement("""
                     SELECT COUNT(*) FROM pg_stat_activity
                      WHERE datname = current_database()
                        AND pid <> pg_backend_pid()
                        AND wait_event_type = 'Lock'
                     """)) {
            while (System.nanoTime() < limite) {
                try (ResultSet resultado = consulta.executeQuery()) {
                    resultado.next();
                    if (resultado.getInt(1) >= 1) {
                        return;
                    }
                }
                Thread.onSpinWait();
            }
        }
        throw new AssertionError("Nenhuma sessão bloqueada por lock foi observada no PostgreSQL");
    }

    private RegistrarOcorrenciaResult registrar(RegistrarOcorrenciaCommand comando) {
        RegistrarOcorrenciaResult resultado = useCase.registrar(comando);
        idsRastreados.add(resultado.id().value());
        return resultado;
    }

    private RegistrarOcorrenciaCommand comando(String variante, ChaveIdempotencia chave) {
        return new RegistrarOcorrenciaCommand(
                marcador + " " + variante, TELEFONE, new LocalizacaoInput(null, null, ENDERECO), chave);
    }

    private static ChaveIdempotencia novaChave() {
        return ChaveIdempotencia.de(UUID.randomUUID().toString());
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

    private int contarReservasSemFalhar(ChaveIdempotencia chave) {
        try {
            return contarReservas(chave);
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        }
    }

    private int contarOcorrenciasSemFalhar() {
        try {
            return contarOcorrencias();
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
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

    private static final class Disputa {

        private final CountDownLatch reservada = new CountDownLatch(1);
        private final CountDownLatch liberada = new CountDownLatch(1);
        private Future<RegistrarOcorrenciaResult> futuro;
        private volatile OcorrenciaId idDaPrimeiraDesfeita;

        void liberar() {
            liberada.countDown();
        }

        OcorrenciaId idDaPrimeiraDesfeita() {
            return idDaPrimeiraDesfeita;
        }

        RegistrarOcorrenciaResult resultadoDaPrimeira() throws Exception {
            return futuro.get(LIMITE_DE_ESPERA.toSeconds(), TimeUnit.SECONDS);
        }
    }
}
