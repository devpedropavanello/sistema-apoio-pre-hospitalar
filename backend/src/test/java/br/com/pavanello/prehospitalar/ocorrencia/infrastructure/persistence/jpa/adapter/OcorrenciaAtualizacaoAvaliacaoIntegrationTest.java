package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemCoordenadas;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemEndereco;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.FlushModeType;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.Transaction;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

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
class OcorrenciaAtualizacaoAvaliacaoIntegrationTest {

    private static final String EMOJI = "😀";
    private static final String TELEFONE = "+5511999990000";
    private static final String DESCRICAO = "  Descrição original sintética 😀  ";
    private static final String DESCRICAO_ALTERADA = "Descrição alterada pendente sintética 😀";
    private static final String ENDERECO = "Rua Sintética, 100";
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");
    private static final Instant AVALIADA_EM = Instant.parse("2026-01-01T12:30:00.654321Z");
    private static final String OBSERVACOES = "Observação sintética " + EMOJI + "\ncom conteúdo interno";
    private static final String ISSUER = "https://emissor.teste/realms/sintetico";
    private static final String SUBJECT = "sujeito-sintetico";
    private static final String CHECK_VIOLATION = "23514";
    private static final String READ_ONLY_SQL_TRANSACTION = "25006";

    private static final String ESTADO_FISICO = """
            SELECT row_to_json(o)::text, xmin::text, ctid::text FROM ocorrencias o WHERE id = ?
            """;
    private static final String SELECT_COMPLETO = """
            SELECT id, descricao, telefone_contato, latitude, longitude, endereco_informado, status, registrada_em,
                   avaliacao_observacoes, avaliada_em, avaliador_issuer, avaliador_subject, avaliador_papel,
                   TO_CHAR(avaliada_em AT TIME ZONE 'UTC', 'US') AS microssegundos_avaliacao
            FROM ocorrencias WHERE id = ?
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

    record Linha(
            UUID id,
            String descricao,
            String telefoneContato,
            Double latitude,
            Double longitude,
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
        Linha dadosOriginais() {
            return new Linha(id, descricao, telefoneContato, latitude, longitude, enderecoInformado, null,
                    registradaEm, null, null, null, null, null, null);
        }
    }

    @AfterEach
    void removerRegistrosCriados() throws SQLException {
        if (idsCriados.isEmpty()) {
            return;
        }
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
    void atualizaRecebidaGravandoStatusEOsCincoCamposAposCommit() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        Ocorrencia avaliada = avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);

        Boolean atualizou = emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(avaliada));

        assertEquals(Boolean.TRUE, atualizou);
        assertAvaliacaoPersistida(recebida.id().value(), OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);
    }

    @Test
    void preservaIntegralmenteOsDadosOriginaisDaOcorrencia() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        Linha antes = lerLinha(recebida.id().value());

        emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(
                avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));

        Linha depois = lerLinha(recebida.id().value());
        assertEquals(antes.dadosOriginais(), depois.dadosOriginais());
        assertEquals(recebida.descricao(), depois.descricao());
        assertEquals(recebida.registradaEm(), depois.registradaEm());
    }

    @Test
    void avaliarOcorrenciaPreservaLocalizacaoEMetadadosPersistidos() throws Exception {
        Localizacao comMetadados = Localizacao.create(0.0, 0.0, ENDERECO, 0.0, OrigemCoordenadas.DISPOSITIVO,
                OrigemEndereco.SUGESTAO_CORRIGIDA, false, true);
        Ocorrencia recebida = Ocorrencia.reconstituir(OcorrenciaId.generate(), DESCRICAO, TELEFONE, comMetadados,
                StatusOcorrencia.RECEBIDA, REGISTRADA_EM, null);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> adapter.save(recebida));
        idsCriados.add(recebida.id().value());
        Ocorrencia antes = emTransacao(() -> adapter.buscarPorId(recebida.id()).orElseThrow());
        assertEquals(comMetadados, antes.localizacao());

        Boolean atualizou = emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(
                avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));

        assertEquals(Boolean.TRUE, atualizou);
        Ocorrencia depois = emTransacao(() -> adapter.buscarPorId(recebida.id()).orElseThrow());
        assertEquals(StatusOcorrencia.AVALIADA, depois.status());
        assertEquals(comMetadados, depois.localizacao());
        assertEquals(Boolean.FALSE, depois.localizacao().enderecoConfirmado().orElseThrow());
        assertEquals(0.0, depois.localizacao().precisaoMetros().orElseThrow());
    }

    @Test
    void retornaFalsoParaUuidInexistenteSemCriarLinha() throws Exception {
        Ocorrencia inexistente = avaliar(recebida(OcorrenciaId.generate()), OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);

        Boolean atualizou = emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(inexistente));

        assertEquals(Boolean.FALSE, atualizou);
        assertEquals(0, contar(inexistente.id().value()));
    }

    @Test
    void tentativaRepetidaSobreAvaliadaRetornaFalsoEPreservaAvaliacaoVencedora() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(
                avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));
        List<String> estadoVencedor = lerEstadoFisico(uuid);

        Ocorrencia concorrente = avaliar(recebida, "Outra observação", "https://outro.emissor",
                "outro-sujeito", AVALIADA_EM.plusSeconds(60));
        Boolean segunda = emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(concorrente));
        Boolean repetida = emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(
                avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));

        assertEquals(Boolean.FALSE, segunda);
        assertEquals(Boolean.FALSE, repetida);
        assertEquals(estadoVencedor, lerEstadoFisico(uuid));
        assertAvaliacaoPersistida(uuid, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);
    }

    @Test
    void preservaIssuerLongoSubjectOpacoEUnicodeSuplementarSemNormalizar() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        String issuerLongo = " https://Emissor.Teste/Realms/" + EMOJI.repeat(5000) + "/Fim ";
        String subjectOpaco = " \tSuJeItO Opaco " + EMOJI.repeat(200) + " \n";
        String observacoes = EMOJI.repeat(3999) + "Z";
        Ocorrencia avaliada = avaliar(recebida, observacoes, issuerLongo, subjectOpaco, AVALIADA_EM);

        assertEquals(Boolean.TRUE, emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(avaliada)));

        assertAvaliacaoPersistida(recebida.id().value(), observacoes, issuerLongo, subjectOpaco, AVALIADA_EM);
        Ocorrencia reconstituida = emTransacao(() -> adapter.buscarPorId(recebida.id()).orElseThrow());
        assertNotNull(reconstituida);
        assertEquals(avaliada.avaliacao().orElseThrow(), reconstituida.avaliacao().orElseThrow());
        assertEquals(StatusOcorrencia.AVALIADA, reconstituida.status());
    }

    @Test
    void preservaInstanteExatoComPrecisaoDeMicrossegundos() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        Instant limite = Instant.parse("2026-01-01T12:30:00.999999Z");

        emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(
                avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, limite)));

        Linha linha = lerLinha(recebida.id().value());
        assertEquals(limite, linha.avaliadaEm());
        assertEquals("999999", linha.microssegundosAvaliacao());
    }

    @Test
    void rejeitaAgregadoInvalidoParaEscritaSemTocarNaLinha() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        List<String> antes = lerEstadoFisico(uuid);
        Ocorrencia comNanossegundos = avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM.plusNanos(999));

        assertThrows(IllegalArgumentException.class,
                () -> emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(comNanossegundos)));
        assertThrows(IllegalArgumentException.class,
                () -> emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(recebida)));

        assertEquals(antes, lerEstadoFisico(uuid));
    }

    @Test
    void exigeTransacaoExistenteENaoEscreveSemEla() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        List<String> antes = lerEstadoFisico(uuid);
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());

        assertThrows(IllegalTransactionStateException.class, () -> adapter.atualizarAvaliacaoSeRecebida(
                avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));

        assertEquals(antes, lerEstadoFisico(uuid));
    }

    @Test
    void transacaoSomenteLeituraPropagaFalhaTecnicaSemEscrever() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        List<String> antes = lerEstadoFisico(uuid);
        TransactionTemplate somenteLeitura = new TransactionTemplate(transactionManager);
        somenteLeitura.setReadOnly(true);

        DataAccessException erro = assertThrows(DataAccessException.class,
                () -> somenteLeitura.execute(status -> adapter.atualizarAvaliacaoSeRecebida(
                        avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM))));

        SQLException causa = assertInstanceOf(SQLException.class, erro.getMostSpecificCause(), erro.toString());
        assertEquals(READ_ONLY_SQL_TRANSACTION, causa.getSQLState());
        assertEquals(antes, lerEstadoFisico(uuid));
    }

    @Test
    void violacaoDeConstraintPropagaComoFalhaTecnicaSemGravacaoParcial() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        List<String> antes = lerEstadoFisico(uuid);
        Instant registroAnterior = REGISTRADA_EM.minusSeconds(3600);
        Ocorrencia divergente = Ocorrencia.reconstituir(recebida.id(), recebida.descricao(), TELEFONE,
                recebida.localizacao(), StatusOcorrencia.AVALIADA, registroAnterior,
                AvaliacaoOcorrencia.create(OBSERVACOES, AutorAvaliacao.create(ISSUER, SUBJECT),
                        registroAnterior.plusSeconds(60)));

        DataIntegrityViolationException erro = assertThrows(DataIntegrityViolationException.class,
                () -> emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(divergente)));

        SQLException causa = assertInstanceOf(SQLException.class, erro.getMostSpecificCause(), erro.toString());
        assertEquals(CHECK_VIOLATION, causa.getSQLState());
        assertTrue(causa.getMessage().contains("ck_ocorrencias_avaliada_em_posterior_ao_registro"));
        assertEquals(antes, lerEstadoFisico(uuid));
    }

    @Test
    void atualizacaoNaoConfirmadaFicaInvisivelEOCommitPublicaTodosOsCampos() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        List<String> antes = lerEstadoFisico(uuid);

        emTransacao(() -> {
            assertTrue(adapter.atualizarAvaliacaoSeRecebida(
                    avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));
            assertEquals(antes, lerEstadoFisicoSemExcecaoVerificada(uuid));
            assertRecebidaSemAvaliacao(lerLinhaSemExcecaoVerificada(uuid));
            return null;
        });

        assertAvaliacaoPersistida(uuid, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);
    }

    @Test
    void rollbackRestauraRecebidaComTodosOsCamposDeAvaliacaoNulos() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        List<String> antes = lerEstadoFisico(uuid);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertTrue(adapter.atualizarAvaliacaoSeRecebida(
                    avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));
            status.setRollbackOnly();
        });

        assertEquals(antes, lerEstadoFisico(uuid));
        assertRecebidaSemAvaliacao(lerLinha(uuid));
    }

    @Test
    void executaUmaUnicaInstrucaoSemCarregarEntidade() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        Statistics estatisticas = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        boolean estavaHabilitada = estatisticas.isStatisticsEnabled();
        estatisticas.setStatisticsEnabled(true);
        estatisticas.clear();
        try {
            emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(
                    avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));

            assertEquals(1, estatisticas.getPrepareStatementCount());
            assertEquals(0, estatisticas.getEntityLoadCount());
            assertEquals(0, estatisticas.getEntityInsertCount());
            assertEquals(0, estatisticas.getEntityUpdateCount());
        } finally {
            estatisticas.clear();
            estatisticas.setStatisticsEnabled(estavaHabilitada);
        }
    }

    @Test
    void leituraPosteriorNaMesmaTransacaoNaoRetornaEntidadeObsoleta() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        Ocorrencia avaliada = avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);

        Ocorrencia relida = emTransacao(() -> {
            Ocorrencia carregada = adapter.buscarPorId(recebida.id()).orElseThrow();
            assertEquals(StatusOcorrencia.RECEBIDA, carregada.status());
            assertTrue(adapter.atualizarAvaliacaoSeRecebida(carregada.avaliar(avaliada.avaliacao().orElseThrow())));
            return adapter.buscarPorId(recebida.id()).orElseThrow();
        });

        assertNotNull(relida);
        assertEquals(StatusOcorrencia.AVALIADA, relida.status());
        assertEquals(avaliada.avaliacao().orElseThrow(), relida.avaliacao().orElseThrow());
    }

    @ParameterizedTest
    @EnumSource(FlushModeType.class)
    void criacaoPendenteNaMesmaTransacaoEhEnviadaAntesDaAtualizacao(FlushModeType modo) throws Exception {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        Ocorrencia recebida = recebida(OcorrenciaId.generate());
        Ocorrencia avaliada = avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);
        idsCriados.add(recebida.id().value());

        Ocorrencia relida = emTransacaoComFlush(modo, status -> {
            adapter.save(recebida);
            assertTrue(adapter.atualizarAvaliacaoSeRecebida(avaliada));
            return adapter.buscarPorId(recebida.id()).orElseThrow();
        });

        assertNotNull(relida);
        assertEquals(StatusOcorrencia.AVALIADA, relida.status());
        assertEquals(avaliada.avaliacao().orElseThrow(), relida.avaliacao().orElseThrow());
        assertAvaliacaoPersistida(recebida.id().value(), OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);
    }

    @ParameterizedTest
    @EnumSource(FlushModeType.class)
    void alteracaoPendenteDaMesmaOcorrenciaEhPersistidaJuntoComAAvaliacao(FlushModeType modo) throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        Ocorrencia naoRelacionada = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        List<String> estadoNaoRelacionada = lerEstadoFisico(naoRelacionada.id().value());
        Ocorrencia avaliada = avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);

        Ocorrencia relida = emTransacaoComFlush(modo, status -> {
            OcorrenciaJpaEntity carregada = repository.findById(uuid).orElseThrow();
            assertSame(carregada, entityManager.merge(comDescricao(carregada, DESCRICAO_ALTERADA)));

            assertTrue(adapter.atualizarAvaliacaoSeRecebida(avaliada));

            assertFalse(entityManager.contains(carregada));
            return adapter.buscarPorId(recebida.id()).orElseThrow();
        });

        assertNotNull(relida);
        assertEquals(StatusOcorrencia.AVALIADA, relida.status());
        assertEquals(DESCRICAO_ALTERADA, relida.descricao());
        assertEquals(avaliada.avaliacao().orElseThrow(), relida.avaliacao().orElseThrow());
        assertAvaliacaoPersistida(uuid, DESCRICAO_ALTERADA, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);
        assertEquals(estadoNaoRelacionada, lerEstadoFisico(naoRelacionada.id().value()));
    }

    @ParameterizedTest
    @EnumSource(FlushModeType.class)
    void atualizacaoSemLinhaAfetadaNaoDescartaAlteracaoPendenteDaOcorrencia(FlushModeType modo) throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(
                avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));
        Ocorrencia concorrente = avaliar(recebida, "Outra observação", "https://outro.emissor",
                "outro-sujeito", AVALIADA_EM.plusSeconds(60));

        Ocorrencia relida = emTransacaoComFlush(modo, status -> {
            OcorrenciaJpaEntity carregada = repository.findById(uuid).orElseThrow();
            assertEquals(StatusOcorrencia.AVALIADA, carregada.getStatus());
            entityManager.merge(comDescricao(carregada, DESCRICAO_ALTERADA));

            assertFalse(adapter.atualizarAvaliacaoSeRecebida(concorrente));

            assertFalse(entityManager.contains(carregada));
            return adapter.buscarPorId(recebida.id()).orElseThrow();
        });

        assertNotNull(relida);
        assertEquals(DESCRICAO_ALTERADA, relida.descricao());
        assertEquals(StatusOcorrencia.AVALIADA, relida.status());
        assertAvaliacaoPersistida(uuid, DESCRICAO_ALTERADA, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);
    }

    @ParameterizedTest
    @EnumSource(FlushModeType.class)
    void sincronizaAlteracoesPendentesDeOutrasOcorrenciasSemConfirmarNemDesanexar(FlushModeType modo)
            throws Exception {
        Ocorrencia alvo = criarRecebidaConfirmada();
        Ocorrencia outraConfirmada = criarRecebidaConfirmada();
        Ocorrencia outraPendente = recebida(OcorrenciaId.generate());
        UUID uuidOutra = outraConfirmada.id().value();
        UUID uuidPendente = outraPendente.id().value();
        idsCriados.add(uuidPendente);

        emTransacaoComFlush(modo, status -> {
            OcorrenciaJpaEntity gerenciada = repository.findById(uuidOutra).orElseThrow();
            entityManager.merge(comDescricao(gerenciada, DESCRICAO_ALTERADA));
            adapter.save(outraPendente);

            assertTrue(adapter.atualizarAvaliacaoSeRecebida(
                    avaliar(alvo, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));

            assertEquals(DESCRICAO_ALTERADA, descricaoNaConexaoDaTransacao(uuidOutra));
            assertEquals(DESCRICAO, descricaoNaConexaoDaTransacao(uuidPendente));
            assertEquals(DESCRICAO, lerLinhaSemExcecaoVerificada(uuidOutra).descricao());
            assertEquals(0, contarSemExcecaoVerificada(uuidPendente));
            assertTrue(entityManager.contains(gerenciada));
            assertSame(gerenciada, repository.findById(uuidOutra).orElseThrow());
            return null;
        });

        assertAvaliacaoPersistida(alvo.id().value(), OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);
        Linha outra = lerLinha(uuidOutra);
        assertRecebidaSemAvaliacao(outra);
        assertEquals(DESCRICAO_ALTERADA, outra.descricao());
        assertRecebidaSemAvaliacao(lerLinha(uuidPendente));
    }

    @ParameterizedTest
    @EnumSource(FlushModeType.class)
    void rollbackAposSincronizacaoNaoConfirmaAlteracoesPendentesNemAvaliacao(FlushModeType modo)
            throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        Ocorrencia pendente = recebida(OcorrenciaId.generate());
        UUID uuidPendente = pendente.id().value();
        idsCriados.add(uuidPendente);
        List<String> antes = lerEstadoFisico(uuid);

        emTransacaoComFlush(modo, status -> {
            OcorrenciaJpaEntity carregada = repository.findById(uuid).orElseThrow();
            entityManager.merge(comDescricao(carregada, DESCRICAO_ALTERADA));
            adapter.save(pendente);

            assertTrue(adapter.atualizarAvaliacaoSeRecebida(
                    avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));

            assertEquals(DESCRICAO_ALTERADA, descricaoNaConexaoDaTransacao(uuid));
            assertEquals(DESCRICAO, descricaoNaConexaoDaTransacao(uuidPendente));
            status.setRollbackOnly();
            return null;
        });

        assertEquals(antes, lerEstadoFisico(uuid));
        assertRecebidaSemAvaliacao(lerLinha(uuid));
        assertEquals(DESCRICAO, lerLinha(uuid).descricao());
        assertEquals(0, contar(uuidPendente));
    }

    @ParameterizedTest
    @EnumSource(FlushModeType.class)
    void falhaDeConstraintNaSincronizacaoImpedeAtualizacaoEDesfazTodaATransacao(FlushModeType modo)
            throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        Ocorrencia pendente = recebida(OcorrenciaId.generate());
        UUID uuidPendente = pendente.id().value();
        idsCriados.add(uuidPendente);
        List<String> antes = lerEstadoFisico(uuid);

        DataIntegrityViolationException erro = assertThrows(DataIntegrityViolationException.class,
                () -> emTransacaoComFlush(modo, status -> {
                    adapter.save(pendente);
                    OcorrenciaJpaEntity carregada = repository.findById(uuid).orElseThrow();
                    entityManager.merge(comDescricao(carregada, "   "));
                    return adapter.atualizarAvaliacaoSeRecebida(
                            avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM));
                }));

        SQLException causa = assertInstanceOf(SQLException.class, erro.getMostSpecificCause(), erro.toString());
        assertEquals(CHECK_VIOLATION, causa.getSQLState());
        assertTrue(causa.getMessage().contains("ck_ocorrencias_descricao"));
        assertEquals(antes, lerEstadoFisico(uuid));
        assertRecebidaSemAvaliacao(lerLinha(uuid));
        assertEquals(0, contar(uuidPendente));
    }

    @Test
    void naoDescartaNemDesanexaOutrasEntidadesDoContexto() throws Exception {
        Ocorrencia alvo = criarRecebidaConfirmada();
        Ocorrencia outraConfirmada = criarRecebidaConfirmada();
        Ocorrencia outraPendente = recebida(OcorrenciaId.generate());
        idsCriados.add(outraPendente.id().value());

        emTransacao(() -> {
            OcorrenciaJpaEntity gerenciada = repository.findById(outraConfirmada.id().value()).orElseThrow();
            adapter.save(outraPendente);
            OcorrenciaJpaEntity pendente = repository.findById(outraPendente.id().value()).orElseThrow();

            assertTrue(adapter.atualizarAvaliacaoSeRecebida(
                    avaliar(alvo, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));

            assertTrue(entityManager.contains(gerenciada));
            assertTrue(entityManager.contains(pendente));
            assertSame(gerenciada, repository.findById(outraConfirmada.id().value()).orElseThrow());
            return null;
        });

        assertAvaliacaoPersistida(alvo.id().value(), OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);
        assertRecebidaSemAvaliacao(lerLinha(outraConfirmada.id().value()));
        assertRecebidaSemAvaliacao(lerLinha(outraPendente.id().value()));
    }

    @Test
    void atualizacaoOrmDeImagemAnteriorAAvaliacaoNaoEscreveStatusNemCamposDaAvaliacao() throws Exception {
        Ocorrencia recebida = criarRecebidaConfirmada();
        UUID uuid = recebida.id().value();
        emTransacao(() -> adapter.atualizarAvaliacaoSeRecebida(
                avaliar(recebida, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM)));
        List<String> instrucoes = new ArrayList<>();
        SessionFactory sessionFactory = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class);

        UnaryOperator<String> registrarInstrucao = sql -> {
            instrucoes.add(sql);
            return sql;
        };

        try (Session sessao = sessionFactory.withOptions().statementInspector(registrarInstrucao).openSession()) {
            sessao.doWork(connection -> TestcontainersConfiguration.verificarConexao(container, connection));
            Transaction transacao = sessao.beginTransaction();
            try {
                OcorrenciaJpaEntity carregada = sessao.find(OcorrenciaJpaEntity.class, uuid);
                assertEquals(StatusOcorrencia.AVALIADA, carregada.getStatus());
                OcorrenciaJpaEntity imagemAnterior = new OcorrenciaJpaEntity(uuid, DESCRICAO_ALTERADA, TELEFONE,
                        carregada.getLatitude(), carregada.getLongitude(), ENDERECO, StatusOcorrencia.RECEBIDA,
                        REGISTRADA_EM);
                assertSame(carregada, sessao.merge(imagemAnterior));
                instrucoes.clear();

                sessao.flush();

                assertEquals(1, instrucoes.size(), instrucoes.toString());
                assertEquals(Set.of("descricao", "endereco_informado", "latitude", "longitude", "telefone_contato"),
                        colunasAtualizadas(instrucoes.getFirst()), instrucoes.getFirst());
                Linha naTransacao = sessao.doReturningWork(connection -> lerLinhaSemFecharConexao(connection, uuid));
                assertEquals("AVALIADA", naTransacao.status());
                assertEquals(OBSERVACOES, naTransacao.avaliacaoObservacoes());
                assertEquals(AVALIADA_EM, naTransacao.avaliadaEm());
                assertEquals(ISSUER, naTransacao.avaliadorIssuer());
                assertEquals(SUBJECT, naTransacao.avaliadorSubject());
                assertEquals("REGULADOR", naTransacao.avaliadorPapel());
                assertEquals(DESCRICAO_ALTERADA, naTransacao.descricao());
            } finally {
                transacao.rollback();
            }
        }

        assertAvaliacaoPersistida(uuid, OBSERVACOES, ISSUER, SUBJECT, AVALIADA_EM);
    }

    @Test
    void insercaoInicialContinuaGravandoRecebidaComCamposDeAvaliacaoNulos() throws Exception {
        Ocorrencia recebida = recebida(OcorrenciaId.generate());
        idsCriados.add(recebida.id().value());
        Statistics estatisticas = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        boolean estavaHabilitada = estatisticas.isStatisticsEnabled();
        estatisticas.setStatisticsEnabled(true);
        estatisticas.clear();
        try {
            TestcontainersConfiguration.verificarContainerDescartavel(container);
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> adapter.save(recebida));

            assertEquals(1, estatisticas.getEntityInsertCount());
            assertEquals(0, estatisticas.getEntityUpdateCount());
        } finally {
            estatisticas.clear();
            estatisticas.setStatisticsEnabled(estavaHabilitada);
        }
        Linha linha = lerLinha(recebida.id().value());
        assertRecebidaSemAvaliacao(linha);
        assertEquals(DESCRICAO, linha.descricao());
        assertEquals(REGISTRADA_EM, linha.registradaEm());
    }

    private static Set<String> colunasAtualizadas(String sql) {
        String normalizado = sql.replaceAll("\\s+", " ").trim().toLowerCase();
        assertTrue(normalizado.startsWith("update ocorrencias set "), sql);
        int inicio = "update ocorrencias set ".length();
        int fim = normalizado.indexOf(" where ");
        assertTrue(fim > inicio, sql);
        return Arrays.stream(normalizado.substring(inicio, fim).split(","))
                .map(atribuicao -> atribuicao.split("=")[0].trim())
                .collect(Collectors.toSet());
    }

    private Ocorrencia criarRecebidaConfirmada() throws SQLException {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        Ocorrencia recebida = recebida(OcorrenciaId.generate());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> adapter.save(recebida));
        idsCriados.add(recebida.id().value());
        assertRecebidaSemAvaliacao(lerLinha(recebida.id().value()));
        return recebida;
    }

    private static Ocorrencia recebida(OcorrenciaId id) {
        return Ocorrencia.reconstituir(id, DESCRICAO, TELEFONE, Localizacao.create(-23.55052, -46.633308, ENDERECO),
                StatusOcorrencia.RECEBIDA, REGISTRADA_EM, null);
    }

    static Ocorrencia avaliar(Ocorrencia recebida, String observacoes, String issuer, String subject,
            Instant avaliadaEm) {
        return recebida.avaliar(AvaliacaoOcorrencia.create(
                observacoes, AutorAvaliacao.create(issuer, subject), avaliadaEm));
    }

    private <T> T emTransacao(Supplier<T> acao) {
        return new TransactionTemplate(transactionManager).execute(status -> acao.get());
    }

    private <T> T emTransacaoComFlush(FlushModeType modo, TransactionCallback<T> acao) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            FlushModeType original = entityManager.getFlushMode();
            try {
                entityManager.setFlushMode(modo);
                assertEquals(modo, entityManager.getFlushMode());
                return acao.doInTransaction(status);
            } finally {
                entityManager.setFlushMode(original);
            }
        });
    }

    static OcorrenciaJpaEntity comDescricao(OcorrenciaJpaEntity atual, String descricao) {
        return new OcorrenciaJpaEntity(atual.getId(), descricao, atual.getTelefoneContato(), atual.getLatitude(),
                atual.getLongitude(), atual.getEnderecoInformado(), atual.getStatus(), atual.getRegistradaEm(),
                atual.getAvaliacaoObservacoes(), atual.getAvaliadaEm(), atual.getAvaliadorIssuer(),
                atual.getAvaliadorSubject(), atual.getAvaliadorPapel());
    }

    private String descricaoNaConexaoDaTransacao(UUID uuid) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT descricao FROM ocorrencias WHERE id = ?")) {
            assertTrue(DataSourceUtils.isConnectionTransactional(connection, dataSource));
            assertEquals(pidDoContextoDePersistencia(), pidDaConexao(connection));
            statement.setObject(1, uuid);
            try (ResultSet resultado = statement.executeQuery()) {
                assertTrue(resultado.next(), "Registro não sincronizado na transação corrente");
                String descricao = resultado.getString(1);
                assertFalse(resultado.next());
                return descricao;
            }
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private int pidDoContextoDePersistencia() {
        FlushModeType modo = entityManager.getFlushMode();
        try {
            entityManager.setFlushMode(FlushModeType.COMMIT);
            return ((Number) entityManager.createNativeQuery("SELECT pg_backend_pid()").getSingleResult()).intValue();
        } finally {
            entityManager.setFlushMode(modo);
        }
    }

    private static int pidDaConexao(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_backend_pid()");
             ResultSet resultado = statement.executeQuery()) {
            assertTrue(resultado.next());
            return resultado.getInt(1);
        }
    }

    private int contarSemExcecaoVerificada(UUID uuid) {
        try {
            return contar(uuid);
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        }
    }

    private void assertAvaliacaoPersistida(UUID uuid, String observacoes, String issuer, String subject,
            Instant avaliadaEm) throws SQLException {
        assertAvaliacaoPersistida(uuid, DESCRICAO, observacoes, issuer, subject, avaliadaEm);
    }

    private void assertAvaliacaoPersistida(UUID uuid, String descricao, String observacoes, String issuer,
            String subject, Instant avaliadaEm) throws SQLException {
        Linha linha = lerLinha(uuid);
        assertEquals("AVALIADA", linha.status());
        assertEquals(observacoes, linha.avaliacaoObservacoes());
        assertEquals(avaliadaEm, linha.avaliadaEm());
        assertEquals(issuer, linha.avaliadorIssuer());
        assertEquals(subject, linha.avaliadorSubject());
        assertEquals("REGULADOR", linha.avaliadorPapel());
        assertEquals(descricao, linha.descricao());
        assertEquals(TELEFONE, linha.telefoneContato());
        assertEquals(-23.55052, linha.latitude());
        assertEquals(-46.633308, linha.longitude());
        assertEquals(ENDERECO, linha.enderecoInformado());
        assertEquals(REGISTRADA_EM, linha.registradaEm());
    }

    static void assertRecebidaSemAvaliacao(Linha linha) {
        assertEquals("RECEBIDA", linha.status());
        assertNull(linha.avaliacaoObservacoes());
        assertNull(linha.avaliadaEm());
        assertNull(linha.avaliadorIssuer());
        assertNull(linha.avaliadorSubject());
        assertNull(linha.avaliadorPapel());
    }

    private Connection conexaoIndependente() throws SQLException {
        Connection connection = dataSource.getConnection();
        TestcontainersConfiguration.verificarConexao(container, connection);
        return connection;
    }

    private int contar(UUID uuid) throws SQLException {
        try (Connection connection = conexaoIndependente();
             PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM ocorrencias WHERE id = ?")) {
            statement.setObject(1, uuid);
            try (ResultSet resultado = statement.executeQuery()) {
                assertTrue(resultado.next());
                return resultado.getInt(1);
            }
        }
    }

    private List<String> lerEstadoFisico(UUID uuid) {
        return lerEstadoFisicoSemExcecaoVerificada(uuid);
    }

    private List<String> lerEstadoFisicoSemExcecaoVerificada(UUID uuid) {
        try (Connection connection = conexaoIndependente();
             PreparedStatement statement = connection.prepareStatement(ESTADO_FISICO)) {
            statement.setObject(1, uuid);
            try (ResultSet resultado = statement.executeQuery()) {
                assertTrue(resultado.next());
                List<String> estado = List.of(resultado.getString(1), resultado.getString(2), resultado.getString(3));
                assertFalse(resultado.next());
                return estado;
            }
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        }
    }

    private Linha lerLinha(UUID uuid) throws SQLException {
        return lerLinha(conexaoIndependente(), uuid);
    }

    private Linha lerLinhaSemExcecaoVerificada(UUID uuid) {
        try {
            return lerLinha(uuid);
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        }
    }

    static Linha lerLinha(Connection connection, UUID uuid) throws SQLException {
        try (connection) {
            return lerLinhaSemFecharConexao(connection, uuid);
        }
    }

    static Linha lerLinhaSemFecharConexao(Connection connection, UUID uuid) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT_COMPLETO)) {
            statement.setObject(1, uuid);
            try (ResultSet resultado = statement.executeQuery()) {
                assertTrue(resultado.next(), "Registro não encontrado");
                OffsetDateTime avaliadaEm = resultado.getObject("avaliada_em", OffsetDateTime.class);
                Linha linha = new Linha(
                        resultado.getObject("id", UUID.class),
                        resultado.getString("descricao"),
                        resultado.getString("telefone_contato"),
                        resultado.getObject("latitude", Double.class),
                        resultado.getObject("longitude", Double.class),
                        resultado.getString("endereco_informado"),
                        resultado.getString("status"),
                        resultado.getObject("registrada_em", OffsetDateTime.class).toInstant(),
                        resultado.getString("avaliacao_observacoes"),
                        avaliadaEm == null ? null : avaliadaEm.toInstant(),
                        resultado.getString("avaliador_issuer"),
                        resultado.getString("avaliador_subject"),
                        resultado.getString("avaliador_papel"),
                        resultado.getString("microssegundos_avaliacao")
                );
                assertFalse(resultado.next());
                return linha;
            }
        }
    }
}
