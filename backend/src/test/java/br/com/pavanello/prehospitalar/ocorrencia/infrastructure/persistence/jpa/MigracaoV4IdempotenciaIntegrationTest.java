package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MigracaoV4IdempotenciaIntegrationTest {

    private static final String HASH_VALIDO = "0123456789abcdef".repeat(4);
    private static final String SQLSTATE_UNICIDADE = "23505";
    private static final String SQLSTATE_CHAVE_ESTRANGEIRA = "23503";
    private static final String SQLSTATE_CHECK = "23514";
    private static final String SQLSTATE_TEXTO_LONGO_DEMAIS = "22001";

    private static PostgreSQLContainer container;

    @BeforeAll
    static void iniciarBancoDescartavel() {
        container = new PostgreSQLContainer("postgres:17")
                .withReuse(false)
                .withCreateContainerCmdModifier(comando -> comando.getHostConfig().withPortBindings(
                        new PortBinding(Ports.Binding.bindIp("127.0.0.1"), new ExposedPort(5432))));
        container.start();
        TestcontainersConfiguration.verificarContainerDescartavel(container);
    }

    @AfterAll
    static void encerrarBancoDescartavel() {
        container.stop();
    }

    @BeforeEach
    void recriarSchemaVazio() throws SQLException {
        try (Connection conexao = conectar(); Statement comando = conexao.createStatement()) {
            comando.execute("DROP SCHEMA public CASCADE");
            comando.execute("CREATE SCHEMA public");
        }
    }

    @Test
    void migracaoSobreSchemaV3PreservaIntegralmenteOsDadosExistentes() throws Exception {
        flyway("3").migrate();
        semear();
        List<String> linhasAntes = linhasDeOcorrencias();
        List<String> colunasAntes = colunas("ocorrencias");
        assertEquals(3, linhasAntes.size());
        assertFalse(tabelaExiste("ocorrencia_idempotencias"));

        flyway(null).migrate();

        assertEquals(linhasAntes, linhasDeOcorrencias());
        assertEquals(colunasAntes, colunas("ocorrencias"));
        assertTrue(tabelaExiste("ocorrencia_idempotencias"));
        assertEquals(0, contar("SELECT COUNT(*) FROM ocorrencia_idempotencias"));
        assertEquals("4", escalar("SELECT MAX(version::int)::text FROM flyway_schema_history WHERE success"));
        flyway(null).validate();
    }

    @Test
    void migracaoEhAditivaNaoAlteraAsMigrationsAnterioresENaoPreencheChavesRetroativamente() throws Exception {
        flyway("3").migrate();
        List<String> historicoAntes = historico();

        flyway(null).migrate();

        List<String> historicoDepois = historico();
        assertEquals(historicoAntes, historicoDepois.subList(0, historicoAntes.size()));
        assertEquals(historicoAntes.size() + 1, historicoDepois.size());
        assertEquals(0, contar("SELECT COUNT(*) FROM ocorrencia_idempotencias"));
    }

    @Test
    void tabelaPossuiSomenteChaveVersaoHashHashEReferenciaSemPayloadBruto() throws Exception {
        flyway(null).migrate();

        assertEquals(Set.of("chave", "versao_hash", "hash_comando", "ocorrencia_id"),
                Set.copyOf(colunas("ocorrencia_idempotencias")));
    }

    @Test
    void chaveEhUnicaComRestricaoImediataEChaveEstrangeiraEhDiferidaAteOCommit() throws Exception {
        flyway(null).migrate();

        assertEquals("p|false|false", restricao("pk_ocorrencia_idempotencias"));
        assertEquals("u|false|false", restricao("uk_ocorrencia_idempotencias_ocorrencia_id"));
        assertEquals("f|true|true", restricao("fk_ocorrencia_idempotencias_ocorrencia"));
    }

    @Test
    void duplicidadeDeChaveEhRejeitadaImediatamenteEOnConflictDoNothingNaoAfetaLinhas() throws Exception {
        flyway(null).migrate();
        UUID ocorrencia = inserirOcorrencia();
        UUID outraOcorrencia = inserirOcorrencia();
        UUID chave = UUID.randomUUID();

        try (Connection conexao = conectar()) {
            conexao.setAutoCommit(false);
            assertEquals(1, reservar(conexao, chave, ocorrencia, "ON CONFLICT (chave) DO NOTHING"));
            assertEquals(0, reservar(conexao, chave, outraOcorrencia, "ON CONFLICT (chave) DO NOTHING"));
            SQLException duplicada = assertThrows(SQLException.class,
                    () -> reservar(conexao, chave, outraOcorrencia, ""));
            assertEquals(SQLSTATE_UNICIDADE, duplicada.getSQLState());
            conexao.rollback();
        }
        assertEquals(0, contar("SELECT COUNT(*) FROM ocorrencia_idempotencias"));
    }

    @Test
    void integridadeReferencialImpedeReservaOrfaEExclusaoDeOcorrenciaReservada() throws Exception {
        flyway(null).migrate();

        SQLException orfa = assertThrows(SQLException.class, () -> {
            try (Connection conexao = conectar()) {
                conexao.setAutoCommit(false);
                reservar(conexao, UUID.randomUUID(), UUID.randomUUID(), "");
                conexao.commit();
            }
        });
        assertEquals(SQLSTATE_CHAVE_ESTRANGEIRA, orfa.getSQLState());

        UUID ocorrencia = inserirOcorrencia();
        try (Connection conexao = conectar()) {
            conexao.setAutoCommit(false);
            reservar(conexao, UUID.randomUUID(), ocorrencia, "");
            conexao.commit();
        }
        SQLException exclusao = assertThrows(SQLException.class, () -> {
            try (Connection conexao = conectar(); PreparedStatement comando = conexao.prepareStatement(
                    "DELETE FROM ocorrencias WHERE id = ?")) {
                comando.setObject(1, ocorrencia);
                comando.executeUpdate();
            }
        });
        assertEquals(SQLSTATE_CHAVE_ESTRANGEIRA, exclusao.getSQLState());
        assertEquals(1, contar("SELECT COUNT(*) FROM ocorrencias WHERE id = '" + ocorrencia + "'"));
    }

    @Test
    void restricoesRejeitamHashForaDoFormatoEVersaoNaoPositiva() throws Exception {
        flyway(null).migrate();
        UUID ocorrencia = inserirOcorrencia();

        for (String[] invalido : new String[][]{
                {"1", "ABCDEF" + "0".repeat(58)},
                {"1", "0".repeat(63)},
                {"1", "0".repeat(65)},
                {"1", "g".repeat(64)},
                {"0", HASH_VALIDO},
                {"-1", HASH_VALIDO}}) {
            SQLException violacao = assertThrows(SQLException.class, () -> {
                try (Connection conexao = conectar(); PreparedStatement comando = conexao.prepareStatement("""
                        INSERT INTO ocorrencia_idempotencias (chave, versao_hash, hash_comando, ocorrencia_id)
                        VALUES (?, ?, ?, ?)
                        """)) {
                    comando.setObject(1, UUID.randomUUID());
                    comando.setInt(2, Integer.parseInt(invalido[0]));
                    comando.setString(3, invalido[1]);
                    comando.setObject(4, ocorrencia);
                    comando.executeUpdate();
                }
            });
            assertTrue(Set.of(SQLSTATE_CHECK, SQLSTATE_TEXTO_LONGO_DEMAIS).contains(violacao.getSQLState()),
                    violacao.getSQLState());
        }
    }

    @Test
    void umaOcorrenciaPossuiNoMaximoUmaChave() throws Exception {
        flyway(null).migrate();
        UUID ocorrencia = inserirOcorrencia();
        try (Connection conexao = conectar()) {
            reservar(conexao, UUID.randomUUID(), ocorrencia, "");
        }

        SQLException segunda = assertThrows(SQLException.class, () -> {
            try (Connection conexao = conectar()) {
                reservar(conexao, UUID.randomUUID(), ocorrencia, "");
            }
        });

        assertEquals(SQLSTATE_UNICIDADE, segunda.getSQLState());
    }

    private void semear() throws SQLException {
        try (Connection conexao = conectar(); Statement comando = conexao.createStatement()) {
            comando.execute("""
                    INSERT INTO ocorrencias (id, descricao, telefone_contato, endereco_informado, status, registrada_em)
                    VALUES ('00000000-0000-4000-8000-000000000001', 'Ocorrência só com endereço',
                            '+5511999990001', 'Rua Sintética, 1', 'RECEBIDA', '2026-01-01T10:00:00.123456Z')
                    """);
            comando.execute("""
                    INSERT INTO ocorrencias (id, descricao, telefone_contato, latitude, longitude, endereco_informado,
                            status, registrada_em, precisao_metros, origem_coordenadas, origem_endereco,
                            endereco_confirmado, dispositivo_no_local)
                    VALUES ('00000000-0000-4000-8000-000000000002', 'Ocorrência com metadados',
                            '+5511999990002', -23.55, -46.63, 'Rua Sintética, 2', 'RECEBIDA',
                            '2026-01-02T10:00:00.654321Z', 12.5, 'DISPOSITIVO', 'SUGESTAO', TRUE, TRUE)
                    """);
            comando.execute("""
                    INSERT INTO ocorrencias (id, descricao, telefone_contato, latitude, longitude, status,
                            registrada_em, avaliacao_observacoes, avaliada_em, avaliador_issuer,
                            avaliador_subject, avaliador_papel)
                    VALUES ('00000000-0000-4000-8000-000000000003', 'Ocorrência avaliada',
                            '+5511999990003', 1.5, 2.5, 'AVALIADA', '2026-01-03T10:00:00Z',
                            'Observação sintética', '2026-01-03T10:05:00Z', 'https://emissor.teste.invalid',
                            'sujeito-sintetico', 'REGULADOR')
                    """);
        }
    }

    private UUID inserirOcorrencia() throws SQLException {
        UUID id = UUID.randomUUID();
        try (Connection conexao = conectar(); PreparedStatement comando = conexao.prepareStatement("""
                INSERT INTO ocorrencias (id, descricao, telefone_contato, endereco_informado, status, registrada_em)
                VALUES (?, 'Ocorrência sintética', '+5511999990009', 'Rua Sintética, 9', 'RECEBIDA', now())
                """)) {
            comando.setObject(1, id);
            comando.executeUpdate();
        }
        return id;
    }

    private static int reservar(Connection conexao, UUID chave, UUID ocorrencia, String clausulaDeConflito)
            throws SQLException {
        try (PreparedStatement comando = conexao.prepareStatement("""
                INSERT INTO ocorrencia_idempotencias (chave, versao_hash, hash_comando, ocorrencia_id)
                VALUES (?, 1, ?, ?) %s
                """.formatted(clausulaDeConflito))) {
            comando.setObject(1, chave);
            comando.setString(2, HASH_VALIDO);
            comando.setObject(3, ocorrencia);
            return comando.executeUpdate();
        }
    }

    private List<String> linhasDeOcorrencias() throws SQLException {
        return lista("SELECT row_to_json(o)::text FROM ocorrencias o ORDER BY o.id");
    }

    private List<String> colunas(String tabela) throws SQLException {
        return lista("SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' "
                + "AND table_name = '" + tabela + "' ORDER BY ordinal_position");
    }

    private List<String> historico() throws SQLException {
        return lista("SELECT version || ':' || checksum FROM flyway_schema_history ORDER BY installed_rank");
    }

    private String restricao(String nome) throws SQLException {
        return escalar("SELECT contype::text || '|' || condeferrable || '|' || condeferred "
                + "FROM pg_constraint WHERE conname = '" + nome + "'");
    }

    private boolean tabelaExiste(String tabela) throws SQLException {
        return contar("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public' "
                + "AND table_name = '" + tabela + "'") == 1;
    }

    private int contar(String sql) throws SQLException {
        return Integer.parseInt(escalar(sql));
    }

    private String escalar(String sql) throws SQLException {
        List<String> valores = lista(sql);
        assertEquals(1, valores.size());
        return valores.getFirst();
    }

    private List<String> lista(String sql) throws SQLException {
        try (Connection conexao = conectar();
             Statement comando = conexao.createStatement();
             ResultSet resultado = comando.executeQuery(sql)) {
            List<String> valores = new ArrayList<>();
            while (resultado.next()) {
                valores.add(resultado.getString(1));
            }
            return valores;
        }
    }

    private Flyway flyway(String versaoAlvo) {
        var configuracao = Flyway.configure()
                .dataSource(container.getJdbcUrl(), container.getUsername(), container.getPassword())
                .locations("classpath:db/migration");
        if (versaoAlvo != null) {
            configuracao.target(versaoAlvo);
        }
        return configuracao.load();
    }

    private static Connection conectar() throws SQLException {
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
}
