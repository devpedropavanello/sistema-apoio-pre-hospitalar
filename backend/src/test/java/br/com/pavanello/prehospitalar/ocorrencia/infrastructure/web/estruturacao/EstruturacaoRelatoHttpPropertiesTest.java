package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EstruturacaoRelatoHttpPropertiesTest {

    private static EstruturacaoRelatoHttpProperties vincular(Map<String, String> valores) {
        return new Binder(new MapConfigurationPropertySource(valores))
                .bindOrCreate(EstruturacaoRelatoHttpProperties.PREFIXO, EstruturacaoRelatoHttpProperties.class);
    }

    @Test
    void usaOsLimitesAprovadosQuandoNadaEConfigurado() {
        EstruturacaoRelatoHttpProperties propriedades = vincular(Map.of());

        assertEquals("app.estruturacao.http", EstruturacaoRelatoHttpProperties.PREFIXO);
        assertEquals(1, propriedades.maxConcurrent());
        assertEquals(3, propriedades.maxPerMinute());
        assertEquals(20, propriedades.maxPerDay());
    }

    @Test
    void aceitaLimitesConfiguradosDentroDosTetos() {
        EstruturacaoRelatoHttpProperties propriedades = vincular(Map.of(
                "app.estruturacao.http.max-concurrent", "2",
                "app.estruturacao.http.max-per-minute", "10",
                "app.estruturacao.http.max-per-day", "100"));

        assertEquals(2, propriedades.maxConcurrent());
        assertEquals(10, propriedades.maxPerMinute());
        assertEquals(100, propriedades.maxPerDay());
    }

    @ParameterizedTest(name = "{0}={1}")
    @CsvSource({
            "max-concurrent,0",
            "max-concurrent,-1",
            "max-concurrent,6",
            "max-per-minute,0",
            "max-per-minute,61",
            "max-per-day,0",
            "max-per-day,1001"
    })
    void rejeitaLimitesForaDoIntervaloNomeandoAPropriedade(String propriedade, String valor) {
        RuntimeException falha = assertThrows(RuntimeException.class,
                () -> vincular(Map.of("app.estruturacao.http." + propriedade, valor)));

        Throwable atual = falha;
        boolean nomeouAPropriedade = false;
        while (atual != null) {
            nomeouAPropriedade |= String.valueOf(atual.getMessage())
                    .contains("app.estruturacao.http." + propriedade);
            atual = atual.getCause();
        }
        assertTrue(nomeouAPropriedade, falha.toString());
    }

    @Test
    void construtorDiretoTambemValida() {
        assertThrows(IllegalArgumentException.class, () -> new EstruturacaoRelatoHttpProperties(0, 3, 20));
        assertThrows(IllegalArgumentException.class, () -> new EstruturacaoRelatoHttpProperties(1, 0, 20));
        assertThrows(IllegalArgumentException.class, () -> new EstruturacaoRelatoHttpProperties(1, 3, 0));
    }
}
