package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception;

import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;

@RestControllerAdvice
public class OcorrenciaHttpExceptionHandler extends ResponseEntityExceptionHandler {

    static final String CODIGO_CORPO_INVALIDO = "CORPO_INVALIDO";
    static final String CODIGO_ERRO_INTERNO = "ERRO_INTERNO";

    @ExceptionHandler(OcorrenciaInvalidaException.class)
    ResponseEntity<Object> handleOcorrenciaInvalida(OcorrenciaInvalidaException ex, WebRequest request) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Revise o campo informado.");
        problema.setTitle("Dados da ocorrência inválidos");
        problema.setProperty("campo", ex.getCampo());
        problema.setProperty("codigo", ex.getCodigo());

        return handleExceptionInternal(ex, problema, new HttpHeaders(), HttpStatus.UNPROCESSABLE_CONTENT, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleFalhaInesperada(Exception ex, WebRequest request) {
        Throwable causaRaiz = NestedExceptionUtils.getRootCause(ex);
        logger.error("Falha inesperada ao processar a requisição: " + ex.getClass().getName()
                + (causaRaiz == null ? "" : " (causa raiz: " + causaRaiz.getClass().getName() + ")"));

        ProblemDetail problema = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Não foi possível processar a requisição.");
        problema.setTitle("Erro interno");
        problema.setProperty("codigo", CODIGO_ERRO_INTERNO);

        return handleExceptionInternal(ex, problema, new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR, request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(
                status,
                "O corpo da requisição está ausente, malformado ou incompatível com o contrato.");
        problema.setTitle("Requisição inválida");
        problema.setProperty("codigo", CODIGO_CORPO_INVALIDO);

        return handleExceptionInternal(ex, problema, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        HttpHeaders comNoStore = new HttpHeaders();
        comNoStore.putAll(headers);
        comNoStore.setCacheControl(CacheControl.noStore());

        return super.handleExceptionInternal(ex, body, comNoStore, statusCode, request);
    }
}
