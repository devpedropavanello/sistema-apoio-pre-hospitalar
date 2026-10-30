package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.BearerTokenError;
import org.springframework.security.oauth2.server.resource.BearerTokenErrors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BearerEntryPointSemDetalhesTest {

    private final BearerEntryPointSemDetalhes pontoDeEntrada = new BearerEntryPointSemDetalhes();

    @Test
    void indisponibilidadeDoProvedorDevolve503SemDesafioNemCorpo() throws Exception {
        MockHttpServletResponse resposta = new MockHttpServletResponse();

        pontoDeEntrada.commence(new MockHttpServletRequest(), resposta,
                new ProvedorDeIdentidadeIndisponivelException(new JwtException("http://interno.invalid/jwks")));

        assertEquals(503, resposta.getStatus());
        assertNull(resposta.getHeader("WWW-Authenticate"));
        assertEquals("", resposta.getContentAsString());
    }

    @Test
    void tokenInvalidoContinuaDevolvendo401ComDesafioInvalidToken() throws Exception {
        MockHttpServletResponse resposta = new MockHttpServletResponse();
        BearerTokenError erro = BearerTokenErrors.invalidToken("detalhe interno");

        pontoDeEntrada.commence(new MockHttpServletRequest(), resposta, new OAuth2AuthenticationException(erro));

        assertEquals(401, resposta.getStatus());
        assertEquals("Bearer error=\"invalid_token\"", resposta.getHeader("WWW-Authenticate"));
        assertEquals("", resposta.getContentAsString());
    }

    @Test
    void ausenciaDeCredenciaisContinuaDevolvendo401ComDesafioBearerSimples() throws Exception {
        MockHttpServletResponse resposta = new MockHttpServletResponse();

        pontoDeEntrada.commence(new MockHttpServletRequest(), resposta, new BadCredentialsException("x"));

        assertEquals(401, resposta.getStatus());
        assertEquals("Bearer", resposta.getHeader("WWW-Authenticate"));
    }
}
