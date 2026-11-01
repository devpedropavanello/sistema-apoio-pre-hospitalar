package br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.jayway.jsonpath.JsonPath;

public final class FluxoAuthorizationCodePkce {

    private static final Pattern FORMULARIO_DE_LOGIN = Pattern.compile("<form[^>]*id=\"kc-form-login\"[^>]*>");
    private static final Pattern ACAO_DO_FORMULARIO = Pattern.compile("action=\"([^\"]+)\"");
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final IdentidadeDescartavel identidade;
    private final String clientId;
    private final String segredoDoClient;
    private final String redirectUri;

    public FluxoAuthorizationCodePkce(
            IdentidadeDescartavel identidade, String clientId, String segredoDoClient, String redirectUri) {
        this.identidade = identidade;
        this.clientId = clientId;
        this.segredoDoClient = segredoDoClient;
        this.redirectUri = redirectUri;
    }

    public String obterAccessToken(String usuario, String senha) {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        CookiesDeSessao cookies = new CookiesDeSessao();
        try {
            String verificador = verificadorPkce();
            String estado = UUID.randomUUID().toString();

            String acaoDoLogin = abrirFormularioDeLogin(http, cookies, verificador, estado);
            String codigo = autenticar(http, cookies, acaoDoLogin, usuario, senha, estado);
            return trocarCodigoPorToken(http, codigo, verificador);
        } catch (IOException erro) {
            throw new IllegalStateException("Falha de comunicação com o Keycloak durante o fluxo de teste", erro);
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Fluxo de teste interrompido", erro);
        }
    }

    private String abrirFormularioDeLogin(
            HttpClient http, CookiesDeSessao cookies, String verificador, String estado)
            throws IOException, InterruptedException {
        Map<String, String> parametros = new LinkedHashMap<>();
        parametros.put("client_id", clientId);
        parametros.put("response_type", "code");
        parametros.put("scope", "openid");
        parametros.put("redirect_uri", redirectUri);
        parametros.put("state", estado);
        parametros.put("nonce", UUID.randomUUID().toString());
        parametros.put("code_challenge", desafioPkce(verificador));
        parametros.put("code_challenge_method", "S256");

        HttpResponse<String> resposta = http.send(HttpRequest.newBuilder(URI.create(identidade.urlPublica(
                        "/realms/" + IdentidadeDescartavel.REALM + "/protocol/openid-connect/auth?"
                                + formulario(parametros))))
                .timeout(TIMEOUT).GET().build(), HttpResponse.BodyHandlers.ofString());

        cookies.guardar(resposta);
        exigirStatus(resposta, 200, "abertura do formulário de login");
        Matcher formulario = FORMULARIO_DE_LOGIN.matcher(resposta.body());
        if (!formulario.find()) {
            throw new IllegalStateException("Formulário de login do Keycloak não encontrado");
        }
        Matcher acao = ACAO_DO_FORMULARIO.matcher(formulario.group());
        if (!acao.find()) {
            throw new IllegalStateException("Ação do formulário de login do Keycloak não encontrada");
        }
        return acao.group(1).replace("&amp;", "&");
    }

    private String autenticar(
            HttpClient http, CookiesDeSessao cookies, String acaoDoLogin, String usuario, String senha,
            String estado)
            throws IOException, InterruptedException {
        URI acao = URI.create(acaoDoLogin);
        URI acaoNoLoopback = URI.create(identidade.urlPublica(acao.getRawPath() + "?" + acao.getRawQuery()));

        HttpResponse<String> resposta = http.send(HttpRequest.newBuilder(acaoNoLoopback)
                .timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Cookie", cookies.cabecalho())
                .POST(HttpRequest.BodyPublishers.ofString(formulario(Map.of(
                        "username", usuario, "password", senha, "credentialId", ""))))
                .build(), HttpResponse.BodyHandlers.ofString());

        exigirStatus(resposta, 302, "autenticação do usuário sintético");
        URI destino = URI.create(resposta.headers().firstValue("Location")
                .orElseThrow(() -> new IllegalStateException("Redirecionamento sem Location após o login")));
        if (!destino.toString().startsWith(redirectUri + "?")) {
            throw new IllegalStateException("Redirecionamento inesperado após o login");
        }
        Map<String, String> consulta = decodificar(destino.getRawQuery());
        if (!estado.equals(consulta.get("state"))) {
            throw new IllegalStateException("O parâmetro state devolvido não confere com o enviado");
        }
        String codigo = consulta.get("code");
        if (codigo == null) {
            throw new IllegalStateException("O Keycloak não devolveu authorization code (error="
                    + consulta.get("error") + ")");
        }
        return codigo;
    }

