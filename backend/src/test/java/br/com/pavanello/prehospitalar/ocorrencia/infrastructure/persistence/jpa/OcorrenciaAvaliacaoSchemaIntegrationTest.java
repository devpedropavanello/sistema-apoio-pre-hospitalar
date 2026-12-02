package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class OcorrenciaAvaliacaoSchemaIntegrationTest {

    private static final String EMOJI = "😀";
    private static final String NUL = Character.toString(0);

    private static final List<Integer> WHITESPACE_JAVA = List.of(
            0x0009, 0x000A, 0x000B, 0x000C, 0x000D, 0x001C, 0x001D, 0x001E, 0x001F, 0x0020,
            0x1680, 0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2008, 0x2009,
            0x200A, 0x2028, 0x2029, 0x205F, 0x3000
    );

    private static final List<Integer> NAO_WHITESPACE_JAVA_SEMELHANTES = List.of(
            0x0085, 0x00A0, 0x2007, 0x202F, 0x200B, 0xFEFF, 0x180E
    );

    private static final String TODOS_OS_WHITESPACE_JAVA = WHITESPACE_JAVA.stream()
            .map(Character::toString)
            .collect(Collectors.joining());

    private static final String CHECK_STATUS = "ck_ocorrencias_status";
    private static final String CHECK_RECEBIDA = "ck_ocorrencias_recebida_sem_avaliacao";
    private static final String CHECK_AVALIADA = "ck_ocorrencias_avaliada_com_avaliacao";
    private static final String CHECK_OBSERVACOES = "ck_ocorrencias_avaliacao_observacoes";
    private static final String CHECK_ISSUER = "ck_ocorrencias_avaliador_issuer";
    private static final String CHECK_SUBJECT = "ck_ocorrencias_avaliador_subject";
    private static final String CHECK_PAPEL = "ck_ocorrencias_avaliador_papel";
    private static final String CHECK_AVALIADA_EM_FINITA = "ck_ocorrencias_avaliada_em_finita";
    private static final String CHECK_AVALIADA_EM_POSTERIOR = "ck_ocorrencias_avaliada_em_posterior_ao_registro";

    private static final String NOT_NULL = "23502";
    private static final String CHECK_VIOLATION = "23514";
    private static final String INVALID_BYTE_SEQUENCE = "22021";

    private static final String OBSERVACOES = "observacoes";
    private static final String AVALIADA_EM = "avaliada_em";
    private static final String ISSUER = "issuer";
    private static final String SUBJECT = "subject";
    private static final String PAPEL = "papel";
    private static final String STATUS = "status";
    private static final String REGISTRADA_EM = "registrada_em";

    private static final Map<String, String> COLUNAS = Map.of(
            OBSERVACOES, "avaliacao_observacoes",
            AVALIADA_EM, "avaliada_em",
            ISSUER, "avaliador_issuer",
            SUBJECT, "avaliador_subject",
            PAPEL, "avaliador_papel"
    );

    private static final String REGISTRO = "2026-01-01T12:00:00.123456Z";
    private static final String OBSERVACOES_PADRAO = "Observação sintética do regulador.";
    private static final String AVALIACAO_PADRAO = "2026-01-01T12:05:00.654321Z";
    private static final String ISSUER_PADRAO = "https://emissor.teste.invalid/realms/sintetico";
    private static final String SUBJECT_PADRAO = "sujeito-sintetico-0001";
    private static final String REGULADOR = "REGULADOR";

    private static final String INSERT = """
            INSERT INTO ocorrencias (id, descricao, telefone_contato, endereco_informado, status, registrada_em,
                                     avaliacao_observacoes, avaliada_em, avaliador_issuer, avaliador_subject,
                                     avaliador_papel)
            VALUES (CAST(? AS uuid), 'Descrição sintética da ocorrência', '+5511999990000', 'Rua Sintética, 100',
                    ?, CAST(? AS timestamptz), ?, CAST(? AS timestamptz), ?, ?, ?)
            """;

    private static final String SELECT_POR_ID = """
            SELECT status, avaliacao_observacoes,
                   TO_CHAR(avaliada_em AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                   avaliador_issuer, avaliador_subject, avaliador_papel
            FROM ocorrencias
            WHERE id = CAST(? AS uuid)
            """;

    private static final String INSERT_EM_MASSA_NAS_BORDAS = """
            INSERT INTO ocorrencias (id, descricao, telefone_contato, endereco_informado, status, registrada_em,
                                     avaliacao_observacoes, avaliada_em, avaliador_issuer, avaliador_subject,
                                     avaliador_papel)
            SELECT gen_random_uuid(), 'Descrição sintética', '+5511999990000', 'Rua Sintética, 100', 'AVALIADA',
                   CAST('2026-01-01T12:00:00Z' AS timestamptz), CHR(cp) || 'x' || CHR(cp),
                   CAST('2026-01-01T12:00:00Z' AS timestamptz), CHR(cp), CHR(cp), 'REGULADOR'
            FROM (SELECT generate_series(1, 131071) AS cp
                  UNION ALL SELECT generate_series(917504, 917631)
                  UNION ALL SELECT generate_series(1114096, 1114111)) AS candidatos
            WHERE cp NOT BETWEEN 55296 AND 57343
              AND cp <> ALL (?)
            """;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    @Autowired
    private PostgreSQLContainer container;

    @BeforeEach
    void comprovarBancoDescartavelNaVersaoAtual() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        TestcontainersConfiguration.verificarDataSource(container, dataSource);
        assertEquals("4", flyway.info().current().getVersion().getVersion());
    }

    @Test
    void aceitaRecebidaSemAvaliacao() throws Exception {
        List<String> lida = inserirELer(recebida());

        assertEquals(Arrays.asList("RECEBIDA", null, null, null, null, null), lida);
    }

    @Test
    void aceitaAvaliadaCompletaSemAlterarValores() throws Exception {
        List<String> lida = inserirELer(avaliada());

        assertEquals(List.of("AVALIADA", OBSERVACOES_PADRAO, AVALIACAO_PADRAO, ISSUER_PADRAO, SUBJECT_PADRAO,
                REGULADOR), lida);
    }

    @ParameterizedTest
    @ValueSource(strings = {OBSERVACOES, AVALIADA_EM, ISSUER, SUBJECT, PAPEL})
    void rejeitaAvaliadaComCampoDeAvaliacaoAusente(String campo) throws Exception {
        assertViolaCheck(CHECK_AVALIADA, avaliada(campo, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {OBSERVACOES, AVALIADA_EM, ISSUER, SUBJECT, PAPEL})
    void rejeitaRecebidaComCampoDeAvaliacaoPreenchido(String campo) throws Exception {
        assertViolaCheck(CHECK_RECEBIDA, recebida(campo, avaliada().get(campo)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"EM_ATENDIMENTO", "", "avaliada", "recebida", "Avaliada", " AVALIADA", "AVALIADA "})
    void rejeitaStatusInvalidoSemAvaliacao(String status) throws Exception {
        assertViolaCheck(CHECK_STATUS, recebida(STATUS, status));
    }

    @ParameterizedTest
    @ValueSource(strings = {"EM_ATENDIMENTO", "", "avaliada", "recebida", "Avaliada", " AVALIADA", "AVALIADA "})
    void rejeitaStatusInvalidoComAvaliacao(String status) throws Exception {
        assertViolaCheck(CHECK_STATUS, avaliada(STATUS, status));
    }

    @Test
    void rejeitaStatusNulo() throws Exception {
        PSQLException erro = erroPostgresql(tentarInserir(avaliada(STATUS, null)));

        assertEquals(NOT_NULL, erro.getSQLState());
        assertEquals("status", erro.getServerErrorMessage().getColumn());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("observacoesNosLimites")
    void aceitaObservacoesAteQuatroMilPontosDeCodigoSemTruncar(String cenario, String observacoes, int pontos)
            throws Exception {
        assertEquals(pontos, observacoes.codePointCount(0, observacoes.length()));
        assertEquals(observacoes, observacoesCanonicasDoDominio(observacoes));

        List<String> lida = inserirELer(avaliada(OBSERVACOES, observacoes));

        assertEquals(observacoes, lida.get(1));
    }

    static Stream<Arguments> observacoesNosLimites() {
        return Stream.of(
                Arguments.of("3999 pontos suplementares", EMOJI.repeat(3999), 3999),
                Arguments.of("4000 pontos suplementares", EMOJI.repeat(4000), 4000),
                Arguments.of("4000 pontos ASCII", "a".repeat(4000), 4000),
                Arguments.of("4000 pontos mistos", "a" + EMOJI.repeat(3998) + "b", 4000)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("observacoesAcimaDoLimite")
    void rejeitaObservacoesAcimaDeQuatroMilPontosDeCodigo(String cenario, String observacoes) throws Exception {
        assertEquals(4001, observacoes.codePointCount(0, observacoes.length()));
        assertDominioRejeitaObservacoes(observacoes);

        assertViolaCheck(CHECK_OBSERVACOES, avaliada(OBSERVACOES, observacoes));
    }

    static Stream<Arguments> observacoesAcimaDoLimite() {
        return Stream.of(
                Arguments.of("4001 pontos suplementares", EMOJI.repeat(4001)),
                Arguments.of("4001 pontos ASCII", "a".repeat(4001))
        );
    }

    @ParameterizedTest(name = "observações brancas [{index}]")
    @MethodSource("textosBrancos")
    void rejeitaObservacoesVaziasOuBrancas(String observacoes) throws Exception {
        assertDominioRejeitaObservacoes(observacoes);

        assertViolaCheck(CHECK_OBSERVACOES, avaliada(OBSERVACOES, observacoes));
    }

    static Stream<String> textosBrancos() {
        return Stream.concat(
                Stream.of("", " ", "   ", "\t\n", TODOS_OS_WHITESPACE_JAVA),
                WHITESPACE_JAVA.stream().map(Character::toString)
        );
    }

    @ParameterizedTest(name = "U+{0} na borda {1}")
    @MethodSource("whitespaceJavaNasBordas")
    void rejeitaObservacoesComWhitespaceJavaNaBorda(String hexadecimal, String borda, String observacoes)
            throws Exception {
        assertNotEquals(observacoes, observacoesCanonicasDoDominio(observacoes));

        assertViolaCheck(CHECK_OBSERVACOES, avaliada(OBSERVACOES, observacoes));
    }

    static Stream<Arguments> whitespaceJavaNasBordas() {
        return WHITESPACE_JAVA.stream().flatMap(ponto -> Stream.of(
                Arguments.of(hexadecimal(ponto), "inicial", Character.toString(ponto) + OBSERVACOES_PADRAO),
                Arguments.of(hexadecimal(ponto), "final", OBSERVACOES_PADRAO + Character.toString(ponto))
        ));
    }

    @ParameterizedTest(name = "U+{0} nas bordas")
    @MethodSource("naoWhitespaceJavaNasBordas")
    void aceitaNasBordasCaracteresQueJavaNaoConsideraWhitespace(String hexadecimal, String observacoes)
            throws Exception {
        assertEquals(observacoes, observacoesCanonicasDoDominio(observacoes));

        List<String> lida = inserirELer(avaliada(OBSERVACOES, observacoes));

        assertEquals(observacoes, lida.get(1));
    }

    static Stream<Arguments> naoWhitespaceJavaNasBordas() {
        return NAO_WHITESPACE_JAVA_SEMELHANTES.stream().map(ponto -> Arguments.of(
                hexadecimal(ponto),
                Character.toString(ponto) + OBSERVACOES_PADRAO + Character.toString(ponto)
        ));
    }

    @Test
    void preservaConteudoInternoDasObservacoes() throws Exception {
        String observacoes = "Linha 1\n\n\tLinha 2  com espaço　interno " + EMOJI + " fim";
        assertEquals(observacoes, observacoesCanonicasDoDominio(observacoes));

        List<String> lida = inserirELer(avaliada(OBSERVACOES, observacoes));

        assertEquals(observacoes, lida.get(1));
    }

    @Test
    void aceitaObservacoesCanonicasProduzidasPeloDominioSemAlteracao() throws Exception {
        String canonica = observacoesCanonicasDoDominio("　\t  Observação canônica final \n");
        assertEquals("Observação canônica final", canonica);

        List<String> lida = inserirELer(avaliada(OBSERVACOES, canonica));

        assertEquals(canonica, lida.get(1));
    }

    @Test
    void postgresqlRejeitaNulNasObservacoesPelaCodificacao() throws Exception {
        String observacoes = "Antes" + NUL + "depois";
        assertDominioRejeitaObservacoes(observacoes);

        PSQLException erro = erroPostgresql(tentarInserir(avaliada(OBSERVACOES, observacoes)));

        assertEquals(INVALID_BYTE_SEQUENCE, erro.getSQLState());
        assertTrue(erro.getMessage().contains("0x00"), erro.getMessage());
        assertNull(erro.getServerErrorMessage().getConstraint());
    }

    @Test
    void conjuntoDeWhitespaceDocumentadoCorrespondeAoJava() {
        List<Integer> whitespaceDaJvm = IntStream.rangeClosed(Character.MIN_CODE_POINT, Character.MAX_CODE_POINT)
                .filter(Character::isWhitespace)
                .boxed()
                .toList();

        assertEquals(WHITESPACE_JAVA, whitespaceDaJvm);
        assertTrue(whitespaceDaJvm.stream().allMatch(Character::isBmpCodePoint));
        NAO_WHITESPACE_JAVA_SEMELHANTES.forEach(ponto -> assertTrue(!Character.isWhitespace(ponto),
                () -> hexadecimal(ponto)));
        assertEquals("", TODOS_OS_WHITESPACE_JAVA.strip());
        assertTrue(TODOS_OS_WHITESPACE_JAVA.isBlank());
    }

    @Test
    void aceitaNasBordasEComoIdentificadorTodoPontoDeCodigoQueJavaNaoConsideraWhitespace() throws Exception {
        Set<Integer> excluidos = Set.copyOf(WHITESPACE_JAVA);
        long esperados = IntStream.concat(
                        IntStream.concat(IntStream.rangeClosed(1, 0x1FFFF), IntStream.rangeClosed(0xE0000, 0xE007F)),
                        IntStream.rangeClosed(0x10FFF0, 0x10FFFF))
                .filter(ponto -> ponto < Character.MIN_SURROGATE || ponto > Character.MAX_SURROGATE)
                .filter(ponto -> !excluidos.contains(ponto))
                .peek(ponto -> {
                    String texto = Character.toString(ponto);
                    String observacoes = texto + "x" + texto;
                    if (!observacoes.strip().equals(observacoes) || texto.isBlank()) {
                        throw new AssertionError("Java trata U+" + hexadecimal(ponto) + " como whitespace");
                    }
                })
                .count();

        try (Connection connection = conexaoVerificada()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(INSERT_EM_MASSA_NAS_BORDAS)) {
                Array whitespace = connection.createArrayOf("integer", WHITESPACE_JAVA.toArray());
                statement.setArray(1, whitespace);
                assertEquals(esperados, statement.executeUpdate());
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void aceitaIssuerAcimaDe255CaracteresSemTruncar() throws Exception {
        String issuer = "https://emissor.teste.invalid/realms/" + "r".repeat(2000);
        assertEquals(issuer, AutorAvaliacao.create(issuer, SUBJECT_PADRAO).issuer());

        List<String> lida = inserirELer(avaliada(ISSUER, issuer));

        assertEquals(issuer, lida.get(3));
    }

    @Test
    void aceitaIssuerComCaracteresSuplementaresSemNormalizar() throws Exception {
        String issuer = "https://emissor.teste.invalid/realms/𝔰𝔦é" + EMOJI;
        assertEquals(issuer, AutorAvaliacao.create(issuer, SUBJECT_PADRAO).issuer());

        List<String> lida = inserirELer(avaliada(ISSUER, issuer));

        assertEquals(issuer, lida.get(3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"s", "😀"})
    void aceitaSubjectComExatamente255PontosDeCodigo(String unidade) throws Exception {
        String subject = unidade.repeat(AutorAvaliacao.TAMANHO_MAXIMO_SUBJECT);
        assertEquals(255, subject.codePointCount(0, subject.length()));
        assertEquals(subject, AutorAvaliacao.create(ISSUER_PADRAO, subject).subject());

        List<String> lida = inserirELer(avaliada(SUBJECT, subject));

        assertEquals(subject, lida.get(4));
    }

    @ParameterizedTest
    @ValueSource(strings = {"s", "😀"})
    void rejeitaSubjectCom256PontosDeCodigo(String unidade) throws Exception {
        String subject = unidade.repeat(AutorAvaliacao.TAMANHO_MAXIMO_SUBJECT + 1);
        assertThrows(OcorrenciaInvalidaException.class, () -> AutorAvaliacao.create(ISSUER_PADRAO, subject));

        assertViolaCheck(CHECK_SUBJECT, avaliada(SUBJECT, subject));
    }

    @Test
    void preservaDiferencasDeCaixaNaAutoria() throws Exception {
        String issuerMaiusculo = "https://Emissor.Teste.invalid/Realms/Sintetico";
        String subjectMaiusculo = "Sujeito-ABC";

        try (Connection connection = conexaoVerificada()) {
            connection.setAutoCommit(false);
            try {
                String idMaiusculo = executarInsert(connection,
                        avaliada(ISSUER, issuerMaiusculo, SUBJECT, subjectMaiusculo));
                String idMinusculo = executarInsert(connection,
                        avaliada(ISSUER, issuerMaiusculo.toLowerCase(), SUBJECT, subjectMaiusculo.toLowerCase()));

                assertEquals(List.of(issuerMaiusculo, subjectMaiusculo),
                        lerPorId(connection, idMaiusculo).subList(3, 5));
                assertEquals(List.of(issuerMaiusculo.toLowerCase(), subjectMaiusculo.toLowerCase()),
                        lerPorId(connection, idMinusculo).subList(3, 5));
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void preservaEspacosInternosENasExtremidadesDaAutoria() throws Exception {
        String issuer = " https://emissor.teste.invalid/realms/com espaço ";
        String subject = "\tsujeito com espaço　";
        AutorAvaliacao autor = AutorAvaliacao.create(issuer, subject);
        assertEquals(issuer, autor.issuer());
        assertEquals(subject, autor.subject());

        List<String> lida = inserirELer(avaliada(ISSUER, issuer, SUBJECT, subject));

        assertEquals(List.of(issuer, subject), lida.subList(3, 5));
    }

    @Test
    void aceitaIdentificadoresCompostosPorCaracteresQueJavaNaoConsideraBrancos() throws Exception {
        String identificador = "   ";
        AutorAvaliacao autor = AutorAvaliacao.create(identificador, identificador);
        assertEquals(identificador, autor.issuer());

        List<String> lida = inserirELer(avaliada(ISSUER, identificador, SUBJECT, identificador));

        assertEquals(List.of(identificador, identificador), lida.subList(3, 5));
    }

    @ParameterizedTest(name = "issuer branco [{index}]")
    @MethodSource("textosBrancos")
    void rejeitaIssuerVazioOuBranco(String issuer) throws Exception {
        assertThrows(OcorrenciaInvalidaException.class, () -> AutorAvaliacao.create(issuer, SUBJECT_PADRAO));

        assertViolaCheck(CHECK_ISSUER, avaliada(ISSUER, issuer));
    }

    @ParameterizedTest(name = "subject branco [{index}]")
    @MethodSource("textosBrancos")
    void rejeitaSubjectVazioOuBranco(String subject) throws Exception {
        assertThrows(OcorrenciaInvalidaException.class, () -> AutorAvaliacao.create(ISSUER_PADRAO, subject));

        assertViolaCheck(CHECK_SUBJECT, avaliada(SUBJECT, subject));
    }

    @Test
    void aceitaAvaliacaoNoMesmoInstanteDoRegistro() throws Exception {
        List<String> lida = inserirELer(avaliada(AVALIADA_EM, REGISTRO));

        assertEquals(REGISTRO, lida.get(2));
    }

    @Test
    void aceitaAvaliacaoUmMicrossegundoAposORegistro() throws Exception {
        String posterior = Instant.parse(REGISTRO).plusNanos(1_000).toString();

        List<String> lida = inserirELer(avaliada(AVALIADA_EM, posterior));

        assertEquals("2026-01-01T12:00:00.123457Z", lida.get(2));
    }

    @Test
    void rejeitaAvaliacaoUmMicrossegundoAntesDoRegistro() throws Exception {
        String anterior = Instant.parse(REGISTRO).minusNanos(1_000).toString();

        assertViolaCheck(CHECK_AVALIADA_EM_POSTERIOR, avaliada(AVALIADA_EM, anterior));
    }

    @Test
    void rejeitaAvaliacaoEmInstanteInfinitoPositivo() throws Exception {
        assertViolaCheck(CHECK_AVALIADA_EM_FINITA, avaliada(AVALIADA_EM, "infinity"));
    }

    @Test
    void rejeitaAvaliacaoEmInstanteInfinitoNegativo() throws Exception {
        PSQLException erro = erroPostgresql(tentarInserir(avaliada(AVALIADA_EM, "-infinity")));

        assertEquals(CHECK_VIOLATION, erro.getSQLState());
        assertTrue(Set.of(CHECK_AVALIADA_EM_FINITA, CHECK_AVALIADA_EM_POSTERIOR)
                .contains(erro.getServerErrorMessage().getConstraint()), erro.getMessage());
    }

    @Test
    void aceitaPapelRegulador() throws Exception {
        List<String> lida = inserirELer(avaliada(PAPEL, REGULADOR));

        assertEquals(REGULADOR, lida.get(5));
    }

    @ParameterizedTest
    @ValueSource(strings = {"regulador", "Regulador", "MEDICO", "ADMINISTRADOR", "", " REGULADOR", "REGULADOR "})
    void rejeitaPapelDesconhecido(String papel) throws Exception {
        assertViolaCheck(CHECK_PAPEL, avaliada(PAPEL, papel));
    }

    private static String observacoesCanonicasDoDominio(String observacoes) {
        AutorAvaliacao autor = AutorAvaliacao.create(ISSUER_PADRAO, SUBJECT_PADRAO);
        return AvaliacaoOcorrencia.create(observacoes, autor, Instant.parse(AVALIACAO_PADRAO)).observacoes();
    }

    private static void assertDominioRejeitaObservacoes(String observacoes) {
        assertThrows(OcorrenciaInvalidaException.class, () -> observacoesCanonicasDoDominio(observacoes));
    }

    private static String hexadecimal(int ponto) {
        return String.format("%04X", ponto);
    }

    private static Map<String, Object> recebida(Object... sobrescritas) {
        Map<String, Object> linha = new HashMap<>();
        linha.put(STATUS, "RECEBIDA");
        linha.put(REGISTRADA_EM, REGISTRO);
        COLUNAS.keySet().forEach(campo -> linha.put(campo, null));
        return sobrescrever(linha, sobrescritas);
    }

    private static Map<String, Object> avaliada(Object... sobrescritas) {
        Map<String, Object> linha = new HashMap<>();
        linha.put(STATUS, "AVALIADA");
        linha.put(REGISTRADA_EM, REGISTRO);
        linha.put(OBSERVACOES, OBSERVACOES_PADRAO);
        linha.put(AVALIADA_EM, AVALIACAO_PADRAO);
        linha.put(ISSUER, ISSUER_PADRAO);
        linha.put(SUBJECT, SUBJECT_PADRAO);
        linha.put(PAPEL, REGULADOR);
        return sobrescrever(linha, sobrescritas);
    }

    private static Map<String, Object> sobrescrever(Map<String, Object> linha, Object... sobrescritas) {
        for (int i = 0; i < sobrescritas.length; i += 2) {
            linha.put((String) sobrescritas[i], sobrescritas[i + 1]);
        }
        return linha;
    }

    private void assertViolaCheck(String constraint, Map<String, Object> linha) throws SQLException {
        PSQLException erro = erroPostgresql(tentarInserir(linha));

        assertEquals(CHECK_VIOLATION, erro.getSQLState(), erro.getMessage());
        assertEquals(constraint, erro.getServerErrorMessage().getConstraint(), erro.getMessage());
    }

    private static PSQLException erroPostgresql(SQLException erro) {
        assertNotNull(erro, "Inserção deveria ter sido rejeitada");
        PSQLException postgresql = assertInstanceOf(PSQLException.class, erro);
        assertNotNull(postgresql.getServerErrorMessage());
        return postgresql;
    }

    private SQLException tentarInserir(Map<String, Object> linha) throws SQLException {
        try (Connection connection = conexaoVerificada()) {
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

    private List<String> inserirELer(Map<String, Object> linha) throws SQLException {
        try (Connection connection = conexaoVerificada()) {
            connection.setAutoCommit(false);
            try {
                String id = executarInsert(connection, linha);
                return lerPorId(connection, id);
            } finally {
                connection.rollback();
            }
        }
    }

    private Connection conexaoVerificada() throws SQLException {
        Connection connection = dataSource.getConnection();
        TestcontainersConfiguration.verificarConexao(container, connection);
        return connection;
    }

    private static String executarInsert(Connection connection, Map<String, Object> linha) throws SQLException {
        String id = UUID.randomUUID().toString();
        List<Object> valores = new ArrayList<>();
        valores.add(id);
        valores.add(linha.get(STATUS));
        valores.add(linha.get(REGISTRADA_EM));
        valores.add(linha.get(OBSERVACOES));
        valores.add(linha.get(AVALIADA_EM));
        valores.add(linha.get(ISSUER));
        valores.add(linha.get(SUBJECT));
        valores.add(linha.get(PAPEL));
        try (PreparedStatement statement = connection.prepareStatement(INSERT)) {
            for (int i = 0; i < valores.size(); i++) {
                Object valor = valores.get(i);
                if (valor == null) {
                    statement.setNull(i + 1, Types.VARCHAR);
                } else {
                    statement.setString(i + 1, (String) valor);
                }
            }
            assertEquals(1, statement.executeUpdate());
        }
        return id;
    }

    private static List<String> lerPorId(Connection connection, String id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(SELECT_POR_ID)) {
            statement.setString(1, id);
            try (ResultSet resultado = statement.executeQuery()) {
                assertTrue(resultado.next());
                List<String> linha = new ArrayList<>();
                for (int i = 1; i <= 6; i++) {
                    linha.add(resultado.getString(i));
                }
                return linha;
            }
        }
    }
}
