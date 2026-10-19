package br.com.pavanello.prehospitalar;

import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;

@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    private static final String IMAGEM = "postgres:17";
    private static final String LOOPBACK = "127.0.0.1";
    private static final int POSTGRES_PORT = 5432;
    private static final int PORTA_BANCO_LOCAL = 5433;
    private static final Set<String> HOSTS_LOCAIS = Set.of("localhost", LOOPBACK);

    private static final String IDENTIDADE_NO_SERVIDOR = """
            SELECT current_database(),
                   current_user,
                   RTRIM(pg_read_file('/etc/hostname'), E'\\n'),
                   inet_server_port(),
                   current_setting('server_version_num')
            """;

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(IMAGEM)
                .withReuse(false)
                .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                        new PortBinding(Ports.Binding.bindIp(LOOPBACK), new ExposedPort(POSTGRES_PORT))
                ));
    }

    @Bean
    FlywayMigrationStrategy flywayMigrationStrategy(
            PostgreSQLContainer postgresContainer,
            JdbcConnectionDetails connectionDetails,
            DataSource dataSource
    ) {
        return flyway -> {
            verificarContainerDescartavel(postgresContainer);
            exigir(postgresContainer.getJdbcUrl().equals(connectionDetails.getJdbcUrl()),
                    "JdbcConnectionDetails não aponta para o container descartável");
            exigir(postgresContainer.getUsername().equals(connectionDetails.getUsername()),
                    "Usuário de JdbcConnectionDetails diverge do container descartável");
            verificarDataSource(postgresContainer, dataSource);
            verificarDataSource(postgresContainer, flyway.getConfiguration().getDataSource());
            flyway.migrate();
        };
    }

    public static void verificarContainerDescartavel(PostgreSQLContainer container) {
        exigir(container.isRunning(), "Container PostgreSQL não está em execução");
        exigir(!container.isShouldBeReused(), "Container PostgreSQL não pode ser reutilizável");
        exigir(IMAGEM.equals(container.getDockerImageName()),
                "Imagem do container diverge de " + IMAGEM + ": " + container.getDockerImageName());
        exigir(List.of(POSTGRES_PORT).equals(container.getExposedPorts()),
                "Container deve expor somente a porta interna " + POSTGRES_PORT);

        InspectContainerResponse info = container.getContainerInfo();
        exigir(container.getContainerId() != null && container.getContainerId().equals(info.getId()),
                "Identificador do container diverge da inspeção do Docker");
        exigir(IMAGEM.equals(info.getConfig().getImage()),
                "Imagem inspecionada diverge de " + IMAGEM);
        Map<String, String> rotulos = info.getConfig().getLabels();
        exigir(rotulos != null && "true".equals(rotulos.get("org.testcontainers")),
                "Container não foi criado pelo Testcontainers");

        int portaDoHost = container.getMappedPort(POSTGRES_PORT);
        exigir(portaDoHost != PORTA_BANCO_LOCAL, "Porta local " + PORTA_BANCO_LOCAL + " é proibida");
        exigir(portaDoHost != POSTGRES_PORT, "Porta do host deve ser dinâmica, não " + POSTGRES_PORT);
        exigir(HOSTS_LOCAIS.contains(container.getHost()),
                "Host do container não é local: " + container.getHost());
        exigir(container.getJdbcUrl().startsWith(
                        "jdbc:postgresql://" + container.getHost() + ":" + portaDoHost + "/"
                                + container.getDatabaseName()),
                "URL JDBC diverge do container descartável");
        exigir(!container.getJdbcUrl().contains(":" + PORTA_BANCO_LOCAL + "/"),
                "URL JDBC aponta para a porta proibida " + PORTA_BANCO_LOCAL);

        Map<ExposedPort, Ports.Binding[]> publicacoes = info.getNetworkSettings().getPorts().getBindings();
        exigir(publicacoes.size() == 1 && publicacoes.containsKey(new ExposedPort(POSTGRES_PORT)),
                "Container deve publicar somente a porta " + POSTGRES_PORT);
        Ports.Binding[] bindings = publicacoes.get(new ExposedPort(POSTGRES_PORT));
        exigir(bindings != null && bindings.length > 0, "Porta do container sem binding publicado");
        for (Ports.Binding binding : bindings) {
            exigir(LOOPBACK.equals(binding.getHostIp()),
                    "Binding deve usar " + LOOPBACK + ", não " + binding.getHostIp());
            exigir(String.valueOf(portaDoHost).equals(binding.getHostPortSpec()),
                    "Porta publicada diverge da porta mapeada");
        }
    }

    public static void verificarDataSource(PostgreSQLContainer container, DataSource dataSource) {
        try (Connection connection = dataSource.getConnection()) {
            verificarConexao(container, connection);
        } catch (SQLException erro) {
            throw new IllegalStateException("Falha ao verificar a conexão com o banco descartável", erro);
        }
    }

    public static void verificarConexao(PostgreSQLContainer container, Connection connection) {
        try {
            exigir(container.getJdbcUrl().equals(connection.getMetaData().getURL()),
                    "URL efetiva da conexão diverge do container descartável");
        } catch (SQLException erro) {
            throw new IllegalStateException("Falha ao obter a URL efetiva da conexão", erro);
        }
        verificarIdentidadeNoServidor(container, connection);
    }

    public static void verificarIdentidadeNoServidor(PostgreSQLContainer container, Connection connection) {
        try (PreparedStatement statement = connection.prepareStatement(IDENTIDADE_NO_SERVIDOR);
             ResultSet resultado = statement.executeQuery()) {
            exigir(resultado.next(), "Servidor não retornou a identidade esperada");
            exigir(container.getDatabaseName().equals(resultado.getString(1)),
                    "Nome do database diverge do container descartável: " + resultado.getString(1));
            exigir(container.getUsername().equals(resultado.getString(2)),
                    "Usuário do servidor diverge do container descartável");
            exigir(container.getContainerId().substring(0, 12).equals(resultado.getString(3)),
                    "Hostname do servidor não corresponde ao identificador do container");
            exigir(POSTGRES_PORT == resultado.getInt(4),
                    "Porta interna do servidor diverge de " + POSTGRES_PORT);
            exigir(resultado.getString(5).startsWith("17"),
                    "Servidor não é PostgreSQL 17: " + resultado.getString(5));
        } catch (SQLException erro) {
            throw new IllegalStateException("Falha ao verificar a identidade do servidor", erro);
        }
    }

    private static void exigir(boolean condicao, String mensagem) {
        if (!condicao) {
            throw new IllegalStateException("Banco descartável não comprovado: " + mensagem);
        }
    }
}
