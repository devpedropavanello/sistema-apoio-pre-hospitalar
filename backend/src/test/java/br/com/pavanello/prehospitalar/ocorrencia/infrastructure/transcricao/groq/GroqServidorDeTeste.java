package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

final class GroqServidorDeTeste implements AutoCloseable {

    static final String CAMINHO = "/openai/v1/audio/transcriptions";

    private static final String LOOPBACK = "127.0.0.1";
    private static final int ESPERA_DE_ENCERRAMENTO_EM_SEGUNDOS = 5;

    record RequisicaoRecebida(String metodo, String caminho, Map<String, List<String>> cabecalhos, byte[] corpo) {

        String cabecalho(String nome) {
            List<String> valores = cabecalhos.get(nome);
            return valores == null || valores.isEmpty() ? null : valores.get(0);
        }
    }

    record Resposta(int status, Map<String, String> cabecalhos, byte[] corpo) {

        static Resposta json(int status, String corpo) {
            return new Resposta(status, Map.of("Content-Type", "application/json"),
                    corpo.getBytes(StandardCharsets.UTF_8));
        }

        static Resposta vazia(int status) {
            return new Resposta(status, Map.of(), new byte[0]);
        }

        Resposta com(String nome, String valor) {
            Map<String, String> novos = new LinkedHashMap<>(cabecalhos);
            novos.put(nome, valor);
            return new Resposta(status, novos, corpo);
        }
    }

    @FunctionalInterface
    interface Comportamento {

        void tratar(HttpExchange troca) throws IOException;
    }

    private final HttpServer servidor;
    private final ExecutorService executor;
    private final int porta;
    private final List<RequisicaoRecebida> requisicoes = new CopyOnWriteArrayList<>();

    private volatile Comportamento comportamento = escrever(Resposta.vazia(204));

    private GroqServidorDeTeste() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress(InetAddress.getByName(LOOPBACK), 0), 0);
        executor = Executors.newCachedThreadPool(tarefa -> {
            Thread thread = new Thread(tarefa, "groq-teste");
            thread.setDaemon(true);
            return thread;
        });
        servidor.setExecutor(executor);
        servidor.createContext("/", this::atender);
        servidor.start();
        porta = servidor.getAddress().getPort();
    }

    static GroqServidorDeTeste iniciar() {
        try {
            return new GroqServidorDeTeste();
        } catch (IOException erro) {
            throw new IllegalStateException("Falha ao iniciar o servidor Groq de teste", erro);
        }
    }

    URI endpoint() {
        return URI.create("http://" + LOOPBACK + ":" + porta + CAMINHO);
    }

    URI endpointEm(String caminho) {
        return URI.create("http://" + LOOPBACK + ":" + porta + caminho);
    }

    void responder(Resposta resposta) {
        comportamento = escrever(resposta);
    }

    void responder(Comportamento novoComportamento) {
        comportamento = novoComportamento;
    }

    List<RequisicaoRecebida> requisicoes() {
        return List.copyOf(requisicoes);
    }

    static Comportamento escrever(Resposta resposta) {
        return troca -> {
            resposta.cabecalhos().forEach((nome, valor) -> troca.getResponseHeaders().add(nome, valor));
            byte[] corpo = resposta.corpo();
            troca.sendResponseHeaders(resposta.status(), corpo.length == 0 ? -1 : corpo.length);
            if (corpo.length > 0) {
                try (OutputStream saida = troca.getResponseBody()) {
                    saida.write(corpo);
                }
            }
        };
    }

    static Comportamento corpoEmPartesSemTamanhoDeclarado(String contentType, long totalDeBytes, AtomicLong enviados) {
        return troca -> {
            troca.getResponseHeaders().add("Content-Type", contentType);
            troca.sendResponseHeaders(200, 0);
            byte[] parte = new byte[8192];
            Arrays.fill(parte, (byte) ' ');
            try (OutputStream saida = troca.getResponseBody()) {
                long restante = totalDeBytes;
                while (restante > 0) {
                    int tamanho = (int) Math.min(parte.length, restante);
                    saida.write(parte, 0, tamanho);
                    saida.flush();
                    enviados.addAndGet(tamanho);
                    restante -= tamanho;
                }
            }
        };
    }

    private void atender(HttpExchange troca) throws IOException {
        Map<String, List<String>> cabecalhos = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        troca.getRequestHeaders().forEach((nome, valores) -> cabecalhos.put(nome, List.copyOf(valores)));
        byte[] corpo = troca.getRequestBody().readAllBytes();
        requisicoes.add(new RequisicaoRecebida(
                troca.getRequestMethod(), troca.getRequestURI().getPath(), cabecalhos, corpo));
        try {
            comportamento.tratar(troca);
        } catch (IOException erro) {
            troca.close();
        }
    }

    @Override
    public void close() {
        servidor.stop(0);
        executor.shutdownNow();
        try {
            if (!executor.awaitTermination(ESPERA_DE_ENCERRAMENTO_EM_SEGUNDOS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Threads do servidor Groq de teste não encerraram");
            }
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Encerramento do servidor Groq de teste interrompido", erro);
        }
    }
}
