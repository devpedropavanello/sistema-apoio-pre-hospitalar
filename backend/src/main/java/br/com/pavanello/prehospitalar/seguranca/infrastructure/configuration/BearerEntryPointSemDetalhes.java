package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.resource.BearerTokenError;
import org.springframework.security.oauth2.server.resource.BearerTokenErrorCodes;
import org.springframework.security.web.AuthenticationEntryPoint;

public class BearerEntryPointSemDetalhes implements AuthenticationEntryPoint {

    @Override
    public void commence(
            HttpServletRequest request, HttpServletResponse response, AuthenticationException excecao) {
        if (excecao instanceof ProvedorDeIdentidadeIndisponivelException) {
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            return;
        }

        HttpStatus status = HttpStatus.UNAUTHORIZED;
        String desafio = "Bearer";

        if (excecao instanceof OAuth2AuthenticationException oauth2) {
            OAuth2Error erro = oauth2.getError();
            if (erro instanceof BearerTokenError erroBearer) {
                status = erroBearer.getHttpStatus();
            }
            String codigo = erro.getErrorCode();
            if (BearerTokenErrorCodes.INVALID_TOKEN.equals(codigo)
                    || BearerTokenErrorCodes.INVALID_REQUEST.equals(codigo)) {
                desafio = "Bearer error=\"" + codigo + "\"";
            }
        }

        response.addHeader(HttpHeaders.WWW_AUTHENTICATE, desafio);
        response.setStatus(status.value());
    }
}
