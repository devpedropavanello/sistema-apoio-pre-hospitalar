package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = EstruturacaoRelatoHttpProperties.PREFIXO)
public record EstruturacaoRelatoHttpProperties(
        @DefaultValue("1") int maxConcurrent,
        @DefaultValue("3") int maxPerMinute,
        @DefaultValue("20") int maxPerDay) {

    public static final String PREFIXO = "app.estruturacao.http";

    static final int MAXIMO_SIMULTANEAS = 5;
    static final int MAXIMO_POR_MINUTO = 60;
    static final int MAXIMO_POR_DIA = 1_000;

    public EstruturacaoRelatoHttpProperties {
        validar("max-concurrent", maxConcurrent, MAXIMO_SIMULTANEAS);
        validar("max-per-minute", maxPerMinute, MAXIMO_POR_MINUTO);
        validar("max-per-day", maxPerDay, MAXIMO_POR_DIA);
    }

    private static void validar(String propriedade, int valor, int maximo) {
        if (valor < 1 || valor > maximo) {
            throw new IllegalArgumentException(
                    "Propriedade " + PREFIXO + "." + propriedade + " deve estar entre 1 e " + maximo);
        }
    }
}
