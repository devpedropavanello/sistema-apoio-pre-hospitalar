package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PoliticasDeAcessoTest {

    private final AuthorizationManager<RequestAuthorizationContext> politica =
            PoliticasDeAcesso.acessoConsultaOcorrencias();

    @ParameterizedTest(name = "permite {0}")
    @MethodSource("autoridadesPermitidas")
    void permiteCentralEReguladorAutenticados(String nome, List<String> autoridades) {
        assertTrue(decide(autenticado(autoridades)));
    }

    static Stream<Arguments> autoridadesPermitidas() {
        return Stream.of(
                Arguments.of("ROLE_CENTRAL", List.of("ROLE_CENTRAL")),
                Arguments.of("ROLE_REGULADOR", List.of("ROLE_REGULADOR")),
                Arguments.of("ambos", List.of("ROLE_CENTRAL", "ROLE_REGULADOR")),
                Arguments.of("um permitido entre outros", List.of("ROLE_EQUIPE", "ROLE_REGULADOR"))
        );
    }

    @ParameterizedTest(name = "nega {0}")
    @MethodSource("autoridadesNegadas")
    void negaQualquerOutraIdentidade(String nome, List<String> autoridades) {
        assertFalse(decide(autenticado(autoridades)));
    }

    static Stream<Arguments> autoridadesNegadas() {
        return Stream.of(
                Arguments.of("sem authorities", List.of()),
                Arguments.of("ROLE_EQUIPE", List.of("ROLE_EQUIPE")),
                Arguments.of("ROLE_HOSPITAL", List.of("ROLE_HOSPITAL")),
                Arguments.of("administrador do Keycloak", List.of("ROLE_ADMIN", "ROLE_REALM-ADMIN")),
                Arguments.of("authority sem prefixo", List.of("CENTRAL")),
                Arguments.of("caixa diferente", List.of("ROLE_central")),
                Arguments.of("escopo", List.of("SCOPE_CENTRAL", "SCOPE_ROLE_CENTRAL")),
                Arguments.of("prefixo duplicado", List.of("ROLE_ROLE_CENTRAL"))
        );
    }

    @Test
    void negaAnonimoMesmoComAuthorityPermitida() {
        Authentication anonimo = new AnonymousAuthenticationToken(
                "chave-sintetica", "anonimo", AuthorityUtils.createAuthorityList("ROLE_CENTRAL"));

        assertFalse(decide(anonimo));
    }

    @Test
    void negaAutenticacaoNaoAutenticadaMesmoComAuthorityPermitida() {
        TestingAuthenticationToken naoAutenticado = new TestingAuthenticationToken(
                "sujeito-sintetico", "credencial", "ROLE_CENTRAL");
        naoAutenticado.setAuthenticated(false);

        assertFalse(decide(naoAutenticado));
    }

    private boolean decide(Authentication autenticacao) {
        return politica.authorize(() -> autenticacao, null).isGranted();
    }

    private static Authentication autenticado(List<String> autoridades) {
        return new JwtAuthenticationToken(
                JwtsSinteticos.valido().build(), AuthorityUtils.createAuthorityList(autoridades.toArray(String[]::new)));
    }
}
