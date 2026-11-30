package br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

public final class IdentidadeDescartavel implements AutoCloseable {

    static final String IMAGEM_POSTGRES = "postgres:17.11";
    static final String IMAGEM_KEYCLOAK = "quay.io/keycloak/keycloak:26.8.1";
    public static final String REALM = "pre-hospitalar";
    static final String LOOPBACK = "127.0.0.1";
    static final int PORTA_KEYCLOAK = 8080;
    static final int PORTA_POSTGRES = 5432;
    static final String DIRETORIO_DADOS_POSTGRES = "/var/lib/postgresql/data";

    static final String COMANDO_READINESS =
            "{ printf 'HEAD /health/ready HTTP/1.0\\r\\n\\r\\n' >&0; grep 'HTTP/1.0 200'; } "
                    + "0<>/dev/tcp/localhost/9000";

    private static final String KCADM = "/opt/keycloak/bin/kcadm.sh";
    private static final String ALIAS_POSTGRES = "identity-postgres";
    private static final String BANCO = "identidade_teste";
    private static final String USUARIO_BANCO = "keycloak_teste";
    private static final String IMPORTACAO_REALM = "/opt/keycloak/data/import/pre-hospitalar-realm.json";
    private static final List<Path> LOCAIS_DO_REALM = List.of(
            Path.of("../infra/keycloak/pre-hospitalar-realm.json"),
            Path.of("infra/keycloak/pre-hospitalar-realm.json"));
    private static final List<Path> LOCAIS_DO_COMPOSE = List.of(
            Path.of("../infra/compose.oidc.yaml"),
            Path.of("infra/compose.oidc.yaml"));

    private final String senhaBanco = segredoSintetico();
    private final String senhaAdmin = segredoSintetico();
    private final int portaKeycloak = portaLivreNoLoopback();

    private Network rede;
    private GenericContainer<?> postgres;
    private GenericContainer<?> keycloak;
    private boolean loginAdministrativoFeito;

    public static IdentidadeDescartavel iniciar() {
        IdentidadeDescartavel identidade = new IdentidadeDescartavel();
        try {
            identidade.subir();
        } catch (RuntimeException | Error erro) {
            try {
                identidade.close();
            } catch (RuntimeException falhaNaLimpeza) {
                erro.addSuppressed(falhaNaLimpeza);
            }
            throw erro;
        }
        return identidade;
    }

    static Path localizar(List<Path> candidatos) {
        return candidatos.stream().filter(Files::isRegularFile).findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Arquivo de infraestrutura não encontrado a partir de " + Path.of("").toAbsolutePath()));
    }

    static String textoDoCompose() {
        try {
            return Files.readString(localizar(LOCAIS_DO_COMPOSE));
        } catch (IOException erro) {
            throw new IllegalStateException("Falha ao ler infra/compose.oidc.yaml", erro);
        }
    }

    static String textoDoRealmVersionado() {
        try {
            return Files.readString(localizar(LOCAIS_DO_REALM));
        } catch (IOException erro) {
            throw new IllegalStateException("Falha ao ler infra/keycloak/pre-hospitalar-realm.json", erro);
        }
    }

    Network rede() {
        return rede;
    }

    GenericContainer<?> postgres() {
        return postgres;
    }

    GenericContainer<?> keycloak() {
        return keycloak;
    }

    int portaKeycloak() {
        return portaKeycloak;
    }

    public String issuerEsperado() {
        return "http://localhost:" + portaKeycloak + "/realms/" + REALM;
    }

    public String urlPublica(String caminho) {
        return "http://" + LOOPBACK + ":" + portaKeycloak + caminho;
    }

    public String kcadm(String... argumentos) {
        autenticarAdministrador();
        String[] comando = new String[argumentos.length + 1];
        comando[0] = KCADM;
        System.arraycopy(argumentos, 0, comando, 1, argumentos.length);
        return executar(keycloak, comando);
    }

    String sql(String consulta) {
        return executar(postgres, "bash", "-c",
                "psql -U \"$POSTGRES_USER\" -d \"$POSTGRES_DB\" -tA -c \"$1\"", "psql", consulta).trim();
    }

    private String executar(GenericContainer<?> container, String... comando) {
        try {
            ExecResult resultado = container.execInContainer(comando);
            if (resultado.getExitCode() != 0) {
                throw new IllegalStateException("Comando no container terminou com código "
                        + resultado.getExitCode() + ": " + redigir(resultado.getStderr()));
            }
            return resultado.getStdout();
        } catch (IOException erro) {
            throw new IllegalStateException("Falha ao executar comando no container", erro);
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Execução no container interrompida", erro);
        }
    }

