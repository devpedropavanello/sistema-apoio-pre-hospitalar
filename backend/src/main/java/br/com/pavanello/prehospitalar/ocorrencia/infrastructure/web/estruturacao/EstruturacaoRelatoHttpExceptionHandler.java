package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.estruturacao;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoEntradaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.EstruturacaoRelatoIndisponivelException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ExtracaoRelatoInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;

@RestControllerAdvice(assignableTypes = EstruturacaoRelatoController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class EstruturacaoRelatoHttpExceptionHandler {

    static final String CODIGO_CORPO_NAO_PERMITIDO = "CORPO_NAO_PERMITIDO";
    static final String CODIGO_EXTRACAO_INVALIDA = "EXTRACAO_INVALIDA";
    static final String CODIGO_ESTRUTURACAO_INDISPONIVEL = "ESTRUTURACAO_INDISPONIVEL";
    static final String CODIGO_CONCORRENCIA_EXCEDIDA = "CONCORRENCIA_EXCEDIDA";
    static final String CODIGO_QUOTA_EXCEDIDA = "QUOTA_EXCEDIDA";

    private static final Logger LOGGER = LoggerFactory.getLogger(EstruturacaoRelatoHttpExceptionHandler.class);

    @ExceptionHandler(CorpoNaoPermitidoException.class)
    ResponseEntity<ProblemDetail> handleCorpoNaoPermitido(CorpoNaoPermitidoException ex) {
        return resposta(
                HttpStatus.BAD_REQUEST,
                "Corpo não permitido",
                "Esta operação não aceita corpo na requisição.",
                null, CODIGO_CORPO_NAO_PERMITIDO, null);
    }

    @ExceptionHandler(EstruturacaoRelatoEntradaInvalidaException.class)
    ResponseEntity<ProblemDetail> handleEntradaInvalida(EstruturacaoRelatoEntradaInvalidaException ex) {
        return resposta(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Descrição inválida para estruturação",
                "A descrição registrada não pode ser estruturada.",
                ex.getCampo(), ex.getCodigo(), null);
    }

    @ExceptionHandler({ExtracaoRelatoInvalidaException.class, OcorrenciaInvalidaException.class})
    ResponseEntity<ProblemDetail> handleExtracaoInvalida(RuntimeException ex) {
        LOGGER.warn("Extração de relato rejeitada pela aplicação: " + ex.getClass().getName());
        return resposta(
                HttpStatus.BAD_GATEWAY,
                "Extração rejeitada",
                "A extração produzida pelo fornecedor foi rejeitada.",
                null, CODIGO_EXTRACAO_INVALIDA, null);
    }

    @ExceptionHandler(EstruturacaoRelatoIndisponivelException.class)
    ResponseEntity<ProblemDetail> handleIndisponivel(EstruturacaoRelatoIndisponivelException ex) {
        Throwable causa = ex.getCause();
        LOGGER.warn("Serviço de estruturação de relato indisponível"
                + (causa == null ? "" : " (causa: " + causa.getClass().getName() + ")"));
        return resposta(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Estruturação indisponível",
                "Não foi possível estruturar o relato no momento.",
                null, CODIGO_ESTRUTURACAO_INDISPONIVEL, null);
    }

    @ExceptionHandler(EstruturacaoRelatoNaoAdmitidaException.class)
    ResponseEntity<ProblemDetail> handleNaoAdmitida(EstruturacaoRelatoNaoAdmitidaException ex) {
        String codigo = ex.motivo() == EstruturacaoRelatoNaoAdmitidaException.Motivo.CONCORRENCIA_EXCEDIDA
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
