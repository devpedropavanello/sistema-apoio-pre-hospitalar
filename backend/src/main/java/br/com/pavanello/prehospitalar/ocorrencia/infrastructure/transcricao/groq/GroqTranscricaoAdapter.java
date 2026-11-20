package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ProtocolException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.TranscricaoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.TranscreverAudioCommand;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.out.ServicoTranscricao;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq.FalhaTranscricaoGroq.Categoria;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

public final class GroqTranscricaoAdapter implements ServicoTranscricao, AutoCloseable {

    private static final int LIMITE_DA_RESPOSTA_EM_BYTES = 64 * 1024;
    private static final Duration LIMITE_DO_RETRY_AFTER = Duration.ofHours(1);
    private static final Pattern SEGUNDOS = Pattern.compile("[0-9]+");
    private static final String TIPO_JSON = "application/json";
    private static final String CRLF = "\r\n";
    private static final String IDIOMA = "pt";
    private static final String FORMATO_DA_RESPOSTA = "json";
    private static final String TEMPERATURA = "0";

    private static final Map<String, String> NOMES_TECNICOS_DO_ARQUIVO = Map.of(
            "audio/webm", "audio.webm",
            "audio/mp4", "audio.mp4",
            "audio/ogg", "audio.ogg");

    private static final JsonMapper MAPEADOR = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    private final Set<HttpClient> clientesEmUso = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean encerrado = new AtomicBoolean();
    private final Duration prazoDeConexao;
    private final URI endpoint;
    private final String autorizacao;
    private final String modelo;
    private final Duration prazo;

    public GroqTranscricaoAdapter(GroqTranscricaoProperties propriedades) {
        this.endpoint = propriedades.endpoint();
        this.autorizacao = "Bearer " + propriedades.apiKey();
        this.modelo = propriedades.model();
        this.prazo = propriedades.timeout();
        this.prazoDeConexao = propriedades.connectTimeout();
    }

    @Override
    public String transcrever(byte[] conteudo, String formatoMidia) {
        String nomeDoArquivo = validar(conteudo, formatoMidia);
        try {
            return interpretar(enviar(montarRequisicao(conteudo, formatoMidia, nomeDoArquivo)));
        } catch (FalhaTranscricaoGroq falha) {
            throw new TranscricaoIndisponivelException(falha);
        }
    }

    @Override
    public void close() {
        if (encerrado.compareAndSet(false, true)) {
            clientesEmUso.forEach(HttpClient::shutdownNow);
        }
    }

    private static String validar(byte[] conteudo, String formatoMidia) {
        if (conteudo == null
                || conteudo.length == 0
                || conteudo.length > TranscreverAudioCommand.TAMANHO_MAXIMO_BYTES) {
            throw new IllegalArgumentException("Conteúdo de áudio fora dos limites aceitos");
        }
        String nomeDoArquivo = formatoMidia == null ? null : NOMES_TECNICOS_DO_ARQUIVO.get(formatoMidia);
        if (nomeDoArquivo == null) {
            throw new IllegalArgumentException("Formato de mídia não suportado pelo adaptador");
        }
        return nomeDoArquivo;
    }

    private HttpRequest montarRequisicao(byte[] conteudo, String formatoMidia, String nomeDoArquivo) {
        String delimitador = "groq" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream corpo = new ByteArrayOutputStream(conteudo.length + 1024);
        escreverArquivo(corpo, delimitador, nomeDoArquivo, formatoMidia, conteudo);
        escreverCampo(corpo, delimitador, "model", modelo);
        escreverCampo(corpo, delimitador, "language", IDIOMA);
        escreverCampo(corpo, delimitador, "response_format", FORMATO_DA_RESPOSTA);
        escreverCampo(corpo, delimitador, "temperature", TEMPERATURA);
        escrever(corpo, "--" + delimitador + "--" + CRLF);

        return HttpRequest.newBuilder(endpoint)
                .timeout(prazo)
                .header("Authorization", autorizacao)
                .header("Content-Type", "multipart/form-data; boundary=" + delimitador)
                .header("Accept", TIPO_JSON)
                .POST(HttpRequest.BodyPublishers.ofByteArray(corpo.toByteArray()))
                .build();
    }

