package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web;

import java.net.URI;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.resource.BearerTokenErrorCodes;
import org.springframework.security.oauth2.jwt.Jwt;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception.IdentidadeAvaliacaoInvalidaException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AutorAvaliacaoJwtMapperTest {

    private static final String ISSUER = "https://emissor.teste.invalid/realms/sintetico";
    private static final String SUBJECT = "sujeito-sintetico";
    private static final String CLAVE_DE_SOL = "𝄞";

    @Test
    void constroiAutoriaComIssuerESubjectDasClaimsValidadas() {
        AutorAvaliacao autor = AutorAvaliacaoJwtMapper.autorDe(jwt(claims -> {
        }));

        assertEquals(AutorAvaliacao.create(ISSUER, SUBJECT), autor);
        assertEquals(ISSUER, autor.issuer());
        assertEquals(SUBJECT, autor.subject());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("subjectsPreservadosLiteralmente")
    void preservaOSubjectLiteralmenteSemNormalizar(String nome, String subject) {
        AutorAvaliacao autor = AutorAvaliacaoJwtMapper.autorDe(jwt(claims -> claims.put("sub", subject)));

        assertEquals(subject, autor.subject());
        assertEquals(ISSUER, autor.issuer());
    }

    static Stream<Arguments> subjectsPreservadosLiteralmente() {
        return Stream.of(
                Arguments.of("whitespace nas bordas", "  sujeito-com-bordas \t"),
                Arguments.of("caixa mista", "SuJeItO-MiStO"),
                Arguments.of("UUID em maiúsculas", "9C634733-8067-4AD6-9DDC-A792A1B95B0F"),
                Arguments.of("UUID em minúsculas", "9c634733-8067-4ad6-9ddc-a792a1b95b0f"),
                Arguments.of("acento decomposto (NFD)", "josé"),
                Arguments.of("acento composto (NFC)", "josé"),
                Arguments.of("Unicode suplementar", "sujeito-" + CLAVE_DE_SOL),
                Arguments.of("exatamente 255 pontos de código suplementares", CLAVE_DE_SOL.repeat(255)),
                Arguments.of("exatamente 255 caracteres ASCII", "s".repeat(255))
        );
    }

    @Test
    void preservaOIssuerLiteralmenteSemSubstituirPorConfiguracao() {
        String issuerComBarraFinal = ISSUER + "/";

        AutorAvaliacao autor = AutorAvaliacaoJwtMapper.autorDe(jwt(claims -> claims.put("iss", issuerComBarraFinal)));

        assertEquals(issuerComBarraFinal, autor.issuer());
    }

    @Test
    void naoObtemIdentidadeDeUsernameEmailOuOutrasClaims() {
        AutorAvaliacao autor = AutorAvaliacaoJwtMapper.autorDe(jwt(claims -> {
            claims.put("preferred_username", "usuario.falsificado");
            claims.put("email", "falsificado@teste.invalid");
            claims.put("name", "Nome Falsificado");
            claims.put("azp", "outro-client");
        }));

        assertEquals(SUBJECT, autor.subject());
        assertEquals(ISSUER, autor.issuer());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("identidadesIncompativeis")
    void rejeitaIdentidadeIncompativelComoTokenInvalidoSemExporValores(String nome, Consumer<Map<String, Object>> ajuste) {
        Jwt jwt = jwt(ajuste);

        IdentidadeAvaliacaoInvalidaException erro = assertThrows(
                IdentidadeAvaliacaoInvalidaException.class, () -> AutorAvaliacaoJwtMapper.autorDe(jwt));

        OAuth2AuthenticationException comoOauth2 = assertInstanceOf(OAuth2AuthenticationException.class, erro);
        assertEquals(BearerTokenErrorCodes.INVALID_TOKEN, comoOauth2.getError().getErrorCode());
        String textoDoErro = erro.getMessage() + " " + comoOauth2.getError();
        assertFalse(textoDoErro.contains("sujeito"), textoDoErro);
        assertFalse(textoDoErro.contains("emissor.teste.invalid"), textoDoErro);
    }

    static Stream<Arguments> identidadesIncompativeis() {
        return Stream.of(
                Arguments.of("sub ausente", ajuste(claims -> claims.remove("sub"))),
                Arguments.of("sub vazio", ajuste(claims -> claims.put("sub", ""))),
                Arguments.of("sub somente whitespace", ajuste(claims -> claims.put("sub", " \t "))),
                Arguments.of("sub numérico", ajuste(claims -> claims.put("sub", 12345))),
                Arguments.of("sub booleano", ajuste(claims -> claims.put("sub", true))),
                Arguments.of("sub com 256 pontos de código suplementares",
                        ajuste(claims -> claims.put("sub", CLAVE_DE_SOL.repeat(256)))),
                Arguments.of("sub com 256 caracteres ASCII", ajuste(claims -> claims.put("sub", "s".repeat(256)))),
                Arguments.of("sub com NUL", ajuste(claims -> claims.put("sub", "sujeito" + Character.toString(0)))),
                Arguments.of("sub com high surrogate isolado", ajuste(claims -> claims.put("sub", "sujeito\uD834"))),
                Arguments.of("sub com low surrogate isolado", ajuste(claims -> claims.put("sub", "\uDD1Esujeito"))),
                Arguments.of("sub com surrogates invertidos", ajuste(claims -> claims.put("sub", "\uDD1E\uD834"))),
                Arguments.of("iss ausente", ajuste(claims -> claims.remove("iss"))),
                Arguments.of("iss vazio", ajuste(claims -> claims.put("iss", ""))),
                Arguments.of("iss somente whitespace", ajuste(claims -> claims.put("iss", "   "))),
                Arguments.of("iss como URI não textual",
                        ajuste(claims -> claims.put("iss", URI.create(ISSUER)))),
                Arguments.of("iss com NUL", ajuste(claims -> claims.put("iss", ISSUER + Character.toString(0)))),
                Arguments.of("iss com surrogate isolado", ajuste(claims -> claims.put("iss", ISSUER + "\uD834")))
        );
    }

    @Test
    void rejeitaPrincipalAusenteComoTokenInvalido() {
        assertThrows(IdentidadeAvaliacaoInvalidaException.class, () -> AutorAvaliacaoJwtMapper.autorDe(null));
    }

    private static Consumer<Map<String, Object>> ajuste(Consumer<Map<String, Object>> ajuste) {
        return ajuste;
    }

    private static Jwt jwt(Consumer<Map<String, Object>> ajuste) {
        return Jwt.withTokenValue("token-sintetico")
                .header("alg", "RS256")
                .claim("iss", ISSUER)
                .claim("sub", SUBJECT)
                .claim("aud", "api-sintetica")
                .issuedAt(Instant.parse("2026-11-12T18:00:00Z"))
                .expiresAt(Instant.parse("2026-11-12T18:05:00Z"))
                .claims(ajuste)
                .build();
    }
}
