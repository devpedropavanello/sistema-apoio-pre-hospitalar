package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.configuration;

import br.com.pavanello.prehospitalar.TestcontainersConfiguration;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.RegistrarOcorrenciaUseCase;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.OcorrenciaRepository;
import br.com.pavanello.prehospitalar.ocorrencia.application.service.RegistrarOcorrenciaService;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.adapter.OcorrenciaRepositoryJpaAdapter;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.SpringDataOcorrenciaRepository;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.interceptor.BeanFactoryTransactionAttributeSourceAdvisor;
import org.springframework.transaction.interceptor.TransactionAttribute;
import org.springframework.transaction.interceptor.TransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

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
class OcorrenciaApplicationConfigurationTest {

    private static final String BANCO_ADMINISTRATIVO_DO_CONTAINER = "postgres";

    @Autowired
    private ApplicationContext context;

    @Autowired
    private RegistrarOcorrenciaUseCase useCase;

    @Autowired
    private OcorrenciaRepository ocorrenciaRepository;

    @Autowired
    private SpringDataOcorrenciaRepository springDataRepository;

    @Autowired
    private PostgreSQLContainer container;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    @Autowired
    private FlywayMigrationStrategy migrationStrategy;

    @Test
    void expoExatamenteUmClockUtcNomeadoOcorrenciaClock() {
        Map<String, Clock> clocks = context.getBeansOfType(Clock.class);

        assertEquals(List.of("ocorrenciaClock"), List.copyOf(clocks.keySet()));
        Clock clock = clocks.get("ocorrenciaClock");
        assertEquals(ZoneOffset.UTC, clock.getZone());
        assertEquals(Clock.systemUTC(), clock);
    }

    @Test
    void expoExatamenteUmCasoDeUsoDeRegistro() {
        Map<String, RegistrarOcorrenciaUseCase> casosDeUso = context.getBeansOfType(RegistrarOcorrenciaUseCase.class);

        assertEquals(List.of("registrarOcorrenciaUseCase"), List.copyOf(casosDeUso.keySet()));
        assertSame(useCase, casosDeUso.get("registrarOcorrenciaUseCase"));
        assertEquals(RegistrarOcorrenciaService.class, AopUtils.getTargetClass(useCase));
    }

    @Test
    void vinculaOCasoDeUsoAoAdaptadorJpaERepositorioSpringDataReais() {
        assertEquals(1, context.getBeansOfType(OcorrenciaRepository.class).size());
        assertEquals(1, context.getBeansOfType(SpringDataOcorrenciaRepository.class).size());
        assertInstanceOf(OcorrenciaRepositoryJpaAdapter.class, ocorrenciaRepository);

        Object servico = AopTestUtils.getTargetObject(useCase);
        assertSame(ocorrenciaRepository, ReflectionTestUtils.getField(servico, "ocorrenciaRepository"));
        assertSame(springDataRepository, ReflectionTestUtils.getField(ocorrenciaRepository, "repository"));
    }

    @Test
    void usaOGerenciadorTransacionalJpaDaAutoconfiguracao() {
        Map<String, PlatformTransactionManager> gerenciadores = context.getBeansOfType(PlatformTransactionManager.class);

        assertEquals(List.of("transactionManager"), List.copyOf(gerenciadores.keySet()));
        assertInstanceOf(JpaTransactionManager.class, gerenciadores.get("transactionManager"));
    }

