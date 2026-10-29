package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.OcorrenciaNaoEncontradaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ConsultarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.ListarOcorrenciasUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.LocalizacaoInput;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.RegistrarOcorrenciaResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaConsultaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ConsultaOcorrenciaTransactionIntegrationTest {

    private static final String PACOTE_SERVICOS = "br.com.pavanello.prehospitalar.ocorrencia.application.service.";
    private static final String DESCRICAO = "Descrição sintética da ocorrência";
    private static final String TELEFONE = "+5511999990000";
    private static final String ENDERECO = "Rua Sintética, 100";

    private static final String SELECT_TODAS = """
            SELECT id::text, descricao, telefone_contato, latitude::text, longitude::text,
                   endereco_informado, status, registrada_em::text
            FROM ocorrencias ORDER BY id
            """;

    @MockitoSpyBean
    private OcorrenciaConsultaRepository consultaRepository;

    @Autowired
    private ConsultarOcorrenciaUseCase consultarUseCase;

    @Autowired
    private ListarOcorrenciasUseCase listarUseCase;

    @Autowired
    private RegistrarOcorrenciaUseCase registrarUseCase;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private PostgreSQLContainer container;

    private final List<UUID> idsCriados = new ArrayList<>();

    private record EstadoTransacional(
            boolean transacaoAtiva,
            boolean somenteLeitura,
            String nomeTransacao,
            String transactionReadOnlyNoPostgreSql
    ) {
    }

    @BeforeEach
    void garantirBancoDescartavelESemTransacaoPendente() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty());
    }

    @AfterEach
    void removerSomenteRegistrosCriadosPeloTeste() throws SQLException {
        if (idsCriados.isEmpty()) {
            return;
        }
        try (Connection connection = abrirConexaoVerificada()) {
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
    void consultarExecutaDentroDeTransacaoPropriaSomenteLeituraEfetivaNoPostgreSql() {
        RegistrarOcorrenciaResult registrada = registrar(DESCRICAO);
        AtomicReference<EstadoTransacional> estado = new AtomicReference<>();
        doAnswer(invocacao -> {
            estado.set(observarTransacao());
            return invocacao.callRealMethod();
        }).when(consultaRepository).buscarPorId(any());

        OcorrenciaDetalheResult detalhe = consultarUseCase.consultar(registrada.id());

        assertEquals(registrada.id(), detalhe.id());
        assertEstadoSomenteLeitura(estado.get(), PACOTE_SERVICOS + "ConsultarOcorrenciaService.consultar");
        assertSemTransacaoResidual();
    }

    @Test
    void listarExecutaDentroDeTransacaoPropriaSomenteLeituraEfetivaNoPostgreSql() {
        registrar(DESCRICAO);
        AtomicReference<EstadoTransacional> estado = new AtomicReference<>();
        doAnswer(invocacao -> {
            estado.set(observarTransacao());
            return invocacao.callRealMethod();
        }).when(consultaRepository).listar(any());

        PaginaOcorrenciasResult pagina = listarUseCase.listar(new PaginacaoOcorrencias(0, 20));

        assertEquals(1, pagina.itens().size());
        assertEstadoSomenteLeitura(estado.get(), PACOTE_SERVICOS + "ListarOcorrenciasService.listar");
        assertSemTransacaoResidual();
    }

    @Test
    void consultaEListagemNaoEscrevemNemAlteramNenhumaLinha() throws SQLException {
        registrar("  Descrição com bordas  ");
        registrar(DESCRICAO);
        List<List<String>> antes = lerTodasAsLinhas();
        Statistics estatisticas = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean estavaHabilitada = estatisticas.isStatisticsEnabled();
        estatisticas.setStatisticsEnabled(true);
        estatisticas.clear();
        try {
            consultarUseCase.consultar(new OcorrenciaId(UUID.fromString(antes.getFirst().getFirst())));
            listarUseCase.listar(new PaginacaoOcorrencias(0, 20));

            assertEquals(0, estatisticas.getEntityInsertCount());
            assertEquals(0, estatisticas.getEntityUpdateCount());
            assertEquals(0, estatisticas.getEntityDeleteCount());
            assertEquals(0, estatisticas.getFlushCount());
        } finally {
            estatisticas.clear();
            estatisticas.setStatisticsEnabled(estavaHabilitada);
        }

        assertEquals(antes, lerTodasAsLinhas());
    }

    @Test
    void fluxoCompletoRegistrarConsultarEListarPreservaOValorGravadoPeloDominio() {
        RegistrarOcorrenciaResult registrada = registrarUseCase.registrar(new RegistrarOcorrenciaCommand(
                "  Descrição com bordas \n", " +5511999990000 ", new LocalizacaoInput(0.0, 0.0, "  " + ENDERECO + "  ")));
        idsCriados.add(registrada.id().value());

        OcorrenciaDetalheResult detalhe = consultarUseCase.consultar(registrada.id());
        PaginaOcorrenciasResult pagina = listarUseCase.listar(new PaginacaoOcorrencias(0, 20));

        assertEquals("Descrição com bordas", detalhe.descricao());
        assertEquals(TELEFONE, detalhe.telefoneContato());
        assertEquals(StatusOcorrencia.RECEBIDA, detalhe.status());
        assertEquals(registrada.registradaEm(), detalhe.registradaEm());
        assertEquals(0.0, detalhe.localizacao().latitude().orElseThrow());
        assertEquals(0.0, detalhe.localizacao().longitude().orElseThrow());
        assertEquals(ENDERECO, detalhe.localizacao().enderecoInformado().orElseThrow());
        assertEquals(1L, pagina.totalElementos());
        assertEquals(registrada.id(), pagina.itens().getFirst().id());
        assertEquals(registrada.registradaEm(), pagina.itens().getFirst().registradaEm());
    }

    @Test
    void consultarOcorrenciaInexistenteLancaNaoEncontradaEEncerraATransacao() {
        OcorrenciaId inexistente = new OcorrenciaId(UUID.fromString("0198a5f0-9999-7222-8333-444455556666"));

        OcorrenciaNaoEncontradaException erro = assertThrows(
                OcorrenciaNaoEncontradaException.class, () -> consultarUseCase.consultar(inexistente));

        assertEquals(inexistente, erro.getOcorrenciaId());
        assertSemTransacaoResidual();
    }

    @Test
    void falhaTecnicaDoAdaptadorNaoViraNaoEncontradaEEncerraATransacao() {
        DataAccessResourceFailureException falha = new DataAccessResourceFailureException("falha sintética");
        doThrow(falha).when(consultaRepository).buscarPorId(any());
        OcorrenciaId id = OcorrenciaId.generate();

        DataAccessResourceFailureException propagada = assertThrows(
                DataAccessResourceFailureException.class, () -> consultarUseCase.consultar(id));

        assertSame(falha, propagada);
        assertSemTransacaoResidual();
    }

    private EstadoTransacional observarTransacao() {
        Object valor = entityManager.createNativeQuery("SHOW transaction_read_only").getSingleResult();
        return new EstadoTransacional(
                TransactionSynchronizationManager.isActualTransactionActive(),
                TransactionSynchronizationManager.isCurrentTransactionReadOnly(),
                TransactionSynchronizationManager.getCurrentTransactionName(),
                String.valueOf(valor));
    }

    private static void assertEstadoSomenteLeitura(EstadoTransacional estado, String nomeEsperado) {
        assertNotNull(estado, "O adaptador não foi invocado");
        assertTrue(estado.transacaoAtiva());
        assertTrue(estado.somenteLeitura());
        assertEquals(nomeEsperado, estado.nomeTransacao());
        assertEquals("on", estado.transactionReadOnlyNoPostgreSql());
    }

    private static void assertSemTransacaoResidual() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
        assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty());
    }

    private RegistrarOcorrenciaResult registrar(String descricao) {
        RegistrarOcorrenciaResult resultado = registrarUseCase.registrar(new RegistrarOcorrenciaCommand(
                descricao, TELEFONE, new LocalizacaoInput(null, null, ENDERECO)));
        idsCriados.add(resultado.id().value());
        return resultado;
    }

    private List<List<String>> lerTodasAsLinhas() throws SQLException {
        List<List<String>> linhas = new ArrayList<>();
        try (Connection connection = abrirConexaoVerificada();
             PreparedStatement statement = connection.prepareStatement(SELECT_TODAS);
             ResultSet resultado = statement.executeQuery()) {
            int colunas = resultado.getMetaData().getColumnCount();
            while (resultado.next()) {
                List<String> linha = new ArrayList<>();
                for (int indice = 1; indice <= colunas; indice++) {
                    linha.add(resultado.getString(indice));
                }
                linhas.add(linha);
            }
        }
        return linhas;
    }

    private Connection abrirConexaoVerificada() throws SQLException {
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
}
