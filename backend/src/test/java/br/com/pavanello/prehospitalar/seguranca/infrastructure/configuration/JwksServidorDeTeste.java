package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.springframework.test.context.DynamicPropertyRegistry;

final class JwksServidorDeTeste implements AutoCloseable {

    static final String PREFIXO_DAS_THREADS = "jwks-teste-";

    private static final String LOOPBACK = "127.0.0.1";
    private static final String CAMINHO = "/jwks";
    private static final String NOME_DA_THREAD_DO_DESPACHANTE = "HTTP-Dispatcher";
    private static final int TAMANHO_DO_POOL = 4;
    private static final int TETO_DO_BLOQUEIO_EM_SEGUNDOS = 10;
    private static final int ESPERA_DE_ENCERRAMENTO_EM_SEGUNDOS = 5;

    private final InetAddress loopback;
    private final int porta;
    private final AtomicInteger requisicoes = new AtomicInteger();
    private final List<Thread> threadsProprias = new CopyOnWriteArrayList<>();

    private volatile Resposta resposta = new Resposta(200, "{\"keys\":[]}");
    private volatile CountDownLatch bloqueio = new CountDownLatch(0);

    private HttpServer servidor;
    private ExecutorService executor;

    private JwksServidorDeTeste() throws IOException {
        this.loopback = InetAddress.getByName(LOOPBACK);
        ligar(0);
        this.porta = servidor.getAddress().getPort();
    }

    static JwksServidorDeTeste iniciar() {
        try {
            return new JwksServidorDeTeste();
        } catch (IOException erro) {
            throw new IllegalStateException("Falha ao iniciar o servidor JWKS de teste", erro);
        }
    }

    String jwkSetUri() {
        return "http://" + LOOPBACK + ":" + porta + CAMINHO;
    }

    int porta() {
        return porta;
    }

    InetSocketAddress endereco() {
        return new InetSocketAddress(loopback, porta);
    }

    void registrarUriEm(DynamicPropertyRegistry registro) {
        registro.add("app.security.jwt.jwk-set-uri", this::jwkSetUri);
    }

    void publicar(JWK... chaves) {
        resposta = new Resposta(200, new JWKSet(List.of(chaves)).toPublicJWKSet().toString());
    }

    void responderComStatus(int status) {
        resposta = new Resposta(status, "");
    }

    void responderComCorpo(String corpo) {
        resposta = new Resposta(200, corpo);
    }

    void bloquearRespostas() {
        bloqueio = new CountDownLatch(1);
    }

    void liberarRespostas() {
        bloqueio.countDown();
    }

    int totalDeRequisicoes() {
        return requisicoes.get();
    }

    void restaurar() {
        liberarRespostas();
        religarSeNecessario();
        requisicoes.set(0);
        resposta = new Resposta(200, "{\"keys\":[]}");
    }

    synchronized void derrubar() {
        if (servidor == null) {
            return;
        }
        liberarRespostas();
        servidor.stop(0);
        executor.shutdownNow();
        try {
            if (!executor.awaitTermination(ESPERA_DE_ENCERRAMENTO_EM_SEGUNDOS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Threads do servidor JWKS de teste não encerraram");
            }
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Encerramento do servidor JWKS de teste interrompido", erro);
        }
        servidor = null;
        executor = null;
    }

    synchronized void religarSeNecessario() {
        if (servidor != null) {
            return;
        }
        try {
            ligar(porta);
        } catch (IOException erro) {
            throw new IllegalStateException("Falha ao religar o servidor JWKS de teste", erro);
        }
    }

    synchronized boolean ativo() {
        return servidor != null;
    }

    List<Thread> threadsDoServidor() {
        return List.copyOf(threadsProprias);
    }

    @Override
    public void close() {
        derrubar();
    }

    private void ligar(int portaDesejada) throws IOException {
        servidor = HttpServer.create(new InetSocketAddress(loopback, portaDesejada), 0);
        AtomicInteger sequencia = new AtomicInteger();
        executor = Executors.newFixedThreadPool(TAMANHO_DO_POOL, tarefa -> {
            Thread thread = new Thread(tarefa, PREFIXO_DAS_THREADS + sequencia.incrementAndGet());
            thread.setDaemon(true);
            threadsProprias.add(thread);
            return thread;
        });
        servidor.setExecutor(executor);
        servidor.createContext(CAMINHO, this::atender);

        Set<Thread> antes = Thread.getAllStackTraces().keySet();
        servidor.start();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (!antes.contains(thread) && thread.getName().equals(NOME_DA_THREAD_DO_DESPACHANTE)) {
                threadsProprias.add(thread);
            }
        }
    }

    private void atender(HttpExchange troca) throws IOException {
        try (troca) {
            requisicoes.incrementAndGet();
            troca.getRequestBody().readAllBytes();
            aguardarLiberacao();
            Resposta atual = resposta;
            byte[] corpo = atual.corpo().getBytes(StandardCharsets.UTF_8);
            troca.getResponseHeaders().set("Content-Type", "application/json");
            troca.sendResponseHeaders(atual.status(), corpo.length == 0 ? -1 : corpo.length);
            if (corpo.length > 0) {
                try (OutputStream saida = troca.getResponseBody()) {
                    saida.write(corpo);
                }
            }
        }
    }

    private void aguardarLiberacao() {
        try {
            bloqueio.await(TETO_DO_BLOQUEIO_EM_SEGUNDOS, TimeUnit.SECONDS);
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
        }
    }

    private record Resposta(int status, String corpo) {
    }
}
