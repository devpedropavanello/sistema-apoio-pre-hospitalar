package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemEndereco;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OcorrenciaMigrationV3IntegrationTest {

    private static final String IMAGEM = "postgres:17";
    private static final String LOOPBACK = "127.0.0.1";
    private static final int POSTGRES_PORT = 5432;
    private static final String LOCALIZACAO_MIGRATIONS = "classpath:db/migration";
    private static final String CHECK_VIOLATION = "23514";

    private static final List<String> COLUNAS_ADICIONADAS_NA_V3 = List.of(
            "precisao_metros|double precision|YES|-|-|-",
            "origem_coordenadas|character varying|YES|16|-|-",
            "origem_endereco|character varying|YES|24|-|-",
            "endereco_confirmado|boolean|YES|-|-|-",
            "dispositivo_no_local|boolean|YES|-|-|-"
    );

    private static final List<String> CONSTRAINTS_ADICIONADAS_NA_V3 = List.of(
            "ck_ocorrencias_precisao_metros",
            "ck_ocorrencias_origem_coordenadas",
            "ck_ocorrencias_origem_endereco",
            "ck_ocorrencias_origem_coordenadas_exige_coordenadas",
            "ck_ocorrencias_origem_coordenadas_exige_dispositivo_no_local",
            "ck_ocorrencias_precisao_exige_origem_dispositivo",
            "ck_ocorrencias_origem_endereco_exige_endereco",
            "ck_ocorrencias_endereco_confirmado_exige_endereco",
            "ck_ocorrencias_dispositivo_fora_do_local"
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

    private static final String SQL_DADOS_ATE_V2 = """
            SELECT id::text, descricao, telefone_contato, latitude::text, longitude::text, endereco_informado,
                   status, TO_CHAR(registrada_em AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US'),
                   avaliacao_observacoes, avaliada_em::text, avaliador_issuer, avaliador_subject, avaliador_papel,
                   xmin::text, ctid::text
            FROM ocorrencias
            ORDER BY id
            """;

    private static final String SQL_METADADOS_PREENCHIDOS = """
            SELECT COUNT(*)::text FROM ocorrencias
            WHERE precisao_metros IS NOT NULL OR origem_coordenadas IS NOT NULL OR origem_endereco IS NOT NULL
               OR endereco_confirmado IS NOT NULL OR dispositivo_no_local IS NOT NULL
            """;

    private static final String INSERT_ATE_V2 = """
            INSERT INTO ocorrencias (id, descricao, telefone_contato, latitude, longitude, endereco_informado,
                                     status, registrada_em, avaliacao_observacoes, avaliada_em, avaliador_issuer,
                                     avaliador_subject, avaliador_papel)
            VALUES (CAST(? AS uuid), ?, ?, CAST(? AS double precision), CAST(? AS double precision), ?, ?,
                    CAST(? AS timestamptz), ?, CAST(? AS timestamptz), ?, ?, ?)
            """;

    private static final String INSERT_COM_METADADOS = """
            INSERT INTO ocorrencias (id, descricao, telefone_contato, latitude, longitude, endereco_informado,
                                     status, registrada_em, precisao_metros, origem_coordenadas, origem_endereco,
                                     endereco_confirmado, dispositivo_no_local)
            VALUES (CAST(? AS uuid), 'Descrição sintética', '+5511999990000', ?, ?, ?, 'RECEBIDA',
                    CAST('2026-01-01T12:00:00Z' AS timestamptz), ?, ?, ?, ?, ?)
            """;

    private static final List<String[]> OCORRENCIAS_SINTETICAS_ATE_V2 = List.of(
            new String[]{"00000000-0000-4000-8000-000000000001", "Descrição sintética com coordenadas",
                    "+5511999990001", "-23.55052", "-46.633308", null, "RECEBIDA", "2026-01-01T12:00:00.123456Z",
                    null, null, null, null, null},
            new String[]{"00000000-0000-4000-8000-000000000002", "Descrição sintética com endereço",
                    "+12", null, null, "Rua Sintética, 100 – Bloco B", "RECEBIDA", "2026-02-28T23:59:59.999999Z",
                    null, null, null, null, null},
            new String[]{"00000000-0000-4000-8000-000000000003", "Descrição sintética avaliada",
                    "+123456789012345", "0", "0", "Avenida Sintética, 2000", "AVALIADA", "2026-03-01T08:00:00Z",
                    "Observação sintética", "2026-03-01T09:00:00.000001Z",
                    "https://emissor.teste.invalid/realms/sintetico", "sujeito-sintetico", "REGULADOR"},
            new String[]{"00000000-0000-4000-8000-000000000004", "Descrição sintética com endereço tabulado",
                    "+5511999990004", "10", "20", "\t", "RECEBIDA", "2026-04-01T10:00:00Z",
                    null, null, null, null, null}
    );

    private static final String CONSTRAINT_ENDERECO_V1 = "ck_ocorrencias_endereco_informado";

    private static final List<DependenciaDoEndereco> DEPENDENCIAS_DO_ENDERECO = List.of(
            new DependenciaDoEndereco("ck_ocorrencias_origem_endereco_exige_endereco",
                    1.0, 2.0, OrigemEndereco.MANUAL, null, null),
            new DependenciaDoEndereco("ck_ocorrencias_endereco_confirmado_exige_endereco",
                    1.0, 2.0, null, false, null),
            new DependenciaDoEndereco("ck_ocorrencias_dispositivo_fora_do_local",
                    null, null, null, null, false)
    );

    private static final List<String> ENDERECOS_SEM_CONTEUDO_ACEITOS_PELA_V1 = List.of(
            "\t",
            "\t\t\t",
            "\u3000",
            "\u2028",
            "\u1680\u205F",
            " \t\u3000\u2003\n\u000B\u001F "
    );

    private static final List<String> ENDERECOS_COM_CONTEUDO = List.of(
            "Rua Sintética, 100",
            "  Rua Sintética, 100  ",
            "\tAvenida\u3000Sintética 200\t"
    );

    private static final List<Integer> CARACTERES_PRESERVADOS_PELO_STRIP =
            List.of(0x00A0, 0x2007, 0x202F, 0x200B, 0x0085, 0xFEFF, 0x180E, (int) 'x');

    @Test
    void migraBancoVazioAteV3SemMigrationsPendentes() throws Exception {
        try (PostgreSQLContainer container = iniciarBancoDescartavel()) {
            Flyway completo = flywayComAlvo(container, "latest");

            assertEquals(3, completo.migrate().migrationsExecuted);

            EstadoDoBanco estado = capturarEstado(container);
            assertEquals(18, estado.colunas().size());
            assertEquals(COLUNAS_ADICIONADAS_NA_V3, estado.colunas().subList(13, 18));
            assertEquals(27, estado.constraints().size());
            assertFlywayNaV3(completo);
            assertEquals(List.of(), estado.dados());
            assertReaplicacaoSemAlteracoes(container, estado);
        }
    }

    @Test
    void migraBancoComHistoricoV2ParaV3PreservandoLinhasSemBackfill() throws Exception {
        try (PostgreSQLContainer container = iniciarBancoDescartavel()) {
            Flyway somenteV2 = flywayComAlvo(container, "2");
            assertEquals(2, somenteV2.migrate().migrationsExecuted);
            assertEquals("2", somenteV2.info().current().getVersion().getVersion());
            assertEquals(List.of("3"), versoesPendentes(flywayComAlvo(container, "latest")));
            inserirOcorrenciasSinteticasAteV2(container);

            EstadoDoBanco antes = capturarEstado(container);
            assertEquals(18 - 5, antes.colunas().size());
            assertEquals(OCORRENCIAS_SINTETICAS_ATE_V2.size(), antes.dados().size());
            assertEquals(18, antes.constraints().size());

            Flyway completo = flywayComAlvo(container, "latest");
            assertEquals(1, completo.migrate().migrationsExecuted);

            EstadoDoBanco depois = capturarEstado(container);
            assertUpgradeAditivo(antes, depois);
            assertEquals(antes.dados(), depois.dados());
            assertEquals(List.of(List.of("0")), consultarTabela(container, SQL_METADADOS_PREENCHIDOS));
            assertEquals(
                    List.of("AVALIADA|Observação sintética|REGULADOR"),
                    consultarColuna(container, """
                            SELECT status || '|' || avaliacao_observacoes || '|' || avaliador_papel
                            FROM ocorrencias WHERE status = 'AVALIADA'
                            """));
            assertFlywayNaV3(completo);
            assertReaplicacaoSemAlteracoes(container, depois);
        }
    }

    @Test
    void bancoMigradoAceitaMetadadosValidosERecusaCombinacoesInvalidas() throws Exception {
        try (PostgreSQLContainer container = iniciarBancoDescartavel()) {
            assertEquals(3, flywayComAlvo(container, "latest").migrate().migrationsExecuted);

            assertAceita(container, 0.0, 0.0, null, 0.0, "DISPOSITIVO", null, null, true);
            assertAceita(container, null, null, "Rua", null, null, "SUGESTAO", false, false);
            assertAceita(container, 1.0, 2.0, "Rua", 5.5, "DISPOSITIVO", "SUGESTAO_CORRIGIDA", true, true);

            assertRecusa(container, "ck_ocorrencias_precisao_metros",
                    1.0, 2.0, null, -1.0, "DISPOSITIVO", null, null, true);
            assertRecusa(container, "ck_ocorrencias_precisao_metros",
                    1.0, 2.0, null, Double.NaN, "DISPOSITIVO", null, null, true);
            assertRecusa(container, "ck_ocorrencias_precisao_metros",
                    1.0, 2.0, null, Double.POSITIVE_INFINITY, "DISPOSITIVO", null, null, true);
            assertRecusa(container, "ck_ocorrencias_precisao_metros",
                    1.0, 2.0, null, Double.NEGATIVE_INFINITY, "DISPOSITIVO", null, null, true);
            assertRecusa(container, "ck_ocorrencias_origem_coordenadas",
                    1.0, 2.0, null, null, "GPS", null, null, true);
            assertRecusa(container, "ck_ocorrencias_origem_endereco",
                    null, null, "Rua", null, null, "AUTOMATICO", null, null);
            assertRecusa(container, "ck_ocorrencias_precisao_exige_origem_dispositivo",
                    1.0, 2.0, null, 5.0, null, null, null, null);
            assertRecusa(container, "ck_ocorrencias_origem_coordenadas_exige_coordenadas",
                    null, null, "Rua", null, "DISPOSITIVO", null, null, true);
            assertRecusa(container, "ck_ocorrencias_origem_coordenadas_exige_dispositivo_no_local",
                    1.0, 2.0, null, null, "DISPOSITIVO", null, null, null);
            assertRecusa(container, "ck_ocorrencias_origem_endereco_exige_endereco",
                    1.0, 2.0, null, null, null, "MANUAL", null, null);
            assertRecusa(container, "ck_ocorrencias_endereco_confirmado_exige_endereco",
                    1.0, 2.0, null, null, null, null, false, null);
            assertRecusa(container, "ck_ocorrencias_dispositivo_fora_do_local",
                    1.0, 2.0, "Rua", null, null, null, null, false);
        }
    }

    @Test
    void dependenciasDoEnderecoRecusamTextoSemConteudoSegundoODominio() throws Exception {
        try (PostgreSQLContainer container = iniciarBancoDescartavel()) {
            assertEquals(3, flywayComAlvo(container, "latest").migrate().migrationsExecuted);

            for (DependenciaDoEndereco dependencia : DEPENDENCIAS_DO_ENDERECO) {
                for (String endereco : ENDERECOS_SEM_CONTEUDO_ACEITOS_PELA_V1) {
                    assertFalse(dependencia.dominioAceita(endereco), dependencia.constraint());
                    assertViolacao(dependencia.inserir(container, endereco), dependencia.constraint());
                }

                SQLException somenteEspacos = dependencia.inserir(container, "   ");
                assertNotNull(somenteEspacos, dependencia.constraint());
                assertEquals(CHECK_VIOLATION, somenteEspacos.getSQLState(), somenteEspacos.getMessage());
                assertTrue(somenteEspacos.getMessage().contains("\"" + dependencia.constraint() + "\"")
                        || somenteEspacos.getMessage().contains("\"" + CONSTRAINT_ENDERECO_V1 + "\""),
                        somenteEspacos.getMessage());
                assertFalse(dependencia.dominioAceita("   "), dependencia.constraint());
            }
        }
    }

    @Test
    void dependenciasDoEnderecoAceitamEnderecoComConteudo() throws Exception {
        try (PostgreSQLContainer container = iniciarBancoDescartavel()) {
            assertEquals(3, flywayComAlvo(container, "latest").migrate().migrationsExecuted);

            for (DependenciaDoEndereco dependencia : DEPENDENCIAS_DO_ENDERECO) {
                for (String endereco : ENDERECOS_COM_CONTEUDO) {
                    assertTrue(dependencia.dominioAceita(endereco), dependencia.constraint());
                    assertNull(dependencia.inserir(container, endereco), dependencia.constraint());
                }
            }
            assertAceita(container, 1.0, 2.0, "Rua Sintética", null, null, "SUGESTAO", false, null);
            assertAceita(container, null, null, " Rua Sintética ", null, null, "MANUAL", true, false);
        }
    }

    @Test
    void dependenciasDoEnderecoEquivalemAoStripDoDominioParaCadaCaractere() throws Exception {
        List<Integer> removidosPeloStrip = IntStream.rangeClosed(1, Character.MAX_CODE_POINT)
                .filter(codigo -> codigo < Character.MIN_SURROGATE || codigo > Character.MAX_SURROGATE)
                .filter(codigo -> Character.toString(codigo).strip().isEmpty())
                .boxed()
                .toList();
        assertEquals(25, removidosPeloStrip.size(), removidosPeloStrip.toString());

        List<Integer> candidatos = new ArrayList<>(removidosPeloStrip);
        candidatos.addAll(CARACTERES_PRESERVADOS_PELO_STRIP);

        try (PostgreSQLContainer container = iniciarBancoDescartavel()) {
            assertEquals(3, flywayComAlvo(container, "latest").migrate().migrationsExecuted);

            List<String> divergencias = new ArrayList<>();
            for (DependenciaDoEndereco dependencia : DEPENDENCIAS_DO_ENDERECO) {
                for (int codigo : candidatos) {
                    String endereco = Character.toString(codigo).repeat(2);
                    boolean bancoAceita = dependencia.inserir(container, endereco) == null;
                    if (bancoAceita != dependencia.dominioAceita(endereco)) {
                        divergencias.add(dependencia.constraint() + "|U+" + String.format("%04X", codigo)
                                + "|banco=" + bancoAceita);
                    }
                }
            }
            assertEquals(List.of(), divergencias);
        }
    }

    @Test
    void linhasSemOsNovosMetadadosNaoRecebemAExigenciaReforcada() throws Exception {
        try (PostgreSQLContainer container = iniciarBancoDescartavel()) {
            assertEquals(3, flywayComAlvo(container, "latest").migrate().migrationsExecuted);

            assertAceita(container, 1.0, 2.0, "\t", null, null, null, null, null);
            assertAceita(container, null, null, "\t", null, null, null, null, null);
            assertAceita(container, 1.0, 2.0, "\u3000", null, null, null, null, null);
            assertAceita(container, 1.0, 2.0, "\t", 3.0, "DISPOSITIVO", null, null, true);
            assertRecusa(container, "ck_ocorrencias_origem_endereco_exige_endereco",
                    1.0, 2.0, null, null, null, "SUGESTAO", null, null);
            assertRecusa(container, "ck_ocorrencias_endereco_confirmado_exige_endereco",
                    1.0, 2.0, null, null, null, null, true, null);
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

    private static List<String> versoesPendentes(Flyway flyway) {
        return java.util.Arrays.stream(flyway.info().pending())
                .map(migration -> migration.getVersion().getVersion())
                .toList();
    }

    private static void assertUpgradeAditivo(EstadoDoBanco antes, EstadoDoBanco depois) {
        List<String> colunasEsperadas = new ArrayList<>(antes.colunas());
        colunasEsperadas.addAll(COLUNAS_ADICIONADAS_NA_V3);
        assertEquals(colunasEsperadas, depois.colunas());

        Map<String, String> constraintsAntes = porNome(antes.constraints());
        Map<String, String> constraintsDepois = porNome(depois.constraints());
        assertEquals(constraintsAntes.size() + CONSTRAINTS_ADICIONADAS_NA_V3.size(), constraintsDepois.size());
        constraintsAntes.forEach((nome, definicao) -> assertEquals(definicao, constraintsDepois.get(nome), nome));
        CONSTRAINTS_ADICIONADAS_NA_V3.forEach(nome -> {
            assertTrue(constraintsDepois.containsKey(nome), nome);
            assertTrue(constraintsDepois.get(nome).startsWith("c|true|CHECK"), constraintsDepois.get(nome));
        });

        assertEquals(antes.indices(), depois.indices());
        assertEquals(2, antes.historico().size());
        assertEquals(3, depois.historico().size());
        assertEquals(antes.historico(), depois.historico().subList(0, 2));
        assertTrue(depois.historico().get(2).startsWith(
                "3|3|add metadados localizacao ocorrencias|SQL|V3__add_metadados_localizacao_ocorrencias.sql|"));
        assertTrue(depois.historico().get(2).endsWith("|true"));
    }

    private static void assertFlywayNaV3(Flyway flyway) {
        MigrationInfo atual = flyway.info().current();
        assertNotNull(atual);
        assertEquals("3", atual.getVersion().getVersion());
        assertEquals(3, flyway.info().applied().length);
        assertEquals(0, flyway.info().pending().length);
        assertTrue(flyway.validateWithResult().validationSuccessful);
    }

    private static void assertReaplicacaoSemAlteracoes(PostgreSQLContainer container, EstadoDoBanco esperado)
            throws SQLException {
        Flyway novamente = flywayComAlvo(container, "latest");

        assertEquals(0, novamente.migrate().migrationsExecuted);
        assertEquals(esperado, capturarEstado(container));
        assertFlywayNaV3(novamente);
    }

    private static void assertAceita(PostgreSQLContainer container, Double latitude, Double longitude,
            String endereco, Double precisao, String origemCoordenadas, String origemEndereco,
            Boolean confirmado, Boolean dispositivoNoLocal) throws SQLException {
        assertNull(tentarInserir(container, latitude, longitude, endereco, precisao, origemCoordenadas,
                origemEndereco, confirmado, dispositivoNoLocal));
    }

    private static void assertRecusa(PostgreSQLContainer container, String constraint, Double latitude,
            Double longitude, String endereco, Double precisao, String origemCoordenadas, String origemEndereco,
            Boolean confirmado, Boolean dispositivoNoLocal) throws SQLException {
        SQLException erro = tentarInserir(container, latitude, longitude, endereco, precisao, origemCoordenadas,
                origemEndereco, confirmado, dispositivoNoLocal);

        assertNotNull(erro, constraint);
        assertEquals(CHECK_VIOLATION, erro.getSQLState(), erro.getMessage());
        assertTrue(erro.getMessage().contains("\"" + constraint + "\""), erro.getMessage());
    }

    private static SQLException tentarInserir(PostgreSQLContainer container, Double latitude, Double longitude,
            String endereco, Double precisao, String origemCoordenadas, String origemEndereco, Boolean confirmado,
            Boolean dispositivoNoLocal) throws SQLException {
        try (Connection connection = conectar(container)) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(INSERT_COM_METADADOS)) {
                statement.setString(1, UUID.randomUUID().toString());
                statement.setObject(2, latitude, java.sql.Types.DOUBLE);
                statement.setObject(3, longitude, java.sql.Types.DOUBLE);
                statement.setObject(4, endereco, java.sql.Types.VARCHAR);
                statement.setObject(5, precisao, java.sql.Types.DOUBLE);
                statement.setObject(6, origemCoordenadas, java.sql.Types.VARCHAR);
                statement.setObject(7, origemEndereco, java.sql.Types.VARCHAR);
                statement.setObject(8, confirmado, java.sql.Types.BOOLEAN);
                statement.setObject(9, dispositivoNoLocal, java.sql.Types.BOOLEAN);
                statement.executeUpdate();
                return null;
            } catch (SQLException erro) {
                return erro;
            } finally {
                connection.rollback();
            }
        }
    }

    private static void inserirOcorrenciasSinteticasAteV2(PostgreSQLContainer container) throws SQLException {
        try (Connection connection = conectar(container)) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(INSERT_ATE_V2)) {
                for (String[] ocorrencia : OCORRENCIAS_SINTETICAS_ATE_V2) {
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
        List<List<String>> dados = consultarTabela(container, SQL_DADOS_ATE_V2);
        return new EstadoDoBanco(
                consultarColuna(container, SQL_COLUNAS),
                consultarColuna(container, SQL_CONSTRAINTS),
                consultarColuna(container, SQL_INDICES),
                consultarColuna(container, SQL_HISTORICO_FLYWAY),
                dados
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

    private static void assertViolacao(SQLException erro, String constraint) {
        assertNotNull(erro, constraint);
        assertEquals(CHECK_VIOLATION, erro.getSQLState(), erro.getMessage());
        assertTrue(erro.getMessage().contains("\"" + constraint + "\""), erro.getMessage());
    }

    private record DependenciaDoEndereco(
            String constraint,
            Double latitude,
            Double longitude,
            OrigemEndereco origemEndereco,
            Boolean enderecoConfirmado,
            Boolean dispositivoNoLocal
    ) {

        SQLException inserir(PostgreSQLContainer container, String endereco) throws SQLException {
            return tentarInserir(container, latitude, longitude, endereco, null, null,
                    origemEndereco == null ? null : origemEndereco.name(), enderecoConfirmado, dispositivoNoLocal);
        }

        boolean dominioAceita(String endereco) {
            try {
                Localizacao.create(latitude, longitude, endereco, null, null, origemEndereco, enderecoConfirmado,
                        dispositivoNoLocal);
                return true;
            } catch (OcorrenciaInvalidaException erro) {
                return false;
            }
        }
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
