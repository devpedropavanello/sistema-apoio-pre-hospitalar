package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.Ports;
import jakarta.persistence.EntityManagerFactory;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OcorrenciaSchemaIntegrationTest {

    private static final String LOOPBACK = "127.0.0.1";
    private static final int PORTA_BANCO_LOCAL = 5433;
    private static final String EMOJI = "😀";

    private static final List<String> COLUNAS = List.of(
            "id", "descricao", "telefone_contato", "latitude", "longitude",
            "endereco_informado", "status", "registrada_em"
    );

    private static final String INSERT = """
            INSERT INTO ocorrencias (id, descricao, telefone_contato, latitude, longitude,
                                     endereco_informado, status, registrada_em)
            VALUES (CAST(? AS uuid), ?, ?, ?, ?, ?, ?, CAST(? AS timestamptz))
            """;

    private static final String DELETE_POR_ID = "DELETE FROM ocorrencias WHERE id = ?";

    private static final String CHECK_DESCRICAO = "ck_ocorrencias_descricao";
    private static final String CHECK_TELEFONE = "ck_ocorrencias_telefone_contato";
    private static final String CHECK_STATUS = "ck_ocorrencias_status";
    private static final String CHECK_PAR = "ck_ocorrencias_coordenadas_em_par";
    private static final String CHECK_LATITUDE = "ck_ocorrencias_latitude";
    private static final String CHECK_LONGITUDE = "ck_ocorrencias_longitude";
    private static final String CHECK_ENDERECO = "ck_ocorrencias_endereco_informado";
    private static final String CHECK_LOCALIZACAO = "ck_ocorrencias_localizacao_obrigatoria";
    private static final String CHECK_REGISTRADA_EM = "ck_ocorrencias_registrada_em_finita";
    private static final List<String> CHECKS_DE_AVALIACAO = List.of(
            "ck_ocorrencias_recebida_sem_avaliacao",
            "ck_ocorrencias_avaliada_com_avaliacao",
            "ck_ocorrencias_avaliacao_observacoes",
            "ck_ocorrencias_avaliador_issuer",
            "ck_ocorrencias_avaliador_subject",
            "ck_ocorrencias_avaliador_papel",
            "ck_ocorrencias_avaliada_em_finita",
            "ck_ocorrencias_avaliada_em_posterior_ao_registro"
    );

    private static final String NOT_NULL = "23502";
    private static final String CHECK_VIOLATION = "23514";
    private static final String UNIQUE_VIOLATION = "23505";
    private static final String STRING_TOO_LONG = "22001";
    private static final String INVALID_BYTE_SEQUENCE = "22021";
    private static final String NUL = Character.toString(0);

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private JdbcConnectionDetails connectionDetails;

    private final List<UUID> idsConfirmados = new ArrayList<>();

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

    @Test
    void migrationsV1EV2ForamAplicadasERegistradasNoFlyway() throws Exception {
        assertEquals(2, flyway.info().applied().length);
        assertEquals(0, flyway.info().pending().length);
        assertEquals("2", flyway.info().current().getVersion().getVersion());
        assertTrue(flyway.validateWithResult().validationSuccessful);

        List<String> historico = consultarLinhas(
                "SELECT version || '|' || description || '|' || type || '|' || success "
                        + "FROM flyway_schema_history ORDER BY installed_rank"
        );
        assertEquals(List.of(
                "1|create ocorrencias|SQL|true",
                "2|add avaliacao ocorrencias|SQL|true"
        ), historico);
    }

    @Test
    void hibernateValidaOMapeamentoContraOSchema() {
        assertEquals("validate", entityManagerFactory.getProperties().get("hibernate.hbm2ddl.auto"));
        assertEquals(
                OcorrenciaJpaEntity.class.getName(),
                entityManagerFactory.getMetamodel().entity(OcorrenciaJpaEntity.class).getJavaType().getName()
        );
    }

    @Test
    void tabelaPossuiColunasTiposENulabilidadeEsperados() throws Exception {
        List<String> colunas = consultarLinhas("""
                SELECT column_name || '|' || data_type || '|' || is_nullable
                       || '|' || COALESCE(character_maximum_length::text, '-')
                       || '|' || COALESCE(datetime_precision::text, '-')
                FROM information_schema.columns
                WHERE table_schema = current_schema() AND table_name = 'ocorrencias'
                ORDER BY ordinal_position
                """);

        assertEquals(List.of(
                "id|uuid|NO|-|-",
                "descricao|text|NO|-|-",
                "telefone_contato|character varying|NO|16|-",
                "latitude|double precision|YES|-|-",
                "longitude|double precision|YES|-|-",
                "endereco_informado|text|YES|-|-",
                "status|character varying|NO|20|-",
                "registrada_em|timestamp with time zone|NO|-|6",
                "avaliacao_observacoes|text|YES|-|-",
                "avaliada_em|timestamp with time zone|YES|-|6",
                "avaliador_issuer|text|YES|-|-",
                "avaliador_subject|text|YES|-|-",
                "avaliador_papel|text|YES|-|-"
        ), colunas);
    }

    @Test
    void tabelaPossuiChavePrimariaEConstraintsNomeadas() throws Exception {
        assertEquals(
                List.of("pk_ocorrencias|id"),
                consultarLinhas("""
                        SELECT c.conname || '|' || a.attname
                        FROM pg_constraint c
                        JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
                        WHERE c.conrelid = 'ocorrencias'::regclass AND c.contype = 'p'
                        """)
        );
        assertEquals(
                Stream.concat(Stream.of(
                        CHECK_PAR, CHECK_DESCRICAO, CHECK_ENDERECO, CHECK_LATITUDE, CHECK_LOCALIZACAO,
                        CHECK_LONGITUDE, CHECK_REGISTRADA_EM, CHECK_STATUS, CHECK_TELEFONE
                ), CHECKS_DE_AVALIACAO.stream()).sorted().toList(),
                consultarLinhas("""
                        SELECT conname FROM pg_constraint
                        WHERE conrelid = 'ocorrencias'::regclass AND contype = 'c'
                        """).stream().sorted().toList()
        );
        assertEquals(
                List.of("pk_ocorrencias"),
                consultarLinhas("SELECT indexname FROM pg_indexes WHERE tablename = 'ocorrencias'")
        );
    }

    @Test
    void aceitaLimitesDeTamanhoComPontosDeCodigoUnicode() throws Exception {
        String descricao = EMOJI.repeat(4000);
        String endereco = EMOJI.repeat(500);

        UUID id = inserir(linha("descricao", descricao, "endereco_informado", endereco));

        assertEquals(
                List.of("4000|500"),
                consultarPorId(
                        "SELECT CHAR_LENGTH(descricao) || '|' || CHAR_LENGTH(endereco_informado) "
                                + "FROM ocorrencias WHERE id = ?",
                        id
                )
        );
        assertEquals(
                List.of(descricao),
                consultarPorId("SELECT descricao FROM ocorrencias WHERE id = ?", id)
        );
    }

    @Test
    void aceitaCoordenadasNoLimiteEEmZero() throws Exception {
        assertAceita(linha("latitude", 0.0, "longitude", 0.0, "endereco_informado", null));
        assertAceita(linha("latitude", 90.0, "longitude", 180.0, "endereco_informado", null));
        assertAceita(linha("latitude", -90.0, "longitude", -180.0, "endereco_informado", null));
        assertAceita(linha("latitude", 10.5, "longitude", -20.5));
    }

    @Test
    void aceitaApenasEnderecoOuApenasCoordenadas() throws Exception {
        assertAceita(linha("latitude", null, "longitude", null, "endereco_informado", "Rua Sintética, 100"));
        assertAceita(linha("latitude", -23.5, "longitude", -46.6, "endereco_informado", null));
    }

    @Test
    void aceitaTelefonesNosLimitesDoFormato() throws Exception {
        assertAceita(linha("telefone_contato", "+12"));
        assertAceita(linha("telefone_contato", "+123456789012345"));
    }

    @Test
    void aceitaInstanteComSeisCasasDecimais() throws Exception {
        UUID id = inserir(linha("registrada_em", "2026-01-01T12:00:00.123456Z"));

        assertEquals(
                List.of("123456"),
                consultarPorId(
                        "SELECT TO_CHAR(registrada_em AT TIME ZONE 'UTC', 'US') FROM ocorrencias WHERE id = ?",
                        id
                )
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("violacoes")
    void rejeitaLinhaInvalida(String cenario, Object[] sobrescritas, String sqlState, String trecho) throws Exception {
        SQLException erro = tentarInserir(linha(sobrescritas));

        assertNotNull(erro, cenario);
        assertEquals(sqlState, erro.getSQLState(), erro.getMessage());
        assertTrue(erro.getMessage().contains(trecho), erro.getMessage());
    }

    @Test
    void postgresqlRejeitaNulNaDescricaoSemConfirmarRegistro() throws Exception {
        assertNulRejeitadoPeloPostgresql("descricao", "Texto antes" + NUL + "texto depois");
    }

    @Test
    void postgresqlRejeitaNulNoEnderecoInformadoSemConfirmarRegistro() throws Exception {
        assertNulRejeitadoPeloPostgresql("endereco_informado", "Rua" + NUL + "Sintética, 100");
    }

    private void assertNulRejeitadoPeloPostgresql(String coluna, String valorComNul) throws SQLException {
        verificarBancoDescartavel();
        Map<String, Object> rejeitada = linha(coluna, valorComNul);
        UUID idRejeitado = UUID.fromString((String) rejeitada.get("id"));
        assertTrue(valorComNul.indexOf('\0') >= 0);

        SQLException erro = null;
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                executarInsert(connection, rejeitada);
            } catch (SQLException falha) {
                erro = falha;
            } finally {
                connection.rollback();
            }
        }

        assertNotNull(erro, coluna);
        assertEquals(INVALID_BYTE_SEQUENCE, erro.getSQLState(), erro.getMessage());
        assertTrue(erro.getMessage().contains("0x00"), erro.getMessage());
        assertFalse(erro.getMessage().contains("ck_ocorrencias"), erro.getMessage());
        assertEquals(0, contarPorIdEmConexaoIndependente(idRejeitado));
        assertEquals(List.of(), consultarPorId("SELECT id::text FROM ocorrencias WHERE id = ?", idRejeitado));

        Map<String, Object> valida = linha();
        UUID idValido = inserir(valida);
        assertNotEquals(idRejeitado, idValido);
        assertEquals(1, contarPorIdEmConexaoIndependente(idValido));
        assertEquals(0, contarPorIdEmConexaoIndependente(idRejeitado));
        assertTrue(idsConfirmados.contains(idValido));
        assertFalse(idsConfirmados.contains(idRejeitado));
    }

    private int contarPorIdEmConexaoIndependente(UUID id) throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                container.getJdbcUrl(), container.getUsername(), container.getPassword())) {
            TestcontainersConfiguration.verificarConexao(container, connection);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT COUNT(*) FROM ocorrencias WHERE id = ?")) {
                statement.setObject(1, id);
                try (ResultSet resultado = statement.executeQuery()) {
                    assertTrue(resultado.next());
                    return resultado.getInt(1);
                }
            }
        }
    }

    @Test
    void rejeitaIdentificadorDuplicado() throws Exception {
        String id = UUID.randomUUID().toString();
        inserir(linha("id", id));

        SQLException erro = tentarInserir(linha("id", id));

        assertNotNull(erro);
        assertEquals(UNIQUE_VIOLATION, erro.getSQLState());
        assertTrue(erro.getMessage().contains("\"pk_ocorrencias\""), erro.getMessage());
    }

    static Stream<Arguments> violacoes() {
        return Stream.of(
                check("descricao com 4001 pontos de código", CHECK_DESCRICAO, "descricao", EMOJI.repeat(4001)),
                check("descricao vazia", CHECK_DESCRICAO, "descricao", ""),
                check("descricao somente espaços", CHECK_DESCRICAO, "descricao", "   "),

                check("endereço com 501 pontos de código", CHECK_ENDERECO, "endereco_informado", EMOJI.repeat(501)),
                check("endereço vazio com coordenadas", CHECK_ENDERECO,
                        "latitude", 1.0, "longitude", 1.0, "endereco_informado", ""),
                check("endereço somente espaços com coordenadas", CHECK_ENDERECO,
                        "latitude", 1.0, "longitude", 1.0, "endereco_informado", "   "),

                check("somente latitude com endereço", CHECK_PAR, "latitude", 1.0),
                check("somente longitude com endereço", CHECK_PAR, "longitude", 1.0),

                check("latitude acima do limite", CHECK_LATITUDE, "latitude", 90.000001, "longitude", 0.0),
                check("latitude abaixo do limite", CHECK_LATITUDE, "latitude", -90.000001, "longitude", 0.0),
                check("longitude acima do limite", CHECK_LONGITUDE, "latitude", 0.0, "longitude", 180.000001),
                check("longitude abaixo do limite", CHECK_LONGITUDE, "latitude", 0.0, "longitude", -180.000001),

                check("latitude NaN", CHECK_LATITUDE, "latitude", Double.NaN, "longitude", 0.0),
                check("latitude infinita positiva", CHECK_LATITUDE,
                        "latitude", Double.POSITIVE_INFINITY, "longitude", 0.0),
                check("latitude infinita negativa", CHECK_LATITUDE,
                        "latitude", Double.NEGATIVE_INFINITY, "longitude", 0.0),
                check("longitude NaN", CHECK_LONGITUDE, "latitude", 0.0, "longitude", Double.NaN),
                check("longitude infinita positiva", CHECK_LONGITUDE,
                        "latitude", 0.0, "longitude", Double.POSITIVE_INFINITY),
                check("longitude infinita negativa", CHECK_LONGITUDE,
                        "latitude", 0.0, "longitude", Double.NEGATIVE_INFINITY),

                check("sem coordenadas e sem endereço", CHECK_LOCALIZACAO, "endereco_informado", null),

                check("telefone sem sinal de mais", CHECK_TELEFONE, "telefone_contato", "5511999990000"),
                check("telefone com código iniciado em zero", CHECK_TELEFONE, "telefone_contato", "+0123456"),
                check("telefone com um único dígito", CHECK_TELEFONE, "telefone_contato", "+1"),
                check("telefone com espaços", CHECK_TELEFONE, "telefone_contato", "+55 11 99999"),
                check("telefone com letras", CHECK_TELEFONE, "telefone_contato", "+55a1199999999"),
                check("telefone com quebra de linha final", CHECK_TELEFONE, "telefone_contato", "+5511\n"),
                Arguments.of("telefone com 17 caracteres", new Object[]{"telefone_contato", "+1234567890123456"},
                        STRING_TOO_LONG, "character varying(16)"),

                check("status desconhecido", CHECK_STATUS, "status", "EM_ATENDIMENTO"),
                check("status em minúsculas", CHECK_STATUS, "status", "recebida"),
                check("status vazio", CHECK_STATUS, "status", ""),

                check("instante positivo infinito", CHECK_REGISTRADA_EM, "registrada_em", "infinity"),
                check("instante negativo infinito", CHECK_REGISTRADA_EM, "registrada_em", "-infinity"),

                notNull("id"),
                notNull("descricao"),
                notNull("telefone_contato"),
                notNull("status"),
                notNull("registrada_em")
        );
    }

    private static Arguments check(String cenario, String constraint, Object... sobrescritas) {
        return Arguments.of(cenario, sobrescritas, CHECK_VIOLATION, "\"" + constraint + "\"");
    }

    private static Arguments notNull(String coluna) {
        return Arguments.of("coluna " + coluna + " nula", new Object[]{coluna, null}, NOT_NULL,
                "column \"" + coluna + "\"");
    }

    private static Map<String, Object> linha(Object... sobrescritas) {
        Map<String, Object> linha = new HashMap<>();
        linha.put("id", UUID.randomUUID().toString());
        linha.put("descricao", "Descrição sintética da ocorrência");
        linha.put("telefone_contato", "+5511999990000");
        linha.put("latitude", null);
        linha.put("longitude", null);
        linha.put("endereco_informado", "Rua Sintética, 100");
        linha.put("status", "RECEBIDA");
        linha.put("registrada_em", "2026-01-01T12:00:00Z");
        for (int i = 0; i < sobrescritas.length; i += 2) {
            linha.put((String) sobrescritas[i], sobrescritas[i + 1]);
        }
        return linha;
    }

    private void assertAceita(Map<String, Object> linha) throws SQLException {
        SQLException erro = tentarInserir(linha);

        assertNull(erro, () -> String.valueOf(linha));
    }

    private UUID inserir(Map<String, Object> linha) throws SQLException {
        verificarBancoDescartavel();
        UUID id = UUID.fromString((String) linha.get("id"));
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            executarInsert(connection, linha);
            connection.commit();
        }
        idsConfirmados.add(id);
        return id;
    }

    private SQLException tentarInserir(Map<String, Object> linha) throws SQLException {
        verificarBancoDescartavel();
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                executarInsert(connection, linha);
                return null;
            } catch (SQLException erro) {
                return erro;
            } finally {
                connection.rollback();
            }
        }
    }

    private static void executarInsert(Connection connection, Map<String, Object> linha) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
            for (int i = 0; i < COLUNAS.size(); i++) {
                String coluna = COLUNAS.get(i);
                Object valor = linha.get(coluna);
                boolean decimal = coluna.equals("latitude") || coluna.equals("longitude");
                if (valor == null) {
                    statement.setNull(i + 1, decimal ? Types.DOUBLE : Types.VARCHAR);
                } else {
                    statement.setObject(i + 1, valor);
                }
            }
            statement.executeUpdate();
        }
    }

    private List<String> consultarLinhas(String sql) throws SQLException {
        List<String> linhas = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultado = statement.executeQuery(sql)) {
            while (resultado.next()) {
                linhas.add(resultado.getString(1));
            }
        }
        return linhas;
    }

    private List<String> consultarPorId(String sql, UUID id) throws SQLException {
        List<String> linhas = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            try (ResultSet resultado = statement.executeQuery()) {
                while (resultado.next()) {
                    linhas.add(resultado.getString(1));
                }
            }
        }
        return linhas;
    }

    private static String consultarTexto(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultado = statement.executeQuery(sql)) {
            assertTrue(resultado.next());
            return resultado.getString(1);
        }
    }
}
