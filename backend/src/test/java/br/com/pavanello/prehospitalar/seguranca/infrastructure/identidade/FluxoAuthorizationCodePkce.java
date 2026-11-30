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

    public enum Tipo {
        LOGIN, OTP, CONFIGURAR_OTP, ATUALIZAR_SENHA, CODIGO, ERRO_NO_REDIRECIONAMENTO, OUTRA
    }

    public record Etapa(Tipo tipo, String detalhe) {

        @Override
        public String toString() {
            return tipo == Tipo.ERRO_NO_REDIRECIONAMENTO || tipo == Tipo.OUTRA ? tipo + ":" + detalhe : tipo.name();
        }
    }

    private static final Pattern FORMULARIO_DE_LOGIN = formulario("kc-form-login");
    private static final Pattern FORMULARIO_DE_OTP = formulario("kc-otp-login-form");
    private static final Pattern FORMULARIO_DE_CONFIGURACAO_DE_OTP = formulario("kc-totp-settings-form");
    private static final Pattern FORMULARIO_DE_ATUALIZACAO_DE_SENHA = formulario("kc-passwd-update-form");
    private static final Pattern ACAO_DO_FORMULARIO = Pattern.compile("action=\"([^\"]+)\"");
    private static final Pattern CAMPO_SEGREDO_DE_OTP = Pattern.compile("<input[^>]*name=\"totpSecret\"[^>]*>");
    private static final Pattern VALOR_DO_CAMPO = Pattern.compile("value=\"([^\"]*)\"");
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final int LIMITE_DE_REDIRECIONAMENTOS_INTERNOS = 3;
    private static final String PREFIXO_DO_REQUEST_URI = "urn:ietf:params:oauth:request_uri:";

    public static final String CLIENT_PROFISSIONAL = "pre-hospitalar-bff";
    public static final String CAMINHO_DO_ENDPOINT_PAR =
            "/realms/" + IdentidadeDescartavel.REALM + "/protocol/openid-connect/ext/par/request";

    private final IdentidadeDescartavel identidade;
    private final String clientId;
    private final String segredoDoClient;
    private final String redirectUri;
    private final Map<String, String> parametrosAdicionais;
    private final boolean exigePar;

    public FluxoAuthorizationCodePkce(
            IdentidadeDescartavel identidade, String clientId, String segredoDoClient, String redirectUri) {
        this(identidade, clientId, segredoDoClient, redirectUri, Map.of());
    }

    private FluxoAuthorizationCodePkce(
            IdentidadeDescartavel identidade, String clientId, String segredoDoClient, String redirectUri,
            Map<String, String> parametrosAdicionais) {
        this.identidade = identidade;
        this.clientId = clientId;
        this.segredoDoClient = segredoDoClient;
        this.redirectUri = redirectUri;
        this.parametrosAdicionais = parametrosAdicionais;
        this.exigePar = CLIENT_PROFISSIONAL.equals(clientId);
    }

    public boolean exigePar() {
        return exigePar;
    }

    public FluxoAuthorizationCodePkce comParametro(String nome, String valor) {
        Map<String, String> parametros = new LinkedHashMap<>(parametrosAdicionais);
        parametros.put(nome, valor);
        return new FluxoAuthorizationCodePkce(
                identidade, clientId, segredoDoClient, redirectUri, Map.copyOf(parametros));
    }

    public Sessao iniciar() {
        return new Sessao(new CookiesDeSessao());
    }

    public Sessao iniciarReutilizandoCookiesDe(Sessao anterior) {
        return new Sessao(anterior.cookies);
    }

    public String obterAccessToken(String usuario, String senha) {
        Sessao sessao = iniciar();
        sessao.enviarCredenciais(usuario, senha);
        return sessao.obterAccessToken();
    }

    public final class Sessao {

        private final HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        private final CookiesDeSessao cookies;
        private final String verificador = verificadorPkce();
        private final String estado = UUID.randomUUID().toString();
        private Etapa etapa;
        private String segredoDeOtpEmConfiguracao;

        private Sessao(CookiesDeSessao cookies) {
            this.cookies = cookies;
            this.etapa = executar(requisicaoDeAutorizacao());
        }

        public Etapa etapa() {
            return etapa;
        }

        public String segredoDeOtpEmConfiguracao() {
            exigirEtapa(Tipo.CONFIGURAR_OTP);
            return segredoDeOtpEmConfiguracao;
        }

        public Etapa enviarCredenciais(String usuario, String senha) {
            exigirEtapa(Tipo.LOGIN);
            return enviar(Map.of("username", usuario, "password", senha, "credentialId", ""));
        }

        public Etapa enviarOtp(String codigo) {
            exigirEtapa(Tipo.OTP);
            return enviar(Map.of("otp", codigo, "credentialId", ""));
        }

        public Etapa enviarConfiguracaoDeOtp(String codigo) {
            exigirEtapa(Tipo.CONFIGURAR_OTP);
            return enviar(Map.of("totp", codigo, "totpSecret", segredoDeOtpEmConfiguracao, "userLabel", "teste"));
        }

        public Etapa enviarNovaSenha(String novaSenha, String confirmacao) {
            exigirEtapa(Tipo.ATUALIZAR_SENHA);
            return enviar(Map.of("password-new", novaSenha, "password-confirm", confirmacao));
        }

        public String obterAccessToken() {
            exigirEtapa(Tipo.CODIGO);
            try {
                return trocarCodigoPorToken(http, etapa.detalhe(), verificador);
            } catch (IOException erro) {
                throw new IllegalStateException("Falha de comunicação com o Keycloak durante o fluxo de teste", erro);
            } catch (InterruptedException erro) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Fluxo de teste interrompido", erro);
            }
        }

        private void exigirEtapa(Tipo esperada) {
            if (etapa.tipo() != esperada) {
                throw new IllegalStateException("Etapa atual do fluxo é " + etapa + " (esperada " + esperada + ")");
            }
        }

        private Etapa enviar(Map<String, String> campos) {
            etapa = executar(HttpRequest.newBuilder(URI.create(paraLoopback(etapa.detalhe())))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(formulario(campos))));
            return etapa;
        }

        private HttpRequest.Builder requisicaoDeAutorizacao() {
            Map<String, String> parametros = new LinkedHashMap<>();
            parametros.put("client_id", clientId);
            parametros.put("response_type", "code");
            parametros.put("scope", "openid");
            parametros.put("redirect_uri", redirectUri);
            parametros.put("state", estado);
            parametros.put("nonce", UUID.randomUUID().toString());
            parametros.put("code_challenge", desafioPkce(verificador));
            parametros.put("code_challenge_method", "S256");
            parametros.putAll(parametrosAdicionais);
            if (exigePar) {
                Map<String, String> referencia = new LinkedHashMap<>();
                referencia.put("client_id", clientId);
                referencia.put("request_uri", requestUriDoPar(parametros));
                parametros = referencia;
            }
            return HttpRequest.newBuilder(URI.create(identidade.urlPublica(
                            "/realms/" + IdentidadeDescartavel.REALM + "/protocol/openid-connect/auth?"
                                    + formulario(parametros))))
                    .timeout(TIMEOUT).GET();
        }

        private String requestUriDoPar(Map<String, String> parametros) {
            try {
                HttpResponse<String> resposta = http.send(HttpRequest.newBuilder(
                                URI.create(identidade.urlPublica(CAMINHO_DO_ENDPOINT_PAR)))
                        .timeout(TIMEOUT)
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .header("Authorization", autenticacaoBasica())
                        .POST(HttpRequest.BodyPublishers.ofString(formulario(parametros))).build(),
                        HttpResponse.BodyHandlers.ofString());
                exigirStatus(resposta, 201, "pushed authorization request");
                String requestUri = JsonPath.read(resposta.body(), "$.request_uri");
                Number validade = JsonPath.read(resposta.body(), "$.expires_in");
                if (requestUri == null || !requestUri.startsWith(PREFIXO_DO_REQUEST_URI)
                        || validade == null || validade.longValue() <= 0) {
                    throw new IllegalStateException("Resposta do endpoint PAR sem request_uri ou validade útil");
                }
                return requestUri;
            } catch (IOException erro) {
                throw new IllegalStateException("Falha de comunicação com o Keycloak durante o fluxo de teste", erro);
            } catch (InterruptedException erro) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Fluxo de teste interrompido", erro);
            }
        }

        private Etapa executar(HttpRequest.Builder requisicao) {
            try {
                HttpResponse<String> resposta = enviarComCookies(requisicao);
                for (int salto = 0; ; salto++) {
                    Etapa classificada = classificar(resposta);
                    if (classificada != null) {
                        return classificada;
                    }
                    if (salto >= LIMITE_DE_REDIRECIONAMENTOS_INTERNOS) {
                        throw new IllegalStateException("Redirecionamentos internos do Keycloak acima do limite");
                    }
                    String destino = resposta.headers().firstValue("Location").orElseThrow();
                    resposta = enviarComCookies(HttpRequest.newBuilder(URI.create(paraLoopback(destino)))
                            .timeout(TIMEOUT).GET());
                }
            } catch (IOException erro) {
                throw new IllegalStateException("Falha de comunicação com o Keycloak durante o fluxo de teste", erro);
            } catch (InterruptedException erro) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Fluxo de teste interrompido", erro);
            }
        }

        private HttpResponse<String> enviarComCookies(HttpRequest.Builder requisicao)
                throws IOException, InterruptedException {
            String enviados = cookies.cabecalho();
            if (!enviados.isEmpty()) {
                requisicao.header("Cookie", enviados);
            }
            HttpResponse<String> resposta = http.send(requisicao.build(), HttpResponse.BodyHandlers.ofString());
            cookies.guardar(resposta);
            return resposta;
        }

        private Etapa classificar(HttpResponse<String> resposta) {
            if (resposta.statusCode() == 302) {
                String destino = resposta.headers().firstValue("Location")
                        .orElseThrow(() -> new IllegalStateException("Redirecionamento sem Location"));
                if (!destino.startsWith(redirectUri + "?")) {
                    return null;
                }
                Map<String, String> consulta = decodificar(URI.create(destino).getRawQuery());
                if (consulta.containsKey("error")) {
                    return new Etapa(Tipo.ERRO_NO_REDIRECIONAMENTO, consulta.get("error"));
                }
                if (!estado.equals(consulta.get("state"))) {
                    throw new IllegalStateException("O parâmetro state devolvido não confere com o enviado");
                }
                if (consulta.get("code") == null) {
                    throw new IllegalStateException("O Keycloak redirecionou sem authorization code nem erro");
                }
                return new Etapa(Tipo.CODIGO, consulta.get("code"));
            }
            if (resposta.statusCode() != 200) {
                return new Etapa(Tipo.OUTRA, "HTTP " + resposta.statusCode());
            }
            String corpo = resposta.body();
            if (acaoDe(FORMULARIO_DE_LOGIN, corpo) != null) {
                return new Etapa(Tipo.LOGIN, acaoDe(FORMULARIO_DE_LOGIN, corpo));
            }
            if (acaoDe(FORMULARIO_DE_OTP, corpo) != null) {
                return new Etapa(Tipo.OTP, acaoDe(FORMULARIO_DE_OTP, corpo));
            }
            if (acaoDe(FORMULARIO_DE_CONFIGURACAO_DE_OTP, corpo) != null) {
                segredoDeOtpEmConfiguracao = segredoDoFormularioDeOtp(corpo);
                return new Etapa(Tipo.CONFIGURAR_OTP, acaoDe(FORMULARIO_DE_CONFIGURACAO_DE_OTP, corpo));
            }
            if (acaoDe(FORMULARIO_DE_ATUALIZACAO_DE_SENHA, corpo) != null) {
                return new Etapa(Tipo.ATUALIZAR_SENHA, acaoDe(FORMULARIO_DE_ATUALIZACAO_DE_SENHA, corpo));
            }
            return new Etapa(Tipo.OUTRA, "página desconhecida do Keycloak");
        }
    }

    private String paraLoopback(String url) {
        URI uri = URI.create(url);
        String consulta = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
        return identidade.urlPublica(uri.getRawPath() + consulta);
    }

    private String trocarCodigoPorToken(HttpClient http, String codigo, String verificador)
            throws IOException, InterruptedException {
        Map<String, String> campos = new LinkedHashMap<>();
        campos.put("grant_type", "authorization_code");
        campos.put("code", codigo);
        campos.put("redirect_uri", redirectUri);
        campos.put("code_verifier", verificador);

        HttpResponse<String> resposta = http.send(HttpRequest.newBuilder(URI.create(identidade.urlPublica(
                        "/realms/" + IdentidadeDescartavel.REALM + "/protocol/openid-connect/token")))
                .timeout(TIMEOUT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Authorization", autenticacaoBasica())
                .POST(HttpRequest.BodyPublishers.ofString(formulario(campos))).build(),
                HttpResponse.BodyHandlers.ofString());

        exigirStatus(resposta, 200, "troca do authorization code");
        if (!"Bearer".equals(JsonPath.read(resposta.body(), "$.token_type"))) {
            throw new IllegalStateException("token_type inesperado na resposta do endpoint de token");
        }
        return JsonPath.read(resposta.body(), "$.access_token");
    }

    private String autenticacaoBasica() {
        return "Basic " + Base64.getEncoder().encodeToString(
                (clientId + ":" + segredoDoClient).getBytes(StandardCharsets.UTF_8));
    }

    private static Pattern formulario(String id) {
        return Pattern.compile("<form[^>]*id=\"" + id + "\"[^>]*>");
    }

    private static String acaoDe(Pattern formulario, String corpo) {
        Matcher encontrado = formulario.matcher(corpo);
        if (!encontrado.find()) {
            return null;
        }
        Matcher acao = ACAO_DO_FORMULARIO.matcher(encontrado.group());
        if (!acao.find()) {
            throw new IllegalStateException("Ação do formulário do Keycloak não encontrada");
        }
        return acao.group(1).replace("&amp;", "&");
    }

    private static String segredoDoFormularioDeOtp(String corpo) {
        Matcher campo = CAMPO_SEGREDO_DE_OTP.matcher(corpo);
        if (!campo.find()) {
            throw new IllegalStateException("Campo totpSecret não encontrado no formulário de configuração de OTP");
        }
        Matcher valor = VALOR_DO_CAMPO.matcher(campo.group());
        if (!valor.find()) {
            throw new IllegalStateException("Campo totpSecret sem valor no formulário de configuração de OTP");
        }
        return valor.group(1);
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
