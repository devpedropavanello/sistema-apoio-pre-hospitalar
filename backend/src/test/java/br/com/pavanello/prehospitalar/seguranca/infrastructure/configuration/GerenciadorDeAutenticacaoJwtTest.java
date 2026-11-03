package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GerenciadorDeAutenticacaoJwtTest {

    private static final String DETALHE_INTERNO = "http://interno.invalid:9999/jwks";

    private final JwtDecoder decoder = mock(JwtDecoder.class);
    private final GerenciadorDeAutenticacaoJwt gerenciador = new GerenciadorDeAutenticacaoJwt(
            decoder, new SegurancaJwtConfiguration().conversorDeAutenticacaoJwt());

    @Test
    void tokenValidoGeraAutenticacaoComAsAuthoritiesDoConversorDeProducao() {
        when(decoder.decode("token")).thenReturn(JwtsSinteticos.validoComPapeis("CENTRAL").build());

        Authentication autenticacao = gerenciador.authenticate(new BearerTokenAuthenticationToken("token"));

        List<String> autoridades = autenticacao.getAuthorities().stream()
                .map(autoridade -> autoridade.getAuthority()).toList();
        assertTrue(autenticacao.isAuthenticated());
        assertTrue(autoridades.contains("ROLE_CENTRAL"), autoridades.toString());
        assertFalse(autoridades.contains("ROLE_REGULADOR"), autoridades.toString());
    }

    @Test
    void tokenInvalidoPreservaAExcecaoDeTokenInvalido() {
        when(decoder.decode("token")).thenThrow(new BadJwtException("assinatura inválida"));

        assertThrows(InvalidBearerTokenException.class,
                () -> gerenciador.authenticate(new BearerTokenAuthenticationToken("token")));
    }

    @Test
    void falhaDeValidacaoDeClaimsPreservaAExcecaoDeTokenInvalido() {
        when(decoder.decode("token")).thenThrow(new JwtValidationException(
                "claims inválidas", List.of(new OAuth2Error("invalid_token", "audiência", null))));

        assertThrows(InvalidBearerTokenException.class,
                () -> gerenciador.authenticate(new BearerTokenAuthenticationToken("token")));
    }

    @Test
    void falhaTecnicaDoDecoderViraProvedorIndisponivelSemExporDetalhes() {
        JwtException origem = new JwtException("falha em " + DETALHE_INTERNO);
        when(decoder.decode("token")).thenThrow(origem);

        ProvedorDeIdentidadeIndisponivelException erro = assertThrows(ProvedorDeIdentidadeIndisponivelException.class,
                () -> gerenciador.authenticate(new BearerTokenAuthenticationToken("token")));

        assertFalse(erro.getMessage().contains(DETALHE_INTERNO), erro.getMessage());
        assertSame(origem, erro.getCause());
    }

    @Test
    void erroDeProgramacaoNoDecoderNaoEMascaradoComoIndisponibilidadeDoProvedor() {
        when(decoder.decode("token")).thenThrow(new IllegalStateException("defeito"));

        IllegalStateException erro = assertThrows(IllegalStateException.class,
                () -> gerenciador.authenticate(new BearerTokenAuthenticationToken("token")));

        assertEquals("defeito", erro.getMessage());
    }

    @Test
    void indisponibilidadeNaoEServicoDeAutenticacaoParaNaoSerRelancadaPeloFiltro() {
        when(decoder.decode("token")).thenThrow(new JwtException("falha"));

        Throwable erro = assertThrows(Throwable.class,
                () -> gerenciador.authenticate(new BearerTokenAuthenticationToken("token")));

        assertInstanceOf(ProvedorDeIdentidadeIndisponivelException.class, erro);
        assertFalse(erro instanceof AuthenticationServiceException);
    }
}
