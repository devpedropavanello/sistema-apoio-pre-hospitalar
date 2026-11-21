package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.transcricao;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.AudioInvalidoException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.TranscricaoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.TranscricaoInutilizavelException;

@RestControllerAdvice(assignableTypes = TranscricaoController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(prefix = TranscricaoHttpProperties.PREFIXO, name = "enabled", havingValue = "true")
public class TranscricaoHttpExceptionHandler {

    static final String CODIGO_TRANSCRICAO_INUTILIZAVEL = "TRANSCRICAO_INUTILIZAVEL";
    static final String CODIGO_TRANSCRICAO_INDISPONIVEL = "TRANSCRICAO_INDISPONIVEL";
    static final String CODIGO_CONCORRENCIA_EXCEDIDA = "CONCORRENCIA_EXCEDIDA";
    static final String CODIGO_QUOTA_EXCEDIDA = "QUOTA_EXCEDIDA";

    private static final Logger LOGGER = LoggerFactory.getLogger(TranscricaoHttpExceptionHandler.class);

    @ExceptionHandler(AudioInvalidoException.class)
    ResponseEntity<ProblemDetail> handleAudioInvalido(AudioInvalidoException ex) {
        return switch (ex.getCodigo()) {
            case AudioInvalidoException.TAMANHO_EXCEDIDO -> resposta(
                    HttpStatus.CONTENT_TOO_LARGE,
                    "Áudio acima do limite",
                    "O áudio excede o tamanho máximo de 2 MiB.",
                    ex.getCampo(), ex.getCodigo(), null);
            case AudioInvalidoException.FORMATO_NAO_ACEITO -> resposta(
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Formato de mídia não aceito",
                    "Envie o áudio como audio/webm, audio/mp4 ou audio/ogg.",
                    ex.getCampo(), ex.getCodigo(), null);
            default -> resposta(
                    HttpStatus.BAD_REQUEST,
                    "Áudio inválido",
                    "Envie o áudio no corpo da requisição.",
                    ex.getCampo(), ex.getCodigo(), null);
        };
    }

    @ExceptionHandler(AudioRejeitadoException.class)
    ResponseEntity<ProblemDetail> handleAudioRejeitado(AudioRejeitadoException ex) {
        if (ex.status() == HttpStatus.REQUEST_TIMEOUT) {
            return resposta(
                    ex.status(),
                    "Envio do áudio expirado",
                    "O envio do áudio não foi concluído dentro do tempo limite.",
                    ex.campo(), ex.codigo(), null);
        }
        String detalhe = ex.status() == HttpStatus.UNSUPPORTED_MEDIA_TYPE
                ? "O conteúdo enviado não corresponde ao formato de mídia declarado."
                : "Não foi possível ler o corpo da requisição.";
        return resposta(ex.status(), "Áudio inválido", detalhe, ex.campo(), ex.codigo(), null);
    }

    @ExceptionHandler(TranscricaoInutilizavelException.class)
    ResponseEntity<ProblemDetail> handleTranscricaoInutilizavel(TranscricaoInutilizavelException ex) {
        return resposta(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Transcrição sem conteúdo utilizável",
                "Não foi possível identificar fala utilizável no áudio.",
                null, CODIGO_TRANSCRICAO_INUTILIZAVEL, null);
    }

    @ExceptionHandler(TranscricaoIndisponivelException.class)
    ResponseEntity<ProblemDetail> handleTranscricaoIndisponivel(TranscricaoIndisponivelException ex) {
        Throwable causa = ex.getCause();
        LOGGER.warn("Serviço de transcrição indisponível"
                + (causa == null ? "" : " (causa: " + causa.getClass().getName() + ")"));
        return resposta(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Transcrição indisponível",
                "Não foi possível transcrever o áudio no momento.",
                null, CODIGO_TRANSCRICAO_INDISPONIVEL, null);
    }

    @ExceptionHandler(TranscricaoNaoAdmitidaException.class)
    ResponseEntity<ProblemDetail> handleNaoAdmitida(TranscricaoNaoAdmitidaException ex) {
        String codigo = ex.motivo() == TranscricaoNaoAdmitidaException.Motivo.CONCORRENCIA_EXCEDIDA
                ? CODIGO_CONCORRENCIA_EXCEDIDA
                : CODIGO_QUOTA_EXCEDIDA;
        return resposta(
                HttpStatus.TOO_MANY_REQUESTS,
                "Limite de requisições excedido",
                "Tente novamente mais tarde.",
                null, codigo, ex.retryAfter().orElse(null));
    }

    private static ResponseEntity<ProblemDetail> resposta(
            HttpStatus status, String titulo, String detalhe, String campo, String codigo, Duration retryAfter) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(status, detalhe);
        problema.setTitle(titulo);
        if (campo != null) {
            problema.setProperty("campo", campo);
        }
        problema.setProperty("codigo", codigo);

        ResponseEntity.BodyBuilder resposta = ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (retryAfter != null) {
            resposta.header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter.toSeconds()));
        }
        return resposta.body(problema);
    }
}
