package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

final class GeminiSimuladoLocal implements AutoCloseable {

    static final String MODELO_FICTICIO = "modelo-ficticio-1";
    static final String CAMINHO_ESPERADO = "/v1/models/" + MODELO_FICTICIO + ":generateContent";

    private static final String LOOPBACK = "127.0.0.1";
    private static final JsonMapper MAPEADOR = JsonMapper.builder().build();

    record RequisicaoRecebida(String metodo, String caminho, Map<String, List<String>> cabecalhos, String corpo) {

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
    private volatile Comportamento comportamento = responderCandidato("{}");

    private GeminiSimuladoLocal() {
        try {
            servidor = HttpServer.create(new InetSocketAddress(InetAddress.getByName(LOOPBACK), 0), 0);
        } catch (IOException erro) {
            throw new IllegalStateException("Falha ao iniciar o simulador local do Gemini", erro);
        }
        executor = Executors.newCachedThreadPool(tarefa -> {
            Thread thread = new Thread(tarefa, "gemini-simulado");
            thread.setDaemon(true);
            return thread;
        });
        servidor.setExecutor(executor);
        servidor.createContext("/", this::atender);
        servidor.start();
    }

    static GeminiSimuladoLocal iniciar() {
        return new GeminiSimuladoLocal();
    }

    URI endpoint() {
        return URI.create("http://" + LOOPBACK + ":" + servidor.getAddress().getPort());
    }

    List<RequisicaoRecebida> requisicoes() {
        return List.copyOf(requisicoes);
    }

    void reiniciar() {
        requisicoes.clear();
        comportamento = responderCandidato("{}");
    }

    void comportar(Comportamento novo) {
        comportamento = novo;
    }

    static Comportamento responderCandidato(String jsonDoCandidato) {
        return responderJson(200, envelope("STOP", jsonDoCandidato));
    }

    static Comportamento responderJson(int status, String corpo) {
        return responderBytes(status, "application/json; charset=UTF-8", corpo.getBytes(StandardCharsets.UTF_8));
    }

    static Comportamento responderBytes(int status, String tipoDeConteudo, byte[] corpo) {
        return troca -> {
            troca.getResponseHeaders().set("Content-Type", tipoDeConteudo);
            troca.sendResponseHeaders(status, corpo.length == 0 ? -1 : corpo.length);
            if (corpo.length > 0) {
                try (OutputStream saida = troca.getResponseBody()) {
                    saida.write(corpo);
                }
            }
            troca.close();
        };
    }

    static Comportamento encerrarConexaoSemResponder() {
        return troca -> {
            throw new IOException("encerramento sintético sem resposta");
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
