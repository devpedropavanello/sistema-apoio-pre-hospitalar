package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaConsultaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemCoordenadas;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemEndereco;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.OcorrenciaJpaMapper;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.DadosPersistidosInconsistentesException;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.Ports;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OcorrenciaRepositoryJpaAdapterIntegrationTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final int PORTA_BANCO_LOCAL = 5433;
    private static final String EMOJI = "😀";
    private static final String UNIQUE_VIOLATION = "23505";

    private static final String DESCRICAO = "Descrição sintética da ocorrência";
    private static final String TELEFONE = "+5511999990000";
    private static final String ENDERECO = "Rua Sintética, 100";
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");
    private static final Instant AVALIADA_EM = Instant.parse("2026-01-01T12:30:00.654321Z");
    private static final String OBSERVACOES = "Observação sintética 😀\ncom conteúdo interno";
    private static final String ISSUER = " https://Emissor.Teste/Realm/" + EMOJI.repeat(300) + " ";
    private static final String SUBJECT = " " + EMOJI.repeat(253) + "\n";

    private static final String SELECT_POR_ID = """
            SELECT id, descricao, telefone_contato, latitude, longitude, endereco_informado, status,
                   registrada_em, TO_CHAR(registrada_em AT TIME ZONE 'UTC', 'US') AS microssegundos
            FROM ocorrencias WHERE id = ?
            """;
    private static final String DELETE_POR_ID = "DELETE FROM ocorrencias WHERE id = ?";

    @Autowired
    private OcorrenciaRepository adapter;

    @Autowired
    private OcorrenciaConsultaRepository consultaRepository;

    @Autowired
    private SpringDataOcorrenciaRepository repository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private JdbcConnectionDetails connectionDetails;

    private final List<UUID> idsConfirmados = new ArrayList<>();

    private record LinhaBanco(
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

    @AfterEach
    void removerRegistrosCriadosPeloTeste() throws SQLException {
        if (idsConfirmados.isEmpty()) {
            return;
        }
        verificarBancoDescartavel();

        int removidos = 0;
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(DELETE_POR_ID)) {
                for (UUID id : idsConfirmados) {
                    statement.setObject(1, id);
                    removidos += statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException erro) {
                connection.rollback();
                throw erro;
            }
        }
        assertEquals(idsConfirmados.size(), removidos);
        idsConfirmados.clear();
    }

    @Test
    void usaSomenteBancoDescartavelDoTestcontainers() throws Exception {
        verificarBancoDescartavel();
    }

    @Test
    void usaAdaptadorRealEmontadoPelaConfiguracaoDePersistencia() {
        assertInstanceOf(OcorrenciaRepositoryJpaAdapter.class, adapter);
        assertNotNull(repository);
    }

    @Test
    void persisteOcorrenciaValidaPreservandoTodosOsCampos() throws Exception {
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(-23.55052, -46.633308, ENDERECO), REGISTRADA_EM
        );

        OcorrenciaJpaEntity lida = salvarComFlushClearEConfirmar(ocorrencia);

        assertEquals(ocorrencia.id().value(), lida.getId());
        assertEquals(DESCRICAO, lida.getDescricao());
        assertEquals(TELEFONE, lida.getTelefoneContato());
        assertEquals(StatusOcorrencia.RECEBIDA, lida.getStatus());
        assertFalse(lida.isNew());
        assertNull(lida.getAvaliacaoObservacoes());
        assertNull(lida.getAvaliadaEm());
        assertNull(lida.getAvaliadorIssuer());
        assertNull(lida.getAvaliadorSubject());
        assertNull(lida.getAvaliadorPapel());
        assertConfirmadoEmOutraConexao(ocorrencia);
    }

    @Test
    void preservaUuidAtribuidoPeloDominio() throws Exception {
        UUID uuid = UUID.randomUUID();
        Ocorrencia ocorrencia = ocorrencia(
                new OcorrenciaId(uuid), DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM
        );

        OcorrenciaJpaEntity lida = salvarComFlushClearEConfirmar(ocorrencia);

        assertEquals(uuid, lida.getId());
        assertEquals(uuid, lerLinha(uuid).id());
        assertEquals(1, contarPorId(uuid));
    }

    @Test
    void preservaDescricaoNormalizadaTelefoneEStatus() throws Exception {
        Ocorrencia ocorrencia = Ocorrencia.create(
                OcorrenciaId.generate(),
                "  Descrição normalizada pelo domínio \n",
                "  +5511999990000 ",
                Localizacao.create(null, null, "  " + ENDERECO + "  "),
                REGISTRADA_EM
        );

        salvarComFlushClearEConfirmar(ocorrencia);

        LinhaBanco linha = lerLinha(ocorrencia.id().value());
        assertEquals("Descrição normalizada pelo domínio", linha.descricao());
        assertEquals("+5511999990000", linha.telefoneContato());
        assertEquals(ENDERECO, linha.enderecoInformado());
        assertEquals("RECEBIDA", linha.status());
        assertConfirmadoEmOutraConexao(ocorrencia);
    }

    @Test
    void persisteLocalizacaoSomentePorEndereco() throws Exception {
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM
        );

        OcorrenciaJpaEntity lida = salvarComFlushClearEConfirmar(ocorrencia);

        assertEquals(ENDERECO, lida.getEnderecoInformado());
        assertNull(lida.getLatitude());
        assertNull(lida.getLongitude());
        assertConfirmadoEmOutraConexao(ocorrencia);
    }

    @Test
    void persisteLocalizacaoSomentePorCoordenadas() throws Exception {
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(-23.55052, -46.633308, null), REGISTRADA_EM
        );

        OcorrenciaJpaEntity lida = salvarComFlushClearEConfirmar(ocorrencia);

        assertEquals(-23.55052, lida.getLatitude());
        assertEquals(-46.633308, lida.getLongitude());
        assertNull(lida.getEnderecoInformado());
        assertConfirmadoEmOutraConexao(ocorrencia);
    }

    @Test
    void persisteLocalizacaoComEnderecoECoordenadas() throws Exception {
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(10.5, -20.5, ENDERECO), REGISTRADA_EM
        );

        OcorrenciaJpaEntity lida = salvarComFlushClearEConfirmar(ocorrencia);

        assertEquals(10.5, lida.getLatitude());
        assertEquals(-20.5, lida.getLongitude());
        assertEquals(ENDERECO, lida.getEnderecoInformado());
        assertConfirmadoEmOutraConexao(ocorrencia);
    }

    @Test
    void preservaCoordenadasZeroSemConverterParaNull() throws Exception {
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(0.0, 0.0, null), REGISTRADA_EM
        );

        OcorrenciaJpaEntity lida = salvarComFlushClearEConfirmar(ocorrencia);

        assertEquals(0.0, lida.getLatitude());
        assertEquals(0.0, lida.getLongitude());
        LinhaBanco linha = lerLinha(ocorrencia.id().value());
        assertEquals(0.0, linha.latitude());
        assertEquals(0.0, linha.longitude());
    }

    @Test
    void preservaExtremosGeograficos() throws Exception {
        Ocorrencia maximo = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(90.0, 180.0, null), REGISTRADA_EM
        );
        Ocorrencia minimo = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(-90.0, -180.0, null), REGISTRADA_EM
        );
        double quaseMaximo = Math.nextDown(90.0);
        Ocorrencia precisao = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(quaseMaximo, -quaseMaximo, null), REGISTRADA_EM
        );

        salvarComFlushClearEConfirmar(maximo);
        salvarComFlushClearEConfirmar(minimo);
        salvarComFlushClearEConfirmar(precisao);

        assertConfirmadoEmOutraConexao(maximo);
        assertConfirmadoEmOutraConexao(minimo);
        assertConfirmadoEmOutraConexao(precisao);
        assertEquals(90.0, lerLinha(maximo.id().value()).latitude());
        assertEquals(-180.0, lerLinha(minimo.id().value()).longitude());
    }

    @Test
    void preservaCamposOpcionaisNulosEmAmbasAsLeituras() throws Exception {
        Ocorrencia somenteEndereco = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM
        );
        Ocorrencia somenteCoordenadas = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(1.0, 2.0, null), REGISTRADA_EM
        );

        OcorrenciaJpaEntity lidaEndereco = salvarComFlushClearEConfirmar(somenteEndereco);
        OcorrenciaJpaEntity lidaCoordenadas = salvarComFlushClearEConfirmar(somenteCoordenadas);

        assertNull(lidaEndereco.getLatitude());
        assertNull(lidaEndereco.getLongitude());
        assertNull(lidaCoordenadas.getEnderecoInformado());

        LinhaBanco linhaEndereco = lerLinha(somenteEndereco.id().value());
        LinhaBanco linhaCoordenadas = lerLinha(somenteCoordenadas.id().value());
        assertNull(linhaEndereco.latitude());
        assertNull(linhaEndereco.longitude());
        assertNull(linhaCoordenadas.enderecoInformado());
    }

    @Test
    void preservaPrecisaoDeMicrossegundos() throws Exception {
        Instant instante = Instant.parse("2026-03-04T05:06:07.654321Z");
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(null, null, ENDERECO), instante
        );

        OcorrenciaJpaEntity lida = salvarComFlushClearEConfirmar(ocorrencia);

        assertEquals(instante, lida.getRegistradaEm());
        LinhaBanco linha = lerLinha(ocorrencia.id().value());
        assertEquals(instante, linha.registradaEm());
        assertEquals("654321", linha.microssegundos());
    }

    @Test
    void preservaCaracteresSuplementaresUnicode() throws Exception {
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(),
                EMOJI.repeat(4000),
                Localizacao.create(null, null, EMOJI.repeat(500)),
                REGISTRADA_EM
        );

        salvarComFlushClearEConfirmar(ocorrencia);

        assertConfirmadoEmOutraConexao(ocorrencia);
    }

    @Test
    void insereComUuidAtribuidoSemConsultaPreviaNemUpdate() throws Exception {
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM
        );
        verificarBancoDescartavel();
        Statistics estatisticas = entityManager.getEntityManagerFactory()
                .unwrap(SessionFactory.class).getStatistics();
        boolean estavaHabilitada = estatisticas.isStatisticsEnabled();
        estatisticas.setStatisticsEnabled(true);
        estatisticas.clear();
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                adapter.save(ocorrencia);
                repository.flush();
            });
            idsConfirmados.add(ocorrencia.id().value());

            assertEquals(1, estatisticas.getEntityInsertCount());
            assertEquals(0, estatisticas.getEntityLoadCount());
            assertEquals(0, estatisticas.getEntityUpdateCount());
            assertEquals(1, estatisticas.getPrepareStatementCount());
        } finally {
            estatisticas.clear();
            estatisticas.setStatisticsEnabled(estavaHabilitada);
        }
        assertConfirmadoEmOutraConexao(ocorrencia);
    }

    @Test
    void rejeitaUuidDuplicadoEMantemRegistroAnteriorIntacto() throws Exception {
        UUID uuid = UUID.randomUUID();
        Ocorrencia original = ocorrencia(
                new OcorrenciaId(uuid), "Descrição original", Localizacao.create(null, null, ENDERECO), REGISTRADA_EM
        );
        Ocorrencia duplicada = Ocorrencia.create(
                new OcorrenciaId(uuid),
                "Descrição diferente da original",
                "+5511888880000",
                Localizacao.create(-1.0, -2.0, "Outro endereço sintético"),
                Instant.parse("2027-02-02T02:02:02.222222Z")
        );
        salvarComFlushClearEConfirmar(original);
        LinhaBanco antes = lerLinha(uuid);
        verificarBancoDescartavel();

        DataIntegrityViolationException erro = assertThrows(
                DataIntegrityViolationException.class,
                () -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    adapter.save(duplicada);
                    repository.flush();
                })
        );

        assertViolacaoDeChavePrimaria(erro);
        assertEquals(1, contarPorId(uuid));
        assertEquals(antes, lerLinha(uuid));
        assertConfirmadoEmOutraConexao(original);
    }

    @Test
    void propagaFalhaDePersistenciaDoAdapterSemOcultarNemModificarRegistro() throws Exception {
        UUID uuid = UUID.randomUUID();
        Ocorrencia original = ocorrencia(
                new OcorrenciaId(uuid), DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM
        );
        Ocorrencia duplicada = Ocorrencia.create(
                new OcorrenciaId(uuid),
                "Tentativa de sobrescrever",
                "+5511777770000",
                Localizacao.create(5.0, 6.0, null),
                Instant.parse("2028-03-03T03:03:03.333333Z")
        );
        salvarComFlushClearEConfirmar(original);
        LinhaBanco antes = lerLinha(uuid);
        verificarBancoDescartavel();

        DataIntegrityViolationException erro = assertThrows(
                DataIntegrityViolationException.class,
                () -> adapter.save(duplicada)
        );

        assertViolacaoDeChavePrimaria(erro);
        assertEquals(1, contarPorId(uuid));
        assertEquals(antes, lerLinha(uuid));
    }

    @Test
    void participaDaTransacaoExternaSemConfirmarPorContaPropria() throws Exception {
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM
        );
        UUID uuid = ocorrencia.id().value();
        verificarBancoDescartavel();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

            adapter.save(ocorrencia);
            repository.flush();

            OcorrenciaJpaEntity gerenciada = repository.findById(uuid).orElseThrow();
            assertTrue(entityManager.contains(gerenciada));
            assertFalse(gerenciada.isNew());

            status.setRollbackOnly();
        });

        assertEquals(0, contarPorId(uuid));
    }

    @Test
    void confirmaSomenteAposCommitDaTransacaoExterna() throws Exception {
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM
        );
        UUID uuid = ocorrencia.id().value();
        verificarBancoDescartavel();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            adapter.save(ocorrencia);
            repository.flush();
            entityManager.clear();

            assertEquals(0, contarPorIdEmOutraConexao(uuid));
        });
        idsConfirmados.add(uuid);

        assertEquals(1, contarPorId(uuid));
        assertConfirmadoEmOutraConexao(ocorrencia);
    }

    @Test
    void salvaSemTransacaoExternaUsandoATransacaoDoSpringData() throws Exception {
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM
        );
        verificarBancoDescartavel();
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());

        adapter.save(ocorrencia);
        idsConfirmados.add(ocorrencia.id().value());

        assertConfirmadoEmOutraConexao(ocorrencia);
    }

    @Test
    void rejeitaArgumentosNulos() {
        OcorrenciaJpaMapper mapper = new OcorrenciaJpaMapper();

        assertThrows(NullPointerException.class,
                () -> new OcorrenciaRepositoryJpaAdapter(null, mapper, entityManager));
        assertThrows(NullPointerException.class,
                () -> new OcorrenciaRepositoryJpaAdapter(repository, null, entityManager));
        assertThrows(NullPointerException.class,
                () -> new OcorrenciaRepositoryJpaAdapter(repository, mapper, null));
        assertThrows(NullPointerException.class, () -> adapter.save(null));
        assertThrows(NullPointerException.class, () -> adapter.buscarPorId(null));
    }

    @Test
    void buscarPorIdReconstituiRecebidaAposCommitEmOutroContexto() throws Exception {
        Ocorrencia original = ocorrencia(
                OcorrenciaId.generate(), DESCRICAO, Localizacao.create(-23.55052, -46.633308, ENDERECO), REGISTRADA_EM);
        salvarComFlushClearEConfirmar(original);
        assertConfirmadoEmOutraConexao(original);
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());

        Ocorrencia reconstituida = new TransactionTemplate(transactionManager).execute(
                status -> adapter.buscarPorId(original.id()).orElseThrow());

        assertNotNull(reconstituida);
        assertEquals(original.id(), reconstituida.id());
        assertEquals(original.descricao(), reconstituida.descricao());
        assertEquals(original.telefoneContato(), reconstituida.telefoneContato());
        assertEquals(original.localizacao(), reconstituida.localizacao());
        assertEquals(original.registradaEm(), reconstituida.registradaEm());
        assertEquals(StatusOcorrencia.RECEBIDA, reconstituida.status());
        assertTrue(reconstituida.avaliacao().isEmpty());
    }

    @Test
    void persisteEReconstituiMetadadosDeLocalizacaoPreservandoFalsoEZero() throws Exception {
        Localizacao localizacao = Localizacao.create(0.0, 0.0, ENDERECO, 0.0, OrigemCoordenadas.DISPOSITIVO,
                OrigemEndereco.SUGESTAO_CORRIGIDA, false, true);
        Ocorrencia original = ocorrencia(OcorrenciaId.generate(), DESCRICAO, localizacao, REGISTRADA_EM);

        OcorrenciaJpaEntity lida = salvarComFlushClearEConfirmar(original);

        assertEquals(0.0, lida.getPrecisaoMetros());
        assertEquals(OrigemCoordenadas.DISPOSITIVO, lida.getOrigemCoordenadas());
        assertEquals(OrigemEndereco.SUGESTAO_CORRIGIDA, lida.getOrigemEndereco());
        assertEquals(Boolean.FALSE, lida.getEnderecoConfirmado());
        assertEquals(Boolean.TRUE, lida.getDispositivoNoLocal());
        Ocorrencia reconstituida = new TransactionTemplate(transactionManager).execute(
                status -> adapter.buscarPorId(original.id()).orElseThrow());
        assertNotNull(reconstituida);
        assertEquals(localizacao, reconstituida.localizacao());
    }

    @Test
    void persisteEReconstituiLocalizacaoLegadaSemMetadados() throws Exception {
        Localizacao legada = Localizacao.create(-23.55052, -46.633308, ENDERECO);
        Ocorrencia original = ocorrencia(OcorrenciaId.generate(), DESCRICAO, legada, REGISTRADA_EM);

        OcorrenciaJpaEntity lida = salvarComFlushClearEConfirmar(original);

        assertNull(lida.getPrecisaoMetros());
        assertNull(lida.getOrigemCoordenadas());
        assertNull(lida.getOrigemEndereco());
        assertNull(lida.getEnderecoConfirmado());
        assertNull(lida.getDispositivoNoLocal());
        Ocorrencia reconstituida = new TransactionTemplate(transactionManager).execute(
                status -> adapter.buscarPorId(original.id()).orElseThrow());
        assertNotNull(reconstituida);
        assertEquals(legada, reconstituida.localizacao());
    }

    @Test
    void buscarPorIdRetornaVazioParaUuidInexistente() throws Exception {
        verificarBancoDescartavel();

        assertTrue(adapter.buscarPorId(OcorrenciaId.generate()).isEmpty());
    }

    @Test
    void buscarPorIdReconstituiAvaliadaInseridaPorJdbcComCommitEAutoriaIntegral() throws Exception {
        String descricao = " \tDescrição histórica 😀 \n";
        UUID uuid = inserirSintetica(descricao, ENDERECO, true);
        List<String> antes = lerEstadoCompleto(uuid);

        Ocorrencia ocorrencia = adapter.buscarPorId(new OcorrenciaId(uuid)).orElseThrow();

        assertEquals(uuid, ocorrencia.id().value());
        assertEquals(descricao, ocorrencia.descricao());
        assertEquals(TELEFONE, ocorrencia.telefoneContato());
        assertEquals(Localizacao.create(-23.55, -46.63, ENDERECO), ocorrencia.localizacao());
        assertEquals(StatusOcorrencia.AVALIADA, ocorrencia.status());
        assertEquals(REGISTRADA_EM, ocorrencia.registradaEm());
        var avaliacao = ocorrencia.avaliacao().orElseThrow();
        assertEquals(OBSERVACOES, avaliacao.observacoes());
        assertEquals(AVALIADA_EM, avaliacao.avaliadaEm());
        assertEquals(ISSUER, avaliacao.autor().issuer());
        assertEquals(SUBJECT, avaliacao.autor().subject());
        assertEquals(antes, lerEstadoCompleto(uuid));

        Ocorrencia novamente = new TransactionTemplate(transactionManager).execute(
                status -> adapter.buscarPorId(new OcorrenciaId(uuid)).orElseThrow());
        assertNotNull(novamente);
        assertEquals(descricao, novamente.descricao());
        assertEquals(avaliacao, novamente.avaliacao().orElseThrow());
        assertEquals(antes, lerEstadoCompleto(uuid));
    }

    @Test
    void buscarPorIdEmTransacaoComFlushExecutaSomenteLeituraSemAlterarLinha() throws Exception {
        UUID uuid = inserirSintetica("  Descrição histórica  ", ENDERECO, true);
        List<String> antes = lerEstadoCompleto(uuid);
        Statistics estatisticas = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        boolean estavaHabilitada = estatisticas.isStatisticsEnabled();
        estatisticas.setStatisticsEnabled(true);
        estatisticas.clear();
        try {
            for (int leitura = 0; leitura < 2; leitura++) {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    assertTrue(adapter.buscarPorId(new OcorrenciaId(uuid)).isPresent());
                    repository.flush();
                });
            }

            assertEquals(2, estatisticas.getEntityLoadCount());
            assertEquals(2, estatisticas.getPrepareStatementCount());
            assertEquals(0, estatisticas.getEntityInsertCount());
            assertEquals(0, estatisticas.getEntityUpdateCount());
            assertEquals(0, estatisticas.getEntityDeleteCount());
        } finally {
            estatisticas.clear();
            estatisticas.setStatisticsEnabled(estavaHabilitada);
        }
        assertEquals(antes, lerEstadoCompleto(uuid));
    }

    @Test
    void buscarPorIdRejeitaDescricaoHistoricaNaoRepresentavelSemAlterarBancoNemConsultaDeDetalhe() throws Exception {
        UUID uuid = inserirSintetica("\t", ENDERECO, false);
        List<String> antes = lerEstadoCompleto(uuid);

        DadosPersistidosInconsistentesException erro = assertThrows(DadosPersistidosInconsistentesException.class,
                () -> adapter.buscarPorId(new OcorrenciaId(uuid)));

        assertEquals(uuid, erro.getOcorrenciaId());
        assertEquals("\t", consultaRepository.buscarPorId(new OcorrenciaId(uuid)).orElseThrow().descricao());
        assertEquals(antes, lerEstadoCompleto(uuid));
    }

    @Test
    void buscarPorIdRejeitaEnderecoQueExigiriaNormalizacaoSemOcultarRegistro() throws Exception {
        UUID uuid = inserirSintetica(DESCRICAO, " " + ENDERECO + " ", false);
        List<String> antes = lerEstadoCompleto(uuid);

        assertThrows(DadosPersistidosInconsistentesException.class,
                () -> adapter.buscarPorId(new OcorrenciaId(uuid)));

        assertEquals(antes, lerEstadoCompleto(uuid));
    }

    @Test
    void consultasProfissionaisLeemAvaliadaSemAlterarRepresentacoes() throws Exception {
        UUID uuid = inserirSintetica("  Descrição histórica  ", ENDERECO, true);

        var detalhe = consultaRepository.buscarPorId(new OcorrenciaId(uuid)).orElseThrow();
        var pagina = consultaRepository.listar(new PaginacaoOcorrencias(0, 20));
        var resumo = pagina.itens().stream().filter(item -> item.id().value().equals(uuid)).findFirst().orElseThrow();

        assertEquals("  Descrição histórica  ", detalhe.descricao());
        assertEquals(TELEFONE, detalhe.telefoneContato());
        assertEquals(StatusOcorrencia.AVALIADA, detalhe.status());
        assertEquals(REGISTRADA_EM, detalhe.registradaEm());
        assertEquals(detalhe.id(), resumo.id());
        assertEquals(detalhe.status(), resumo.status());
        assertEquals(detalhe.registradaEm(), resumo.registradaEm());
    }

    private UUID inserirSintetica(String descricao, String endereco, boolean avaliada) throws SQLException {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        UUID uuid = UUID.randomUUID();
        try (Connection connection = dataSource.getConnection()) {
            TestcontainersConfiguration.verificarConexao(container, connection);
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO ocorrencias (id, descricao, telefone_contato, latitude, longitude,
                                             endereco_informado, status, registrada_em, avaliacao_observacoes,
                                             avaliada_em, avaliador_issuer, avaliador_subject, avaliador_papel)
                    VALUES (?, ?, ?, -23.55, -46.63, ?, ?, CAST(? AS timestamptz), ?, CAST(? AS timestamptz), ?, ?, ?)
                    """)) {
                statement.setObject(1, uuid);
                statement.setString(2, descricao);
                statement.setString(3, TELEFONE);
                statement.setString(4, endereco);
                statement.setString(5, avaliada ? "AVALIADA" : "RECEBIDA");
                statement.setString(6, REGISTRADA_EM.toString());
                statement.setString(7, avaliada ? OBSERVACOES : null);
                statement.setString(8, avaliada ? AVALIADA_EM.toString() : null);
                statement.setString(9, avaliada ? ISSUER : null);
                statement.setString(10, avaliada ? SUBJECT : null);
                statement.setString(11, avaliada ? "REGULADOR" : null);
                assertEquals(1, statement.executeUpdate());
                connection.commit();
            } catch (SQLException erro) {
                connection.rollback();
                throw erro;
            }
        }
        idsConfirmados.add(uuid);
        return uuid;
    }

    private List<String> lerEstadoCompleto(UUID uuid) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            TestcontainersConfiguration.verificarConexao(container, connection);
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT row_to_json(o)::text, xmin::text, ctid::text FROM ocorrencias o WHERE id = ?
                    """)) {
                statement.setObject(1, uuid);
                try (ResultSet resultado = statement.executeQuery()) {
                    assertTrue(resultado.next());
                    List<String> estado = List.of(resultado.getString(1), resultado.getString(2), resultado.getString(3));
                    assertFalse(resultado.next());
                    return estado;
                }
            }
        }
    }

    private OcorrenciaJpaEntity salvarComFlushClearEConfirmar(Ocorrencia ocorrencia) throws SQLException {
        verificarBancoDescartavel();
        OcorrenciaJpaEntity lida = new TransactionTemplate(transactionManager).execute(status -> {
            adapter.save(ocorrencia);
            repository.flush();
            entityManager.clear();
            return repository.findById(ocorrencia.id().value()).orElseThrow();
        });
        idsConfirmados.add(ocorrencia.id().value());
        return lida;
    }

    private void assertConfirmadoEmOutraConexao(Ocorrencia esperada) throws SQLException {
        LinhaBanco linha = lerLinha(esperada.id().value());
        Localizacao localizacao = esperada.localizacao();

        assertEquals(esperada.id().value(), linha.id());
        assertEquals(esperada.descricao(), linha.descricao());
        assertEquals(esperada.telefoneContato(), linha.telefoneContato());
        assertEquals(localizacao.latitude().orElse(null), linha.latitude());
        assertEquals(localizacao.longitude().orElse(null), linha.longitude());
        assertEquals(localizacao.enderecoInformado().orElse(null), linha.enderecoInformado());
        assertEquals(esperada.status().name(), linha.status());
        assertEquals(esperada.registradaEm(), linha.registradaEm());
    }

    private static void assertViolacaoDeChavePrimaria(DataIntegrityViolationException erro) {
        Throwable causa = erro.getMostSpecificCause();
        SQLException sqlErro = assertInstanceOf(SQLException.class, causa, erro.toString());
        assertEquals(UNIQUE_VIOLATION, sqlErro.getSQLState(), sqlErro.getMessage());
        assertTrue(sqlErro.getMessage().contains("\"pk_ocorrencias\""), sqlErro.getMessage());
    }

    private LinhaBanco lerLinha(UUID id) throws SQLException {
        verificarBancoDescartavel();
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(SELECT_POR_ID)) {
            statement.setObject(1, id);
            try (ResultSet resultado = statement.executeQuery()) {
                assertTrue(resultado.next(), "Registro não encontrado: " + id);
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

    private int contarPorId(UUID id) throws SQLException {
        verificarBancoDescartavel();
        return contarPorIdEmOutraConexao(id);
    }

    private int contarPorIdEmOutraConexao(UUID id) {
        try (Connection connection = dataSource.getConnection();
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

    private void verificarBancoDescartavel() throws SQLException {
        String urlDoContainer = container.getJdbcUrl();

        assertTrue(container.isRunning());
        assertEquals(urlDoContainer, connectionDetails.getJdbcUrl());
        assertEquals(container.getUsername(), connectionDetails.getUsername());
        assertFalse(urlDoContainer.contains(":" + PORTA_BANCO_LOCAL + "/"));
        assertNotEquals(PORTA_BANCO_LOCAL, container.getFirstMappedPort());

        Map<ExposedPort, Ports.Binding[]> publicacoes = container
                .getContainerInfo().getNetworkSettings().getPorts().getBindings();
        assertFalse(publicacoes.isEmpty());
        publicacoes.forEach((porta, bindings) -> {
            assertNotNull(bindings);
            assertTrue(bindings.length > 0);
            for (Ports.Binding binding : bindings) {
                assertEquals(LOOPBACK, binding.getHostIp());
                assertEquals(String.valueOf(container.getFirstMappedPort()), binding.getHostPortSpec());
            }
        });

        try (Connection jdbc = dataSource.getConnection();
             Connection doFlyway = flyway.getConfiguration().getDataSource().getConnection()) {
            for (Connection connection : List.of(jdbc, doFlyway)) {
                assertEquals(urlDoContainer, connection.getMetaData().getURL());
                assertEquals(container.getDatabaseName(), consultarTexto(connection, "SELECT current_database()"));
                assertEquals(
                        container.getContainerId().substring(0, 12),
                        consultarTexto(connection, "SELECT RTRIM(pg_read_file('/etc/hostname'), E'\\n')")
                );
            }
        }
    }

    private static String consultarTexto(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultado = statement.executeQuery(sql)) {
            assertTrue(resultado.next());
            return resultado.getString(1);
        }
    }

    private static Ocorrencia ocorrencia(OcorrenciaId id, String descricao, Localizacao localizacao, Instant registradaEm) {
        return Ocorrencia.create(id, descricao, TELEFONE, localizacao, registradaEm);
    }
}
