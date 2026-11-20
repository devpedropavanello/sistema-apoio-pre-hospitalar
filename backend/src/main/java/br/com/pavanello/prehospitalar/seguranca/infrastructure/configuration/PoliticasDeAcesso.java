package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.springframework.security.authorization.AuthenticatedAuthorizationManager;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

public final class PoliticasDeAcesso {

    private PoliticasDeAcesso() {
    }

    public static AuthorizationManager<RequestAuthorizationContext> acessoConsultaOcorrencias() {
        return AuthorizationManagers.allOf(
                AuthenticatedAuthorizationManager.<RequestAuthorizationContext>authenticated(),
                AuthorityAuthorizationManager.<RequestAuthorizationContext>hasAnyRole("CENTRAL", "REGULADOR"));
    }

    public static AuthorizationManager<RequestAuthorizationContext> acessoAvaliacaoOcorrencias() {
        return AuthorizationManagers.allOf(
                AuthenticatedAuthorizationManager.<RequestAuthorizationContext>authenticated(),
                AuthorityAuthorizationManager.<RequestAuthorizationContext>hasRole("REGULADOR"));
    }

    public static AuthorizationManager<RequestAuthorizationContext> acessoEstruturacaoRelato() {
        return AuthorizationManagers.allOf(
                AuthenticatedAuthorizationManager.<RequestAuthorizationContext>authenticated(),
                AuthorityAuthorizationManager.<RequestAuthorizationContext>hasRole("REGULADOR"));
    }
}
