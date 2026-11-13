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

class PoliticaDeAvaliacaoOcorrenciasTest {

    private final AuthorizationManager<RequestAuthorizationContext> politica =
            PoliticasDeAcesso.acessoAvaliacaoOcorrencias();

    @ParameterizedTest(name = "permite {0}")
    @MethodSource("autoridadesPermitidas")
    void permiteSomenteReguladorAutenticado(String nome, List<String> autoridades) {
        assertTrue(decide(autenticado(autoridades)));
    }

    static Stream<Arguments> autoridadesPermitidas() {
        return Stream.of(
                Arguments.of("ROLE_REGULADOR", List.of("ROLE_REGULADOR")),
                Arguments.of("ROLE_REGULADOR e ROLE_CENTRAL", List.of("ROLE_CENTRAL", "ROLE_REGULADOR")),
                Arguments.of("ROLE_REGULADOR entre papéis desconhecidos", List.of("ROLE_EQUIPE", "ROLE_REGULADOR"))
        );
    }

    @ParameterizedTest(name = "nega {0}")
    @MethodSource("autoridadesNegadas")
    void negaQualquerIdentidadeSemReguladorInclusiveCentral(String nome, List<String> autoridades) {
        assertFalse(decide(autenticado(autoridades)));
    }

    static Stream<Arguments> autoridadesNegadas() {
        return Stream.of(
                Arguments.of("sem authorities", List.of()),
                Arguments.of("ROLE_CENTRAL isoladamente", List.of("ROLE_CENTRAL")),
                Arguments.of("ROLE_EQUIPE", List.of("ROLE_EQUIPE")),
                Arguments.of("ROLE_HOSPITAL", List.of("ROLE_HOSPITAL")),
                Arguments.of("ROLE_EQUIPE, ROLE_HOSPITAL e ROLE_CENTRAL",
                        List.of("ROLE_EQUIPE", "ROLE_HOSPITAL", "ROLE_CENTRAL")),
                Arguments.of("administrador do Keycloak", List.of("ROLE_ADMIN", "ROLE_REALM-ADMIN")),
                Arguments.of("authority sem prefixo", List.of("REGULADOR")),
                Arguments.of("caixa diferente", List.of("ROLE_regulador")),
                Arguments.of("escopos OAuth isolados", List.of("SCOPE_REGULADOR", "SCOPE_ROLE_REGULADOR")),
                Arguments.of("prefixo duplicado", List.of("ROLE_ROLE_REGULADOR"))
        );
    }

    @Test
    void negaAnonimoMesmoComAuthorityDeRegulador() {
        Authentication anonimo = new AnonymousAuthenticationToken(
                "chave-sintetica", "anonimo", AuthorityUtils.createAuthorityList("ROLE_REGULADOR"));

        assertFalse(decide(anonimo));
    }

    @Test
    void negaAutenticacaoNaoAutenticadaMesmoComAuthorityDeRegulador() {
        TestingAuthenticationToken naoAutenticado = new TestingAuthenticationToken(
                "sujeito-sintetico", "credencial", "ROLE_REGULADOR");
        naoAutenticado.setAuthenticated(false);

        assertFalse(decide(naoAutenticado));
    }

    @Test
    void negaAusenciaDeAutenticacao() {
        assertFalse(decide(null));
    }

    @Test
    void politicaDeConsultaPermaneceInalteradaParaCentralIsolado() {
        assertTrue(PoliticasDeAcesso.acessoConsultaOcorrencias()
                .authorize(() -> autenticado(List.of("ROLE_CENTRAL")), null).isGranted());
    }

    private boolean decide(Authentication autenticacao) {
        return politica.authorize(() -> autenticacao, null).isGranted();
    }

    private static Authentication autenticado(List<String> autoridades) {
        return new JwtAuthenticationToken(
                JwtsSinteticos.valido().build(), AuthorityUtils.createAuthorityList(autoridades.toArray(String[]::new)));
    }
}
