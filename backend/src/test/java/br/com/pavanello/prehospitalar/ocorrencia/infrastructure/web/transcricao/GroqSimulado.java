package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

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
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

final class GroqSimulado implements AutoCloseable {

    private static final String LOOPBACK = "127.0.0.1";
    private static final String CAMINHO = "/openai/v1/audio/transcriptions";

    record Recebida(Map<String, List<String>> cabecalhos, byte[] corpo) {

        String cabecalho(String nome) {
            List<String> valores = cabecalhos.get(nome);
            return valores == null || valores.isEmpty() ? null : valores.get(0);
        }

        boolean contem(byte[] trecho) {
            outer:
            for (int i = 0; i + trecho.length <= corpo.length; i++) {
                for (int j = 0; j < trecho.length; j++) {
                    if (corpo[i + j] != trecho[j]) {
                        continue outer;
                    }
                }
                return true;
            }
            return false;
        }
    }

    @FunctionalInterface
    interface Comportamento {

        void tratar(HttpExchange troca) throws Exception;
    }

    private final HttpServer servidor;
    private final ExecutorService executor;
    private final List<Recebida> recebidas = new CopyOnWriteArrayList<>();
    private volatile Comportamento comportamento = respondendo(200, "{\"text\":\"Texto sintético.\"}");

    private GroqSimulado() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress(InetAddress.getByName(LOOPBACK), 0), 0);
        executor = Executors.newCachedThreadPool(tarefa -> {
            Thread thread = new Thread(tarefa, "groq-simulado");
            thread.setDaemon(true);
            return thread;
        });
        servidor.setExecutor(executor);
        servidor.createContext(CAMINHO, this::atender);
        servidor.start();
    }

    static GroqSimulado iniciar() {
        try {
            return new GroqSimulado();
        } catch (IOException falha) {
            throw new IllegalStateException("Falha ao iniciar o simulador local", falha);
        }
    }

    static Comportamento respondendo(int status, String json) {
        return troca -> {
            byte[] corpo = json.getBytes(StandardCharsets.UTF_8);
            troca.getResponseHeaders().add("Content-Type", "application/json");
            troca.sendResponseHeaders(status, corpo.length);
            try (OutputStream saida = troca.getResponseBody()) {
                saida.write(corpo);
            }
        };
    }

    URI endpoint() {
        return URI.create("http://" + LOOPBACK + ":" + servidor.getAddress().getPort() + CAMINHO);
    }

    List<Recebida> recebidas() {
        return recebidas;
    }

    void comportamento(Comportamento novo) {
        comportamento = novo;
    }

    void reiniciar() {
        recebidas.clear();
        comportamento = respondendo(200, "{\"text\":\"Texto sintético.\"}");
    }

    private void atender(HttpExchange troca) throws IOException {
        recebidas.add(new Recebida(Map.copyOf(troca.getRequestHeaders()), troca.getRequestBody().readAllBytes()));
        try {
            comportamento.tratar(troca);
        } catch (IOException falha) {
            throw falha;
        } catch (Exception falha) {
            throw new IOException(falha);
        } finally {
            troca.close();
        }
    }

    @Override
    public void close() {
        servidor.stop(0);
        executor.shutdownNow();
        try {
            executor.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException interrupcao) {
            Thread.currentThread().interrupt();
        }
    }
}
