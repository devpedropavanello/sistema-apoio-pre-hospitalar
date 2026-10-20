package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.LocalizacaoInput;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RegistrarOcorrenciaTransactionIntegrationTest {

    private static final Instant INSTANTE_FIXO = Instant.parse("2026-01-01T12:00:00.123456789Z");
    private static final Instant REGISTRADA_EM_ESPERADA = Instant.parse("2026-01-01T12:00:00.123456Z");
    private static final String NOME_TRANSACAO_DO_SERVICO =
            "br.com.pavanello.prehospitalar.ocorrencia.application.service.RegistrarOcorrenciaService.registrar";
    private static final String NOME_TRANSACAO_EXTERNA = "transacao-externa-do-teste";

    private static final String DESCRICAO = "Descrição sintética da ocorrência";
    private static final String TELEFONE = "+5511999990000";
    private static final String ENDERECO = "Rua Sintética, 100";
    private static final String NUL = Character.toString(0);

    private static final String SELECT_POR_ID = """
            SELECT id, descricao, telefone_contato, latitude, longitude, endereco_informado, status,
                   registrada_em, TO_CHAR(registrada_em AT TIME ZONE 'UTC', 'US') AS microssegundos
            FROM ocorrencias WHERE id = ?
            """;
    private static final String DELETE_POR_ID = "DELETE FROM ocorrencias WHERE id = ?";

    private static final RelogioObservavel RELOGIO = new RelogioObservavel(
            Clock.fixed(INSTANTE_FIXO, ZoneOffset.UTC));

    @TestBean(name = "ocorrenciaClock", methodName = "clockDeTeste", enforceOverride = true)
    private Clock ocorrenciaClock;

    @Autowired
    private RegistrarOcorrenciaUseCase useCase;

    @Autowired
    private OcorrenciaRepository ocorrenciaRepository;

    @Autowired
    private SpringDataOcorrenciaRepository springDataRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PostgreSQLContainer container;

    private final List<UUID> idsRastreados = new ArrayList<>();

    static Clock clockDeTeste() {
        return RELOGIO;
    }

    @BeforeEach
    void prepararEstadoIsoladoEBancoDescartavel() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        RELOGIO.reiniciar(entityManagerFactory);
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty());
    }

    @AfterEach
    void removerSomenteRegistrosRastreadosPeloTeste() throws SQLException {
        RELOGIO.reiniciar(null);
        if (idsRastreados.isEmpty()) {
            return;
        }
        try (Connection connection = abrirConexaoIndependente()) {
            connection.setAutoCommit(false);
            int removidos = 0;
            try (PreparedStatement statement = connection.prepareStatement(DELETE_POR_ID)) {
                for (UUID id : idsRastreados) {
                    statement.setObject(1, id);
                    removidos += statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException erro) {
                connection.rollback();
                throw erro;
            }
            assertTrue(removidos <= idsRastreados.size());
        }
        idsRastreados.clear();
    }

    @Test
    void cenarioA_confirmaComTransacaoPropriaDoServicoAntesDeDevolverOResultado() throws Exception {
        assertSame(RELOGIO, ocorrenciaClock);
        assertTrue(AopUtils.isAopProxy(useCase));
        RegistrarOcorrenciaCommand comando = comando(
                "  Descrição sintética com bordas \n",
                " +5511999990000 ",
                new LocalizacaoInput(-23.55052, -46.633308, "  Rua Sintética, 100  "));

        RegistrarOcorrenciaResult resultado = registrarRastreando(comando);
        int sequenciaDoRetorno = RELOGIO.proximaSequencia();

        assertNotNull(resultado.id().value());
        assertEquals(StatusOcorrencia.RECEBIDA, resultado.status());
        assertEquals(REGISTRADA_EM_ESPERADA, resultado.registradaEm());

        assertEquals(1, RELOGIO.observacoes().size());
        Observacao observacao = RELOGIO.observacoes().getFirst();
        assertTrue(observacao.transacaoAtiva());
        assertTrue(observacao.sincronizacaoAtiva());
        assertTrue(observacao.entityManagerVinculado());
        assertEquals(NOME_TRANSACAO_DO_SERVICO, observacao.nomeTransacao());
        assertEquals(Boolean.TRUE, observacao.transacaoNova());

        assertEquals(List.of("beforeCommit", "afterCommit", "afterCompletion:" + TransactionSynchronization.STATUS_COMMITTED),
                nomesDosEventos());
        assertTrue(RELOGIO.eventos().getLast().sequencia() < sequenciaDoRetorno);
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
        assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty());

        LinhaBanco linha = lerLinha(resultado.id().value());
        assertNotNull(linha);
        assertEquals(resultado.id().value(), linha.id());
        assertEquals("Descrição sintética com bordas", linha.descricao());
        assertEquals("+5511999990000", linha.telefoneContato());
        assertEquals("Rua Sintética, 100", linha.enderecoInformado());
        assertEquals(-23.55052, linha.latitude());
        assertEquals(-46.633308, linha.longitude());
        assertEquals("RECEBIDA", linha.status());
        assertEquals(REGISTRADA_EM_ESPERADA, linha.registradaEm());
        assertEquals("123456", linha.microssegundos());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("localizacoes")
    void cenarioB_persisteLocalizacaoPeloFluxoCompleto(
            String nome, LocalizacaoInput entrada, Double latitude, Double longitude, String endereco
    ) throws Exception {
        RegistrarOcorrenciaResult resultado = registrarRastreando(comando(DESCRICAO, TELEFONE, entrada));

        LinhaBanco linha = lerLinha(resultado.id().value());
        assertNotNull(linha);
        assertEquals(latitude, linha.latitude());
        assertEquals(longitude, linha.longitude());
        assertEquals(endereco, linha.enderecoInformado());
        assertEquals(DESCRICAO, linha.descricao());
        assertEquals(TELEFONE, linha.telefoneContato());
        assertEquals("RECEBIDA", linha.status());
        assertEquals(REGISTRADA_EM_ESPERADA, linha.registradaEm());
    }

    static Stream<Arguments> localizacoes() {
        return Stream.of(
                Arguments.of("somente endereço", new LocalizacaoInput(null, null, ENDERECO), null, null, ENDERECO),
                Arguments.of("somente coordenadas", new LocalizacaoInput(-23.55052, -46.633308, null),
                        -23.55052, -46.633308, null),
                Arguments.of("coordenadas iguais a zero", new LocalizacaoInput(0.0, 0.0, null), 0.0, 0.0, null),
                Arguments.of("endereço e coordenadas", new LocalizacaoInput(10.5, -20.5, ENDERECO),
                        10.5, -20.5, ENDERECO)
        );
    }

    @Test
    void cenarioC_rejeitaDescricaoComNulNoDominioDentroDaTransacaoPropriaSemGravar() throws Exception {
        assertTrue(AopUtils.isAopProxy(useCase));
        long totalAntes = contarTodas();
        RegistrarOcorrenciaCommand comando = comando(
                "Texto antes" + NUL + "texto depois", TELEFONE, new LocalizacaoInput(null, null, ENDERECO));
        RegistrarOcorrenciaResult[] retorno = new RegistrarOcorrenciaResult[1];

        OcorrenciaInvalidaException erro = assertThrows(
                OcorrenciaInvalidaException.class, () -> retorno[0] = useCase.registrar(comando));

        assertNull(retorno[0]);
        assertEquals(Ocorrencia.CAMPO_DESCRICAO, erro.getCampo());
        assertEquals(Ocorrencia.FORMATO_INVALIDO, erro.getCodigo());
        assertEquals("Campo 'descricao' inválido: FORMATO_INVALIDO", erro.getMessage());

        assertEquals(1, RELOGIO.observacoes().size());
        Observacao observacao = RELOGIO.observacoes().getFirst();
        assertTrue(observacao.transacaoAtiva());
        assertTrue(observacao.entityManagerVinculado());
        assertEquals(NOME_TRANSACAO_DO_SERVICO, observacao.nomeTransacao());
        assertEquals(Boolean.TRUE, observacao.transacaoNova());

        assertEquals(List.of("afterCompletion:" + TransactionSynchronization.STATUS_ROLLED_BACK), nomesDosEventos());
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty());
        assertEquals(totalAntes, contarTodas());

        RegistrarOcorrenciaResult posterior = registrarRastreando(
                comando(DESCRICAO, TELEFONE, new LocalizacaoInput(null, null, ENDERECO)));
        assertNotNull(lerLinha(posterior.id().value()));
        assertEquals(totalAntes + 1, contarTodas());
    }

    @Test
    void cenarioD_participaDaTransacaoExternaEsoFicaVisivelAposOCommitExterno() throws Exception {
        TransactionTemplate template = templateExterno();
        List<RegistrarOcorrenciaResult> internos = new ArrayList<>();

        template.executeWithoutResult(status -> {
            assertTrue(status.isNewTransaction());

            RegistrarOcorrenciaResult resultado = registrarRastreando(
                    comando(DESCRICAO, TELEFONE, new LocalizacaoInput(null, null, ENDERECO)));
            internos.add(resultado);

            assertEquals(1, RELOGIO.observacoes().size());
            Observacao observacao = RELOGIO.observacoes().getFirst();
            assertTrue(observacao.transacaoAtiva());
            assertTrue(observacao.entityManagerVinculado());
            assertEquals(NOME_TRANSACAO_EXTERNA, observacao.nomeTransacao());
            assertEquals(Boolean.FALSE, observacao.transacaoNova());

            entityManager.flush();
            assertTrue(RELOGIO.eventos().isEmpty());
            assertEquals(0, contarPorId(resultado.id().value()));
            assertNull(lerLinhaSemFalhar(resultado.id().value()));
        });

        UUID id = internos.getFirst().id().value();
        assertEquals(List.of("beforeCommit", "afterCommit", "afterCompletion:" + TransactionSynchronization.STATUS_COMMITTED),
                nomesDosEventos());
        assertEquals(1, contarPorId(id));
        LinhaBanco linha = lerLinha(id);
        assertNotNull(linha);
        assertEquals(DESCRICAO, linha.descricao());
        assertEquals(REGISTRADA_EM_ESPERADA, linha.registradaEm());
    }

    @Test
    void cenarioE_revertePeloChamadorExternoOInsertJaEnviadoPeloServico() throws Exception {
        TransactionTemplate template = templateExterno();
        List<UUID> ids = new ArrayList<>();
        IllegalStateException falhaDoChamador = new IllegalStateException("falha sintética provocada pelo chamador externo");

        IllegalStateException propagada = assertThrows(IllegalStateException.class,
                () -> template.executeWithoutResult(status -> {
                    RegistrarOcorrenciaResult resultado = registrarRastreando(
                            comando(DESCRICAO, TELEFONE, new LocalizacaoInput(null, null, ENDERECO)));
                    ids.add(resultado.id().value());
                    entityManager.flush();
                    assertEquals(0, contarPorId(resultado.id().value()));
                    throw falhaDoChamador;
                }));

        assertSame(falhaDoChamador, propagada);
        assertEquals(1, ids.size());
        assertEquals(Boolean.FALSE, RELOGIO.observacoes().getFirst().transacaoNova());
        assertEquals(List.of("afterCompletion:" + TransactionSynchronization.STATUS_ROLLED_BACK), nomesDosEventos());
        assertEquals(0, contarPorId(ids.getFirst()));
        assertNull(lerLinhaSemFalhar(ids.getFirst()));
    }

    @Test
    void cenarioF_rejeitaErroDeDominioDentroDaTransacaoPropriaSemGravar() throws Exception {
        long totalAntes = contarTodas();

        OcorrenciaInvalidaException erro = assertThrows(OcorrenciaInvalidaException.class, () -> useCase.registrar(
                comando(DESCRICAO, "telefone-invalido", new LocalizacaoInput(null, null, ENDERECO))));

        assertEquals(Ocorrencia.CAMPO_TELEFONE, erro.getCampo());
        assertEquals(Ocorrencia.FORMATO_INVALIDO, erro.getCodigo());
        assertEquals(1, RELOGIO.observacoes().size());
        Observacao observacao = RELOGIO.observacoes().getFirst();
        assertTrue(observacao.transacaoAtiva());
        assertEquals(NOME_TRANSACAO_DO_SERVICO, observacao.nomeTransacao());
        assertEquals(Boolean.TRUE, observacao.transacaoNova());
        assertEquals(List.of("afterCompletion:" + TransactionSynchronization.STATUS_ROLLED_BACK), nomesDosEventos());
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals(totalAntes, contarTodas());
    }

    @Test
    void cenarioH_rejeitaEnderecoComNulNoDominioAntesDeConsultarORelogioSemGravar() throws Exception {
        assertTrue(AopUtils.isAopProxy(useCase));
        long totalAntes = contarTodas();
        RegistrarOcorrenciaCommand comando = comando(
                DESCRICAO, TELEFONE, new LocalizacaoInput(-23.55052, -46.633308, "Rua" + NUL + "Sintética, 100"));
        RegistrarOcorrenciaResult[] retorno = new RegistrarOcorrenciaResult[1];

        OcorrenciaInvalidaException erro = assertThrows(
                OcorrenciaInvalidaException.class, () -> retorno[0] = useCase.registrar(comando));

        assertNull(retorno[0]);
        assertEquals(Localizacao.CAMPO_ENDERECO, erro.getCampo());
        assertEquals(Localizacao.FORMATO_INVALIDO, erro.getCodigo());
        assertEquals("Campo 'enderecoInformado' inválido: FORMATO_INVALIDO", erro.getMessage());

        assertTrue(RELOGIO.observacoes().isEmpty());
        assertTrue(RELOGIO.eventos().isEmpty());
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty());
        assertEquals(totalAntes, contarTodas());

        RegistrarOcorrenciaResult posterior = registrarRastreando(
                comando(DESCRICAO, TELEFONE, new LocalizacaoInput(null, null, ENDERECO)));
        assertNotNull(lerLinha(posterior.id().value()));
        assertEquals(totalAntes + 1, contarTodas());
    }

    @Test
    void cenarioG_revertePrimeiraInsercaoQuandoOutraDaMesmaTransacaoViolaAChavePrimaria() throws Exception {
        UUID idOriginal = UUID.randomUUID();
        UUID idNovo = UUID.randomUUID();
        idsRastreados.add(idOriginal);
        idsRastreados.add(idNovo);
        Ocorrencia original = Ocorrencia.create(
                new OcorrenciaId(idOriginal), "Descrição original", TELEFONE,
                Localizacao.create(null, null, ENDERECO), Instant.parse("2026-02-02T02:02:02.222222Z"));
        Ocorrencia nova = Ocorrencia.create(
                new OcorrenciaId(idNovo), "Descrição da nova ocorrência", "+5511888880000",
                Localizacao.create(1.5, 2.5, null), Instant.parse("2026-03-03T03:03:03.333333Z"));
        Ocorrencia duplicada = Ocorrencia.create(
                new OcorrenciaId(idOriginal), "Tentativa de sobrescrever", "+5511777770000",
                Localizacao.create(5.0, 6.0, "Outro endereço sintético"), Instant.parse("2027-04-04T04:04:04.444444Z"));

        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.executeWithoutResult(status -> ocorrenciaRepository.save(original));
        LinhaBanco antes = lerLinha(idOriginal);
        assertNotNull(antes);
        List<String> eventosDaTransacao = new ArrayList<>();

        DataIntegrityViolationException erro = assertThrows(DataIntegrityViolationException.class,
                () -> template.executeWithoutResult(status -> {
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        public void beforeCommit(boolean readOnly) {
                            eventosDaTransacao.add("beforeCommit");
                        }

                        @Override
                        public void afterCommit() {
                            eventosDaTransacao.add("afterCommit");
                        }

                        @Override
                        public void afterCompletion(int estado) {
                            eventosDaTransacao.add("afterCompletion:" + estado);
                        }
                    });
                    ocorrenciaRepository.save(nova);
                    springDataRepository.flush();
                    assertEquals(0, contarPorId(idNovo));
                    ocorrenciaRepository.save(duplicada);
                }));

        SQLException causaSql = assertInstanceOf(SQLException.class, erro.getMostSpecificCause());
        assertEquals("23505", causaSql.getSQLState());
        assertTrue(causaSql.getMessage().contains("\"pk_ocorrencias\""), causaSql.getMessage());
        assertEquals(List.of("beforeCommit", "afterCompletion:" + TransactionSynchronization.STATUS_ROLLED_BACK),
                eventosDaTransacao);

        assertEquals(0, contarPorId(idNovo));
        assertNull(lerLinhaSemFalhar(idNovo));
        assertEquals(1, contarPorId(idOriginal));
        assertEquals(antes, lerLinha(idOriginal));
    }

    private RegistrarOcorrenciaResult registrarRastreando(RegistrarOcorrenciaCommand comando) {
        RegistrarOcorrenciaResult resultado = useCase.registrar(comando);
        idsRastreados.add(resultado.id().value());
        return resultado;
    }

    private TransactionTemplate templateExterno() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setName(NOME_TRANSACAO_EXTERNA);
        return template;
    }

    private List<String> nomesDosEventos() {
        return RELOGIO.eventos().stream().map(EventoDeConclusao::evento).toList();
    }

    private LinhaBanco lerLinhaSemFalhar(UUID id) {
        try {
            return lerLinha(id);
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        }
    }

    private LinhaBanco lerLinha(UUID id) throws SQLException {
        try (Connection connection = abrirConexaoIndependente();
             PreparedStatement statement = connection.prepareStatement(SELECT_POR_ID)) {
            statement.setObject(1, id);
            try (ResultSet resultado = statement.executeQuery()) {
                if (!resultado.next()) {
                    return null;
                }
                LinhaBanco linha = new LinhaBanco(
                        resultado.getObject("id", UUID.class),
                        resultado.getString("descricao"),
                        resultado.getString("telefone_contato"),
                        decimalOuNulo(resultado, "latitude"),
                        decimalOuNulo(resultado, "longitude"),
                        resultado.getString("endereco_informado"),
                        resultado.getString("status"),
                        resultado.getObject("registrada_em", OffsetDateTime.class).toInstant(),
                        resultado.getString("microssegundos")
                );
                assertFalse(resultado.next());
                return linha;
            }
        }
    }

    private static Double decimalOuNulo(ResultSet resultado, String coluna) throws SQLException {
        double valor = resultado.getDouble(coluna);
        return resultado.wasNull() ? null : valor;
    }

    private int contarPorId(UUID id) {
        try (Connection connection = abrirConexaoIndependente();
             PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM ocorrencias WHERE id = ?")) {
            statement.setObject(1, id);
            try (ResultSet resultado = statement.executeQuery()) {
                assertTrue(resultado.next());
                return resultado.getInt(1);
            }
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        }
    }

    private static RegistrarOcorrenciaCommand comando(String descricao, String telefone, LocalizacaoInput localizacao) {
        return new RegistrarOcorrenciaCommand(descricao, telefone, localizacao);
    }

    private long contarTodas() throws SQLException {
        try (Connection connection = abrirConexaoIndependente();
             PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM ocorrencias");
             ResultSet resultado = statement.executeQuery()) {
            assertTrue(resultado.next());
            return resultado.getLong(1);
        }
    }

    private Connection abrirConexaoIndependente() throws SQLException {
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

    record LinhaBanco(
            UUID id,
            String descricao,
            String telefoneContato,
            Double latitude,
            Double longitude,
            String enderecoInformado,
            String status,
            Instant registradaEm,
            String microssegundos
    ) {
    }

    record Observacao(
            boolean transacaoAtiva,
            boolean sincronizacaoAtiva,
            boolean entityManagerVinculado,
            String nomeTransacao,
            Boolean transacaoNova,
            int sequencia
    ) {
    }

    record EventoDeConclusao(String evento, int sequencia) {
    }

    static final class RelogioObservavel extends Clock {

        private final Clock delegado;
        private final AtomicInteger sequencia = new AtomicInteger();
        private final List<Observacao> observacoes = new CopyOnWriteArrayList<>();
        private final List<EventoDeConclusao> eventos = new CopyOnWriteArrayList<>();
        private volatile EntityManagerFactory entityManagerFactory;

        RelogioObservavel(Clock delegado) {
            this.delegado = delegado;
        }

        void reiniciar(EntityManagerFactory entityManagerFactory) {
            this.entityManagerFactory = entityManagerFactory;
            observacoes.clear();
            eventos.clear();
            sequencia.set(0);
        }

        List<Observacao> observacoes() {
            return List.copyOf(observacoes);
        }

        List<EventoDeConclusao> eventos() {
            return List.copyOf(eventos);
        }

        int proximaSequencia() {
            return sequencia.incrementAndGet();
        }

        @Override
        public ZoneId getZone() {
            return delegado.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return delegado.withZone(zone);
        }

        @Override
        public Instant instant() {
            boolean ativa = TransactionSynchronizationManager.isActualTransactionActive();
            boolean sincronizacao = TransactionSynchronizationManager.isSynchronizationActive();
            Boolean nova = null;
            try {
                TransactionStatus status = TransactionAspectSupport.currentTransactionStatus();
                nova = status.isNewTransaction();
            } catch (RuntimeException semTransacaoGerenciada) {
                nova = null;
            }
            EntityManagerFactory fabrica = entityManagerFactory;
            boolean vinculado = fabrica != null && TransactionSynchronizationManager.getResource(fabrica) != null;
            observacoes.add(new Observacao(ativa, sincronizacao, vinculado,
                    TransactionSynchronizationManager.getCurrentTransactionName(), nova, proximaSequencia()));
            if (sincronizacao) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void beforeCommit(boolean readOnly) {
                        eventos.add(new EventoDeConclusao("beforeCommit", proximaSequencia()));
                    }

                    @Override
                    public void afterCommit() {
                        eventos.add(new EventoDeConclusao("afterCommit", proximaSequencia()));
                    }

                    @Override
                    public void afterCompletion(int status) {
                        eventos.add(new EventoDeConclusao("afterCompletion:" + status, proximaSequencia()));
                    }
                });
            }
            return delegado.instant();
        }
    }
}
