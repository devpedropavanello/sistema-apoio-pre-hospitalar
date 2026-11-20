package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = GeminiEstruturacaoProperties.PREFIXO)
public record GeminiEstruturacaoProperties(
        boolean enabled,
        String apiKey,
        String model,
        URI endpoint,
        String apiVersion,
        Duration timeout,
        Integer maxOutputTokens) {

    public static final String PREFIXO = "app.estruturacao.gemini";

    static final URI ENDPOINT_PADRAO = URI.create("https://generativelanguage.googleapis.com");
    static final String VERSAO_API_PADRAO = "v1";
    static final Duration PRAZO_PADRAO = Duration.ofSeconds(20);
    static final int MAX_TOKENS_DE_SAIDA_PADRAO = 4096;

    private static final Duration MINIMO = Duration.ofMillis(1);
    private static final Duration PRAZO_MAXIMO = Duration.ofSeconds(60);
    private static final int MAX_TOKENS_DE_SAIDA_MINIMO = 256;
    private static final int MAX_TOKENS_DE_SAIDA_MAXIMO = 8192;

    private static final Pattern CHAVE_VALIDA = Pattern.compile("[\\x21-\\x7E]{1,512}");
    private static final Pattern MODELO_VALIDO = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");
    private static final Pattern VERSAO_API_VALIDA = Pattern.compile("v[0-9]{1,2}((alpha|beta)[0-9]{0,2})?");
    private static final Set<String> HOSTS_LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

    public GeminiEstruturacaoProperties {
        endpoint = endpoint == null ? ENDPOINT_PADRAO : endpoint;
        apiVersion = apiVersion == null || apiVersion.isBlank() ? VERSAO_API_PADRAO : apiVersion;
        timeout = timeout == null ? PRAZO_PADRAO : timeout;
        maxOutputTokens = maxOutputTokens == null || maxOutputTokens == 0
                ? MAX_TOKENS_DE_SAIDA_PADRAO
                : maxOutputTokens;

        if (enabled) {
            validarChave(apiKey);
            validarModelo(model);
            validarEndpoint(endpoint);
            validarVersaoDaApi(apiVersion);
            validarPrazo(timeout);
            validarTokensDeSaida(maxOutputTokens);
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
        if (model == null || model.isBlank()) {
            throw invalida("model", "deve ser informado quando a integração está habilitada");
        }
        if (!MODELO_VALIDO.matcher(model).matches()) {
            throw invalida("model", "deve conter apenas letras, dígitos, '.', '_' e '-'");
        }
    }

    private static void validarEndpoint(URI endpoint) {
        boolean estruturaValida = endpoint.isAbsolute()
                && endpoint.getHost() != null
                && endpoint.getUserInfo() == null
                && endpoint.getRawQuery() == null
                && endpoint.getRawFragment() == null
                && (endpoint.getRawPath() == null || endpoint.getRawPath().isEmpty() || endpoint.getRawPath().equals("/"));
        if (!estruturaValida) {
            throw invalida("endpoint", "deve ser uma URI absoluta com host, sem credenciais, caminho, query ou fragmento");
        }
        String esquema = endpoint.getScheme().toLowerCase(Locale.ROOT);
        boolean https = esquema.equals("https");
        boolean httpEmLoopback = esquema.equals("http")
                && HOSTS_LOOPBACK.contains(endpoint.getHost().toLowerCase(Locale.ROOT));
        if (!https && !httpEmLoopback) {
            throw invalida("endpoint", "deve usar https (http somente em loopback)");
        }
    }

    private static void validarVersaoDaApi(String apiVersion) {
        if (!VERSAO_API_VALIDA.matcher(apiVersion).matches()) {
            throw invalida("api-version", "deve ter o formato v1, v1beta ou equivalente");
        }
    }

    private static void validarPrazo(Duration timeout) {
        if (timeout.compareTo(MINIMO) < 0 || timeout.compareTo(PRAZO_MAXIMO) > 0) {
            throw invalida("timeout", "deve estar entre 1ms e " + PRAZO_MAXIMO.toSeconds() + "s");
        }
    }

    private static void validarTokensDeSaida(int maxOutputTokens) {
        if (maxOutputTokens < MAX_TOKENS_DE_SAIDA_MINIMO || maxOutputTokens > MAX_TOKENS_DE_SAIDA_MAXIMO) {
            throw invalida("max-output-tokens",
                    "deve estar entre " + MAX_TOKENS_DE_SAIDA_MINIMO + " e " + MAX_TOKENS_DE_SAIDA_MAXIMO);
        }
    }

    private static IllegalArgumentException invalida(String propriedade, String regra) {
        return new IllegalArgumentException("Propriedade " + PREFIXO + "." + propriedade + " " + regra);
    }

    @Override
    public String toString() {
        return "GeminiEstruturacaoProperties[enabled=" + enabled
                + ", apiKey=<oculta>, model=" + model
                + ", endpoint=" + endpoint.getScheme() + "://" + endpoint.getHost()
                + ", apiVersion=" + apiVersion
                + ", timeout=" + timeout
                + ", maxOutputTokens=" + maxOutputTokens + "]";
    }
}
