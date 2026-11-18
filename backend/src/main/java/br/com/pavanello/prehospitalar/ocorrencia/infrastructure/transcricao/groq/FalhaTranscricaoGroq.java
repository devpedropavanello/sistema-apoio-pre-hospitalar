package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.transcricao.groq;

import java.time.Duration;
import java.util.Optional;

final class FalhaTranscricaoGroq extends RuntimeException {

    enum Categoria {
        REQUISICAO_REJEITADA,
        CREDENCIAL_REJEITADA,
        LIMITE_EXCEDIDO,
        FORNECEDOR_INDISPONIVEL,
        REDIRECIONAMENTO_NAO_AUTORIZADO,
        RESPOSTA_INVALIDA,
        RESPOSTA_EXCESSIVA,
        TEMPO_ESGOTADO,
        CONEXAO,
        INTERROMPIDA
    }

    private final Categoria categoria;
    private final Duration retryAfter;

    FalhaTranscricaoGroq(Categoria categoria) {
        this(categoria, null, null);
    }

    FalhaTranscricaoGroq(Categoria categoria, Integer statusHttp, Duration retryAfter) {
        super("Falha na integração de transcrição: " + categoria
                + (statusHttp == null ? "" : " (HTTP " + statusHttp + ")"), null, false, true);
        this.categoria = categoria;
        this.retryAfter = retryAfter;
    }

    Categoria categoria() {
        return categoria;
    }

    Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }
}
