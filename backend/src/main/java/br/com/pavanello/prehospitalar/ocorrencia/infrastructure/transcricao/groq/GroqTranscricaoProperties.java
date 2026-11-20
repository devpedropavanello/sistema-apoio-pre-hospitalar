package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.transcricao.groq")
public record GroqTranscricaoProperties(
        boolean enabled,
        String apiKey,
        String model,
        URI endpoint,
        Duration connectTimeout,
        Duration timeout) {

    static final String MODELO_PADRAO = "whisper-large-v3-turbo";
    static final URI ENDPOINT_PADRAO = URI.create("https://api.groq.com/openai/v1/audio/transcriptions");

    private static final Duration CONEXAO_PADRAO = Duration.ofSeconds(2);
    private static final Duration PRAZO_PADRAO = Duration.ofSeconds(20);
    private static final Duration MINIMO = Duration.ofMillis(1);
    private static final Duration CONEXAO_MAXIMA = Duration.ofSeconds(10);
    private static final Duration PRAZO_MAXIMO = Duration.ofSeconds(60);

    private static final Pattern CHAVE_VALIDA = Pattern.compile("[\\x21-\\x7E]{1,512}");
    private static final Pattern MODELO_VALIDO = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");
    private static final Set<String> HOSTS_LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

    private static final String PREFIXO = "app.transcricao.groq.";

    public GroqTranscricaoProperties {
        model = model == null ? MODELO_PADRAO : model;
        endpoint = endpoint == null ? ENDPOINT_PADRAO : endpoint;
        connectTimeout = connectTimeout == null ? CONEXAO_PADRAO : connectTimeout;
        timeout = timeout == null ? PRAZO_PADRAO : timeout;

        if (enabled) {
            validarChave(apiKey);
            validarModelo(model);
            validarEndpoint(endpoint);
            validarDuracao("connect-timeout", connectTimeout, CONEXAO_MAXIMA);
            validarDuracao("timeout", timeout, PRAZO_MAXIMO);
        }
    }

    private static void validarChave(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            throw invalida("api-key", "deve ser informada quando a integração está habilitada");
        }
        if (!CHAVE_VALIDA.matcher(apiKey).matches()) {
            throw invalida("api-key", "deve conter de 1 a 512 caracteres ASCII imprimíveis, sem espaços");
        }
    }

    private static void validarModelo(String model) {
        if (!MODELO_VALIDO.matcher(model).matches()) {
            throw invalida("model", "deve conter apenas letras, dígitos, '.', '_' e '-'");
        }
    }

    private static void validarEndpoint(URI endpoint) {
        boolean estruturaValida = endpoint.isAbsolute()
                && endpoint.getHost() != null
                && endpoint.getUserInfo() == null
                && endpoint.getRawQuery() == null
                && endpoint.getRawFragment() == null;
        if (!estruturaValida) {
            throw invalida("endpoint", "deve ser uma URI absoluta com host, sem credenciais, query ou fragmento");
        }
        String esquema = endpoint.getScheme().toLowerCase(Locale.ROOT);
        boolean https = esquema.equals("https");
        boolean httpEmLoopback = esquema.equals("http")
                && HOSTS_LOOPBACK.contains(endpoint.getHost().toLowerCase(Locale.ROOT));
        if (!https && !httpEmLoopback) {
            throw invalida("endpoint", "deve usar https (http somente em loopback)");
        }
    }

    private static void validarDuracao(String propriedade, Duration valor, Duration maximo) {
        if (valor.compareTo(MINIMO) < 0 || valor.compareTo(maximo) > 0) {
            throw invalida(propriedade, "deve estar entre 1ms e " + maximo.toSeconds() + "s");
        }
    }

    private static IllegalArgumentException invalida(String propriedade, String regra) {
        return new IllegalArgumentException("Propriedade " + PREFIXO + propriedade + " " + regra);
    }

    @Override
    public String toString() {
        return "GroqTranscricaoProperties[enabled=" + enabled
                + ", apiKey=<oculta>, model=" + model
                + ", endpoint=" + endpoint.getScheme() + "://" + endpoint.getHost()
                + ", connectTimeout=" + connectTimeout
                + ", timeout=" + timeout + "]";
    }
}