    private static void escreverArquivo(
            ByteArrayOutputStream corpo, String delimitador, String nomeDoArquivo, String formatoMidia, byte[] conteudo) {
        escrever(corpo, "--" + delimitador + CRLF
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + nomeDoArquivo + "\"" + CRLF
                + "Content-Type: " + formatoMidia + CRLF + CRLF);
        corpo.writeBytes(conteudo);
        escrever(corpo, CRLF);
    }

    private static void escreverCampo(ByteArrayOutputStream corpo, String delimitador, String nome, String valor) {
        escrever(corpo, "--" + delimitador + CRLF
                + "Content-Disposition: form-data; name=\"" + nome + "\"" + CRLF + CRLF
                + valor + CRLF);
    }

    private static void escrever(ByteArrayOutputStream corpo, String texto) {
        corpo.writeBytes(texto.getBytes(StandardCharsets.UTF_8));
    }

    private HttpResponse<byte[]> enviar(HttpRequest requisicao) {
        HttpClient cliente = abrirCliente();
        try {
            CompletableFuture<HttpResponse<byte[]>> futuro =
                    cliente.sendAsync(requisicao, GroqTranscricaoAdapter::assinanteDoCorpo);
            try {
                return futuro.get(prazo.toNanos(), TimeUnit.NANOSECONDS);
            } catch (TimeoutException erro) {
                futuro.cancel(true);
                throw new FalhaTranscricaoGroq(Categoria.TEMPO_ESGOTADO);
            } catch (InterruptedException erro) {
                futuro.cancel(true);
                Thread.currentThread().interrupt();
                throw new FalhaTranscricaoGroq(Categoria.INTERROMPIDA);
            } catch (ExecutionException erro) {
                throw traduzir(erro.getCause());
            }
        } finally {
            clientesEmUso.remove(cliente);
            cliente.shutdownNow();
        }
    }

    private HttpClient abrirCliente() {
        HttpClient cliente = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(prazoDeConexao)
                .build();
        clientesEmUso.add(cliente);
        if (encerrado.get()) {
            clientesEmUso.remove(cliente);
            cliente.shutdownNow();
            throw new IllegalStateException("Adaptador de transcrição encerrado");
        }
        return cliente;
    }

    private static BodySubscriber<byte[]> assinanteDoCorpo(HttpResponse.ResponseInfo resposta) {
        return avaliarCabecalhos(resposta.statusCode(), resposta.headers()).isEmpty()
                ? CorpoLimitado.retendoAte(LIMITE_DA_RESPOSTA_EM_BYTES)
                : CorpoLimitado.descartandoAte(LIMITE_DA_RESPOSTA_EM_BYTES);
    }

    private static FalhaTranscricaoGroq traduzir(Throwable causa) {
        for (Throwable atual = causa; atual != null; atual = atual.getCause()) {
            if (atual instanceof CorpoLimitado.LimiteExcedidoException) {
                return new FalhaTranscricaoGroq(Categoria.RESPOSTA_EXCESSIVA);
            }
            if (atual instanceof HttpTimeoutException) {
                return new FalhaTranscricaoGroq(Categoria.TEMPO_ESGOTADO);
            }
        }
        if (causa instanceof ProtocolException || ehContentLengthInvalidoLidoPeloJdk(causa)) {
            return new FalhaTranscricaoGroq(Categoria.RESPOSTA_INVALIDA);
        }
        if (causa instanceof IOException) {
            return new FalhaTranscricaoGroq(Categoria.CONEXAO);
        }
        if (causa instanceof RuntimeException erro) {
            throw erro;
        }
        if (causa instanceof Error erro) {
            throw erro;
        }
        throw new IllegalStateException("Falha inesperada no cliente HTTP", causa);
    }

