package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.exception;

import org.springframework.beans.TypeMismatchException;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ChaveIdempotenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ConflitoIdempotenciaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.OcorrenciaNaoEncontradaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ParametrosConsultaInvalidosException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaJaAvaliadaException;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto.AvaliarOcorrenciaRequest;

@RestControllerAdvice
public class OcorrenciaHttpExceptionHandler extends ResponseEntityExceptionHandler {

    static final String CODIGO_CORPO_INVALIDO = "CORPO_INVALIDO";
    static final String CODIGO_ERRO_INTERNO = "ERRO_INTERNO";
    static final String CODIGO_PARAMETRO_INVALIDO = "PARAMETRO_INVALIDO";
    static final String CODIGO_OCORRENCIA_NAO_ENCONTRADA = "OCORRENCIA_NAO_ENCONTRADA";
    static final String CODIGO_OCORRENCIA_JA_AVALIADA = "OCORRENCIA_JA_AVALIADA";
    static final String CODIGO_CHAVE_IDEMPOTENCIA_INVALIDA = "CHAVE_IDEMPOTENCIA_INVALIDA";
    static final String CODIGO_CHAVE_IDEMPOTENCIA_CONFLITANTE = "CHAVE_IDEMPOTENCIA_CONFLITANTE";
    static final String CAMPO_CHAVE_IDEMPOTENCIA = "Idempotency-Key";

    private static final String RESTRICAO_NOT_BLANK = "NotBlank";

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

    @ExceptionHandler(ParametrosConsultaInvalidosException.class)
    ResponseEntity<Object> handleParametrosConsultaInvalidos(
            ParametrosConsultaInvalidosException ex, WebRequest request) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Revise o parâmetro informado.");
        problema.setTitle("Parâmetros de consulta inválidos");
        problema.setProperty("campo", ex.getParametro());
        problema.setProperty("codigo", ex.getCodigo());

        return handleExceptionInternal(ex, problema, new HttpHeaders(), HttpStatus.BAD_REQUEST, request);
    }

    @ExceptionHandler(IdentificadorInvalidoException.class)
    ResponseEntity<Object> handleIdentificadorInvalido(IdentificadorInvalidoException ex, WebRequest request) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Revise o parâmetro informado.");
        problema.setTitle("Parâmetro inválido");
        problema.setProperty("campo", "id");
        problema.setProperty("codigo", CODIGO_PARAMETRO_INVALIDO);

        return handleExceptionInternal(ex, problema, new HttpHeaders(), HttpStatus.BAD_REQUEST, request);
    }

    @ExceptionHandler(ChaveIdempotenciaInvalidaException.class)
    ResponseEntity<Object> handleChaveIdempotenciaInvalida(ChaveIdempotenciaInvalidaException ex, WebRequest request) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Revise o cabeçalho informado.");
        problema.setTitle("Cabeçalho inválido");
        problema.setProperty("campo", CAMPO_CHAVE_IDEMPOTENCIA);
        problema.setProperty("codigo", CODIGO_CHAVE_IDEMPOTENCIA_INVALIDA);

        return handleExceptionInternal(ex, problema, new HttpHeaders(), HttpStatus.BAD_REQUEST, request);
    }

    @ExceptionHandler(ConflitoIdempotenciaException.class)
    ResponseEntity<Object> handleConflitoIdempotencia(ConflitoIdempotenciaException ex, WebRequest request) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT,
                "A chave informada já foi utilizada com conteúdo diferente.");
        problema.setTitle("Chave de idempotência em conflito");
        problema.setProperty("campo", CAMPO_CHAVE_IDEMPOTENCIA);
        problema.setProperty("codigo", CODIGO_CHAVE_IDEMPOTENCIA_CONFLITANTE);

        return handleExceptionInternal(ex, problema, new HttpHeaders(), HttpStatus.CONFLICT, request);
    }

    @ExceptionHandler(OcorrenciaNaoEncontradaException.class)
    ResponseEntity<Object> handleOcorrenciaNaoEncontrada(OcorrenciaNaoEncontradaException ex, WebRequest request) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(
                HttpStatus.NOT_FOUND,
                "A ocorrência informada não foi encontrada.");
        problema.setTitle("Ocorrência não encontrada");
        problema.setProperty("codigo", CODIGO_OCORRENCIA_NAO_ENCONTRADA);

        return handleExceptionInternal(ex, problema, new HttpHeaders(), HttpStatus.NOT_FOUND, request);
    }

    @ExceptionHandler(OcorrenciaJaAvaliadaException.class)
    ResponseEntity<Object> handleOcorrenciaJaAvaliada(OcorrenciaJaAvaliadaException ex, WebRequest request) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT,
                "A ocorrência informada já foi avaliada.");
        problema.setTitle("Ocorrência já avaliada");
        problema.setProperty("codigo", CODIGO_OCORRENCIA_JA_AVALIADA);

        return handleExceptionInternal(ex, problema, new HttpHeaders(), HttpStatus.CONFLICT, request);
    }

    @ExceptionHandler(IdentidadeAvaliacaoInvalidaException.class)
    void propagarIdentidadeAvaliacaoInvalida(IdentidadeAvaliacaoInvalidaException ex) {
        throw ex;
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
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        FieldError erroObservacoes = ex.getBindingResult().getFieldError(AvaliacaoOcorrencia.CAMPO_OBSERVACOES);
        if (ex.getParameter() == null
                || ex.getParameter().getParameterType() != AvaliarOcorrenciaRequest.class
                || ex.getBindingResult().getErrorCount() != 1
                || erroObservacoes == null
                || !RESTRICAO_NOT_BLANK.equals(erroObservacoes.getCode())) {
            return super.handleMethodArgumentNotValid(ex, headers, status, request);
        }

        ProblemDetail problema = ProblemDetail.forStatusAndDetail(
                HttpStatus.UNPROCESSABLE_CONTENT,
                "Revise o campo informado.");
        problema.setTitle("Dados da ocorrência inválidos");
        problema.setProperty("campo", AvaliacaoOcorrencia.CAMPO_OBSERVACOES);
        problema.setProperty("codigo", AvaliacaoOcorrencia.OBRIGATORIO);

        return handleExceptionInternal(ex, problema, headers, HttpStatus.UNPROCESSABLE_CONTENT, request);
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(
            TypeMismatchException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail problema = ProblemDetail.forStatusAndDetail(
                status,
                "Revise o parâmetro informado.");
        problema.setTitle("Parâmetro inválido");
        problema.setProperty("campo", ex.getPropertyName());
        problema.setProperty("codigo", CODIGO_PARAMETRO_INVALIDO);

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