    private void subir() {
        exigirImagemLocal(IMAGEM_POSTGRES);
        exigirImagemLocal(IMAGEM_KEYCLOAK);
        Path realm = localizar(LOCAIS_DO_REALM);

        rede = Network.newNetwork();

        postgres = new GenericContainer<>(DockerImageName.parse(IMAGEM_POSTGRES))
                .withNetwork(rede)
                .withNetworkAliases(ALIAS_POSTGRES)
                .withEnv("POSTGRES_DB", BANCO)
                .withEnv("POSTGRES_USER", USUARIO_BANCO)
                .withEnv("POSTGRES_PASSWORD", senhaBanco)
                .withTmpFs(Map.of(DIRETORIO_DADOS_POSTGRES, "rw"))
                .withCreateContainerCmdModifier(comando -> enrijecer(comando)
                        .getHostConfig().withCapAdd(Capability.CHOWN, Capability.DAC_OVERRIDE,
                                Capability.FOWNER, Capability.SETGID, Capability.SETUID))
                .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\n", 2)
                        .withStartupTimeout(Duration.ofMinutes(2)));
        postgres.start();

        keycloak = new GenericContainer<>(DockerImageName.parse(IMAGEM_KEYCLOAK))
                .withNetwork(rede)
                .withEnv("KC_DB", "postgres")
                .withEnv("KC_DB_URL_HOST", ALIAS_POSTGRES)
                .withEnv("KC_DB_URL_PORT", String.valueOf(PORTA_POSTGRES))
                .withEnv("KC_DB_URL_DATABASE", BANCO)
                .withEnv("KC_DB_USERNAME", USUARIO_BANCO)
                .withEnv("KC_DB_PASSWORD", senhaBanco)
                .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin-sintetico")
                .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", senhaAdmin)
                .withEnv("KC_HOSTNAME", "http://localhost:" + portaKeycloak)
                .withEnv("KC_HEALTH_ENABLED", "true")
                .withCommand("start-dev", "--import-realm")
                .withExposedPorts(PORTA_KEYCLOAK)
                .withCopyFileToContainer(MountableFile.forHostPath(realm), IMPORTACAO_REALM)
                .withCreateContainerCmdModifier(comando -> enrijecer(comando).getHostConfig()
                        .withPortBindings(new PortBinding(
                                Ports.Binding.bindIpAndPort(LOOPBACK, portaKeycloak),
                                new ExposedPort(PORTA_KEYCLOAK))))
                .waitingFor(Wait.forSuccessfulCommand("bash -c \"" + COMANDO_READINESS + "\"")
                        .withStartupTimeout(Duration.ofMinutes(5)));
        keycloak.start();
    }

    private static CreateContainerCmd enrijecer(CreateContainerCmd comando) {
        comando.getHostConfig()
                .withCapDrop(Capability.ALL)
                .withSecurityOpts(List.of("no-new-privileges:true"));
        return comando;
    }

    private void autenticarAdministrador() {
        if (loginAdministrativoFeito) {
            return;
        }
        executar(keycloak, "bash", "-c", KCADM + " config credentials --server http://localhost:" + PORTA_KEYCLOAK
                + " --realm master --user \"$KC_BOOTSTRAP_ADMIN_USERNAME\""
                + " --password \"$KC_BOOTSTRAP_ADMIN_PASSWORD\"");
        loginAdministrativoFeito = true;
    }

    private static void exigirImagemLocal(String imagem) {
        try {
            DockerClientFactory.lazyClient().inspectImageCmd(imagem).exec();
        } catch (NotFoundException erro) {
            throw new IllegalStateException("Imagem " + imagem + " ausente no daemon Docker usado pelo "
                    + "Testcontainers. O teste não baixa imagens; aponte DOCKER_HOST para o daemon que a possui.",
                    erro);
        }
    }

    static DockerClient docker() {
        return DockerClientFactory.lazyClient();
    }

    @Override
    public void close() {
        List<Runnable> encerramentos = new ArrayList<>();
        if (keycloak != null) {
            encerramentos.add(keycloak::stop);
        }
        if (postgres != null) {
            encerramentos.add(postgres::stop);
        }
        if (rede != null) {
            encerramentos.add(rede::close);
        }
        encerrarTodos(encerramentos);
    }

    static void encerrarTodos(List<Runnable> encerramentos) {
        RuntimeException falha = null;
        for (Runnable encerramento : encerramentos) {
            try {
                encerramento.run();
            } catch (RuntimeException erro) {
                if (falha == null) {
                    falha = erro;
                } else {
                    falha.addSuppressed(erro);
                }
            }
        }
        if (falha != null) {
            throw falha;
        }
    }

    String redigir(String texto) {
        return texto.replace(senhaBanco, "***").replace(senhaAdmin, "***");
    }

    private static String segredoSintetico() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static int portaLivreNoLoopback() {
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getByName(LOOPBACK))) {
            return socket.getLocalPort();
        } catch (IOException erro) {
            throw new IllegalStateException("Sem porta livre no loopback", erro);
        }
    }
}
