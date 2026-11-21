package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TranscricaoHttpPropertiesTest {

    private static final Duration PRAZO_PADRAO = Duration.ofSeconds(5);

    @Test
    void usaPrefixoEsperado() {
        assertEquals("app.transcricao.http", TranscricaoHttpProperties.PREFIXO);
    }

    @Test
    void aceitaOsLimitesConservadoresAprovados() {
        TranscricaoHttpProperties propriedades = new TranscricaoHttpProperties(true, 2, 6, 100, PRAZO_PADRAO);

        assertTrue(propriedades.enabled());
        assertEquals(2, propriedades.maxConcurrent());
        assertEquals(6, propriedades.maxPerMinute());
        assertEquals(100, propriedades.maxPerDay());
        assertEquals(PRAZO_PADRAO, propriedades.uploadTimeout());
    }

    @Test
    void naoValidaLimitesQuandoDesabilitada() {
        assertDoesNotThrow(() -> new TranscricaoHttpProperties(false, 0, -1, 0, Duration.ZERO));
    }

    @ParameterizedTest
    @CsvSource({
            "0,6,100,max-concurrent",
            "-1,6,100,max-concurrent",
            "11,6,100,max-concurrent",
            "2,0,100,max-per-minute",
            "2,601,100,max-per-minute",
            "2,6,0,max-per-day",
            "2,6,10001,max-per-day"
    })
    void rejeitaLimitesForaDaFaixaQuandoHabilitadaNomeandoAPropriedade(
            int simultaneas, int porMinuto, int porDia, String propriedade) {
        IllegalArgumentException falha = assertThrows(
                IllegalArgumentException.class,
                () -> new TranscricaoHttpProperties(true, simultaneas, porMinuto, porDia, PRAZO_PADRAO));

        assertTrue(falha.getMessage().contains("app.transcricao.http." + propriedade), falha.getMessage());
    }

    @Test
    void aceitaOsLimitesDeBorda() {
        assertDoesNotThrow(() -> new TranscricaoHttpProperties(true, 1, 1, 1, Duration.ofMillis(1)));
        assertDoesNotThrow(() -> new TranscricaoHttpProperties(true, 10, 600, 10_000, Duration.ofSeconds(30)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "PT-1S", "PT30.001S", "PT1M"})
    void rejeitaPrazoDeEnvioForaDaFaixaQuandoHabilitada(String prazo) {
        IllegalArgumentException falha = assertThrows(
                IllegalArgumentException.class,
                () -> new TranscricaoHttpProperties(true, 2, 6, 100, Duration.parse(prazo)));

        assertTrue(falha.getMessage().contains("app.transcricao.http.upload-timeout"), falha.getMessage());
    }

    @Test
    void rejeitaPrazoDeEnvioAusenteQuandoHabilitada() {
        IllegalArgumentException falha = assertThrows(
                IllegalArgumentException.class,
                () -> new TranscricaoHttpProperties(true, 2, 6, 100, null));

        assertTrue(falha.getMessage().contains("app.transcricao.http.upload-timeout"), falha.getMessage());
    }
}
