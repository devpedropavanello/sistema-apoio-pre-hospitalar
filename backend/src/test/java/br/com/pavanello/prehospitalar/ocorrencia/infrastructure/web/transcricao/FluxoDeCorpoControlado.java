package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;

class FluxoDeCorpoControlado extends ServletInputStream {

    private byte[] disponivel = new byte[0];
    private int posicao;
    private boolean fim;
    private boolean semFim;
    private IOException falha;
    private int leituras;
    private long consumidos;
    private CountDownLatch leituraIniciada;
    private CountDownLatch liberarLeitura;
    private ReadListener ouvinte;

    static FluxoDeCorpoControlado completo(byte[] dados) {
        FluxoDeCorpoControlado fluxo = new FluxoDeCorpoControlado();
        fluxo.disponibilizar(dados);
        fluxo.encerrar();
        return fluxo;
    }

    synchronized void disponibilizar(byte[] dados) {
        byte[] restante = Arrays.copyOfRange(disponivel, posicao, disponivel.length);
        disponivel = Arrays.copyOf(restante, restante.length + dados.length);
        System.arraycopy(dados, 0, disponivel, restante.length, dados.length);
        posicao = 0;
    }

    synchronized void encerrar() {
        fim = true;
    }

    synchronized void gerarSemFim() {
        semFim = true;
    }

    synchronized void falharNaProximaLeitura(IOException erro) {
        falha = erro;
    }

    synchronized void suspenderProximaLeitura(CountDownLatch iniciada, CountDownLatch liberar) {
        leituraIniciada = iniciada;
        liberarLeitura = liberar;
    }

    synchronized int leituras() {
        return leituras;
    }

    synchronized long consumidos() {
        return consumidos;
    }

    synchronized ReadListener ouvinte() {
        return ouvinte;
    }

    @Override
    public synchronized boolean isFinished() {
        return fim && posicao == disponivel.length;
    }

    @Override
    public synchronized boolean isReady() {
        return semFim || falha != null || posicao < disponivel.length;
    }

    @Override
    public synchronized void setReadListener(ReadListener novoOuvinte) {
        ouvinte = novoOuvinte;
    }

    @Override
    public int read() throws IOException {
        byte[] umByte = new byte[1];
        int lidos = read(umByte, 0, 1);
        return lidos == -1 ? -1 : umByte[0] & 0xFF;
    }

    @Override
    public int read(byte[] destino, int deslocamento, int tamanho) throws IOException {
        aguardarLiberacaoSeSuspensa();
        synchronized (this) {
            leituras++;
            if (falha != null) {
                throw falha;
            }
            if (semFim) {
                Arrays.fill(destino, deslocamento, deslocamento + tamanho, (byte) 7);
                consumidos += tamanho;
                return tamanho;
            }
            if (posicao == disponivel.length) {
                if (fim) {
                    return -1;
                }
                throw new IllegalStateException("Leitura sem dados prontos em fluxo não bloqueante");
            }
            int copiados = Math.min(tamanho, disponivel.length - posicao);
            System.arraycopy(disponivel, posicao, destino, deslocamento, copiados);
            posicao += copiados;
            consumidos += copiados;
            return copiados;
        }
    }

    private void aguardarLiberacaoSeSuspensa() throws IOException {
        CountDownLatch iniciada;
        CountDownLatch liberar;
        synchronized (this) {
            iniciada = leituraIniciada;
            liberar = liberarLeitura;
            leituraIniciada = null;
            liberarLeitura = null;
        }
        if (iniciada == null) {
            return;
        }
        iniciada.countDown();
        try {
            if (!liberar.await(10, TimeUnit.SECONDS)) {
                throw new IOException("Leitura suspensa não liberada");
            }
        } catch (InterruptedException interrupcao) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupcao);
        }
    }
}
