package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = TranscricaoHttpProperties.PREFIXO)
public record TranscricaoHttpProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("2") int maxConcurrent,
        @DefaultValue("6") int maxPerMinute,
        @DefaultValue("100") int maxPerDay) {

    public static final String PREFIXO = "app.transcricao.http";

    static final int MAXIMO_SIMULTANEAS = 10;
    static final int MAXIMO_POR_MINUTO = 600;
    static final int MAXIMO_POR_DIA = 10_000;

    public TranscricaoHttpProperties {
        if (enabled) {
            validar("max-concurrent", maxConcurrent, MAXIMO_SIMULTANEAS);
            validar("max-per-minute", maxPerMinute, MAXIMO_POR_MINUTO);
            validar("max-per-day", maxPerDay, MAXIMO_POR_DIA);
        }
    }

    private static void validar(String propriedade, int valor, int maximo) {
        if (valor < 1 || valor > maximo) {
            throw new IllegalArgumentException(
                    "Propriedade " + PREFIXO + "." + propriedade + " deve estar entre 1 e " + maximo);
        }
    }
}