    private String trocarCodigoPorToken(HttpClient http, String codigo, String verificador)
            throws IOException, InterruptedException {
        String basico = Base64.getEncoder().encodeToString(
                (clientId + ":" + segredoDoClient).getBytes(StandardCharsets.UTF_8));
        Map<String, String> campos = new LinkedHashMap<>();
        campos.put("grant_type", "authorization_code");
        campos.put("code", codigo);
        campos.put("redirect_uri", redirectUri);
        campos.put("code_verifier", verificador);

        HttpResponse<String> resposta = http.send(HttpRequest.newBuilder(URI.create(identidade.urlPublica(
                        "/realms/" + IdentidadeDescartavel.REALM + "/protocol/openid-connect/token")))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Authorization", "Basic " + basico)
                .POST(HttpRequest.BodyPublishers.ofString(formulario(campos))).build(),
                HttpResponse.BodyHandlers.ofString());

        exigirStatus(resposta, 200, "troca do authorization code");
        if (!"Bearer".equals(JsonPath.read(resposta.body(), "$.token_type"))) {
            throw new IllegalStateException("token_type inesperado na resposta do endpoint de token");
        }
        return JsonPath.read(resposta.body(), "$.access_token");
    }

    private static void exigirStatus(HttpResponse<String> resposta, int esperado, String etapa) {
        if (resposta.statusCode() != esperado) {
            throw new IllegalStateException("Etapa '" + etapa + "' respondeu HTTP " + resposta.statusCode()
                    + " (esperado " + esperado + ")");
        }
    }

    private static String verificadorPkce() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String desafioPkce(String verificador) {
        try {
            byte[] resumo = MessageDigest.getInstance("SHA-256").digest(verificador.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(resumo);
        } catch (NoSuchAlgorithmException erro) {
            throw new IllegalStateException("SHA-256 indisponível", erro);
        }
    }

    private static String formulario(Map<String, String> campos) {
        return campos.entrySet().stream()
                .map(entrada -> URLEncoder.encode(entrada.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(entrada.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private static final class CookiesDeSessao {

        private final Map<String, String> valores = new LinkedHashMap<>();

        void guardar(HttpResponse<?> resposta) {
            List<String> definicoes = resposta.headers().allValues("Set-Cookie");
            for (String definicao : definicoes) {
                String[] atributos = definicao.split(";");
                int separador = atributos[0].indexOf('=');
                if (separador <= 0) {
                    continue;
                }
                String nome = atributos[0].substring(0, separador).strip();
                String valor = atributos[0].substring(separador + 1).strip();
                boolean expirado = valor.isEmpty() || definicao.toLowerCase().contains("max-age=0");
                if (expirado) {
                    valores.remove(nome);
                } else {
                    valores.put(nome, valor);
                }
            }
        }

        String cabecalho() {
            return valores.entrySet().stream()
                    .map(entrada -> entrada.getKey() + "=" + entrada.getValue())
                    .collect(Collectors.joining("; "));
        }
    }

    private static Map<String, String> decodificar(String consulta) {
        Map<String, String> valores = new LinkedHashMap<>();
        for (String par : consulta.split("&")) {
            int separador = par.indexOf('=');
            if (separador > 0) {
                valores.put(URLDecoder.decode(par.substring(0, separador), StandardCharsets.UTF_8),
                        URLDecoder.decode(par.substring(separador + 1), StandardCharsets.UTF_8));
            }
        }
        return valores;
    }
}
