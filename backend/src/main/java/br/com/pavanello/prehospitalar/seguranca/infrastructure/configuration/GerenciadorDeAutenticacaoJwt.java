package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;

public class GerenciadorDeAutenticacaoJwt implements AuthenticationManager {

    private final JwtAuthenticationProvider provedor;

    public GerenciadorDeAutenticacaoJwt(JwtDecoder decoder, JwtAuthenticationConverter conversor) {
        this.provedor = new JwtAuthenticationProvider(decoder);
        this.provedor.setJwtAuthenticationConverter(conversor);
    }

    @Override
    public Authentication authenticate(Authentication autenticacao) throws AuthenticationException {
        try {
            return provedor.authenticate(autenticacao);
        } catch (AuthenticationServiceException erro) {
            if (erro.getCause() instanceof JwtException falhaTecnica) {
                throw new ProvedorDeIdentidadeIndisponivelException(falhaTecnica);
            }
            throw erro;
        }
    }
}
