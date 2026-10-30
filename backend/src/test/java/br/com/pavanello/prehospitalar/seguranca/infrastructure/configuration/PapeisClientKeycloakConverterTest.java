package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PapeisClientKeycloakConverterTest {

    private static final String API = JwtsSinteticos.CLIENT_DA_API;

    private final PapeisClientKeycloakConverter conversor = new PapeisClientKeycloakConverter(API);

    @Test
    void converteCentralParaAuthorityExplicita() {
        assertEquals(Set.of("ROLE_CENTRAL"), autoridades(JwtsSinteticos.validoComPapeis("CENTRAL").build()));
    }

    @Test
    void converteReguladorParaAuthorityExplicita() {
        assertEquals(Set.of("ROLE_REGULADOR"), autoridades(JwtsSinteticos.validoComPapeis("REGULADOR").build()));
    }

    @Test
    void converteOsDoisPapeisReconhecidosSemInventarHierarquia() {
        assertEquals(Set.of("ROLE_CENTRAL", "ROLE_REGULADOR"),
                autoridades(JwtsSinteticos.validoComPapeis("CENTRAL", "REGULADOR").build()));
        assertEquals(Set.of("ROLE_REGULADOR"),
                autoridades(JwtsSinteticos.validoComPapeis("REGULADOR").build()));
    }

    @Test
    void naoDuplicaPapeisRepetidos() {
        Collection<GrantedAuthority> resultado = conversor.convert(
                JwtsSinteticos.validoComPapeis("CENTRAL", "CENTRAL").build());

        assertEquals(1, resultado.size());
    }

    @Test
    void ignoraPapeisDesconhecidosMantendoOsReconhecidos() {
        assertEquals(Set.of("ROLE_CENTRAL"),
                autoridades(JwtsSinteticos.validoComPapeis("EQUIPE", "CENTRAL", "HOSPITAL", "OUTRO").build()));
    }

    @ParameterizedTest(name = "papel não reconhecido: {0}")
    @MethodSource("papeisNaoReconhecidos")
    void naoConcedeAuthorityParaPapeisNaoReconhecidos(String papel) {
        assertTrue(autoridades(JwtsSinteticos.validoComPapeis(papel).build()).isEmpty());
    }

    static Stream<String> papeisNaoReconhecidos() {
        return Stream.of(
                "EQUIPE", "HOSPITAL", "ADMIN", "admin", "realm-admin", "manage-users", "view-users",
                "ROLE_CENTRAL", "ROLE_REGULADOR", "ROLE_ADMIN", "SCOPE_CENTRAL",
                "central", "Central", "regulador", " CENTRAL", "CENTRAL ", "CENTRAL\n", "CENTRAL,REGULADOR",
                "CENTRAL\u0000", "CENTRAL.", "*", "", "   ");
    }

    @Test
    void ignoraPapeisDeOutrosClients() {
        Jwt jwt = JwtsSinteticos.valido().claim("resource_access", Map.of(
                "outro-client", Map.of("roles", List.of("CENTRAL", "REGULADOR")),
                "realm-management", Map.of("roles", List.of("realm-admin", "manage-users")),
                "account", Map.of("roles", List.of("manage-account")))).build();

        assertTrue(autoridades(jwt).isEmpty());
    }

    @Test
    void leSomenteOClientDaApiQuandoHaOutrosClients() {
        Jwt jwt = JwtsSinteticos.valido().claim("resource_access", Map.of(
                API, Map.of("roles", List.of("REGULADOR")),
                "outro-client", Map.of("roles", List.of("CENTRAL")))).build();

        assertEquals(Set.of("ROLE_REGULADOR"), autoridades(jwt));
    }

    @Test
    void naoUsaNomeDeClientComCaixaOuPrefixoDiferente() {
        Jwt jwt = JwtsSinteticos.valido().claim("resource_access", Map.of(
                "PRE-HOSPITALAR-API", Map.of("roles", List.of("CENTRAL")),
                "pre-hospitalar-api-x", Map.of("roles", List.of("CENTRAL")),
                "pre-hospitalar-bff", Map.of("roles", List.of("CENTRAL")))).build();

        assertTrue(autoridades(jwt).isEmpty());
    }

    @ParameterizedTest(name = "claim fora de resource_access: {0}")
    @MethodSource("outrasFontesDePapeis")
    void ignoraPapeisInformadosForaDeResourceAccess(String nome, String claim, Object valor) {
        assertTrue(autoridades(JwtsSinteticos.valido().claim(claim, valor).build()).isEmpty());
    }

    static Stream<Arguments> outrasFontesDePapeis() {
        return Stream.of(
                Arguments.of("realm_access", "realm_access", Map.of("roles", List.of("CENTRAL", "REGULADOR"))),
                Arguments.of("roles no topo", "roles", List.of("CENTRAL", "REGULADOR")),
                Arguments.of("authorities", "authorities", List.of("ROLE_CENTRAL")),
                Arguments.of("scope", "scope", "CENTRAL REGULADOR ROLE_CENTRAL"),
                Arguments.of("scp", "scp", List.of("ROLE_CENTRAL")),
                Arguments.of("groups", "groups", List.of("CENTRAL")),
                Arguments.of("perfil", "perfil", "CENTRAL"),
                Arguments.of("role singular", "role", "CENTRAL")
        );
    }

    @Test
    void tokenSemResourceAccessNaoPossuiAuthorities() {
        assertTrue(autoridades(JwtsSinteticos.valido().build()).isEmpty());
    }

    @ParameterizedTest(name = "estrutura inesperada: {0}")
    @MethodSource("estruturasInesperadas")
    void estruturasInvalidasProduzemAusenciaDeAuthoritiesSemLancarExcecao(String nome, Jwt jwt) {
        assertTrue(conversor.convert(jwt).isEmpty());
    }

    static Stream<Arguments> estruturasInesperadas() {
        Map<String, Object> comNulo = new HashMap<>();
        comNulo.put(API, null);
        List<Object> rolesComNulo = new ArrayList<>();
        rolesComNulo.add(null);
        rolesComNulo.add("CENTRAL");
        Map<String, Object> clientComRolesNulo = new HashMap<>();
        clientComRolesNulo.put("roles", null);

        return Stream.of(
                Arguments.of("resource_access texto", comResourceAccess("CENTRAL")),
                Arguments.of("resource_access lista", comResourceAccess(List.of(API))),
                Arguments.of("resource_access número", comResourceAccess(1)),
                Arguments.of("resource_access nulo", comResourceAccess(null)),
                Arguments.of("resource_access vazio", comResourceAccess(Map.of())),
                Arguments.of("client da API nulo", comResourceAccess(comNulo)),
                Arguments.of("client da API texto", comResourceAccess(Map.of(API, "CENTRAL"))),
                Arguments.of("client da API lista", comResourceAccess(Map.of(API, List.of("CENTRAL")))),
                Arguments.of("client da API sem roles", comResourceAccess(Map.of(API, Map.of()))),
                Arguments.of("roles nulo", comResourceAccess(Map.of(API, clientComRolesNulo))),
                Arguments.of("roles texto", comResourceAccess(Map.of(API, Map.of("roles", "CENTRAL")))),
                Arguments.of("roles mapa", comResourceAccess(Map.of(API, Map.of("roles", Map.of("CENTRAL", true))))),
                Arguments.of("roles número", comResourceAccess(Map.of(API, Map.of("roles", 1)))),
                Arguments.of("roles com número", comResourceAccess(Map.of(API, Map.of("roles", List.of(5))))),
                Arguments.of("roles com nulo e papel válido", comResourceAccess(Map.of(API, Map.of("roles", rolesComNulo)))),
                Arguments.of("roles com número e papel válido",
                        comResourceAccess(Map.of(API, Map.of("roles", List.of("CENTRAL", 5))))),
                Arguments.of("roles com lista aninhada",
                        comResourceAccess(Map.of(API, Map.of("roles", List.of(List.of("CENTRAL")))))),
                Arguments.of("roles com mapa",
                        comResourceAccess(Map.of(API, Map.of("roles", List.of(Map.of("name", "CENTRAL")))))),
                Arguments.of("roles com booleano",
                        comResourceAccess(Map.of(API, Map.of("roles", List.of(true, "REGULADOR")))))
        );
    }

    @Test
    void tokenSemClaimsDeInteresseNaoQuebra() {
        assertTrue(conversor.convert(JwtsSinteticos.valido().build()).isEmpty());
    }

    @Test
    void colecaoDevolvidaNaoPermiteAlteracao() {
        Collection<GrantedAuthority> resultado = conversor.convert(JwtsSinteticos.validoComPapeis("CENTRAL").build());

        org.junit.jupiter.api.Assertions.assertThrows(UnsupportedOperationException.class,
                () -> resultado.add(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_X")));
    }

    private Set<String> autoridades(Jwt jwt) {
        return conversor.convert(jwt).stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }

    private static Jwt comResourceAccess(Object valor) {
        Jwt base = JwtsSinteticos.valido().build();
        Map<String, Object> claims = new HashMap<>(base.getClaims());
        claims.put("resource_access", valor);
        return new Jwt(base.getTokenValue(), base.getIssuedAt(), base.getExpiresAt(), base.getHeaders(), claims);
    }
}
