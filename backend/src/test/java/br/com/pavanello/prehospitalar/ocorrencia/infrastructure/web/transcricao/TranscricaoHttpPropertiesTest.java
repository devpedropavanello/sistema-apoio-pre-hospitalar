package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TranscricaoHttpPropertiesTest {

    @Test
    void usaPrefixoEsperado() {
        assertEquals("app.transcricao.http", TranscricaoHttpProperties.PREFIXO);
    }

    @Test
    void aceitaOsLimitesConservadoresAprovados() {
        TranscricaoHttpProperties propriedades = new TranscricaoHttpProperties(true, 2, 6, 100);

        assertTrue(propriedades.enabled());
        assertEquals(2, propriedades.maxConcurrent());
        assertEquals(6, propriedades.maxPerMinute());
        assertEquals(100, propriedades.maxPerDay());
    }

    @Test
    void naoValidaLimitesQuandoDesabilitada() {
        assertDoesNotThrow(() -> new TranscricaoHttpProperties(false, 0, -1, 0));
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
                () -> new TranscricaoHttpProperties(true, simultaneas, porMinuto, porDia));

        assertTrue(falha.getMessage().contains("app.transcricao.http." + propriedade), falha.getMessage());
    }

    @Test
    void aceitaOsLimitesDeBorda() {
        assertDoesNotThrow(() -> new TranscricaoHttpProperties(true, 1, 1, 1));
        assertDoesNotThrow(() -> new TranscricaoHttpProperties(true, 10, 600, 10_000));
    }
}
