package br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade;

import java.io.IOException;
import java.math.BigInteger;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.github.dockerjava.api.command.InspectContainerResponse;

import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.Network;
import com.github.dockerjava.api.model.Ports;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel.COMANDO_READINESS;
import static br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel.DIRETORIO_DADOS_POSTGRES;
import static br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel.IMAGEM_KEYCLOAK;
import static br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel.IMAGEM_POSTGRES;
import static br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel.LOOPBACK;
import static br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel.PORTA_KEYCLOAK;
import static br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel.PORTA_POSTGRES;
import static br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade.IdentidadeDescartavel.REALM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeycloakRealmImportacaoRealTest {

    private static final Logger LOG = LoggerFactory.getLogger(KeycloakRealmImportacaoRealTest.class);
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final Set<String> CAMPOS_PRIVADOS_JWK = Set.of("d", "p", "q", "dp", "dq", "qi", "oth", "k");

    private static IdentidadeDescartavel identidade;
    private static String idPostgres;
    private static String idKeycloak;
    private static String idRede;

    @BeforeAll
    static void subirInfraestrutura() {
        long inicio = System.nanoTime();
        identidade = IdentidadeDescartavel.iniciar();
        idPostgres = identidade.postgres().getContainerId();
        idKeycloak = identidade.keycloak().getContainerId();
        idRede = identidade.rede().getId();
        LOG.info("Identidade descartável pronta em {} s (daemon: {}, Keycloak {}, PostgreSQL {})",
                Duration.ofNanos(System.nanoTime() - inicio).toSeconds(),
                IdentidadeDescartavel.docker().infoCmd().exec().getName(),
                IMAGEM_KEYCLOAK, IMAGEM_POSTGRES);
    }

    @AfterAll
    static void encerrarInfraestrutura() {
        if (identidade == null) {
            return;
        }
        identidade.close();
        assertThrows(NotFoundException.class, () -> IdentidadeDescartavel.docker().inspectContainerCmd(idKeycloak).exec(),
                "Container do Keycloak não foi removido");
        assertThrows(NotFoundException.class, () -> IdentidadeDescartavel.docker().inspectContainerCmd(idPostgres).exec(),
                "Container do PostgreSQL não foi removido");
        assertThrows(NotFoundException.class, () -> IdentidadeDescartavel.docker().inspectNetworkCmd().withNetworkId(idRede).exec(),
                "Rede descartável não foi removida");
        LOG.info("Containers e rede de identidade removidos (sem volumes persistentes)");
    }

    @Test
    void composeVersionadoUsaAsMesmasImagensComandosEHealthcheckDoTeste() {
        String compose = IdentidadeDescartavel.textoDoCompose();

        assertTrue(compose.contains("image: " + IMAGEM_POSTGRES));
        assertTrue(compose.contains("image: " + IMAGEM_KEYCLOAK));
        assertTrue(compose.contains("- start-dev"));
        assertTrue(compose.contains("- --import-realm"));
        assertTrue(compose.contains(COMANDO_READINESS), "Healthcheck do teste diverge do compose");
    }

    @Test
    void postgresDeIdentidadeNaoPublicaPortaNoHost() {
        InspectContainerResponse info = inspecionar(idPostgres);

        assertEquals(IMAGEM_POSTGRES, info.getConfig().getImage());
        Map<ExposedPort, Ports.Binding[]> publicacoes = info.getNetworkSettings().getPorts().getBindings();
        publicacoes.forEach((porta, bindings) ->
                assertTrue(bindings == null || bindings.length == 0, "Porta " + porta + " publicada no host"));
        Map<ExposedPort, Ports.Binding[]> configurado = info.getHostConfig().getPortBindings().getBindings();
        assertTrue(configurado.isEmpty(), "HostConfig não deve conter mapeamentos de porta");
        assertFalse(Boolean.TRUE.equals(info.getHostConfig().getPublishAllPorts()));
    }

    @Test
    void keycloakPublicaSomenteAPortaHttpNoLoopbackENaoPublicaOGerenciamento() {
        InspectContainerResponse info = inspecionar(idKeycloak);

        Map<ExposedPort, Ports.Binding[]> publicacoes = info.getNetworkSettings().getPorts().getBindings();
        List<Map.Entry<ExposedPort, Ports.Binding[]>> publicadas = publicacoes.entrySet().stream()
                .filter(entrada -> entrada.getValue() != null && entrada.getValue().length > 0).toList();
        assertEquals(1, publicadas.size(), "Somente a porta HTTP pode ser publicada");
        assertEquals(new ExposedPort(PORTA_KEYCLOAK), publicadas.get(0).getKey());
        for (Ports.Binding binding : publicadas.get(0).getValue()) {
            assertEquals(LOOPBACK, binding.getHostIp());
            assertEquals(String.valueOf(identidade.portaKeycloak()), binding.getHostPortSpec());
        }
        assertFalse(publicacoes.containsKey(new ExposedPort(9000)), "Porta de gerenciamento publicada");
    }

    @Test
    void containersFicamSomenteNaRedeIsoladaDedicada() {
        Network rede = IdentidadeDescartavel.docker().inspectNetworkCmd().withNetworkId(idRede).exec();

        assertEquals("bridge", rede.getDriver());
        assertFalse(Boolean.TRUE.equals(rede.getInternal()), "Rede interna impediria a publicação da porta do Keycloak");
        assertNotEquals("bridge", rede.getName(), "Não pode ser a rede bridge padrão");
        assertEquals(Set.of(idPostgres, idKeycloak), rede.getContainers().keySet());
        for (String id : List.of(idPostgres, idKeycloak)) {
            Set<String> redes = inspecionar(id).getNetworkSettings().getNetworks().keySet();
            assertEquals(Set.of(rede.getName()), redes, "Container conectado a outra rede");
        }
    }

    @Test
    void nenhumVolumePersistenteEOBancoDeIdentidadeFicaEmTmpfs() {
        for (String id : List.of(idPostgres, idKeycloak)) {
            InspectContainerResponse info = inspecionar(id);
            assertTrue(info.getMounts() == null || info.getMounts().stream().noneMatch(m -> m.getName() != null),
                    "Container com volume nomeado/anônimo");
            assertTrue(info.getHostConfig().getBinds() == null || info.getHostConfig().getBinds().length == 0,
                    "Container com bind mount");
        }
        Map<String, String> tmpfs = inspecionar(idPostgres).getHostConfig().getTmpFs();
        assertNotNull(tmpfs);
        assertTrue(tmpfs.containsKey(DIRETORIO_DADOS_POSTGRES));
    }

    @Test
    void containersSaoDescartaveisRotuladosPeloTestcontainersEEndurecidos() {
        for (String id : List.of(idPostgres, idKeycloak)) {
            InspectContainerResponse info = inspecionar(id);
            assertEquals("true", info.getConfig().getLabels().get("org.testcontainers"));
            assertTrue(info.getHostConfig().getSecurityOpts().contains("no-new-privileges:true"));
            assertEquals(List.of("ALL"), java.util.Arrays.stream(info.getHostConfig().getCapDrop())
                    .map(Enum::name).toList());
        }
    }

    @Test
    void keycloakFicaProntoPeloHealthcheckDoCompose() throws Exception {
        var resultado = identidade.keycloak().execInContainer("bash", "-c", COMANDO_READINESS);

        assertEquals(0, resultado.getExitCode());
    }

    @Test
    void keycloakReal2681ImportouORealmVersionadoEOPersistiuNoPostgresDeIdentidade() {
        String logs = identidade.keycloak().getLogs();

        assertTrue(logs.contains("Keycloak 26.8.1"), "Versão real do Keycloak não confirmada nos logs");
        assertTrue(logs.contains("Realm '" + REALM + "' imported"));
        assertTrue(logs.contains("Import finished successfully"));
        assertFalse(logs.contains(" ERROR "), "Logs de inicialização contêm erro");
        assertTrue(identidade.sql("SHOW server_version").startsWith("17.11"));
        assertEquals("1", identidade.sql("SELECT count(*) FROM realm WHERE name = '" + REALM + "'"));
        LOG.info("Evidência: {}", logLinha(logs, "Realm '" + REALM + "' imported"));
        LOG.info("Evidência: {}", logLinha(logs, "Keycloak 26.8.1"));
    }

    @Test
    void encerramentoTentaTodosOsRecursosAindaQueOPrimeiroFalhe() {
        List<String> executados = new ArrayList<>();

        assertThrows(IllegalStateException.class, () -> IdentidadeDescartavel.encerrarTodos(List.<Runnable>of(
                () -> {
                    executados.add("keycloak");
                    throw new IllegalStateException("falha sintética ao parar o Keycloak");
                },
                () -> executados.add("postgres"),
                () -> executados.add("rede"))));

        assertEquals(List.of("keycloak", "postgres", "rede"), executados);
    }

    @Test
    void encerramentoPropagaAPrimeiraFalhaComAsDemaisSuprimidas() {
        RuntimeException doKeycloak = new IllegalStateException("falha sintética ao parar o Keycloak");
        RuntimeException daRede = new IllegalStateException("falha sintética ao remover a rede");

        RuntimeException lancada = assertThrows(RuntimeException.class,
                () -> IdentidadeDescartavel.encerrarTodos(List.<Runnable>of(
                        () -> {
                            throw doKeycloak;
                        },
                        () -> {
                            throw daRede;
                        })));

        assertSame(doKeycloak, lancada);
        assertEquals(List.of(daRede), List.of(lancada.getSuppressed()));
    }

    @Test
    void realmImportadoMantemConfiguracaoSegura() {
        String json = identidade.kcadm("get", "realms/" + REALM);

        assertEquals(REALM, JsonPath.read(json, "$.realm"));
        assertEquals(Boolean.TRUE, JsonPath.read(json, "$.enabled"));
        assertEquals("external", JsonPath.read(json, "$.sslRequired"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.registrationAllowed"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.resetPasswordAllowed"));
        assertEquals(Boolean.TRUE, JsonPath.read(json, "$.bruteForceProtected"));
        assertEquals(300, (int) JsonPath.read(json, "$.accessTokenLifespan"));
        assertEquals("RS256", JsonPath.read(json, "$.defaultSignatureAlgorithm"));
        assertEquals("totp", JsonPath.read(json, "$.otpPolicyType"));
    }

    @Test
    void realmUsaFluxoBrowserComSenhaNoNivelUmETotpObrigatorioNoNivelDois() {
        assertEquals("browser-mfa", JsonPath.read(identidade.kcadm("get", "realms/" + REALM), "$.browserFlow"));

        String json = identidade.kcadm("get", "authentication/flows/browser-mfa/executions", "-r", REALM);
        List<Map<String, Object>> passos = JsonPath.read(json, "$");
        List<String> sequencia = passos.stream()
                .map(passo -> passo.get("level") + ":" + passo.get("requirement") + ":"
                        + (Boolean.TRUE.equals(passo.get("authenticationFlow"))
                                ? "fluxo " + passo.get("displayName")
                                : passo.get("providerId")))
                .toList();
        assertEquals(List.of(
                "0:ALTERNATIVE:auth-cookie",
                "0:ALTERNATIVE:fluxo browser-mfa-forms",
                "1:CONDITIONAL:fluxo browser-mfa-nivel1",
                "2:REQUIRED:conditional-level-of-authentication",
                "2:REQUIRED:auth-username-password-form",
                "1:CONDITIONAL:fluxo browser-mfa-nivel2",
                "2:REQUIRED:conditional-level-of-authentication",
                "2:REQUIRED:auth-otp-form"), sequencia);
    }

    @Test
    void condicoesDeNivelDoFluxoBrowserMapeiamSenhaParaNivelUmEOtpParaNivelDois() {
        String json = identidade.kcadm("get", "authentication/flows/browser-mfa/executions", "-r", REALM);
        List<String> idsDasConfiguracoes = JsonPath.read(json,
                "$[?(@.providerId == 'conditional-level-of-authentication')].authenticationConfig");

        assertEquals(2, idsDasConfiguracoes.size());
        List<String> niveis = idsDasConfiguracoes.stream()
                .map(id -> (String) JsonPath.read(
                        identidade.kcadm("get", "authentication/config/" + id, "-r", REALM),
                        "$.config['loa-condition-level']"))
                .toList();
        assertEquals(List.of("1", "2"), niveis);
    }

    @Test
    void politicaOtpDoRealmContinuaTotpDeSeisDigitosEmJanelaDeTrintaSegundos() {
        String json = identidade.kcadm("get", "realms/" + REALM);

        assertEquals("totp", JsonPath.read(json, "$.otpPolicyType"));
        assertEquals("HmacSHA1", JsonPath.read(json, "$.otpPolicyAlgorithm"));
        assertEquals(6, (int) JsonPath.read(json, "$.otpPolicyDigits"));
        assertEquals(30, (int) JsonPath.read(json, "$.otpPolicyPeriod"));
        assertEquals(1, (int) JsonPath.read(json, "$.otpPolicyLookAheadWindow"));
    }

    @Test
    void clientDoBffExigeNivelMinimoDeAutenticacaoDoisEContinuaDesabilitado() {
        String json = cliente("pre-hospitalar-bff");

        assertEquals("2", JsonPath.read(json, "$.attributes['minimum.acr.value']"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.enabled"));
    }

    @Test
    void discoveryAnunciaOEndpointParNaRotaCanonicaSobOIssuer() throws Exception {
        String discovery = obter(identidade.urlPublica(
                "/realms/" + REALM + "/.well-known/openid-configuration"));

        assertEquals(identidade.issuerEsperado() + "/protocol/openid-connect/ext/par/request",
                JsonPath.read(discovery, "$.pushed_authorization_request_endpoint"));
        assertEquals(Boolean.FALSE, JsonPath.read(discovery, "$.require_pushed_authorization_requests"));
    }

    @Test
    void clientDoBffImportadoExigePushedAuthorizationRequests() {
        String json = cliente("pre-hospitalar-bff");

        assertEquals("true", JsonPath.read(json, "$.attributes['require.pushed.authorization.requests']"));
    }

    @Test
    void exigenciaDeParNaoSePropagaParaOutrosClientsDoRealmImportado() {
        List<String> clientIds = JsonPath.read(
                identidade.kcadm("get", "clients", "-r", REALM, "--fields", "clientId"), "$[*].clientId");

        List<String> exigemPar = clientIds.stream()
                .filter(clientId -> "true".equals(atributosDe(clientId).get("require.pushed.authorization.requests")))
                .toList();
        assertTrue(clientIds.containsAll(List.of("pre-hospitalar-api", "pre-hospitalar-bff", "account")),
                "Listagem de clients incompleta");
        assertEquals(List.of("pre-hospitalar-bff"), exigemPar);
    }

    @Test
    void realmVersionadoDeclaraParSomenteNoBffEPreservaOsDemaisAtributosDeSeguranca() {
        String realm = IdentidadeDescartavel.textoDoRealmVersionado();
        List<Map<String, Object>> atributosDoBff = JsonPath.read(realm,
                "$.clients[?(@.clientId == 'pre-hospitalar-bff')].attributes");

        assertEquals(1, atributosDoBff.size());
        assertEquals(Map.of(
                "pkce.code.challenge.method", "S256",
                "minimum.acr.value", "2",
                "require.pushed.authorization.requests", "true",
                "access.token.lifespan", "300",
                "access.token.signed.response.alg", "RS256",
                "id.token.signed.response.alg", "RS256"), atributosDoBff.get(0));
        assertEquals(List.of("pre-hospitalar-api", "pre-hospitalar-bff"), JsonPath.read(realm, "$.clients[*].clientId"));
        assertEquals(List.of(), JsonPath.read(realm, "$.clients[?(@.clientId != 'pre-hospitalar-bff')].attributes"));
        assertFalse(realm.contains("parRequestUriLifespan"), "Política PAR do realm não deve ser alterada");
        assertEquals(1, realm.split("require\\.pushed\\.authorization\\.requests", -1).length - 1);
    }

    @Test
    void claimAcrVemDoMapeadorNativoDoKeycloakENenhumMapeadorFixoDefineAcr() {
        String bff = cliente("pre-hospitalar-bff");
        List<String> escopos = JsonPath.read(bff, "$.defaultClientScopes");
        assertTrue(escopos.contains("acr"));
        List<Map<String, Object>> mapeadoresFixosDoBff = JsonPath.read(bff,
                "$.protocolMappers[?(@.protocolMapper != 'oidc-audience-mapper')]");
        assertTrue(mapeadoresFixosDoBff.isEmpty(), "O client BFF não deve definir outros mapeadores");

        String escoposDoRealm = identidade.kcadm("get", "client-scopes", "-r", REALM);
        List<String> idsDoEscopoAcr = JsonPath.read(escoposDoRealm, "$[?(@.name == 'acr')].id");
        assertEquals(1, idsDoEscopoAcr.size());
        String mapeadores = identidade.kcadm("get",
                "client-scopes/" + idsDoEscopoAcr.get(0) + "/protocol-mappers/models", "-r", REALM);
        assertEquals(List.of("oidc-acr-mapper"), JsonPath.read(mapeadores, "$[*].protocolMapper"));
        assertEquals("true", JsonPath.read(mapeadores, "$[0].config['access.token.claim']"));
    }

    @Test
    void realmNaoTemUsuariosGruposNemPapeisAtribuidosPorPadrao() {
        assertEquals(0, tamanho(identidade.kcadm("get", "users", "-r", REALM)), "Realm não deve ter usuários");
        assertEquals(0, tamanho(identidade.kcadm("get", "groups", "-r", REALM)), "Realm não deve ter grupos");
        assertEquals("0", identidade.sql("SELECT count(*) FROM user_entity WHERE realm_id = "
                + "(SELECT id FROM realm WHERE name = '" + REALM + "')"));

        String compostos = identidade.kcadm("get", "roles/default-roles-" + REALM + "/composites", "-r", REALM);
        List<String> nomes = JsonPath.read(compostos, "$[*].name");
        assertFalse(nomes.contains("CENTRAL") || nomes.contains("REGULADOR"),
                "Papéis de negócio não podem ser concedidos por padrão");
    }

    @Test
    void clientDaApiEhApenasAudienceSemFluxosInterativosNemServiceAccount() {
        String json = cliente("pre-hospitalar-api");

        assertEquals(Boolean.TRUE, JsonPath.read(json, "$.enabled"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.publicClient"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.standardFlowEnabled"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.implicitFlowEnabled"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.directAccessGrantsEnabled"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.serviceAccountsEnabled"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.fullScopeAllowed"));
        assertEquals(0, ((List<?>) JsonPath.read(json, "$.redirectUris")).size());
    }

    @Test
    void clientDoBffExisteDesabilitadoComPkceAudienceExplicitaESemRedirectUris() {
        String json = cliente("pre-hospitalar-bff");

        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.enabled"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.publicClient"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.implicitFlowEnabled"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.directAccessGrantsEnabled"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.serviceAccountsEnabled"));
        assertEquals(Boolean.FALSE, JsonPath.read(json, "$.fullScopeAllowed"));
        assertEquals(0, ((List<?>) JsonPath.read(json, "$.redirectUris")).size());
        assertEquals(0, ((List<?>) JsonPath.read(json, "$.webOrigins")).size());
        assertEquals("S256", JsonPath.read(json, "$.attributes['pkce.code.challenge.method']"));
        assertEquals("300", JsonPath.read(json, "$.attributes['access.token.lifespan']"));
        assertEquals("RS256", JsonPath.read(json, "$.attributes['access.token.signed.response.alg']"));
        assertEquals("RS256", JsonPath.read(json, "$.attributes['id.token.signed.response.alg']"));

        List<Map<String, Object>> mapeadores = JsonPath.read(json,
                "$.protocolMappers[?(@.protocolMapper == 'oidc-audience-mapper')]");
        assertEquals(1, mapeadores.size());
        @SuppressWarnings("unchecked")
        Map<String, String> config = (Map<String, String>) mapeadores.get(0).get("config");
        assertEquals("pre-hospitalar-api", config.get("included.client.audience"));
        assertEquals("true", config.get("access.token.claim"));
        assertEquals("false", config.get("id.token.claim"));

        List<String> escopos = JsonPath.read(json, "$.defaultClientScopes");
        assertTrue(escopos.contains("roles"), "Escopo roles é necessário para resource_access");
    }

    @Test
    void papeisCentralEReguladorPertencemAoClientDaApiENaoAoBff() {
        String idApi = idDoCliente("pre-hospitalar-api");
        String idBff = idDoCliente("pre-hospitalar-bff");

        String papeisApi = identidade.kcadm("get", "clients/" + idApi + "/roles", "-r", REALM);
        List<String> nomesApi = JsonPath.read(papeisApi, "$[*].name");
        assertEquals(Set.of("CENTRAL", "REGULADOR"), Set.copyOf(nomesApi));
        assertEquals(2, nomesApi.size());
        List<Boolean> compostos = JsonPath.read(papeisApi, "$[*].composite");
        assertTrue(compostos.stream().noneMatch(Boolean::booleanValue), "Papéis de negócio não são compostos");

        assertEquals(0, tamanho(identidade.kcadm("get", "clients/" + idBff + "/roles", "-r", REALM)),
                "Direção de clientScopeMappings invertida: o BFF não pode ser dono dos papéis");

        String escopo = identidade.kcadm("get", "clients/" + idBff + "/scope-mappings/clients/" + idApi, "-r", REALM);
        List<String> nomesEscopo = JsonPath.read(escopo, "$[*].name");
        assertEquals(Set.of("CENTRAL", "REGULADOR"), Set.copyOf(nomesEscopo));
        assertEquals(0, tamanho(identidade.kcadm("get", "clients/" + idApi + "/scope-mappings/clients/" + idApi,
                "-r", REALM)));
    }

    @Test
    void discoveryPublicaIssuerFixoIndependenteDoHostDaRequisicao() throws Exception {
        String esperado = identidade.issuerEsperado();
        String caminho = "/realms/" + REALM + "/.well-known/openid-configuration";

        String comLoopback = obter(identidade.urlPublica(caminho));
        String comHostAlternativo = obterComHost(caminho, "outro.exemplo.invalido:1");

        for (String discovery : List.of(comLoopback, comHostAlternativo)) {
            assertEquals(esperado, JsonPath.read(discovery, "$.issuer"));
            assertEquals(esperado + "/protocol/openid-connect/certs", JsonPath.read(discovery, "$.jwks_uri"));
            assertTrue(((String) JsonPath.read(discovery, "$.token_endpoint")).startsWith(esperado + "/"));
            assertTrue(((String) JsonPath.read(discovery, "$.authorization_endpoint")).startsWith(esperado + "/"));
            List<String> algoritmos = JsonPath.read(discovery, "$.id_token_signing_alg_values_supported");
            assertTrue(algoritmos.contains("RS256"));
        }
    }

    @Test
    void jwksExpoeSomenteChavesPublicasEIncluiChaveRs256DeAssinatura() throws Exception {
        String jwks = obter(identidade.urlPublica("/realms/" + REALM + "/protocol/openid-connect/certs"));

        List<Map<String, Object>> chaves = JsonPath.read(jwks, "$.keys");
        assertFalse(chaves.isEmpty());
        for (Map<String, Object> chave : chaves) {
            assertEquals("RSA", chave.get("kty"));
            assertNotNull(chave.get("kid"));
            assertNotNull(chave.get("n"));
            assertNotNull(chave.get("e"));
            assertTrue(chave.keySet().stream().noneMatch(CAMPOS_PRIVADOS_JWK::contains),
                    "JWKS não pode conter material de chave privada");
        }
        List<Map<String, Object>> assinatura = JsonPath.read(jwks, "$.keys[?(@.use == 'sig' && @.alg == 'RS256')]");
        assertEquals(1, assinatura.size(), "Deve haver exatamente uma chave RS256 de assinatura");
        byte[] modulo = Base64.getUrlDecoder().decode((String) assinatura.get(0).get("n"));
        assertTrue(new BigInteger(1, modulo).bitLength() >= 2048, "Módulo RSA menor que 2048 bits");
    }

    private static InspectContainerResponse inspecionar(String id) {
        return IdentidadeDescartavel.docker().inspectContainerCmd(id).exec();
    }

    private static void assertNotEquals(String inesperado, String atual, String mensagem) {
        assertFalse(inesperado.equals(atual), mensagem);
    }

    private static int tamanho(String jsonArray) {
        return ((List<?>) JsonPath.read(jsonArray, "$")).size();
    }

    private static Map<String, Object> atributosDe(String clientId) {
        Map<String, Object> atributos = JsonPath.read(cliente(clientId), "$.attributes");
        return atributos == null ? Map.of() : atributos;
    }

    private static String cliente(String clientId) {
        return identidade.kcadm("get", "clients/" + idDoCliente(clientId), "-r", REALM);
    }

    private static String idDoCliente(String clientId) {
        String json = identidade.kcadm("get", "clients", "-r", REALM, "-q", "clientId=" + clientId, "--fields", "id");
        List<String> ids = JsonPath.read(json, "$[*].id");
        assertEquals(1, ids.size(), "Client não encontrado ou duplicado: " + clientId);
        return ids.get(0);
    }

    private static String obter(String url) throws IOException, InterruptedException {
        HttpRequest requisicao = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build();
        HttpResponse<String> resposta = HTTP.send(requisicao, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, resposta.statusCode(), "Resposta inesperada de " + url);
        return resposta.body();
    }

    private static String obterComHost(String caminho, String host) throws IOException {
        try (Socket socket = new Socket(LOOPBACK, identidade.portaKeycloak())) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("GET " + caminho + " HTTP/1.0\r\nHost: " + host + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            String resposta = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(resposta.startsWith("HTTP/1.1 200") || resposta.startsWith("HTTP/1.0 200"),
                    "Resposta inesperada para o Host " + host);
            return resposta.substring(resposta.indexOf("\r\n\r\n") + 4);
        }
    }

    private static String logLinha(String logs, String trecho) {
        return logs.lines().filter(linha -> linha.contains(trecho)).findFirst().orElse("(ausente)");
    }
}