    private static boolean ehContentLengthInvalidoLidoPeloJdk(Throwable causa) {
        if (!(causa instanceof NumberFormatException)) {
            return false;
        }
        StackTraceElement[] pilha = causa.getStackTrace();
        for (int i = 0; i + 1 < pilha.length; i++) {
            if (pilha[i].getClassName().equals(HttpHeaders.class.getName())
                    && pilha[i].getMethodName().equals("firstValueAsLong")) {
                return pilha[i + 1].getClassName().startsWith("jdk.internal.net.http.");
            }
        }
        return false;
    }

    private String interpretar(HttpResponse<byte[]> resposta) {
        Optional<FalhaTranscricaoGroq> falha = avaliarCabecalhos(resposta.statusCode(), resposta.headers());
        if (falha.isPresent()) {
            throw falha.get();
        }
        JsonNode raiz = lerJson(resposta.body());
        JsonNode texto = raiz.isObject() ? raiz.get("text") : null;
        if (texto == null || !texto.isString()) {
            throw new FalhaTranscricaoGroq(Categoria.RESPOSTA_INVALIDA);
        }
        return texto.stringValue();
    }

    private static JsonNode lerJson(byte[] corpo) {
        try {
            return MAPEADOR.readTree(corpo);
        } catch (JacksonException erro) {
            throw new FalhaTranscricaoGroq(Categoria.RESPOSTA_INVALIDA);
        }
    }

    private static Optional<FalhaTranscricaoGroq> avaliarCabecalhos(int status, HttpHeaders cabecalhos) {
        if (status != 200) {
            return Optional.of(new FalhaTranscricaoGroq(
                    categoriaDoStatus(status), status, lerRetryAfter(cabecalhos).orElse(null)));
        }
        if (!contentTypeEhJson(cabecalhos)) {
            return Optional.of(new FalhaTranscricaoGroq(Categoria.RESPOSTA_INVALIDA));
        }
        return tamanhoDeclarado(cabecalhos)
                .filter(tamanho -> tamanho < 0 || tamanho > LIMITE_DA_RESPOSTA_EM_BYTES)
                .map(tamanho -> new FalhaTranscricaoGroq(
                        tamanho < 0 ? Categoria.RESPOSTA_INVALIDA : Categoria.RESPOSTA_EXCESSIVA));
    }

    private static Categoria categoriaDoStatus(int status) {
        if (status >= 300 && status < 400) {
            return Categoria.REDIRECIONAMENTO_NAO_AUTORIZADO;
        }
        if (status == 401 || status == 403) {
            return Categoria.CREDENCIAL_REJEITADA;
        }
        if (status == 429) {
            return Categoria.LIMITE_EXCEDIDO;
        }
        if (status >= 400 && status < 500) {
            return Categoria.REQUISICAO_REJEITADA;
        }
        if (status >= 500 && status < 600) {
            return Categoria.FORNECEDOR_INDISPONIVEL;
        }
        return Categoria.RESPOSTA_INVALIDA;
    }

    private static boolean contentTypeEhJson(HttpHeaders cabecalhos) {
        return cabecalhos.firstValue("Content-Type")
                .map(valor -> valor.split(";", 2)[0].trim().toLowerCase(Locale.ROOT))
                .filter(TIPO_JSON::equals)
                .isPresent();
    }

    private static Optional<Long> tamanhoDeclarado(HttpHeaders cabecalhos) {
        try {
            return cabecalhos.firstValueAsLong("Content-Length").stream().boxed().findFirst();
        } catch (NumberFormatException erro) {
            return Optional.of(-1L);
        }
    }

    private static Optional<Duration> lerRetryAfter(HttpHeaders cabecalhos) {
        return cabecalhos.firstValue("Retry-After")
                .map(String::trim)
                .filter(valor -> SEGUNDOS.matcher(valor).matches())
                .map(GroqTranscricaoAdapter::limitarSegundos);
    }

    private static Duration limitarSegundos(String segundos) {
        try {
            Duration informado = Duration.ofSeconds(Long.parseLong(segundos));
            return informado.compareTo(LIMITE_DO_RETRY_AFTER) > 0 ? LIMITE_DO_RETRY_AFTER : informado;
        } catch (NumberFormatException erro) {
            return LIMITE_DO_RETRY_AFTER;
        }
    }
}
