package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.query.PaginacaoOcorrencias;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaResumoResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.PaginaOcorrenciasResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaConsultaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.DadosPersistidosInconsistentesException;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper.OcorrenciaJpaMapper;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import({
        TestcontainersConfiguration.class,
        OcorrenciaConsultaRepositoryJpaAdapterIntegrationTest.CapturaSqlConfiguration.class
})
class OcorrenciaConsultaRepositoryJpaAdapterIntegrationTest {

    private static final String DESCRICAO = "Descrição sintética da ocorrência";
    private static final String TELEFONE = "+5511999990000";
    private static final String ENDERECO = "Rua Sintética, 100";
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");
    private static final UUID ID_FIXO = UUID.fromString("0198a5f0-1111-7222-8333-444455556666");
    private static final UUID ID_INEXISTENTE = UUID.fromString("0198a5f0-9999-7222-8333-444455556666");
    private static final String EMOJI = "😀";

    private static final String INSERT_BRUTO = """
            INSERT INTO ocorrencias (id, descricao, telefone_contato, latitude, longitude,
                                     endereco_informado, status, registrada_em)
            VALUES (CAST(? AS uuid), ?, ?, NULL, NULL, ?, 'RECEBIDA', CAST(? AS timestamptz))
            """;

    @Autowired
    private SpringDataOcorrenciaRepository springDataRepository;

    @Autowired
    private OcorrenciaJpaMapper mapper;

    @Autowired
    private OcorrenciaRepository escrita;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private CapturaSql capturaSql;

    private OcorrenciaConsultaRepository consulta;

    @BeforeEach
    void prepararBancoDescartavelVazio() throws SQLException {
        consulta = new OcorrenciaConsultaRepositoryJpaAdapter(springDataRepository, mapper);
        removerTodasAsOcorrenciasDoBancoDescartavel();
        capturaSql.reiniciar();
    }

    @AfterEach
    void limparBancoDescartavel() throws SQLException {
        removerTodasAsOcorrenciasDoBancoDescartavel();
    }

    @Test
    void usaSomenteBancoDescartavelPostgreSql17() throws SQLException {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        try (Connection connection = abrirConexaoVerificada();
             PreparedStatement statement = connection.prepareStatement("SHOW server_version_num");
             var resultado = statement.executeQuery()) {
            assertTrue(resultado.next());
            assertTrue(resultado.getString(1).startsWith("17"), resultado.getString(1));
        }
    }

    @Test
    void buscarPorIdRetornaOcorrenciaExistenteComTodosOsCampos() {
        Ocorrencia gravada = Ocorrencia.create(
                new OcorrenciaId(ID_FIXO), DESCRICAO, TELEFONE,
                Localizacao.create(-23.55052, -46.633308, ENDERECO), REGISTRADA_EM);
        escrita.save(gravada);

        Optional<OcorrenciaDetalheResult> resultado = consulta.buscarPorId(new OcorrenciaId(ID_FIXO));

        OcorrenciaDetalheResult detalhe = resultado.orElseThrow();
        assertEquals(new OcorrenciaId(ID_FIXO), detalhe.id());
        assertEquals(DESCRICAO, detalhe.descricao());
        assertEquals(TELEFONE, detalhe.telefoneContato());
        assertEquals(StatusOcorrencia.RECEBIDA, detalhe.status());
        assertEquals(Instant.parse("2026-01-01T12:00:00.123456Z"), detalhe.registradaEm());
        assertEquals(-23.55052, detalhe.localizacao().latitude().orElseThrow());
        assertEquals(-46.633308, detalhe.localizacao().longitude().orElseThrow());
        assertEquals(ENDERECO, detalhe.localizacao().enderecoInformado().orElseThrow());
    }

    @Test
    void buscarPorIdRetornaVazioParaUuidInexistente() {
        escrita.save(ocorrencia(ID_FIXO, DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM));

        assertTrue(consulta.buscarPorId(new OcorrenciaId(ID_INEXISTENTE)).isEmpty());
    }

    @Test
    void buscarPorIdPreservaDescricaoIntegralComQuebrasDeLinhaEEmojis() {
        String descricao = "Linha 1\nLinha 2\r\n" + EMOJI.repeat(3900) + " fim";
        escrita.save(ocorrencia(ID_FIXO, descricao, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM));

        OcorrenciaDetalheResult detalhe = consulta.buscarPorId(new OcorrenciaId(ID_FIXO)).orElseThrow();

        assertEquals(descricao, detalhe.descricao());
    }

