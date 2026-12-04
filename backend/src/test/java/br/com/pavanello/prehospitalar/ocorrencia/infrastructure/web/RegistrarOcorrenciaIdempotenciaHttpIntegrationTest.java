package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web;

import br.com.pavanello.prehospitalar.PreHospitalarApiApplication;
import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.AvaliarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.AvaliarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import com.jayway.jsonpath.JsonPath;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class RegistrarOcorrenciaIdempotenciaHttpIntegrationTest {

    private static final String CABECALHO = "Idempotency-Key";
    private static final String TELEFONE = "+5511999990002";
    private static final String ENDERECO = "Rua Sintética, 300";
    private static final String SQL_CONTAR_OCORRENCIAS = "SELECT COUNT(*) FROM ocorrencias WHERE descricao LIKE ?";
    private static final String SQL_CONTAR_RESERVAS = """
            SELECT COUNT(*) FROM ocorrencia_idempotencias i
              JOIN ocorrencias o ON o.id = i.ocorrencia_id
             WHERE o.descricao LIKE ?
            """;
    private static final int PARTICIPANTES_CONCORRENTES = 8;

    @LocalServerPort
    private int porta;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private AvaliarOcorrenciaUseCase avaliarOcorrenciaUseCase;

    private final List<UUID> idsRastreados = new ArrayList<>();
    private HttpClient cliente;
    private String marcador;

    @BeforeEach
    void prepararBancoDescartavel() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        cliente = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        marcador = "idem-" + UUID.randomUUID();
    }

    @AfterEach
    void removerRegistrosRastreados() {
        cliente.close();
        for (UUID id : idsRastreados) {
            jdbc.update("DELETE FROM ocorrencia_idempotencias WHERE ocorrencia_id = ?", id);
            jdbc.update("DELETE FROM ocorrencias WHERE id = ?", id);
        }
        idsRastreados.clear();
    }

    @Test
    void reenvioDaMesmaTentativaNaoDuplicaAOcorrencia() throws Exception {
        String chave = UUID.randomUUID().toString();

        HttpResponse<String> primeira = postar(corpo("A"), chave);
        HttpResponse<String> segunda = postar(corpo("A"), chave);

        assertEquals(201, primeira.statusCode());
        assertEquals(201, segunda.statusCode());
        assertEquals(idDe(primeira), idDe(segunda));
        assertEquals(1, contarOcorrencias());
        assertEquals(1, contarReservas());
    }

    @Test
    void repeticaoDevolveExatamenteOCorpoOriginalSemDadosAdicionais() throws Exception {
        String chave = UUID.randomUUID().toString();

        HttpResponse<String> primeira = postar(corpo("A"), chave);
        HttpResponse<String> segunda = postar(corpo("A"), chave);

        assertEquals(primeira.body(), segunda.body());
        Map<String, Object> campos = JsonPath.read(segunda.body(), "$");
        assertEquals(Set.of("id", "status", "registradaEm"), campos.keySet());
        assertEquals("RECEBIDA", JsonPath.read(segunda.body(), "$.status"));
        assertEquals("no-store", segunda.headers().firstValue("Cache-Control").orElseThrow());
    }

    @Test
    void chaveEmMaiusculasEhTratadaComoAMesmaChave() throws Exception {
        UUID chave = UUID.randomUUID();

        HttpResponse<String> primeira = postar(corpo("A"), chave.toString().toLowerCase());
        HttpResponse<String> segunda = postar(corpo("A"), chave.toString().toUpperCase());

        assertEquals(201, segunda.statusCode());
        assertEquals(idDe(primeira), idDe(segunda));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void mesmaChaveComConteudoDiferenteDevolveConflitoSemNovaOcorrencia() throws Exception {
        String chave = UUID.randomUUID().toString();
        HttpResponse<String> original = postar(corpo("A"), chave);

        HttpResponse<String> conflitante = postar(corpo("B"), chave);

        assertEquals(201, original.statusCode());
        assertEquals(409, conflitante.statusCode());
        assertEquals("no-store", conflitante.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(conflitante.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
        assertEquals("CHAVE_IDEMPOTENCIA_CONFLITANTE", JsonPath.read(conflitante.body(), "$.codigo"));
        assertEquals(CABECALHO, JsonPath.read(conflitante.body(), "$.campo"));
        assertFalse(conflitante.body().contains(chave));
        assertFalse(conflitante.body().contains(idDe(original)));
        assertEquals(1, contarOcorrencias());
        assertEquals(1, contarReservas());
    }

    @Test
    void conteudoOriginalPermaneceIntactoAposConflito() throws Exception {
        String chave = UUID.randomUUID().toString();
        HttpResponse<String> original = postar(corpo("A"), chave);
        postar(corpo("B"), chave);

        HttpResponse<String> repeticao = postar(corpo("A"), chave);

        assertEquals(201, repeticao.statusCode());
        assertEquals(original.body(), repeticao.body());
    }

    @Test
    void clienteLegadoSemChaveContinuaCriandoUmaOcorrenciaPorRequisicao() throws Exception {
        HttpResponse<String> primeira = postar(corpo("A"), null);
        HttpResponse<String> segunda = postar(corpo("A"), null);

        assertEquals(201, primeira.statusCode());
        assertEquals(201, segunda.statusCode());
        assertNotEquals(idDe(primeira), idDe(segunda));
        assertEquals(2, contarOcorrencias());
        assertEquals(0, contarReservas());
    }

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(strings = {
            "nao-e-uuid",
            "3f2504e0-4f89-11d3-9a0c-0305e82c3301",
            "01890a5d-ac96-774b-bcce-b302099a8057",
            "00000000-0000-0000-0000-000000000000",
            "3f2504e04f8941d39a0c0305e82c3301",
            "3f2504e0-4f89-41d3-9a0c-0305e82c3301,3f2504e0-4f89-41d3-9a0c-0305e82c3302"
    })
    void chavePresenteEInvalidaDevolve400SemRegistrar(String valor) throws Exception {
        HttpResponse<String> resposta = postar(corpo("A"), valor);

        assertRespostaChaveInvalida(resposta);
        assertEquals(0, contarOcorrencias());
        assertEquals(0, contarReservas());
    }

    @Test
    void chaveVaziaDevolve400EnaoComportamentoLegado() throws Exception {
        HttpResponse<String> resposta = postar(corpo("A"), "");

        assertRespostaChaveInvalida(resposta);
        assertEquals(0, contarOcorrencias());
    }

    @Test
    void cabecalhoDuplicadoDevolve400MesmoComValoresIguais() throws Exception {
        String chave = UUID.randomUUID().toString();

        HttpResponse<String> mesmaChave = postarComCabecalhos(corpo("A"), chave, chave);
        HttpResponse<String> chavesDiferentes = postarComCabecalhos(
                corpo("A"), chave, UUID.randomUUID().toString());

        assertRespostaChaveInvalida(mesmaChave);
        assertRespostaChaveInvalida(chavesDiferentes);
        assertEquals(0, contarOcorrencias());
    }

    @Test
    void comandoInvalidoComChaveValidaMantemOContratoDeValidacaoENaoReservaAChave() throws Exception {
        String chave = UUID.randomUUID().toString();
        String corpoInvalido = "{\"descricao\":\"" + marcador + "\",\"telefoneContato\":\"invalido\","
                + "\"localizacao\":{\"enderecoInformado\":\"" + ENDERECO + "\"}}";

        HttpResponse<String> invalida = postar(corpoInvalido, chave);

        assertEquals(422, invalida.statusCode());
        assertEquals("telefoneContato", JsonPath.read(invalida.body(), "$.campo"));
        assertEquals("FORMATO_INVALIDO", JsonPath.read(invalida.body(), "$.codigo"));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM ocorrencia_idempotencias WHERE chave = ?::uuid", Integer.class, chave));

        HttpResponse<String> valida = postar(corpo("A"), chave);

        assertEquals(201, valida.statusCode());
    }

    @Test
    void chaveInvalidaTemPrecedenciaSobreComandoInvalido() throws Exception {
        String corpoInvalido = "{\"descricao\":\"\",\"telefoneContato\":\"invalido\"}";

        HttpResponse<String> resposta = postar(corpoInvalido, "nao-e-uuid");

        assertRespostaChaveInvalida(resposta);
    }

    @Test
    void registroPublicoContinuaIndependenteDeAutenticacaoProfissional() throws Exception {
        String chave = UUID.randomUUID().toString();

        HttpResponse<String> semCredencial = postar(corpo("A"), chave);
        HttpRequest comBearerInvalido = HttpRequest.newBuilder(URI.create(url()))
                .header("Content-Type", "application/json")
                .header(CABECALHO, chave)
                .header("Authorization", "Bearer token-desconhecido")
                .POST(HttpRequest.BodyPublishers.ofString(corpo("A")))
                .build();
        HttpResponse<String> repeticao = cliente.send(comBearerInvalido, HttpResponse.BodyHandlers.ofString());
        rastrear(repeticao);

        assertEquals(201, semCredencial.statusCode());
        assertEquals(201, repeticao.statusCode());
        assertEquals(idDe(semCredencial), idDe(repeticao));
    }

    @Test
    void reenvioAposAvaliacaoDevolveOComprovanteOriginalComStatusRecebida() throws Exception {
        String chave = UUID.randomUUID().toString();
        HttpResponse<String> original = postar(corpo("A"), chave);
        avaliarOcorrenciaUseCase.avaliar(new AvaliarOcorrenciaCommand(
                new OcorrenciaId(UUID.fromString(idDe(original))),
                "Observação sintética da avaliação",
                AutorAvaliacao.create("https://emissor.teste.invalid/realms/sintetico", "sujeito-sintetico")));
        assertEquals("AVALIADA", jdbc.queryForObject(
                "SELECT status FROM ocorrencias WHERE id = ?::uuid", String.class, idDe(original)));

        HttpResponse<String> repeticao = postar(corpo("A"), chave);

        assertEquals(201, repeticao.statusCode());
        assertEquals(original.body(), repeticao.body());
        assertEquals("RECEBIDA", JsonPath.read(repeticao.body(), "$.status"));
        assertEquals("AVALIADA", jdbc.queryForObject(
                "SELECT status FROM ocorrencias WHERE id = ?::uuid", String.class, idDe(original)));
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void requisicoesConcorrentesEquivalentesProduzemUmaUnicaOcorrencia() throws Exception {
        String chave = UUID.randomUUID().toString();

        List<HttpResponse<String>> respostas = dispararConcorrentemente(
                PARTICIPANTES_CONCORRENTES, indice -> () -> postar(corpo("A"), chave));

        respostas.forEach(this::rastrear);
        assertTrue(respostas.stream().allMatch(resposta -> resposta.statusCode() == 201));
        assertEquals(1, respostas.stream().map(RegistrarOcorrenciaIdempotenciaHttpIntegrationTest::idDe).distinct().count());
        assertEquals(1, respostas.stream().map(HttpResponse::body).distinct().count());
        assertEquals(1, contarOcorrencias());
        assertEquals(1, contarReservas());
    }

    @Test
    void requisicoesConcorrentesDivergentesProduzemUmaGravacaoVencedoraEConflitos() throws Exception {
        String chave = UUID.randomUUID().toString();

        List<HttpResponse<String>> respostas = dispararConcorrentemente(
                PARTICIPANTES_CONCORRENTES,
                indice -> () -> postar(corpo(indice % 2 == 0 ? "A" : "B"), chave));

        respostas.forEach(this::rastrear);
        List<HttpResponse<String>> criadas = respostas.stream().filter(r -> r.statusCode() == 201).toList();
        List<HttpResponse<String>> conflitos = respostas.stream().filter(r -> r.statusCode() == 409).toList();
        assertEquals(PARTICIPANTES_CONCORRENTES / 2, criadas.size());
        assertEquals(PARTICIPANTES_CONCORRENTES / 2, conflitos.size());
        assertEquals(1, criadas.stream().map(RegistrarOcorrenciaIdempotenciaHttpIntegrationTest::idDe).distinct().count());
        assertEquals(1, contarOcorrencias());
        assertEquals(1, contarReservas());
        String descricaoVencedora = jdbc.queryForObject(
                "SELECT descricao FROM ocorrencias WHERE id = ?::uuid", String.class, idDe(criadas.getFirst()));
        assertTrue(descricaoVencedora.endsWith(" A") || descricaoVencedora.endsWith(" B"));
    }

    @Test
    void chavesDistintasConcorrentesCriamOcorrenciasDistintas() throws Exception {
        List<HttpResponse<String>> respostas = dispararConcorrentemente(
                PARTICIPANTES_CONCORRENTES, indice -> () -> postar(corpo("A"), UUID.randomUUID().toString()));

        respostas.forEach(this::rastrear);
        assertTrue(respostas.stream().allMatch(resposta -> resposta.statusCode() == 201));
        assertEquals(PARTICIPANTES_CONCORRENTES, contarOcorrencias());
        assertEquals(PARTICIPANTES_CONCORRENTES, contarReservas());
    }

    @Test
    void idempotenciaSobreviveAReinicializacaoEAOutraInstanciaSobreOMesmoBanco() throws Exception {
        String chave = UUID.randomUUID().toString();
        HttpResponse<String> original;
        try (ConfigurableApplicationContext primeiraInstancia = iniciarOutraInstancia()) {
            original = postarEm(portaDe(primeiraInstancia), corpo("A"), chave);
        }
        rastrear(original);
        assertEquals(201, original.statusCode());

        try (ConfigurableApplicationContext instanciaReiniciada = iniciarOutraInstancia()) {
            HttpResponse<String> repeticaoAposReinicio = postarEm(portaDe(instanciaReiniciada), corpo("A"), chave);
            HttpResponse<String> conflitoAposReinicio = postarEm(portaDe(instanciaReiniciada), corpo("B"), chave);

            assertEquals(201, repeticaoAposReinicio.statusCode());
            assertEquals(original.body(), repeticaoAposReinicio.body());
            assertEquals(409, conflitoAposReinicio.statusCode());
        }

        HttpResponse<String> repeticaoNaInstanciaOriginal = postar(corpo("A"), chave);
        assertEquals(201, repeticaoNaInstanciaOriginal.statusCode());
        assertEquals(original.body(), repeticaoNaInstanciaOriginal.body());
        assertEquals(1, contarOcorrencias());
    }

    @Test
    void substitutoIsoladoNaoEhEquivalenteAoPontoDeInterrogacaoQueODestruiria() throws Exception {
        String chave = UUID.randomUUID().toString();
        HttpResponse<String> original = postar(corpoCru(marcador + " Relato ?", ENDERECO), chave);

        HttpResponse<String> malformada = postar(corpoCru(marcador + " Relato \\uD800", ENDERECO), chave);

        assertEquals(201, original.statusCode());
        assertRespostaFormatoInvalido(malformada, "descricao");
        assertEquals(1, contarOcorrencias());
        assertEquals(1, contarReservas());
    }

    @ParameterizedTest(name = "[{index}] {0} {1}")
    @CsvSource({
            "descricao, \\uD800",
            "descricao, \\uDC00",
            "descricao, \\uDC00\\uD800",
            "enderecoInformado, \\uD800",
            "enderecoInformado, \\uDC00",
            "enderecoInformado, \\uD83D"
    })
    void unicodeMalformadoComChaveDevolve422SemReservarNemRegistrar(String campo, String escape) throws Exception {
        String descricao = "descricao".equals(campo) ? marcador + " X" + escape : marcador + " X";
        String endereco = "descricao".equals(campo) ? ENDERECO : "Rua " + escape;
        String chave = UUID.randomUUID().toString();

        HttpResponse<String> rejeitada = postar(corpoCru(descricao, endereco), chave);

        assertRespostaFormatoInvalido(rejeitada, campo);
        assertEquals(0, contarOcorrencias());
        assertEquals(0, contarReservas());

        HttpResponse<String> valida = postar(corpo("A"), chave);
        assertEquals(201, valida.statusCode());
        assertEquals(1, contarOcorrencias());
        assertEquals(1, contarReservas());
    }

    @Test
    void paresUtf16ValidosContinuamAceitosEReenviosSaoIdempotentes() throws Exception {
        String chave = UUID.randomUUID().toString();
        String corpo = corpoCru(marcador + " \\uD83D\\uDE91 resgate", "Rua \\uD83D\\uDE91");

        HttpResponse<String> primeira = postar(corpo, chave);
        HttpResponse<String> segunda = postar(corpo, chave);

        assertEquals(201, primeira.statusCode());
        assertEquals(201, segunda.statusCode());
        assertEquals(idDe(primeira), idDe(segunda));
        assertEquals(1, contarOcorrencias());
        assertEquals(1, contarReservas());
    }

    @Test
    void unicodeMalformadoSemChaveMantemOComportamentoLegado() throws Exception {
        HttpResponse<String> resposta = postar(corpoCru(marcador + " Relato \\uD800", ENDERECO), null);

        assertEquals(201, resposta.statusCode());
        assertEquals(1, contarOcorrencias());
        assertEquals(0, contarReservas());
    }

    @Test
    void esperaPorLockExcedidaDevolveFalhaSanitizadaLiberaAConexaoEPermiteReenvioManualComAMesmaChave()
            throws Exception {
        String chave = UUID.randomUUID().toString();
        int conexoesAtivasAntes = conexoesAtivas();
        HttpResponse<String> falha;

        try (Connection bloqueador = abrirBloqueadorDaChave(chave)) {
            try {
                falha = postarComLimite(corpo("A"), chave, Duration.ofSeconds(10));
                assertEquals(conexoesAtivasAntes, conexoesAtivas());
            } finally {
                bloqueador.rollback();
            }
        }

        assertEquals(500, falha.statusCode());
        assertEquals("no-store", falha.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(falha.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
        assertEquals("ERRO_INTERNO", JsonPath.read(falha.body(), "$.codigo"));
        assertFalse(falha.body().contains(chave));
        assertFalse(falha.body().contains(marcador));
        assertFalse(falha.body().toLowerCase().contains("lock"));
        assertFalse(falha.body().contains("55P03"));
        assertEquals(0, contarOcorrencias());
        assertEquals(0, contarReservas());

        HttpResponse<String> reenvio = postar(corpo("A"), chave);

        assertEquals(201, reenvio.statusCode());
        assertEquals(1, contarOcorrencias());
        assertEquals(1, contarReservas());
    }

    private Connection abrirBloqueadorDaChave(String chave) throws SQLException {
        Connection conexao = DriverManager.getConnection(
                container.getJdbcUrl(), container.getUsername(), container.getPassword());
        try {
            TestcontainersConfiguration.verificarConexao(container, conexao);
            conexao.setAutoCommit(false);
            try (PreparedStatement insercao = conexao.prepareStatement("""
                    INSERT INTO ocorrencia_idempotencias (chave, versao_hash, hash_comando, ocorrencia_id)
                    VALUES (?::uuid, 1, ?, ?::uuid)
                    """)) {
                insercao.setString(1, chave);
                insercao.setString(2, "c".repeat(64));
                insercao.setString(3, UUID.randomUUID().toString());
                insercao.executeUpdate();
            }
            return conexao;
        } catch (SQLException | RuntimeException erro) {
            conexao.close();
            throw erro;
        }
    }

    private int conexoesAtivas() {
        HikariDataSource hikari = assertInstanceOf(HikariDataSource.class, dataSource);
        return hikari.getHikariPoolMXBean().getActiveConnections();
    }

    private HttpResponse<String> postarComLimite(String corpo, String chave, Duration limite) throws Exception {
        HttpRequest requisicao = HttpRequest.newBuilder(URI.create(url()))
                .header("Content-Type", "application/json")
                .header(CABECALHO, chave)
                .timeout(limite)
                .POST(HttpRequest.BodyPublishers.ofString(corpo))
                .build();
        HttpResponse<String> resposta = cliente.send(requisicao, HttpResponse.BodyHandlers.ofString());
        rastrear(resposta);
        return resposta;
    }

    private void assertRespostaFormatoInvalido(HttpResponse<String> resposta, String campo) {
        assertEquals(422, resposta.statusCode());
        assertEquals(campo, JsonPath.read(resposta.body(), "$.campo"));
        assertEquals("FORMATO_INVALIDO", JsonPath.read(resposta.body(), "$.codigo"));
    }

    private String corpoCru(String descricaoJson, String enderecoJson) {
        return "{\"descricao\":\"" + descricaoJson + "\",\"telefoneContato\":\"" + TELEFONE
                + "\",\"localizacao\":{\"enderecoInformado\":\"" + enderecoJson + "\"}}";
    }

    private ConfigurableApplicationContext iniciarOutraInstancia() {
        return new SpringApplicationBuilder(PreHospitalarApiApplication.class).run(
                "--spring.datasource.url=" + container.getJdbcUrl(),
                "--spring.datasource.username=" + container.getUsername(),
                "--spring.datasource.password=" + container.getPassword(),
                "--server.port=0",
                "--spring.main.banner-mode=off");
    }

    private static int portaDe(ConfigurableApplicationContext contexto) {
        return Integer.parseInt(contexto.getEnvironment().getRequiredProperty("local.server.port"));
    }

    private String corpo(String variante) {
        return "{\"descricao\":\"" + marcador + " " + variante + "\",\"telefoneContato\":\"" + TELEFONE
                + "\",\"localizacao\":{\"enderecoInformado\":\"" + ENDERECO + "\"}}";
    }

    private int contarOcorrencias() {
        return jdbc.queryForObject(SQL_CONTAR_OCORRENCIAS, Integer.class, marcador + "%");
    }

    private int contarReservas() {
        return jdbc.queryForObject(SQL_CONTAR_RESERVAS, Integer.class, marcador + "%");
    }

    private String url() {
        return "http://127.0.0.1:" + porta + "/api/v1/ocorrencias";
    }

    private HttpResponse<String> postar(String corpo, String chave) throws Exception {
        return postarEm(porta, corpo, chave);
    }

    private HttpResponse<String> postarEm(int portaDestino, String corpo, String chave) throws Exception {
        HttpRequest.Builder requisicao = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + portaDestino + "/api/v1/ocorrencias"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(corpo));
        if (chave != null) {
            requisicao.header(CABECALHO, chave);
        }
        HttpResponse<String> resposta = cliente.send(requisicao.build(), HttpResponse.BodyHandlers.ofString());
        rastrear(resposta);
        return resposta;
    }

    private HttpResponse<String> postarComCabecalhos(String corpo, String... chaves) throws Exception {
        HttpRequest.Builder requisicao = HttpRequest.newBuilder(URI.create(url()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(corpo));
        for (String chave : chaves) {
            requisicao.header(CABECALHO, chave);
        }
        HttpResponse<String> resposta = cliente.send(requisicao.build(), HttpResponse.BodyHandlers.ofString());
        rastrear(resposta);
        return resposta;
    }

    private List<HttpResponse<String>> dispararConcorrentemente(
            int participantes, IntFunction<Callable<HttpResponse<String>>> fabrica)
            throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(participantes);
        CountDownLatch prontos = new CountDownLatch(participantes);
        CountDownLatch largada = new CountDownLatch(1);
        try {
            List<Future<HttpResponse<String>>> futuros = new ArrayList<>();
            for (int indice = 0; indice < participantes; indice++) {
                Callable<HttpResponse<String>> tarefa = fabrica.apply(indice);
                futuros.add(executor.submit(() -> {
                    prontos.countDown();
                    largada.await();
                    return tarefa.call();
                }));
            }
            assertTrue(prontos.await(10, TimeUnit.SECONDS));
            largada.countDown();
            List<HttpResponse<String>> respostas = new ArrayList<>();
            for (Future<HttpResponse<String>> futuro : futuros) {
                respostas.add(futuro.get(30, TimeUnit.SECONDS));
            }
            return respostas;
        } finally {
            executor.shutdownNow();
        }
    }

    private void assertRespostaChaveInvalida(HttpResponse<String> resposta) {
        assertEquals(400, resposta.statusCode());
        assertEquals("no-store", resposta.headers().firstValue("Cache-Control").orElseThrow());
        assertEquals("CHAVE_IDEMPOTENCIA_INVALIDA", JsonPath.read(resposta.body(), "$.codigo"));
        assertEquals(CABECALHO, JsonPath.read(resposta.body(), "$.campo"));
    }

    private synchronized void rastrear(HttpResponse<String> resposta) {
        if (resposta.statusCode() == 201) {
            UUID id = UUID.fromString(idDe(resposta));
            if (!idsRastreados.contains(id)) {
                idsRastreados.add(id);
            }
        }
    }

    private static String idDe(HttpResponse<String> resposta) {
        return JsonPath.read(resposta.body(), "$.id");
    }
}
