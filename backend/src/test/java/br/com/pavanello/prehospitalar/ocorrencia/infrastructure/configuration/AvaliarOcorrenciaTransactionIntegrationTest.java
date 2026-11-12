package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.OcorrenciaNaoEncontradaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.AvaliarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.AvaliarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.AvaliarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.AvaliarOcorrenciaService;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaJaAvaliadaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.math.BigDecimal;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertAll;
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
class AvaliarOcorrenciaTransactionIntegrationTest {

    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");
    private static final Instant INSTANTE_DO_RELOGIO = Instant.parse("2026-01-01T12:30:00.654321789Z");
    private static final Instant AVALIADA_EM_ESPERADA = Instant.parse("2026-01-01T12:30:00.654321Z");
    private static final String NOME_TRANSACAO_DO_SERVICO =
            "br.com.pavanello.prehospitalar.ocorrencia.application.service.AvaliarOcorrenciaService.avaliar";
    private static final String NOME_TRANSACAO_EXTERNA = "transacao-externa-de-avaliacao";
    private static final String COMMITTED = "afterCompletion:" + TransactionSynchronization.STATUS_COMMITTED;
    private static final String ROLLED_BACK = "afterCompletion:" + TransactionSynchronization.STATUS_ROLLED_BACK;

    private static final String DESCRICAO = "Descrição sintética para avaliação";
    private static final String TELEFONE = "+5511999990000";
    private static final String ENDERECO = "Rua Sintética, 100";
    private static final String OBSERVACOES = "Observação sintética do regulador";
    private static final AutorAvaliacao AUTOR = AutorAvaliacao.create(
            "https://emissor.teste/realms/sintetico", "sujeito-sintetico");
    private static final AutorAvaliacao OUTRO_AUTOR = AutorAvaliacao.create(
            "https://outro-emissor.teste/realms/sintetico", "outro-sujeito");

    private static final String SELECT_COMPLETO = """
            SELECT id, descricao, telefone_contato, latitude, longitude, endereco_informado, status, registrada_em,
                   avaliacao_observacoes, avaliada_em, avaliador_issuer, avaliador_subject, avaliador_papel,
                   TO_CHAR(avaliada_em AT TIME ZONE 'UTC', 'US') AS microssegundos_avaliacao
            FROM ocorrencias WHERE id = ?
            """;
    private static final String SESSAO_CORRENTE = """
            SELECT pg_backend_pid(), current_setting('transaction_isolation')
            """;

    private static final RelogioObservavel RELOGIO = new RelogioObservavel();

    @TestBean(name = "ocorrenciaClock", methodName = "clockDeTeste", enforceOverride = true)
    private Clock ocorrenciaClock;

    @Autowired
    private AvaliarOcorrenciaUseCase useCase;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private OcorrenciaRepository ocorrenciaRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PostgreSQLContainer container;

    private final List<UUID> idsRastreados = new ArrayList<>();

    static Clock clockDeTeste() {
        return RELOGIO;
    }