    @Test
    void buscarPorIdPreservaMicrossegundosDoInstante() {
        Instant instante = Instant.parse("2026-03-04T05:06:07.654321Z");
        escrita.save(ocorrencia(ID_FIXO, DESCRICAO, Localizacao.create(null, null, ENDERECO), instante));

        OcorrenciaDetalheResult detalhe = consulta.buscarPorId(new OcorrenciaId(ID_FIXO)).orElseThrow();

        assertEquals(instante, detalhe.registradaEm());
        assertEquals(654_321_000, detalhe.registradaEm().getNano());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("localizacoes")
    void buscarPorIdPreservaLocalizacaoPersistida(
            String nome, Double latitude, Double longitude, String endereco
    ) {
        escrita.save(ocorrencia(ID_FIXO, DESCRICAO, Localizacao.create(latitude, longitude, endereco), REGISTRADA_EM));

        Localizacao localizacao = consulta.buscarPorId(new OcorrenciaId(ID_FIXO)).orElseThrow().localizacao();

        assertEquals(Optional.ofNullable(latitude), localizacao.latitude());
        assertEquals(Optional.ofNullable(longitude), localizacao.longitude());
        assertEquals(Optional.ofNullable(endereco), localizacao.enderecoInformado());
    }

    static Stream<Arguments> localizacoes() {
        return Stream.of(
                Arguments.of("coordenadas presentes sem endereço", -23.55052, -46.633308, null),
                Arguments.of("coordenadas iguais a zero", 0.0, 0.0, null),
                Arguments.of("coordenadas ausentes com endereço", null, null, ENDERECO),
                Arguments.of("coordenadas e endereço", 10.5, -20.5, ENDERECO),
                Arguments.of("extremos geográficos", 90.0, -180.0, null)
        );
    }

    @Test
    void buscarPorIdNaoExecutaEscritaNemConsultaAlemDaChavePrimaria() {
        escrita.save(ocorrencia(ID_FIXO, DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM));
        capturaSql.reiniciar();

        consulta.buscarPorId(new OcorrenciaId(ID_FIXO));

        List<String> comandos = capturaSql.comandos();
        assertEquals(1, comandos.size(), comandos.toString());
        assertTrue(comandos.getFirst().toLowerCase().startsWith("select"), comandos.getFirst());
    }

    @Test
    void buscarPorIdNaoTransformaFalhaDeMapeamentoEmVazio() throws SQLException {
        inserirLinhaForaDoDominioComEnderecoComBordasEmBranco(ID_FIXO, "  " + ENDERECO + "  ");

        DadosPersistidosInconsistentesException erro = assertThrows(
                DadosPersistidosInconsistentesException.class,
                () -> consulta.buscarPorId(new OcorrenciaId(ID_FIXO)));

        assertEquals(ID_FIXO, erro.getOcorrenciaId());
    }

    @Test
    void listarRetornaPaginaVaziaQuandoNaoHaOcorrencias() {
        PaginaOcorrenciasResult pagina = consulta.listar(new PaginacaoOcorrencias(0, 20));

        assertTrue(pagina.itens().isEmpty());
        assertEquals(0, pagina.page());
        assertEquals(20, pagina.size());
        assertEquals(0L, pagina.totalElementos());
        assertEquals(0L, pagina.totalPaginas());
    }

    @Test
    void listarRetornaApenasUmaOcorrenciaComSomenteIdStatusEInstante() {
        Instant instante = Instant.parse("2026-03-04T05:06:07.654321Z");
        gravar(1, instante);

        PaginaOcorrenciasResult pagina = consulta.listar(new PaginacaoOcorrencias(0, 20));

        assertEquals(
                List.of(new OcorrenciaResumoResult(new OcorrenciaId(idDe(1)), StatusOcorrencia.RECEBIDA, instante)),
                pagina.itens());
        assertEquals(1L, pagina.totalElementos());
        assertEquals(1L, pagina.totalPaginas());
        assertEquals(654_321_000, pagina.itens().getFirst().registradaEm().getNano());
    }

    @Test
    void listarOrdenaPorRegistradaEmDecrescenteIndependenteDaOrdemDeGravacao() {
        gravar(3, instanteDe(3));
        gravar(1, instanteDe(1));
        gravar(5, instanteDe(5));
        gravar(2, instanteDe(2));
        gravar(4, instanteDe(4));

        PaginaOcorrenciasResult pagina = consulta.listar(new PaginacaoOcorrencias(0, 20));

        assertEquals(List.of(idDe(5), idDe(4), idDe(3), idDe(2), idDe(1)), idsDe(pagina));
        assertEquals(5L, pagina.totalElementos());
    }

    @Test
    void listarPaginaPrimeiraIntermediariaEUltimaComTotalConsistente() {
        gravarSequencia(7);

        PaginaOcorrenciasResult primeira = consulta.listar(new PaginacaoOcorrencias(0, 3));
        PaginaOcorrenciasResult intermediaria = consulta.listar(new PaginacaoOcorrencias(1, 3));
        PaginaOcorrenciasResult ultima = consulta.listar(new PaginacaoOcorrencias(2, 3));

        assertEquals(List.of(idDe(7), idDe(6), idDe(5)), idsDe(primeira));
        assertEquals(List.of(idDe(4), idDe(3), idDe(2)), idsDe(intermediaria));
        assertEquals(List.of(idDe(1)), idsDe(ultima));
        for (PaginaOcorrenciasResult pagina : List.of(primeira, intermediaria, ultima)) {
            assertEquals(7L, pagina.totalElementos());
            assertEquals(3L, pagina.totalPaginas());
            assertEquals(3, pagina.size());
        }
        assertEquals(0, primeira.page());
        assertEquals(1, intermediaria.page());
        assertEquals(2, ultima.page());
    }

    @Test
    void listarPaginaAlemDoTotalRetornaVaziaPreservandoTotais() {
        gravarSequencia(7);

        PaginaOcorrenciasResult logoApos = consulta.listar(new PaginacaoOcorrencias(3, 3));
        PaginaOcorrenciasResult muitoAlem = consulta.listar(new PaginacaoOcorrencias(500, 50));

        for (PaginaOcorrenciasResult pagina : List.of(logoApos, muitoAlem)) {
            assertTrue(pagina.itens().isEmpty());
            assertEquals(7L, pagina.totalElementos());
        }
        assertEquals(3, logoApos.page());
        assertEquals(500, muitoAlem.page());
        assertEquals(50, muitoAlem.size());
    }

    @Test
    void listarComSizeUmPercorreUmaOcorrenciaPorPagina() {
        gravarSequencia(3);

        assertEquals(List.of(idDe(3)), idsDe(consulta.listar(new PaginacaoOcorrencias(0, 1))));
        assertEquals(List.of(idDe(2)), idsDe(consulta.listar(new PaginacaoOcorrencias(1, 1))));
        PaginaOcorrenciasResult ultima = consulta.listar(new PaginacaoOcorrencias(2, 1));
        assertEquals(List.of(idDe(1)), idsDe(ultima));
        assertEquals(3L, ultima.totalElementos());
        assertEquals(3L, ultima.totalPaginas());
        assertTrue(consulta.listar(new PaginacaoOcorrencias(3, 1)).itens().isEmpty());
    }

    @Test
    void listarComSizeCinquentaRetornaNoMaximoCinquentaItensPorPagina() {
        gravarSequencia(55);

        PaginaOcorrenciasResult primeira = consulta.listar(new PaginacaoOcorrencias(0, 50));
        PaginaOcorrenciasResult segunda = consulta.listar(new PaginacaoOcorrencias(1, 50));

        assertEquals(50, primeira.itens().size());
        assertEquals(idDe(55), idsDe(primeira).getFirst());
        assertEquals(idDe(6), idsDe(primeira).getLast());
        assertEquals(List.of(idDe(5), idDe(4), idDe(3), idDe(2), idDe(1)), idsDe(segunda));
        assertEquals(55L, primeira.totalElementos());
        assertEquals(55L, segunda.totalElementos());
        assertEquals(2L, primeira.totalPaginas());
    }

    @Test
    void listarDesempataInstantesIguaisPorUuidDecrescenteSegundoOPostgreSql() {
        gravarComId(ID_BYTE_ALTO_MINIMO, INSTANTE_COMUM);
        gravarComId(ID_ZERO_UM, INSTANTE_COMUM);
        gravarComId(ID_MAXIMO, INSTANTE_COMUM);
        gravarComId(ID_BYTE_ALTO_MAXIMO_POSITIVO, INSTANTE_COMUM);

        PaginaOcorrenciasResult pagina = consulta.listar(new PaginacaoOcorrencias(0, 20));

        assertEquals(
                List.of(ID_MAXIMO, ID_BYTE_ALTO_MINIMO, ID_BYTE_ALTO_MAXIMO_POSITIVO, ID_ZERO_UM),
                idsDe(pagina));
    }

    @Test
    void listarMantemDesempatePorUuidEntrePaginas() {
        gravarComId(ID_ZERO_UM, INSTANTE_COMUM);
        gravarComId(ID_MAXIMO, INSTANTE_COMUM);
        gravarComId(ID_BYTE_ALTO_MAXIMO_POSITIVO, INSTANTE_COMUM);
        gravarComId(ID_BYTE_ALTO_MINIMO, INSTANTE_COMUM);

        PaginaOcorrenciasResult primeira = consulta.listar(new PaginacaoOcorrencias(0, 2));
        PaginaOcorrenciasResult segunda = consulta.listar(new PaginacaoOcorrencias(1, 2));

        assertEquals(List.of(ID_MAXIMO, ID_BYTE_ALTO_MINIMO), idsDe(primeira));
        assertEquals(List.of(ID_BYTE_ALTO_MAXIMO_POSITIVO, ID_ZERO_UM), idsDe(segunda));
    }

    @Test
    void listarPriorizaInstanteSobreUuidEUsaUuidSomenteParaEmpates() {
        gravarComId(ID_MAXIMO, INSTANTE_COMUM);
        gravarComId(ID_BYTE_ALTO_MINIMO, INSTANTE_COMUM);
        gravarComId(ID_ZERO_UM, INSTANTE_COMUM.plusNanos(1_000));

        PaginaOcorrenciasResult pagina = consulta.listar(new PaginacaoOcorrencias(0, 20));

        assertEquals(List.of(ID_ZERO_UM, ID_MAXIMO, ID_BYTE_ALTO_MINIMO), idsDe(pagina));
    }

    @Test
    void listarRepetidoRetornaExatamenteOMesmoResultado() {
        gravarSequencia(7);
        gravarComId(ID_MAXIMO, instanteDe(7));
        PaginacaoOcorrencias paginacao = new PaginacaoOcorrencias(1, 3);

        PaginaOcorrenciasResult primeira = consulta.listar(paginacao);
        PaginaOcorrenciasResult segunda = consulta.listar(paginacao);

        assertEquals(primeira, segunda);
    }

    @Test
    void listarPercorrendoTodasAsPaginasNaoDuplicaNemOmiteOcorrencias() {
        gravarSequencia(11);
        List<UUID> percorridos = new ArrayList<>();

        for (int numero = 0; numero < 6; numero++) {
            PaginaOcorrenciasResult pagina = consulta.listar(new PaginacaoOcorrencias(numero, 2));
            assertEquals(11L, pagina.totalElementos());
            percorridos.addAll(idsDe(pagina));
        }

        assertEquals(
                List.of(idDe(11), idDe(10), idDe(9), idDe(8), idDe(7), idDe(6),
                        idDe(5), idDe(4), idDe(3), idDe(2), idDe(1)),
                percorridos);
    }

    @Test
    void listarAplicaLimiteEOffsetNoSqlEnviadoAoBanco() {
        gravarSequencia(7);
        capturaSql.reiniciar();

        PaginaOcorrenciasResult pagina = consulta.listar(new PaginacaoOcorrencias(1, 3));

        assertEquals(3, pagina.itens().size());
        List<String> consultasDeLinhas = consultasDeListagem();
        assertEquals(1, consultasDeLinhas.size(), capturaSql.comandos().toString());
        assertTrue(consultasDeLinhas.getFirst().matches("(?is).*\\b(limit|fetch\\s+first)\\b.*"),
                consultasDeLinhas.getFirst());
        assertTrue(consultasDeLinhas.getFirst().matches("(?is).*\\boffset\\b.*"),
                consultasDeLinhas.getFirst());
    }

    @Test
    void listarOrdenaNoSqlPorRegistradaEmEIdDecrescentes() {
        gravarSequencia(2);
        capturaSql.reiniciar();

        consulta.listar(new PaginacaoOcorrencias(0, 20));

        assertTrue(consultasDeListagem().getFirst()
                        .matches("(?is).*order\\s+by\\s+\\w+\\.registrada_em\\s+desc\\s*,\\s*\\w+\\.id\\s+desc.*"),
                consultasDeListagem().getFirst());
    }

    @Test
    void listarSelecionaSomenteIdStatusERegistradaEmSemCamposSensiveis() {
        gravarSequencia(2);
        capturaSql.reiniciar();

        consulta.listar(new PaginacaoOcorrencias(0, 20));

        String sql = consultasDeListagem().getFirst().toLowerCase();
        String colunas = sql.substring(sql.indexOf("select") + "select".length(), sql.indexOf(" from "));
        assertTrue(colunas.contains(".id"), colunas);
        assertTrue(colunas.contains(".status"), colunas);
        assertTrue(colunas.contains(".registrada_em"), colunas);
        assertEquals(3, colunas.split(",").length, colunas);
        for (String proibida : List.of(
                "descricao", "telefone_contato", "latitude", "longitude", "endereco_informado")) {
            assertFalse(sql.contains(proibida), proibida + " em: " + sql);
        }
    }

    @Test
    void listarExecutaSomenteConsultasDeLeituraAlemDeContarQuandoNecessario() {
        gravarSequencia(7);
        capturaSql.reiniciar();

        consulta.listar(new PaginacaoOcorrencias(500, 50));

        List<String> comandos = capturaSql.comandos();
        assertEquals(2, comandos.size(), comandos.toString());
        assertTrue(comandos.stream().allMatch(sql -> sql.toLowerCase().startsWith("select")), comandos.toString());
        assertTrue(comandos.stream().anyMatch(sql -> sql.toLowerCase().contains("count(")), comandos.toString());
        assertEquals(7L, contarNoBanco());
    }

    private static final UUID ID_MAXIMO = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
    private static final UUID ID_BYTE_ALTO_MINIMO = UUID.fromString("80000000-0000-0000-0000-000000000000");
    private static final UUID ID_BYTE_ALTO_MAXIMO_POSITIVO = UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff");
    private static final UUID ID_ZERO_UM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final Instant INSTANTE_COMUM = Instant.parse("2026-05-05T10:00:00.500000Z");
    private static final Instant INSTANTE_BASE = Instant.parse("2026-01-01T00:00:00Z");

    private static UUID idDe(int numero) {
        return new UUID(0L, numero);
    }

    private static Instant instanteDe(int numero) {
        return INSTANTE_BASE.plusSeconds(numero);
    }

    private static List<UUID> idsDe(PaginaOcorrenciasResult pagina) {
        return pagina.itens().stream().map(item -> item.id().value()).toList();
    }

    private void gravar(int numero, Instant instante) {
        gravarComId(idDe(numero), instante);
    }

    private void gravarComId(UUID id, Instant instante) {
        escrita.save(ocorrencia(id, DESCRICAO, Localizacao.create(-23.55052, -46.633308, ENDERECO), instante));
    }

    private void gravarSequencia(int quantidade) {
        for (int numero = 1; numero <= quantidade; numero++) {
            gravar(numero, instanteDe(numero));
        }
    }

    private List<String> consultasDeListagem() {
        return capturaSql.comandos().stream()
                .filter(sql -> sql.toLowerCase().contains("from ocorrencias"))
                .filter(sql -> !sql.toLowerCase().contains("count("))
                .toList();
    }

    private long contarNoBanco() {
        try (Connection connection = abrirConexaoVerificada();
             PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM ocorrencias");
             var resultado = statement.executeQuery()) {
            assertTrue(resultado.next());
            return resultado.getLong(1);
        } catch (SQLException erro) {
            throw new IllegalStateException(erro);
        }
    }

    private static Ocorrencia ocorrencia(UUID id, String descricao, Localizacao localizacao, Instant registradaEm) {
        return Ocorrencia.create(new OcorrenciaId(id), descricao, TELEFONE, localizacao, registradaEm);
    }

    private void inserirLinhaForaDoDominioComEnderecoComBordasEmBranco(UUID id, String endereco) throws SQLException {
        try (Connection connection = abrirConexaoVerificada();
             PreparedStatement statement = connection.prepareStatement(INSERT_BRUTO)) {
            statement.setString(1, id.toString());
            statement.setString(2, DESCRICAO);
            statement.setString(3, TELEFONE);
            statement.setString(4, endereco);
            statement.setString(5, REGISTRADA_EM.toString());
            assertEquals(1, statement.executeUpdate());
        }
    }

    private void removerTodasAsOcorrenciasDoBancoDescartavel() throws SQLException {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        try (Connection connection = abrirConexaoVerificada();
             PreparedStatement statement = connection.prepareStatement("DELETE FROM ocorrencias")) {
            statement.executeUpdate();
        }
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

    static final class CapturaSql implements StatementInspector {

        private final List<String> comandos = new CopyOnWriteArrayList<>();

        @Override
        public String inspect(String sql) {
            comandos.add(sql);
            return sql;
        }

        void reiniciar() {
            comandos.clear();
        }

        List<String> comandos() {
            return List.copyOf(comandos);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class CapturaSqlConfiguration {

        @Bean
        CapturaSql capturaSql() {
            return new CapturaSql();
        }

        @Bean
        HibernatePropertiesCustomizer capturaSqlCustomizer(CapturaSql capturaSql) {
            return propriedades -> propriedades.put(AvailableSettings.STATEMENT_INSPECTOR, capturaSql);
        }
    }
}
