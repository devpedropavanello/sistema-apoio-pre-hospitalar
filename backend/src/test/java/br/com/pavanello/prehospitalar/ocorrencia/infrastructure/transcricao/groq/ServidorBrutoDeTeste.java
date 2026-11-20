package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

final class ServidorBrutoDeTeste implements AutoCloseable {

    private static final String LOOPBACK = "127.0.0.1";
    private static final byte[] FIM_DOS_CABECALHOS = "\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);

    @FunctionalInterface
    interface Tratador {

        void tratar(int ordem, OutputStream saida) throws IOException, InterruptedException;
    }

    private final ServerSocket servidor;
    private final ExecutorService executor;
    private final Tratador tratador;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private final AtomicInteger conexoesAceitas = new AtomicInteger();
    private final AtomicInteger requisicoesRecebidas = new AtomicInteger();
    private final Semaphore encerramentosObservados = new Semaphore(0);

    private ServidorBrutoDeTeste(Tratador tratador) throws IOException {
        this.tratador = tratador;
        this.servidor = new ServerSocket(0, 50, InetAddress.getByName(LOOPBACK));
        this.executor = Executors.newCachedThreadPool(tarefa -> {
            Thread thread = new Thread(tarefa, "groq-bruto-teste");
            thread.setDaemon(true);
            return thread;
        });
        executor.execute(this::aceitar);
    }

    static ServidorBrutoDeTeste iniciar(Tratador tratador) {
        try {
            return new ServidorBrutoDeTeste(tratador);
        } catch (IOException erro) {
            throw new IllegalStateException("Falha ao iniciar o servidor bruto de teste", erro);
        }
    }

    static ServidorBrutoDeTeste respondendoSempre(String respostaBruta) {
        byte[] bytes = respostaBruta.getBytes(StandardCharsets.ISO_8859_1);
        return iniciar((ordem, saida) -> {
            saida.write(bytes);
            saida.flush();
        });
    }

    URI endpoint() {
        return URI.create("http://" + LOOPBACK + ":" + servidor.getLocalPort() + GroqServidorDeTeste.CAMINHO);
    }

    int conexoesAceitas() {
        return conexoesAceitas.get();
    }

    int requisicoesRecebidas() {
        return requisicoesRecebidas.get();
    }

    boolean aguardarEncerramentoPeloCliente(int conexoes, Duration prazo) {
        try {
            return encerramentosObservados.tryAcquire(conexoes, prazo.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Espera interrompida", erro);
        }
    }

    private void aceitar() {
        while (!servidor.isClosed()) {
            try {
                Socket socket = servidor.accept();
                sockets.add(socket);
                conexoesAceitas.incrementAndGet();
                executor.execute(() -> atender(socket));
            } catch (IOException erro) {
                return;
            }
        }
    }

    private void atender(Socket socket) {
        try {
            InputStream entrada = socket.getInputStream();
            OutputStream saida = socket.getOutputStream();
            lerRequisicao(entrada);
            executor.execute(() -> vigiarEncerramentoDoCliente(entrada));
            tratador.tratar(requisicoesRecebidas.incrementAndGet(), saida);
        } catch (IOException | RuntimeException erro) {
            return;
        } catch (InterruptedException erro) {
            Thread.currentThread().interrupt();
        }
    }

    private void vigiarEncerramentoDoCliente(InputStream entrada) {
        try {
            while (entrada.read() != -1) {
                continue;
            }
        } catch (IOException erro) {
            registrarEncerramento();
            return;
        }
        registrarEncerramento();
    }

    private void registrarEncerramento() {
        encerramentosObservados.release();
    }

    private static void lerRequisicao(InputStream entrada) throws IOException {
        ByteArrayOutputStream cabecalhos = new ByteArrayOutputStream();
        while (!terminaComFimDosCabecalhos(cabecalhos.toByteArray())) {
            int lido = entrada.read();
            if (lido == -1) {
                throw new IOException("Conexão encerrada antes do fim dos cabeçalhos");
            }
            cabecalhos.write(lido);
        }
        entrada.readNBytes(tamanhoDoCorpo(cabecalhos.toString(StandardCharsets.ISO_8859_1)));
    }

    private static boolean terminaComFimDosCabecalhos(byte[] lidos) {
        int inicio = lidos.length - FIM_DOS_CABECALHOS.length;
        if (inicio < 0) {
            return false;
        }
        for (int i = 0; i < FIM_DOS_CABECALHOS.length; i++) {
            if (lidos[inicio + i] != FIM_DOS_CABECALHOS[i]) {
                return false;
            }
        }
        return true;
    }

    private static int tamanhoDoCorpo(String cabecalhos) {
        for (String linha : cabecalhos.split("\r\n")) {
            if (linha.regionMatches(true, 0, "Content-Length:", 0, "Content-Length:".length())) {
                return Integer.parseInt(linha.substring("Content-Length:".length()).trim());
            }
        }
        return 0;
    }

    @Override
    public void close() {
        try {
            servidor.close();
        } catch (IOException erro) {
            throw new IllegalStateException("Falha ao encerrar o servidor bruto de teste", erro);
        } finally {
            sockets.forEach(socket -> {
                try {
                    socket.close();
                } catch (IOException ignorado) {
                    return;
                }
            });
            executor.shutdownNow();
        }
    }
}
