package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.estruturacao.gemini;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPOutputStream;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

final class GeminiServidorDeTeste implements AutoCloseable {

    static final String MODELO_FICTICIO = "modelo-ficticio-1";
    static final String CAMINHO_ESPERADO = "/v1/models/" + MODELO_FICTICIO + ":generateContent";

    private static final String LOOPBACK = "127.0.0.1";
    private static final JsonMapper MAPEADOR = JsonMapper.builder().build();

    record RequisicaoRecebida(String metodo, String caminhoComQuery, Map<String, List<String>> cabecalhos, String corpo) {

        String cabecalho(String nome) {
            return cabecalhos.entrySet().stream()
                    .filter(entrada -> entrada.getKey().equalsIgnoreCase(nome))
                    .map(entrada -> entrada.getValue().get(0))
                    .findFirst()
                    .orElse(null);
        }
    }

    @FunctionalInterface
    interface Comportamento {

        void tratar(HttpExchange troca) throws IOException, InterruptedException;
    }

    private final HttpServer servidor;
    private final ExecutorService executor;
    private final List<RequisicaoRecebida> requisicoes = new CopyOnWriteArrayList<>();

    private volatile Comportamento comportamento = responderJson(200, envelope("STOP", "{}"));

    GeminiServidorDeTeste() {
        try {
            servidor = HttpServer.create(new InetSocketAddress(InetAddress.getByName(LOOPBACK), 0), 0);
        } catch (IOException erro) {
            throw new IllegalStateException("Falha ao iniciar o servidor de teste", erro);
        }
        executor = Executors.newCachedThreadPool(tarefa -> {
            Thread thread = new Thread(tarefa, "gemini-teste");
            thread.setDaemon(true);
            return thread;
        });
        servidor.setExecutor(executor);
        servidor.createContext("/", this::atender);
        servidor.start();
    }

    URI endpoint() {
        return URI.create("http://" + LOOPBACK + ":" + servidor.getAddress().getPort());
    }

    List<RequisicaoRecebida> requisicoes() {
        return List.copyOf(requisicoes);
    }

    int quantidadeDeRequisicoes() {
        return requisicoes.size();
    }

    void comportar(Comportamento novo) {
        comportamento = novo;
    }

    void responderCandidato(String jsonDoCandidato) {
        comportamento = responderJson(200, envelope("STOP", jsonDoCandidato));
    }

    static Comportamento responderJson(int status, String corpo) {
        return troca -> {
            byte[] bytes = corpo.getBytes(StandardCharsets.UTF_8);
            troca.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
            troca.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream saida = troca.getResponseBody()) {
                    saida.write(bytes);
                }
            }
            troca.close();
        };
    }

    static Comportamento responderBytes(int status, String tipoDeConteudo, byte[] corpo) {
        return troca -> {
            if (tipoDeConteudo != null) {
                troca.getResponseHeaders().set("Content-Type", tipoDeConteudo);
            }
            troca.sendResponseHeaders(status, corpo.length == 0 ? -1 : corpo.length);
            if (corpo.length > 0) {
                try (OutputStream saida = troca.getResponseBody()) {
                    saida.write(corpo);
                }
            }
            troca.close();
        };
    }

    static Comportamento responderBytesEmBlocos(String tipoDeConteudo, byte[] corpo, int tamanhoDoBloco) {
        return troca -> {
            troca.getResponseHeaders().set("Content-Type", tipoDeConteudo);
            troca.sendResponseHeaders(200, 0);
            try (OutputStream saida = troca.getResponseBody()) {
                for (int inicio = 0; inicio < corpo.length; inicio += tamanhoDoBloco) {
                    saida.write(corpo, inicio, Math.min(tamanhoDoBloco, corpo.length - inicio));
                    saida.flush();
                }
            }
            troca.close();
        };
    }

    static Comportamento responderBytesComprimidos(String tipoDeConteudo, byte[] corpoDescomprimido) {
        return troca -> {
            ByteArrayOutputStream comprimido = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(comprimido)) {
                gzip.write(corpoDescomprimido);
            }
            byte[] bytes = comprimido.toByteArray();
            troca.getResponseHeaders().set("Content-Type", tipoDeConteudo);
            troca.getResponseHeaders().set("Content-Encoding", "gzip");
            troca.sendResponseHeaders(200, bytes.length);
            try (OutputStream saida = troca.getResponseBody()) {
                saida.write(bytes);
            }
            troca.close();
        };
    }

    static byte[] comBytesBrutos(String texto, String marcador, byte[] bytesBrutos) {
        byte[] codificado = texto.getBytes(StandardCharsets.UTF_8);
        byte[] alvo = marcador.getBytes(StandardCharsets.UTF_8);
        int posicao = indiceDe(codificado, alvo);
        if (posicao < 0 || indiceDe(codificado, alvo, posicao + 1) >= 0) {
            throw new IllegalArgumentException("O marcador deve ocorrer exatamente uma vez");
        }
        byte[] resultado = new byte[codificado.length - alvo.length + bytesBrutos.length];
        System.arraycopy(codificado, 0, resultado, 0, posicao);
        System.arraycopy(bytesBrutos, 0, resultado, posicao, bytesBrutos.length);
        System.arraycopy(codificado, posicao + alvo.length, resultado, posicao + bytesBrutos.length,
                codificado.length - posicao - alvo.length);
        return resultado;
    }

    private static int indiceDe(byte[] origem, byte[] alvo) {
        return indiceDe(origem, alvo, 0);
    }

    private static int indiceDe(byte[] origem, byte[] alvo, int deslocamento) {
        for (int i = deslocamento; i <= origem.length - alvo.length; i++) {
            if (java.util.Arrays.equals(origem, i, i + alvo.length, alvo, 0, alvo.length)) {
                return i;
            }
        }
        return -1;
    }

    static Comportamento responderJsonComCabecalho(int status, String corpo, String nome, String valor) {
        Comportamento base = responderJson(status, corpo);
        return troca -> {
            troca.getResponseHeaders().set(nome, valor);
            base.tratar(troca);
        };
    }

    static String envelope(String motivoDeFinalizacao, String textoDoCandidato) {
        ObjectNode raiz = MAPEADOR.createObjectNode();
        ArrayNode candidatos = raiz.putArray("candidates");
        ObjectNode candidato = candidatos.addObject();
        ObjectNode conteudo = candidato.putObject("content");
        conteudo.put("role", "model");
        conteudo.putArray("parts").addObject().put("text", textoDoCandidato);
        candidato.put("finishReason", motivoDeFinalizacao);
        candidato.put("index", 0);
        ObjectNode uso = raiz.putObject("usageMetadata");
        uso.put("promptTokenCount", 10);
        uso.put("candidatesTokenCount", 5);
        uso.put("totalTokenCount", 15);
        raiz.put("modelVersion", MODELO_FICTICIO);
        return MAPEADOR.writeValueAsString(raiz);
    }

    private void atender(HttpExchange troca) throws IOException {
        byte[] corpo = troca.getRequestBody().readAllBytes();
        requisicoes.add(new RequisicaoRecebida(
                troca.getRequestMethod(),
                troca.getRequestURI().toString(),
                Map.copyOf(troca.getRequestHeaders()),
                new String(corpo, StandardCharsets.UTF_8)));
        try {
            comportamento.tratar(troca);
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
        } catch (IOException erro) {
            troca.close();
        }
    }

    @Override
    public void close() {
        servidor.stop(0);
        executor.shutdownNow();
    }
}
