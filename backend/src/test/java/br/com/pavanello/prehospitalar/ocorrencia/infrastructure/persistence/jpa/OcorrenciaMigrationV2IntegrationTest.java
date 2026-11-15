package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OcorrenciaMigrationV2IntegrationTest {

    private static final String IMAGEM = "postgres:17";
    private static final String LOOPBACK = "127.0.0.1";
    private static final int POSTGRES_PORT = 5432;
    private static final String LOCALIZACAO_MIGRATIONS = "classpath:db/migration";
    private static final String EMOJI = "😀";

    private static final List<String> COLUNAS_V1 = List.of(
            "id|uuid|NO|-|-|-",
            "descricao|text|NO|-|-|-",
            "telefone_contato|character varying|NO|16|-|-",
            "latitude|double precision|YES|-|-|-",
            "longitude|double precision|YES|-|-|-",
            "endereco_informado|text|YES|-|-|-",
            "status|character varying|NO|20|-|-",
            "registrada_em|timestamp with time zone|NO|-|6|-"
    );

    private static final List<String> COLUNAS_ADICIONADAS_NA_V2 = List.of(
            "avaliacao_observacoes|text|YES|-|-|-",
            "avaliada_em|timestamp with time zone|YES|-|6|-",
            "avaliador_issuer|text|YES|-|-|-",
            "avaliador_subject|text|YES|-|-|-",
            "avaliador_papel|text|YES|-|-|-"
    );

    private static final String CHECK_STATUS = "ck_ocorrencias_status";

    private static final List<String> CONSTRAINTS_ADICIONADAS_NA_V2 = List.of(
            "ck_ocorrencias_recebida_sem_avaliacao",
            "ck_ocorrencias_avaliada_com_avaliacao",
            "ck_ocorrencias_avaliacao_observacoes",
            "ck_ocorrencias_avaliador_issuer",
            "ck_ocorrencias_avaliador_subject",
            "ck_ocorrencias_avaliador_papel",
            "ck_ocorrencias_avaliada_em_finita",
            "ck_ocorrencias_avaliada_em_posterior_ao_registro"
    );

    private static final String SQL_COLUNAS = """
            SELECT column_name || '|' || data_type || '|' || is_nullable
                   || '|' || COALESCE(character_maximum_length::text, '-')
                   || '|' || COALESCE(datetime_precision::text, '-')
                   || '|' || COALESCE(column_default, '-')
            FROM information_schema.columns
            WHERE table_schema = current_schema() AND table_name = 'ocorrencias'
            ORDER BY ordinal_position
            """;

    private static final String SQL_CONSTRAINTS = """
            SELECT conname || '|' || contype::text || '|' || convalidated::text || '|' || pg_get_constraintdef(oid)
            FROM pg_constraint
            WHERE conrelid = 'ocorrencias'::regclass
            ORDER BY conname
            """;

    private static final String SQL_INDICES = """
            SELECT indexname || '|' || indexdef
            FROM pg_indexes
            WHERE schemaname = current_schema() AND tablename = 'ocorrencias'
            ORDER BY indexname
            """;

    private static final String SQL_HISTORICO_FLYWAY = """
            SELECT installed_rank || '|' || version || '|' || description || '|' || type || '|' || script
                   || '|' || checksum || '|' || installed_by || '|' || installed_on || '|' || success
            FROM flyway_schema_history
            ORDER BY installed_rank
            """;

    private static final String SQL_DADOS_V1 = """
            SELECT id::text, descricao, telefone_contato, latitude::text, longitude::text, endereco_informado,
                   status, TO_CHAR(registrada_em AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US'),
                   xmin::text, ctid::text
            FROM ocorrencias
            ORDER BY id
            """;

    private static final String SQL_CAMPOS_DE_AVALIACAO = """
            SELECT id::text, avaliacao_observacoes, avaliada_em::text, avaliador_issuer,
                   avaliador_subject, avaliador_papel
            FROM ocorrencias
            ORDER BY id
            """;

    private static final String INSERT_V1 = """
            INSERT INTO ocorrencias (id, descricao, telefone_contato, latitude, longitude,
                                     endereco_informado, status, registrada_em)
            VALUES (CAST(? AS uuid), ?, ?, CAST(? AS double precision), CAST(? AS double precision), ?, ?,
                    CAST(? AS timestamptz))
            """;

    private static final String INSERT_AVALIADA = """
            INSERT INTO ocorrencias (id, descricao, telefone_contato, endereco_informado, status, registrada_em,
                                     avaliacao_observacoes, avaliada_em, avaliador_issuer, avaliador_subject,
                                     avaliador_papel)
            VALUES (CAST(? AS uuid), 'Descrição sintética', '+5511999990000', 'Rua Sintética, 100', 'AVALIADA',
                    CAST('2026-01-01T12:00:00Z' AS timestamptz), 'Observação sintética',
                    CAST('2026-01-01T12:00:00Z' AS timestamptz), 'https://emissor.teste.invalid/realms/sintetico',
                    'sujeito-sintetico', 'REGULADOR')
            """;

    private static final List<String[]> OCORRENCIAS_SINTETICAS_V1 = List.of(
            new String[]{"00000000-0000-4000-8000-000000000001", "Descrição sintética com coordenadas",
                    "+5511999990001", "-23.55052", "-46.633308", null, "RECEBIDA", "2026-01-01T12:00:00.123456Z"},
            new String[]{"00000000-0000-4000-8000-000000000002", EMOJI.repeat(4000),
                    "+12", null, null, "Rua Sintética, 100 – Bloco B", "RECEBIDA", "2026-02-28T23:59:59.999999Z"},
            new String[]{"00000000-0000-4000-8000-000000000003", "Linha 1\n\tLinha 2  com espaço interno",
                    "+123456789012345", "90", "-180", "Avenida Sintética, 2000", "RECEBIDA",
                    "1999-12-31T23:59:59.000001Z"},
            new String[]{"00000000-0000-4000-8000-000000000004", "Descrição sintética mínima",
                    "+5511999990004", "0.1", "-0.1", null, "RECEBIDA", "2026-06-15T08:30:00Z"}
    );

    @Test
    void atualizaV1SemOcorrenciasParaV2() throws Exception {
        try (PostgreSQLContainer container = iniciarBancoDescartavel()) {
            Flyway somenteV1 = flywayComAlvo(container, "1");
            MigrateResult resultadoV1 = somenteV1.migrate();

            assertEquals(1, resultadoV1.migrationsExecuted);
            assertEquals("1", somenteV1.info().current().getVersion().getVersion());
            assertPendentes(flywayComAlvo(container, "latest"), List.of("2"));

            EstadoDoBanco antes = capturarEstado(container);
            assertEquals(COLUNAS_V1, antes.colunas());
            assertEquals(List.of(), antes.dados());
            assertEquals(1, antes.historico().size());

            Flyway completo = flywayComAlvo(container, "latest");
            MigrateResult resultadoV2 = completo.migrate();

            assertEquals(1, resultadoV2.migrationsExecuted);
            EstadoDoBanco depois = capturarEstado(container);
            assertUpgradeAditivo(antes, depois);
            assertEquals(List.of(), depois.dados());
            assertFlywayNaV2(completo);
            assertAceitaOcorrenciaAvaliadaSemConfirmar(container);
            assertReaplicacaoSemAlteracoes(container, depois);
        }
    }

    @Test
    void atualizaV1ComOcorrenciasParaV2PreservandoDadosAnteriores() throws Exception {
        try (PostgreSQLContainer container = iniciarBancoDescartavel()) {
            Flyway somenteV1 = flywayComAlvo(container, "1");
            assertEquals(1, somenteV1.migrate().migrationsExecuted);
            assertEquals("1", somenteV1.info().current().getVersion().getVersion());

            inserirOcorrenciasSinteticasNaV1(container);

            EstadoDoBanco antes = capturarEstado(container);
            assertEquals(COLUNAS_V1, antes.colunas());
            assertEquals(OCORRENCIAS_SINTETICAS_V1.size(), antes.dados().size());
            assertEquals(
                    OCORRENCIAS_SINTETICAS_V1.stream().map(linha -> Arrays.asList(linha).subList(0, 3)).toList(),
                    antes.dados().stream().map(linha -> linha.subList(0, 3)).toList()
            );

            Flyway completo = flywayComAlvo(container, "latest");
            assertEquals(1, completo.migrate().migrationsExecuted);

            EstadoDoBanco depois = capturarEstado(container);
            assertUpgradeAditivo(antes, depois);
            assertEquals(antes.dados(), depois.dados());
            assertTrue(depois.dados().stream().allMatch(linha -> "RECEBIDA".equals(linha.get(6))));
            assertEquals(
                    OCORRENCIAS_SINTETICAS_V1.stream()
                            .map(linha -> Arrays.asList(linha[0], null, null, null, null, null))
                            .toList(),
                    consultarTabela(container, SQL_CAMPOS_DE_AVALIACAO)
            );
            assertFlywayNaV2(completo);
            assertAceitaOcorrenciaAvaliadaSemConfirmar(container);
            assertEquals(depois.dados(), capturarEstado(container).dados());
            assertReaplicacaoSemAlteracoes(container, depois);
        }
    }

    private static PostgreSQLContainer iniciarBancoDescartavel() {
        PostgreSQLContainer container = new PostgreSQLContainer(IMAGEM)
                .withReuse(false)
                .withImagePullPolicy(imagem -> false)
                .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                        new PortBinding(Ports.Binding.bindIp(LOOPBACK), new ExposedPort(POSTGRES_PORT))
                ));
        container.start();
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        return container;
    }

    private static Flyway flywayComAlvo(PostgreSQLContainer container, String alvo) {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        Flyway flyway = Flyway.configure()
                .dataSource(container.getJdbcUrl(), container.getUsername(), container.getPassword())
                .locations(LOCALIZACAO_MIGRATIONS)
                .cleanDisabled(true)
                .target(alvo)
                .load();
        TestcontainersConfiguration.verificarDataSource(container, flyway.getConfiguration().getDataSource());
        return flyway;
    }

    private static void assertPendentes(Flyway flyway, List<String> versoes) {
        assertEquals(versoes, Arrays.stream(flyway.info().pending())
                .map(migration -> migration.getVersion().getVersion())
                .toList());
    }

    private static void assertUpgradeAditivo(EstadoDoBanco antes, EstadoDoBanco depois) {
        List<String> colunasEsperadas = new ArrayList<>(COLUNAS_V1);
        colunasEsperadas.addAll(COLUNAS_ADICIONADAS_NA_V2);
        assertEquals(colunasEsperadas, depois.colunas());

        Map<String, String> constraintsAntes = porNome(antes.constraints());
        Map<String, String> constraintsDepois = porNome(depois.constraints());
        assertEquals(10, constraintsAntes.size());
        assertEquals(constraintsAntes.size() + CONSTRAINTS_ADICIONADAS_NA_V2.size(), constraintsDepois.size());
        constraintsAntes.forEach((nome, definicao) -> {
            assertTrue(constraintsDepois.containsKey(nome), nome);
            if (!CHECK_STATUS.equals(nome)) {
                assertEquals(definicao, constraintsDepois.get(nome), nome);
            }
        });
        CONSTRAINTS_ADICIONADAS_NA_V2.forEach(nome -> {
            assertTrue(constraintsDepois.containsKey(nome), nome);
            assertTrue(constraintsDepois.get(nome).startsWith("c|true|CHECK"), constraintsDepois.get(nome));
        });
        assertTrue(constraintsAntes.get(CHECK_STATUS).contains("'RECEBIDA'"));
        assertFalse(constraintsAntes.get(CHECK_STATUS).contains("'AVALIADA'"));
        assertTrue(constraintsDepois.get(CHECK_STATUS).startsWith("c|true|CHECK"));
        assertTrue(constraintsDepois.get(CHECK_STATUS).contains("'RECEBIDA'"));
        assertTrue(constraintsDepois.get(CHECK_STATUS).contains("'AVALIADA'"));

        assertEquals(antes.indices(), depois.indices());
        assertEquals(1, depois.indices().size());
        assertTrue(depois.indices().getFirst().startsWith("pk_ocorrencias|"));

        assertEquals(1, antes.historico().size());
        assertEquals(2, depois.historico().size());
        assertEquals(antes.historico().getFirst(), depois.historico().getFirst());
        assertTrue(depois.historico().getFirst()
                .startsWith("1|1|create ocorrencias|SQL|V1__create_ocorrencias.sql|"));
        assertTrue(depois.historico().getFirst().endsWith("|true"));
        assertTrue(depois.historico().get(1)
                .startsWith("2|2|add avaliacao ocorrencias|SQL|V2__add_avaliacao_ocorrencias.sql|"));
        assertTrue(depois.historico().get(1).endsWith("|true"));
    }

    private static void assertFlywayNaV2(Flyway flyway) {
        MigrationInfo atual = flyway.info().current();
        assertNotNull(atual);
        assertEquals("2", atual.getVersion().getVersion());
        assertEquals(2, flyway.info().applied().length);
        assertEquals(0, flyway.info().pending().length);
        assertTrue(flyway.validateWithResult().validationSuccessful);

        MigrationInfo[] aplicadas = flyway.info().applied();
        assertNotNull(aplicadas[0].getChecksum());
        assertNotNull(aplicadas[1].getChecksum());
        assertNotEquals(aplicadas[0].getChecksum(), aplicadas[1].getChecksum());
    }

    private static void assertReaplicacaoSemAlteracoes(PostgreSQLContainer container, EstadoDoBanco esperado)
            throws SQLException {
        Flyway novamente = flywayComAlvo(container, "latest");
        MigrateResult resultado = novamente.migrate();

        assertEquals(0, resultado.migrationsExecuted);
        assertEquals(esperado, capturarEstado(container));
        assertFlywayNaV2(novamente);
    }

    private static void assertAceitaOcorrenciaAvaliadaSemConfirmar(PostgreSQLContainer container)
            throws SQLException {
        try (Connection connection = conectar(container)) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(INSERT_AVALIADA)) {
                statement.setString(1, UUID.randomUUID().toString());
                assertEquals(1, statement.executeUpdate());
            } finally {
                connection.rollback();
            }
        }
    }

    private static void inserirOcorrenciasSinteticasNaV1(PostgreSQLContainer container) throws SQLException {
        try (Connection connection = conectar(container)) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(INSERT_V1)) {
                for (String[] ocorrencia : OCORRENCIAS_SINTETICAS_V1) {
                    for (int i = 0; i < ocorrencia.length; i++) {
                        statement.setString(i + 1, ocorrencia[i]);
                    }
                    assertEquals(1, statement.executeUpdate());
                }
                connection.commit();
            } catch (SQLException erro) {
                connection.rollback();
                throw erro;
            }
        }
    }

    private static EstadoDoBanco capturarEstado(PostgreSQLContainer container) throws SQLException {
        return new EstadoDoBanco(
                consultarColuna(container, SQL_COLUNAS),
                consultarColuna(container, SQL_CONSTRAINTS),
                consultarColuna(container, SQL_INDICES),
                consultarColuna(container, SQL_HISTORICO_FLYWAY),
                consultarTabela(container, SQL_DADOS_V1)
        );
    }

    private static Map<String, String> porNome(List<String> constraints) {
        Map<String, String> porNome = new LinkedHashMap<>();
        for (String constraint : constraints) {
            int separador = constraint.indexOf('|');
            porNome.put(constraint.substring(0, separador), constraint.substring(separador + 1));
        }
        return porNome;
    }

    private static List<String> consultarColuna(PostgreSQLContainer container, String sql) throws SQLException {
        return consultarTabela(container, sql).stream().map(List::getFirst).toList();
    }

    private static List<List<String>> consultarTabela(PostgreSQLContainer container, String sql)
            throws SQLException {
        List<List<String>> linhas = new ArrayList<>();
        try (Connection connection = conectar(container);
             Statement statement = connection.createStatement();
             ResultSet resultado = statement.executeQuery(sql)) {
            int colunas = resultado.getMetaData().getColumnCount();
            while (resultado.next()) {
                List<String> linha = new ArrayList<>(colunas);
                for (int i = 1; i <= colunas; i++) {
                    linha.add(resultado.getString(i));
                }
                linhas.add(linha);
            }
        }
        return linhas;
    }

    private static Connection conectar(PostgreSQLContainer container) throws SQLException {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        Connection connection = DriverManager.getConnection(
                container.getJdbcUrl(), container.getUsername(), container.getPassword());
        TestcontainersConfiguration.verificarConexao(container, connection);
        return connection;
    }

    private record EstadoDoBanco(
            List<String> colunas,
            List<String> constraints,
            List<String> indices,
            List<String> historico,
            List<List<String>> dados
    ) {
    }
}
