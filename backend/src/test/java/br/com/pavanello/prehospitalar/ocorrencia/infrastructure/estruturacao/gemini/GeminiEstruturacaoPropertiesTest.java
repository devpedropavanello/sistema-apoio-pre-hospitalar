package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeminiEstruturacaoPropertiesTest {

    private static final String CHAVE = "chave-ficticia-gemini-0001";
    private static final String MODELO = "modelo-ficticio-1";

    private static GeminiEstruturacaoProperties habilitada(
            String chave, String modelo, URI endpoint, String versao, Duration prazo, Integer tokens) {
        return new GeminiEstruturacaoProperties(true, chave, modelo, endpoint, versao, prazo, tokens);
    }

    private static GeminiEstruturacaoProperties habilitadaComModelo(String modelo) {
        return habilitada(CHAVE, modelo, null, null, null, null);
    }

    @Test
    void desabilitadaNaoExigeChaveNemModeloEAplicaPadroes() {
        GeminiEstruturacaoProperties propriedades = new GeminiEstruturacaoProperties(
                false, null, null, null, null, null, null);

        assertAll(
                () -> assertFalse(propriedades.enabled()),
                () -> assertEquals(GeminiEstruturacaoProperties.ENDPOINT_PADRAO, propriedades.endpoint()),
                () -> assertEquals("v1", propriedades.apiVersion()),
                () -> assertEquals(Duration.ofSeconds(20), propriedades.timeout()),
                () -> assertEquals(4096, propriedades.maxOutputTokens()));
    }

    @Test
    void desabilitadaIgnoraValoresInvalidos() {
        assertDoesNotThrow(() -> new GeminiEstruturacaoProperties(
                false, "chave com espaço", "modelo/invalido", URI.create("ftp://x"), "x", Duration.ZERO, -1));
    }

    @Test
    void habilitadaComConfiguracaoValidaMantemOsValores() {
        GeminiEstruturacaoProperties propriedades = habilitada(
                CHAVE, MODELO, URI.create("http://127.0.0.1:8089"), "v1beta", Duration.ofSeconds(5), 1024);

        assertAll(
                () -> assertTrue(propriedades.enabled()),
                () -> assertEquals(CHAVE, propriedades.apiKey()),
                () -> assertEquals(MODELO, propriedades.model()),
                () -> assertEquals(URI.create("http://127.0.0.1:8089"), propriedades.endpoint()),
                () -> assertEquals("v1beta", propriedades.apiVersion()),
                () -> assertEquals(Duration.ofSeconds(5), propriedades.timeout()),
                () -> assertEquals(1024, propriedades.maxOutputTokens()));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "chave com espaço", "chave\ncom-quebra", "chavé-acentuada"})
    void habilitadaRejeitaChaveAusenteOuMalformada(String chave) {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class,
                () -> habilitada(chave, MODELO, null, null, null, null));

        assertTrue(erro.getMessage().contains("app.estruturacao.gemini.api-key"));
    }

    @Test
    void habilitadaRejeitaChaveAcimaDe512Caracteres() {
        assertThrows(IllegalArgumentException.class,
                () -> habilitada("a".repeat(513), MODELO, null, null, null, null));
        assertDoesNotThrow(() -> habilitada("a".repeat(512), MODELO, null, null, null, null));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "modelo/invalido", "models/x", "-inicio", "modelo com espaço", "modelo?x=1", "modelo:generate"})
    void habilitadaExigeModeloExplicitoEValido(String modelo) {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class, () -> habilitadaComModelo(modelo));

        assertTrue(erro.getMessage().contains("app.estruturacao.gemini.model"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ftp://exemplo.invalid",
            "http://exemplo.invalid",
            "https://usuario:senha@exemplo.invalid",
            "https://exemplo.invalid/caminho",
            "https://exemplo.invalid?x=1",
            "https://exemplo.invalid#f",
            "/relativo"})
    void habilitadaRejeitaEndpointInseguroOuMalformado(String endpoint) {
        assertThrows(IllegalArgumentException.class,
                () -> habilitada(CHAVE, MODELO, URI.create(endpoint), null, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://generativelanguage.googleapis.com", "https://exemplo.invalid/", "http://localhost:8080", "http://127.0.0.1:1", "http://[::1]:8080"})
    void habilitadaAceitaHttpsEHttpSomenteEmLoopback(String endpoint) {
        assertDoesNotThrow(() -> habilitada(CHAVE, MODELO, URI.create(endpoint), null, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "v", "v1/x", "v100", "beta", "v1 beta", "v1beta123"})
    void habilitadaRejeitaVersaoDeApiInvalida(String versao) {
        assertThrows(IllegalArgumentException.class, () -> habilitada(CHAVE, MODELO, null, versao, null, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"v1", "v1beta", "v1beta1", "v1alpha"})
    void habilitadaAceitaVersoesDeApiConhecidas(String versao) {
        assertDoesNotThrow(() -> habilitada(CHAVE, MODELO, null, versao, null, null));
    }

    @Test
    void habilitadaLimitaOPrazoEntreUmMilissegundoESessentaSegundos() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> habilitada(CHAVE, MODELO, null, null, Duration.ZERO, null)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> habilitada(CHAVE, MODELO, null, null, Duration.ofSeconds(-1), null)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> habilitada(CHAVE, MODELO, null, null, Duration.ofSeconds(61), null)),
                () -> assertDoesNotThrow(() -> habilitada(CHAVE, MODELO, null, null, Duration.ofMillis(1), null)),
                () -> assertDoesNotThrow(() -> habilitada(CHAVE, MODELO, null, null, Duration.ofSeconds(60), null)));
    }

    @Test
    void habilitadaLimitaOTotalDeTokensDeSaida() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> habilitada(CHAVE, MODELO, null, null, null, 255)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> habilitada(CHAVE, MODELO, null, null, null, 8193)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> habilitada(CHAVE, MODELO, null, null, null, -5)),
                () -> assertDoesNotThrow(() -> habilitada(CHAVE, MODELO, null, null, null, 256)),
                () -> assertDoesNotThrow(() -> habilitada(CHAVE, MODELO, null, null, null, 8192)));
    }

    @Test
    void mensagensDeErroNaoReproduzemAChave() {
        String chaveMalformada = "segredo com espaço";

        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class,
                () -> habilitada(chaveMalformada, MODELO, null, null, null, null));

        assertFalse(erro.getMessage().contains("segredo"));
    }

    @Test
    void toStringOcultaAChave() {
        String texto = habilitada(CHAVE, MODELO, null, null, null, null).toString();

        assertAll(
                () -> assertFalse(texto.contains(CHAVE)),
                () -> assertTrue(texto.contains("apiKey=<oculta>")),
                () -> assertTrue(texto.contains(MODELO)));
    }
}
