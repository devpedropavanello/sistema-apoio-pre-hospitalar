package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.security.jwt")
public record SegurancaJwksProperties(Duration jwkSetConnectTimeout, Duration jwkSetReadTimeout) {

    private static final Duration CONEXAO_PADRAO = Duration.ofSeconds(2);
    private static final Duration LEITURA_PADRAO = Duration.ofSeconds(3);
    private static final Duration MINIMO = Duration.ofMillis(1);
    private static final Duration MAXIMO = Duration.ofSeconds(10);

    private static final String PREFIXO = "app.security.jwt.";

    public SegurancaJwksProperties {
        jwkSetConnectTimeout = timeoutFinito("jwk-set-connect-timeout", jwkSetConnectTimeout, CONEXAO_PADRAO);
        jwkSetReadTimeout = timeoutFinito("jwk-set-read-timeout", jwkSetReadTimeout, LEITURA_PADRAO);
    }

    private static Duration timeoutFinito(String propriedade, Duration valor, Duration padrao) {
        if (valor == null) {
            return padrao;
        }
        if (valor.compareTo(MINIMO) < 0 || valor.compareTo(MAXIMO) > 0) {
            throw new IllegalArgumentException(
                    "Propriedade " + PREFIXO + propriedade + " deve estar entre 1ms e 10s");
        }
        return valor;
    }
}
