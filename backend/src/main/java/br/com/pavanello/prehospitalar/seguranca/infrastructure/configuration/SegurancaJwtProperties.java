package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.security.jwt")
public record SegurancaJwtProperties(
        String issuerUri,
        String jwkSetUri,
        List<String> audiences,
        String authorizedParty,
        Integer minimumAcr,
        Duration clockSkew) {

    private static final Duration TOLERANCIA_TEMPORAL_PADRAO = Duration.ofSeconds(60);
    private static final Duration TOLERANCIA_TEMPORAL_MAXIMA = Duration.ofMinutes(5);

    private static final String PREFIXO = "app.security.jwt.";
    private static final Set<String> HOSTS_LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

    public SegurancaJwtProperties {
        issuerUri = uriObrigatoria("issuer-uri", issuerUri);
        jwkSetUri = uriObrigatoria("jwk-set-uri", jwkSetUri);
        audiences = audienciasObrigatorias(audiences);
        authorizedParty = textoObrigatorio("authorized-party", authorizedParty);
        minimumAcr = nivelAcrObrigatorio(minimumAcr);
        clockSkew = toleranciaTemporal(clockSkew);
    }

    private static String textoObrigatorio(String propriedade, String valor) {
        if (valor == null || valor.isBlank()) {
            throw invalida(propriedade, "é obrigatória");
        }
        return valor.strip();
    }

    private static Integer nivelAcrObrigatorio(Integer valor) {
        if (valor == null) {
            throw invalida("minimum-acr", "é obrigatória");
        }
        if (valor < 1) {
            throw invalida("minimum-acr", "deve ser um nível numérico maior ou igual a 1");
        }
        return valor;
    }

    private static Duration toleranciaTemporal(Duration valor) {
        if (valor == null) {
            return TOLERANCIA_TEMPORAL_PADRAO;
        }
        if (valor.isNegative() || valor.compareTo(TOLERANCIA_TEMPORAL_MAXIMA) > 0) {
            throw invalida("clock-skew", "deve estar entre 0 e 5 minutos");
        }
        return valor;
    }

    private static String uriObrigatoria(String propriedade, String valor) {
        if (valor == null || valor.isBlank()) {
            throw invalida(propriedade, "é obrigatória");
        }

        URI uri;
        try {
            uri = new URI(valor.strip());
        } catch (URISyntaxException erro) {
            throw invalida(propriedade, "não é uma URI válida");
        }

        String esquema = uri.getScheme();
        boolean https = "https".equalsIgnoreCase(esquema);
        boolean http = "http".equalsIgnoreCase(esquema);
        if (!https && !http) {
            throw invalida(propriedade, "deve usar o esquema https (ou http somente em loopback)");
        }
        if (uri.getHost() == null) {
            throw invalida(propriedade, "deve informar o host");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw invalida(propriedade, "não pode conter credenciais, query ou fragmento");
        }
        if (http && !HOSTS_LOOPBACK.contains(uri.getHost().toLowerCase())) {
            throw invalida(propriedade, "deve usar https fora de endereços de loopback");
        }
        return valor.strip();
    }

    private static List<String> audienciasObrigatorias(List<String> valores) {
        if (valores == null || valores.isEmpty()) {
            throw invalida("audiences", "deve informar ao menos uma audiência");
        }
        for (String valor : valores) {
            if (valor == null || valor.isBlank()) {
                throw invalida("audiences", "não pode conter audiência vazia");
            }
        }
        return valores.stream().map(String::strip).toList();
    }

    private static IllegalArgumentException invalida(String propriedade, String motivo) {
        return new IllegalArgumentException("Propriedade " + PREFIXO + propriedade + " " + motivo);
    }
}
