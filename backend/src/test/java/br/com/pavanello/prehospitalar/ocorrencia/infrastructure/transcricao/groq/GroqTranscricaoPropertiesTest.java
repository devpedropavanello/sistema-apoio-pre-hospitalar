package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import java.net.URI;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroqTranscricaoPropertiesTest {

    private static final String CHAVE = "chave-ficticia-de-teste-0001";
    private static final URI ENDPOINT_DA_GROQ = URI.create("https://api.groq.com/openai/v1/audio/transcriptions");

    private static GroqTranscricaoProperties habilitada(String chave) {
        return new GroqTranscricaoProperties(true, chave, null, null, null, null);
    }

    private static GroqTranscricaoProperties comEndpoint(String endpoint) {
        return new GroqTranscricaoProperties(true, CHAVE, null, URI.create(endpoint), null, null);
    }

    private static GroqTranscricaoProperties comTimeouts(Duration conexao, Duration prazo) {
        return new GroqTranscricaoProperties(true, CHAVE, null, null, conexao, prazo);
    }

    @Test
    void aplicaPadroesSegurosQuandoSoAChaveEInformada() {
        GroqTranscricaoProperties propriedades = habilitada(CHAVE);

        assertAll(
                () -> assertTrue(propriedades.enabled()),
                () -> assertEquals(CHAVE, propriedades.apiKey()),
                () -> assertEquals("whisper-large-v3-turbo", propriedades.model()),
                () -> assertEquals(ENDPOINT_DA_GROQ, propriedades.endpoint()),
                () -> assertEquals(Duration.ofSeconds(2), propriedades.connectTimeout()),
                () -> assertEquals(Duration.ofSeconds(20), propriedades.timeout()));
    }

    @Test
    void integracaoDesabilitadaNaoExigeChaveNemOutraPropriedade() {
        GroqTranscricaoProperties propriedades = new GroqTranscricaoProperties(false, null, null, null, null, null);

        assertAll(
                () -> assertFalse(propriedades.enabled()),
                () -> assertEquals(ENDPOINT_DA_GROQ, propriedades.endpoint()));
    }

    @Test
    void integracaoDesabilitadaNaoValidaOsDemaisValores() {
        GroqTranscricaoProperties propriedades = new GroqTranscricaoProperties(
                false, "chave com espaço", "modelo inválido", URI.create("http://externo.invalid/x"),
                Duration.ZERO, Duration.ofDays(1));

        assertFalse(propriedades.enabled());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "chave com espaco", "chave\ncom\nquebra", "chave\tcom\ttab", "chavé-acentuada"})
    void integracaoHabilitadaExigeChaveImprimivelSemEspacos(String chave) {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class, () -> habilitada(chave));

        assertTrue(erro.getMessage().contains("app.transcricao.groq.api-key"), erro.getMessage());
        if (chave != null && !chave.isBlank()) {
            assertFalse(erro.getMessage().contains(chave), erro.getMessage());
        }
    }

    @Test
    void rejeitaChaveComTamanhoExcessivo() {
        assertThrows(IllegalArgumentException.class, () -> habilitada("a".repeat(513)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "modelo com espaco", "modelo/../x", "modelo;x", "modelo\n"})
    void rejeitaNomeDeModeloForaDoFormatoSeguro(String modelo) {
        assertThrows(IllegalArgumentException.class,
                () -> new GroqTranscricaoProperties(true, CHAVE, modelo, null, null, null));
    }

    @Test
    void aceitaModeloConfiguradoComNomeSeguro() {
        GroqTranscricaoProperties propriedades =
                new GroqTranscricaoProperties(true, CHAVE, "whisper-large-v3", null, null, null);

        assertEquals("whisper-large-v3", propriedades.model());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://api.groq.com/openai/v1/audio/transcriptions",
            "https://proxy-interno.exemplo.invalid:8443/groq",
            "http://127.0.0.1:8089/openai/v1/audio/transcriptions",
            "http://localhost:8089/x",
            "http://[::1]:8089/x"
    })
    void aceitaHttpsOuHttpSomenteEmLoopback(String endpoint) {
        assertEquals(URI.create(endpoint), comEndpoint(endpoint).endpoint());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://api.groq.com/openai/v1/audio/transcriptions",
            "http://192.168.0.10:8089/x",
            "http://127.0.0.1.exemplo.invalid/x",
            "ftp://api.groq.com/x",
            "file:///etc/passwd",
            "https://usuario:senha@api.groq.com/x",
            "https://api.groq.com/x?token=1",
            "https://api.groq.com/x#fragmento",
            "https:///sem-host",
            "/relativo/sem/esquema"
    })
    void rejeitaEndpointInseguroOuMalFormado(String endpoint) {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class, () -> comEndpoint(endpoint));

        assertTrue(erro.getMessage().contains("app.transcricao.groq.endpoint"), erro.getMessage());
    }

    @Test
    void aceitaTimeoutsNosLimitesPermitidos() {
        GroqTranscricaoProperties minimos = comTimeouts(Duration.ofMillis(1), Duration.ofMillis(1));
        GroqTranscricaoProperties maximos = comTimeouts(Duration.ofSeconds(10), Duration.ofSeconds(60));

        assertAll(
                () -> assertEquals(Duration.ofMillis(1), minimos.connectTimeout()),
                () -> assertEquals(Duration.ofMillis(1), minimos.timeout()),
                () -> assertEquals(Duration.ofSeconds(10), maximos.connectTimeout()),
                () -> assertEquals(Duration.ofSeconds(60), maximos.timeout()));
    }

    @Test
    void rejeitaTimeoutsZeroNegativosOuAcimaDoTeto() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> comTimeouts(Duration.ZERO, Duration.ofSeconds(20))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> comTimeouts(Duration.ofSeconds(-1), Duration.ofSeconds(20))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> comTimeouts(Duration.ofSeconds(11), Duration.ofSeconds(20))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> comTimeouts(Duration.ofSeconds(2), Duration.ZERO)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> comTimeouts(Duration.ofSeconds(2), Duration.ofSeconds(-1))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> comTimeouts(Duration.ofSeconds(2), Duration.ofSeconds(61))));
    }

    @Test
    void naoExpoeAChaveNaRepresentacaoTextual() {
        assertFalse(habilitada(CHAVE).toString().contains(CHAVE));
    }
}