    @Test
    void casoDeUsoEAcessadoPorProxyComInterceptadorTransacionalRequired() throws Exception {
        assertTrue(AopUtils.isAopProxy(useCase));
        Advised advised = (Advised) useCase;

        List<BeanFactoryTransactionAttributeSourceAdvisor> advisorsTransacionais = List.of(advised.getAdvisors())
                .stream()
                .filter(BeanFactoryTransactionAttributeSourceAdvisor.class::isInstance)
                .map(BeanFactoryTransactionAttributeSourceAdvisor.class::cast)
                .toList();
        assertEquals(1, advisorsTransacionais.size());
        BeanFactoryTransactionAttributeSourceAdvisor advisor = advisorsTransacionais.getFirst();
        assertInstanceOf(TransactionInterceptor.class, advisor.getAdvice());
        assertSame(context.getBean(TransactionInterceptor.class), advisor.getAdvice());

        Method registrar = RegistrarOcorrenciaUseCase.class.getMethod(
                "registrar",
                RegistrarOcorrenciaCommand.class);
        assertTrue(AopUtils.canApply(advisor, RegistrarOcorrenciaService.class));
        assertTrue(advisor.getPointcut().getMethodMatcher().matches(registrar, RegistrarOcorrenciaService.class));

        TransactionAttribute atributo = context.getBean(TransactionAttributeSource.class)
                .getTransactionAttribute(registrar, RegistrarOcorrenciaService.class);
        assertNotNull(atributo);
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRED, atributo.getPropagationBehavior());
        assertFalse(atributo.isReadOnly());
    }

    @Test
    void naoDuplicaBeansDeComposicao() {
        assertEquals(1, context.getBeanNamesForType(Clock.class).length);
        assertEquals(1, context.getBeanNamesForType(RegistrarOcorrenciaUseCase.class).length);
        assertEquals(1, context.getBeanNamesForType(OcorrenciaRepository.class).length);
        assertEquals(1, context.getBeanNamesForType(SpringDataOcorrenciaRepository.class).length);
        assertEquals(1, context.getBeanNamesForType(TransactionInterceptor.class).length);
        assertEquals(1, context.getBeanNamesForType(FlywayMigrationStrategy.class).length);
    }

    @Test
    void contextoSobeSomenteSobBancoDescartavelEMigrationAplicada() {
        TestcontainersConfiguration.verificarContainerDescartavel(container);
        TestcontainersConfiguration.verificarDataSource(container, dataSource);
        TestcontainersConfiguration.verificarDataSource(container, flyway.getConfiguration().getDataSource());

        MigrationInfo atual = flyway.info().current();
        assertNotNull(atual);
        assertEquals("2", atual.getVersion().getVersion());
        assertEquals(MigrationState.SUCCESS, atual.getState());
    }

    @Test
    void estrategiaRejeitaDatabaseDiferenteDoContainerAntesDeQualquerMigration() throws Exception {
        try (Connection leitura = abrirConexaoSomenteLeituraNoBancoAdministrativo()) {
            leitura.setReadOnly(true);

            IllegalStateException identidade = assertThrows(
                    IllegalStateException.class,
                    () -> TestcontainersConfiguration.verificarIdentidadeNoServidor(container, leitura));
            assertTrue(identidade.getMessage().contains("database"), identidade.getMessage());
            assertTrue(identidade.getMessage().contains(BANCO_ADMINISTRATIVO_DO_CONTAINER), identidade.getMessage());

            IllegalStateException conexao = assertThrows(
                    IllegalStateException.class,
                    () -> TestcontainersConfiguration.verificarConexao(container, leitura));
            assertTrue(conexao.getMessage().contains("URL"), conexao.getMessage());

            assertNull(consultarTexto(leitura, "SELECT to_regclass('public.flyway_schema_history')::text"));
            assertNull(consultarTexto(leitura, "SELECT to_regclass('public.ocorrencias')::text"));
        }

        Flyway apontandoParaOutroDatabase = Flyway.configure()
                .dataSource(urlDoBancoAdministrativo(), container.getUsername(), container.getPassword())
                .load();

        IllegalStateException erro = assertThrows(
                IllegalStateException.class,
                () -> migrationStrategy.migrate(apontandoParaOutroDatabase));
        assertTrue(erro.getMessage().contains("Banco descartável não comprovado"), erro.getMessage());

        try (Connection leitura = abrirConexaoSomenteLeituraNoBancoAdministrativo()) {
            assertNull(consultarTexto(leitura, "SELECT to_regclass('public.flyway_schema_history')::text"));
            assertNull(consultarTexto(leitura, "SELECT to_regclass('public.ocorrencias')::text"));
        }
    }

    private Connection abrirConexaoSomenteLeituraNoBancoAdministrativo() throws SQLException {
        Connection connection = DriverManager.getConnection(
                urlDoBancoAdministrativo(), container.getUsername(), container.getPassword());
        connection.setReadOnly(true);
        return connection;
    }

    private String urlDoBancoAdministrativo() {
        String url = container.getJdbcUrl();
        String sufixo = "/" + container.getDatabaseName();
        int posicao = url.indexOf(sufixo);
        assertTrue(posicao > 0, url);
        return url.substring(0, posicao) + "/" + BANCO_ADMINISTRATIVO_DO_CONTAINER
                + url.substring(posicao + sufixo.length());
    }

    private static String consultarTexto(Connection connection, String sql) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet resultado = statement.executeQuery()) {
            assertTrue(resultado.next());
            return resultado.getString(1);
        }
    }
}
