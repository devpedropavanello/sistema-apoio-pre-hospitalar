package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.util.Objects;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.function.LongSupplier;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;

import org.springframework.web.context.request.async.DeferredResult;

final class RecebimentoDeAudio<T> implements ReadListener {

    private enum Estado {
        RECEBENDO,
        PROCESSANDO,
        ENCERRADO
    }

    private final Object trava = new Object();
    private final AdmissaoTranscricao.Vaga vaga;
    private final DeferredResult<T> resultado;
    private final Function<byte[], T> processamento;
    private final LongSupplier relogioMonotonico;
    private final long vencimentoEmNanos;

    private Estado estado = Estado.RECEBENDO;
    private LeitorDeCorpoLimitado leitor = new LeitorDeCorpoLimitado();
    private ServletInputStream corpo;
    private Future<?> expiracao;

    RecebimentoDeAudio(
            AdmissaoTranscricao.Vaga vaga,
            DeferredResult<T> resultado,
            Function<byte[], T> processamento,
            LongSupplier relogioMonotonico,
            long vencimentoEmNanos) {
        this.vaga = Objects.requireNonNull(vaga, "Vaga não pode ser nula");
        this.resultado = Objects.requireNonNull(resultado, "Resultado não pode ser nulo");
        this.processamento = Objects.requireNonNull(processamento, "Processamento não pode ser nulo");
        this.relogioMonotonico = Objects.requireNonNull(relogioMonotonico, "Relógio monotônico não pode ser nulo");
        this.vencimentoEmNanos = vencimentoEmNanos;
    }

    void iniciarLeitura(ServletInputStream fluxo) {
        synchronized (trava) {
            if (estado != Estado.RECEBENDO) {
                return;
            }
            corpo = fluxo;
        }
        try {
            fluxo.setReadListener(this);
        } catch (RuntimeException falha) {
            encerrarComFalha(falha);
        }
    }

    void agendarExpiracao(Future<?> agendamento) {
        synchronized (trava) {
            if (estado == Estado.RECEBENDO) {
                expiracao = agendamento;
                return;
            }
        }
        agendamento.cancel(false);
    }

    void expirar() {
        encerrarComFalha(AudioRejeitadoException.envioExpirado());
    }

    void encerrarSeAindaRecebendo() {
        if (encerrarRecepcao()) {
            vaga.close();
        }
    }

    @Override
    public void onDataAvailable() {
        RuntimeException recusa;
        synchronized (trava) {
            if (estado != Estado.RECEBENDO) {
                return;
            }
            try {
                exigirPrazoVigente();
                leitor.lerDisponivel(corpo);
                return;
            } catch (RuntimeException falha) {
                encerrarRecepcao();
                recusa = falha;
            }
        }
        liberarComFalha(recusa);
    }

    @Override
    public void onAllDataRead() {
        byte[] conteudo;
        RuntimeException recusa = null;
        synchronized (trava) {
            if (estado != Estado.RECEBENDO) {
                return;
            }
            try {
                exigirPrazoVigente();
                conteudo = leitor.concluir();
                estado = Estado.PROCESSANDO;
                leitor = null;
                corpo = null;
                cancelarExpiracao();
            } catch (RuntimeException falha) {
                encerrarRecepcao();
                conteudo = null;
                recusa = falha;
            }
        }
        if (recusa != null) {
            liberarComFalha(recusa);
            return;
        }
        processar(conteudo);
    }

    @Override
    public void onError(Throwable falha) {
        encerrarComFalha(AudioRejeitadoException.corpoIlegivel());
    }

    private void processar(byte[] conteudo) {
        T resposta = null;
        RuntimeException falha = null;
        try {
            resposta = processamento.apply(conteudo);
        } catch (RuntimeException erro) {
            falha = erro;
        } finally {
            synchronized (trava) {
                estado = Estado.ENCERRADO;
            }
            vaga.close();
        }
        if (falha != null) {
            resultado.setErrorResult(falha);
        } else {
            resultado.setResult(resposta);
        }
    }

    private void encerrarComFalha(Throwable falha) {
        if (encerrarRecepcao()) {
            liberarComFalha(falha);
        }
    }

    private void liberarComFalha(Throwable falha) {
        vaga.close();
        resultado.setErrorResult(falha);
    }

    private boolean encerrarRecepcao() {
        synchronized (trava) {
            if (estado != Estado.RECEBENDO) {
                return false;
            }
            estado = Estado.ENCERRADO;
            leitor = null;
            corpo = null;
            cancelarExpiracao();
            return true;
        }
    }

    private void exigirPrazoVigente() {
        if (relogioMonotonico.getAsLong() - vencimentoEmNanos >= 0) {
            throw AudioRejeitadoException.envioExpirado();
        }
    }

    private void cancelarExpiracao() {
        if (expiracao != null) {
            expiracao.cancel(false);
            expiracao = null;
        }
    }
}