    @BeforeEach
    void prepararEstadoIsoladoEBancoDescartavel() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        RELOGIO.reiniciar(dataSource, INSTANTE_DO_RELOGIO);
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty());
    }

    @AfterEach
    void removerSomenteRegistrosRastreados() throws SQLException {
        RELOGIO.reiniciar(null, INSTANTE_DO_RELOGIO);
        try (Connection connection = abrirConexaoIndependente()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM ocorrencias WHERE id = ?")) {
                for (UUID id : idsRastreados) {
                    statement.setObject(1, id);
                    statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException erro) {
                connection.rollback();
                throw erro;
            }
        }
        idsRastreados.clear();
    }

    @Test
    void cenarioA_compoeServicoAtrasDeProxyTransacionalComRelogioCompartilhado() {
        assertSame(RELOGIO, ocorrenciaClock);
        assertSame(RELOGIO, applicationContext.getBean("ocorrenciaClock", Clock.class));
        assertEquals(1, applicationContext.getBeansOfType(AvaliarOcorrenciaUseCase.class).size());
        assertTrue(AopUtils.isAopProxy(useCase));
        assertEquals(AvaliarOcorrenciaService.class, AopUtils.getTargetClass(useCase));
    }

    @Test
    void cenarioB_confirmaEmTransacaoPropriaReadCommittedAntesDeDevolverOResultado() throws Exception {
        OcorrenciaId id = criarRecebidaConfirmada();
        Linha antes = lerLinha(id.value());

        AvaliarOcorrenciaResult resultado = useCase.avaliar(
                new AvaliarOcorrenciaCommand(id, "  " + OBSERVACOES + " \n", AUTOR));
        int sequenciaDoRetorno = RELOGIO.proximaSequencia();

        assertAll(
                () -> assertEquals(id, resultado.id()),
                () -> assertEquals(StatusOcorrencia.AVALIADA, resultado.status()),
                () -> assertEquals(AVALIADA_EM_ESPERADA, resultado.avaliadaEm()));

        Observacao observacao = observacaoUnica();
        assertAll(
                () -> assertTrue(observacao.transacaoAtiva()),
                () -> assertEquals(NOME_TRANSACAO_DO_SERVICO, observacao.nomeTransacao()),
                () -> assertEquals(Boolean.TRUE, observacao.transacaoNova()),
                () -> assertFalse(observacao.somenteLeitura()),
                () -> assertEquals(Connection.TRANSACTION_READ_COMMITTED, observacao.isolamentoDeclarado()),
                () -> assertTrue(observacao.conexaoTransacional()),
                () -> assertEquals("read committed", observacao.isolamentoNoServidor()));

        assertEquals(List.of("beforeCommit", "afterCommit", COMMITTED), RELOGIO.nomesDosEventos());
        assertTrue(RELOGIO.eventos().getLast().sequencia() < sequenciaDoRetorno);
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty());

        Linha depois = lerLinha(id.value());
        assertAvaliada(depois, OBSERVACOES, AUTOR, AVALIADA_EM_ESPERADA);
        assertEquals("654321", depois.microssegundosAvaliacao());
        assertEquals(antes.dadosOriginais(), depois.dadosOriginais());
        assertEquals(AvaliacaoOcorrencia.create(OBSERVACOES, AUTOR, AVALIADA_EM_ESPERADA), reconstituir(id));
    }

    @Test
    void cenarioC_transacaoSemDeclaracaoNaoRegistraIsolamentoExplicito() {
        Integer isolamentoSemDeclaracao = new TransactionTemplate(transactionManager)
                .execute(status -> TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());

        assertNull(isolamentoSemDeclaracao);
    }

    @Test
    void cenarioD_participaDaTransacaoExternaEsoTornaVisivelAposOCommitExterno() throws Exception {
        OcorrenciaId id = criarRecebidaConfirmada();
        Linha antes = lerLinha(id.value());
        List<AvaliarOcorrenciaResult> internos = new ArrayList<>();

        templateExterno().executeWithoutResult(status -> {
            assertTrue(status.isNewTransaction());
            Sessao externa = sessaoCorrente();

            internos.add(useCase.avaliar(new AvaliarOcorrenciaCommand(id, OBSERVACOES, AUTOR)));

            Observacao observacao = observacaoUnica();
            assertEquals(NOME_TRANSACAO_EXTERNA, observacao.nomeTransacao());
            assertEquals(Boolean.FALSE, observacao.transacaoNova());
            assertEquals(Connection.TRANSACTION_READ_COMMITTED, observacao.isolamentoDeclarado());
            assertEquals(externa.pid(), observacao.pid());
            assertEquals("read committed", observacao.isolamentoNoServidor());
            assertTrue(RELOGIO.eventos().isEmpty());
            assertAvaliada(lerLinhaNaTransacaoCorrente(id.value()), OBSERVACOES, AUTOR, AVALIADA_EM_ESPERADA);
            assertRecebidaSemAvaliacao(lerLinhaSemExcecaoVerificada(id.value()));
        });

        assertEquals(AVALIADA_EM_ESPERADA, internos.getFirst().avaliadaEm());
        assertEquals(List.of("beforeCommit", "afterCommit", COMMITTED), RELOGIO.nomesDosEventos());
        Linha depois = lerLinha(id.value());
        assertAvaliada(depois, OBSERVACOES, AUTOR, AVALIADA_EM_ESPERADA);
        assertEquals(antes.dadosOriginais(), depois.dadosOriginais());
    }

    @Test
    void cenarioE_revertePeloChamadorExternoAAtualizacaoJaExecutadaPeloServico() throws Exception {
        OcorrenciaId id = criarRecebidaConfirmada();
        Linha antes = lerLinha(id.value());
        List<AvaliarOcorrenciaResult> internos = new ArrayList<>();
        IllegalStateException falhaDoChamador = new IllegalStateException("falha sintética do chamador externo");

        IllegalStateException propagada = assertThrows(IllegalStateException.class,
                () -> templateExterno().executeWithoutResult(status -> {
                    internos.add(useCase.avaliar(new AvaliarOcorrenciaCommand(id, OBSERVACOES, AUTOR)));
                    assertAvaliada(lerLinhaNaTransacaoCorrente(id.value()), OBSERVACOES, AUTOR, AVALIADA_EM_ESPERADA);
                    throw falhaDoChamador;
                }));

        assertSame(falhaDoChamador, propagada);
        assertEquals(StatusOcorrencia.AVALIADA, internos.getFirst().status());
        assertEquals(List.of(ROLLED_BACK), RELOGIO.nomesDosEventos());
        Linha depois = lerLinha(id.value());
        assertRecebidaSemAvaliacao(depois);
        assertEquals(antes, depois);
    }

    @Test
    void cenarioF_naoDevolveResultadoQuandoAConclusaoDaTransacaoPropriaFalha() throws Exception {
        OcorrenciaId id = criarRecebidaConfirmada();
        Linha antes = lerLinha(id.value());
        RuntimeException falhaNaConclusao = new RuntimeException("falha sintética na conclusão da transação");
        AtomicReference<Linha> vistaAntesDaConclusao = new AtomicReference<>();
        RELOGIO.falharAntesDoCommit(falhaNaConclusao, () -> vistaAntesDaConclusao.set(
                lerLinhaNaTransacaoCorrente(id.value())));
        AvaliarOcorrenciaResult[] retorno = new AvaliarOcorrenciaResult[1];

        RuntimeException erro = assertThrows(RuntimeException.class,
                () -> retorno[0] = useCase.avaliar(new AvaliarOcorrenciaCommand(id, OBSERVACOES, AUTOR)));

        assertSame(falhaNaConclusao, erro);
        assertNull(retorno[0]);
        assertEquals(Boolean.TRUE, observacaoUnica().transacaoNova());
        assertAvaliada(vistaAntesDaConclusao.get(), OBSERVACOES, AUTOR, AVALIADA_EM_ESPERADA);
        assertFalse(RELOGIO.nomesDosEventos().contains("afterCommit"));
        assertEquals(ROLLED_BACK, RELOGIO.nomesDosEventos().getLast());
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals(antes, lerLinha(id.value()));
    }

    @Test
    void cenarioG_sinalizaFalhaTecnicaParaRelogioAnteriorAoRegistroSemGravar() throws Exception {
        OcorrenciaId id = criarRecebidaConfirmada();
        Linha antes = lerLinha(id.value());
        RELOGIO.definirInstante(REGISTRADA_EM.minusNanos(1_000));

        IllegalStateException erro = assertThrows(IllegalStateException.class,
                () -> useCase.avaliar(new AvaliarOcorrenciaCommand(id, OBSERVACOES, AUTOR)));

        OcorrenciaInvalidaException causa = assertInstanceOf(OcorrenciaInvalidaException.class, erro.getCause());
        assertEquals(AvaliacaoOcorrencia.CAMPO_AVALIADA_EM, causa.getCampo());
        assertEquals(Ocorrencia.ANTERIOR_AO_REGISTRO, causa.getCodigo());
        assertEquals(NOME_TRANSACAO_DO_SERVICO, observacaoUnica().nomeTransacao());
        assertEquals(List.of(ROLLED_BACK), RELOGIO.nomesDosEventos());
        assertEquals(antes, lerLinha(id.value()));
    }

    @Test
    void cenarioH_rejeitaObservacoesInvalidasNoDominioSemGravar() throws Exception {
        OcorrenciaId id = criarRecebidaConfirmada();
        Linha antes = lerLinha(id.value());

        OcorrenciaInvalidaException erro = assertThrows(OcorrenciaInvalidaException.class,
                () -> useCase.avaliar(new AvaliarOcorrenciaCommand(id, " \t ", AUTOR)));

        assertEquals(AvaliacaoOcorrencia.CAMPO_OBSERVACOES, erro.getCampo());
        assertEquals(AvaliacaoOcorrencia.OBRIGATORIO, erro.getCodigo());
        assertEquals(List.of(ROLLED_BACK), RELOGIO.nomesDosEventos());
        assertEquals(antes, lerLinha(id.value()));
    }

    @Test
    void cenarioI_rejeitaOcorrenciaInexistenteSemConsultarORelogioNemCriarLinha() throws Exception {
        OcorrenciaId inexistente = OcorrenciaId.generate();

        OcorrenciaNaoEncontradaException erro = assertThrows(OcorrenciaNaoEncontradaException.class,
                () -> useCase.avaliar(new AvaliarOcorrenciaCommand(inexistente, OBSERVACOES, AUTOR)));

        assertEquals(inexistente, erro.getOcorrenciaId());
        assertTrue(RELOGIO.observacoes().isEmpty());
        assertNull(lerLinha(inexistente.value()));
    }

    @Test
    void cenarioJ_preservaAvaliacaoConfirmadaAoRejeitarSegundaAvaliacao() throws Exception {
        OcorrenciaId id = criarRecebidaConfirmada();
        useCase.avaliar(new AvaliarOcorrenciaCommand(id, OBSERVACOES, AUTOR));
        Linha confirmada = lerLinha(id.value());
        RELOGIO.definirInstante(INSTANTE_DO_RELOGIO.plusSeconds(60));

        OcorrenciaJaAvaliadaException erro = assertThrows(OcorrenciaJaAvaliadaException.class,
                () -> useCase.avaliar(new AvaliarOcorrenciaCommand(id, "Segunda avaliação sintética", OUTRO_AUTOR)));

        assertEquals(id, erro.getOcorrenciaId());
        assertEquals(confirmada, lerLinha(id.value()));
        assertAvaliada(confirmada, OBSERVACOES, AUTOR, AVALIADA_EM_ESPERADA);
    }

    @Test
    void cenarioK_falhaDoServicoEmTransacaoExternaDesfazAvaliacaoAnteriorDaMesmaUnidade() throws Exception {
        OcorrenciaId avaliavel = criarRecebidaConfirmada();
        OcorrenciaId jaAvaliada = criarRecebidaConfirmada();
        useCase.avaliar(new AvaliarOcorrenciaCommand(jaAvaliada, OBSERVACOES, AUTOR));
        Linha antesAvaliavel = lerLinha(avaliavel.value());
        Linha antesJaAvaliada = lerLinha(jaAvaliada.value());
        RELOGIO.reiniciar(dataSource, INSTANTE_DO_RELOGIO);
        List<Boolean> marcadaParaRollback = new ArrayList<>();

        assertThrows(UnexpectedRollbackException.class, () -> templateExterno().executeWithoutResult(status -> {
            useCase.avaliar(new AvaliarOcorrenciaCommand(avaliavel, OBSERVACOES, OUTRO_AUTOR));
            assertThrows(OcorrenciaJaAvaliadaException.class,
                    () -> useCase.avaliar(new AvaliarOcorrenciaCommand(jaAvaliada, OBSERVACOES, OUTRO_AUTOR)));
            marcadaParaRollback.add(status.isRollbackOnly());
        }));

        assertEquals(List.of(Boolean.TRUE), marcadaParaRollback);
        assertEquals(ROLLED_BACK, RELOGIO.nomesDosEventos().getLast());
        assertEquals(antesAvaliavel, lerLinha(avaliavel.value()));
        assertRecebidaSemAvaliacao(lerLinha(avaliavel.value()));
        assertEquals(antesJaAvaliada, lerLinha(jaAvaliada.value()));
    }

    private OcorrenciaId criarRecebidaConfirmada() throws SQLException {
        Ocorrencia recebida = Ocorrencia.create(OcorrenciaId.generate(), DESCRICAO, TELEFONE,
                Localizacao.create(-23.55052, -46.633308, ENDERECO), REGISTRADA_EM);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> ocorrenciaRepository.save(recebida));
        idsRastreados.add(recebida.id().value());
        assertRecebidaSemAvaliacao(lerLinha(recebida.id().value()));
        return recebida.id();
    }

    private AvaliacaoOcorrencia reconstituir(OcorrenciaId id) {
        Ocorrencia reconstituida = new TransactionTemplate(transactionManager)
                .execute(status -> ocorrenciaRepository.buscarPorId(id).orElseThrow());
        assertNotNull(reconstituida);
        assertEquals(StatusOcorrencia.AVALIADA, reconstituida.status());
        return reconstituida.avaliacao().orElseThrow();
    }

    private TransactionTemplate templateExterno() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setName(NOME_TRANSACAO_EXTERNA);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template;
    }

    private static Observacao observacaoUnica() {
        List<Observacao> observacoes = RELOGIO.observacoes();
        assertEquals(1, observacoes.size());
        return observacoes.getFirst();
    }

    private static void assertAvaliada(Linha linha, String observacoes, AutorAvaliacao autor, Instant avaliadaEm) {
        assertNotNull(linha);
        assertAll(
                () -> assertEquals("AVALIADA", linha.status()),
                () -> assertEquals(observacoes, linha.avaliacaoObservacoes()),
                () -> assertEquals(avaliadaEm, linha.avaliadaEm()),
                () -> assertEquals(autor.issuer(), linha.avaliadorIssuer()),
                () -> assertEquals(autor.subject(), linha.avaliadorSubject()),
                () -> assertEquals("REGULADOR", linha.avaliadorPapel()));
    }

    private static void assertRecebidaSemAvaliacao(Linha linha) {
        assertNotNull(linha);
        assertAll(
                () -> assertEquals("RECEBIDA", linha.status()),
                () -> assertNull(linha.avaliacaoObservacoes()),
                () -> assertNull(linha.avaliadaEm()),
                () -> assertNull(linha.avaliadorIssuer()),
                () -> assertNull(linha.avaliadorSubject()),
                () -> assertNull(linha.avaliadorPapel()));
    }

    private Sessao sessaoCorrente() {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            assertTrue(DataSourceUtils.isConnectionTransactional(connection, dataSource));
            return lerSessao(connection);
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private Linha lerLinhaNaTransacaoCorrente(UUID id) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            assertTrue(DataSourceUtils.isConnectionTransactional(connection, dataSource));
            return lerLinha(connection, id);
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private Linha lerLinhaSemExcecaoVerificada(UUID id) {
        try {
            return lerLinha(id);
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        }
    }

    private Linha lerLinha(UUID id) throws SQLException {
        try (Connection connection = abrirConexaoIndependente()) {
            return lerLinha(connection, id);
        }
    }

    private static Linha lerLinha(Connection connection, UUID id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT_COMPLETO)) {
            statement.setObject(1, id);
            try (ResultSet resultado = statement.executeQuery()) {
                if (!resultado.next()) {
                    return null;
                }
                OffsetDateTime avaliadaEm = resultado.getObject("avaliada_em", OffsetDateTime.class);
                Linha linha = new Linha(
                        resultado.getObject("id", UUID.class),
                        resultado.getString("descricao"),
                        resultado.getString("telefone_contato"),
                        resultado.getBigDecimal("latitude"),
                        resultado.getBigDecimal("longitude"),
                        resultado.getString("endereco_informado"),
                        resultado.getString("status"),
                        resultado.getObject("registrada_em", OffsetDateTime.class).toInstant(),
                        resultado.getString("avaliacao_observacoes"),
                        avaliadaEm == null ? null : avaliadaEm.toInstant(),
                        resultado.getString("avaliador_issuer"),
                        resultado.getString("avaliador_subject"),
                        resultado.getString("avaliador_papel"),
                        resultado.getString("microssegundos_avaliacao"));
                assertFalse(resultado.next());
                return linha;
            }
        }
    }

    private static Sessao lerSessao(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SESSAO_CORRENTE);
             ResultSet resultado = statement.executeQuery()) {
            assertTrue(resultado.next());
            return new Sessao(resultado.getInt(1), resultado.getString(2));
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

    record Linha(
            UUID id,
            String descricao,
            String telefoneContato,
            BigDecimal latitude,
            BigDecimal longitude,
            String enderecoInformado,
            String status,
            Instant registradaEm,
            String avaliacaoObservacoes,
            Instant avaliadaEm,
            String avaliadorIssuer,
            String avaliadorSubject,
            String avaliadorPapel,
            String microssegundosAvaliacao
    ) {
        List<Object> dadosOriginais() {
            return List.of(id, descricao, telefoneContato, latitude, longitude, enderecoInformado, registradaEm);
        }
    }

    record Sessao(int pid, String isolamento) {
    }

    record Observacao(
            boolean transacaoAtiva,
            String nomeTransacao,
            Boolean transacaoNova,
            boolean somenteLeitura,
            Integer isolamentoDeclarado,
            boolean conexaoTransacional,
            int pid,
            String isolamentoNoServidor
    ) {
    }

    record EventoDeConclusao(String evento, int sequencia) {
    }

    static final class RelogioObservavel extends Clock {

        private final AtomicInteger sequencia = new AtomicInteger();
        private final List<Observacao> observacoes = new CopyOnWriteArrayList<>();
        private final List<EventoDeConclusao> eventos = new CopyOnWriteArrayList<>();
        private volatile DataSource dataSource;
        private volatile Instant instante;
        private volatile RuntimeException falhaAntesDoCommit;
        private volatile Runnable inspecaoAntesDaFalha;

        void reiniciar(DataSource dataSource, Instant instante) {
            this.dataSource = dataSource;
            this.instante = instante;
            this.falhaAntesDoCommit = null;
            this.inspecaoAntesDaFalha = null;
            observacoes.clear();
            eventos.clear();
            sequencia.set(0);
        }

        void definirInstante(Instant instante) {
            this.instante = instante;
        }

        void falharAntesDoCommit(RuntimeException falha, Runnable inspecao) {
            this.falhaAntesDoCommit = falha;
            this.inspecaoAntesDaFalha = inspecao;
        }

        List<Observacao> observacoes() {
            return List.copyOf(observacoes);
        }

        List<EventoDeConclusao> eventos() {
            return List.copyOf(eventos);
        }

        List<String> nomesDosEventos() {
            return eventos().stream().map(EventoDeConclusao::evento).toList();
        }

        int proximaSequencia() {
            return sequencia.incrementAndGet();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instante, zone);
        }

        @Override
        public Instant instant() {
            Boolean nova;
            try {
                TransactionStatus status = TransactionAspectSupport.currentTransactionStatus();
                nova = status.isNewTransaction();
            } catch (RuntimeException semTransacaoGerenciada) {
                nova = null;
            }
            DataSource fonte = dataSource;
            Connection connection = DataSourceUtils.getConnection(fonte);
            try {
                Sessao sessao = lerSessao(connection);
                observacoes.add(new Observacao(
                        TransactionSynchronizationManager.isActualTransactionActive(),
                        TransactionSynchronizationManager.getCurrentTransactionName(),
                        nova,
                        TransactionSynchronizationManager.isCurrentTransactionReadOnly(),
                        TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),
                        DataSourceUtils.isConnectionTransactional(connection, fonte),
                        sessao.pid(),
                        sessao.isolamento()));
            } catch (SQLException erro) {
                throw new IllegalStateException(erro);
            } finally {
                DataSourceUtils.releaseConnection(connection, fonte);
            }
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                registrarSincronizacoes();
            }
            return instante;
        }

        private void registrarSincronizacoes() {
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
            RuntimeException falha = falhaAntesDoCommit;
            Runnable inspecao = inspecaoAntesDaFalha;
            if (falha != null) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void beforeCommit(boolean readOnly) {
                        inspecao.run();
                        throw falha;
                    }
                });
            }
        }
    }
}
