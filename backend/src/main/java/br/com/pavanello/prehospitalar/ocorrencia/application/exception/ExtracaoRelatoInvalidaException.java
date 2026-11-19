package br.com.pavanello.prehospitalar.ocorrencia.application.exception;

public class ExtracaoRelatoInvalidaException extends RuntimeException {

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String ESTADO_NAO_PERMITIDO = "ESTADO_NAO_PERMITIDO";
    public static final String EVIDENCIA_OBRIGATORIA = "EVIDENCIA_OBRIGATORIA";
    public static final String EVIDENCIA_NAO_PERMITIDA = "EVIDENCIA_NAO_PERMITIDA";
    public static final String LIMITE_EXCEDIDO = "LIMITE_EXCEDIDO";
    public static final String TAMANHO_EXCEDIDO = "TAMANHO_EXCEDIDO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";
    public static final String DUPLICADO = "DUPLICADO";
    public static final String CITACAO_VAZIA = "CITACAO_VAZIA";
    public static final String CITACAO_INEXISTENTE = "CITACAO_INEXISTENTE";
    public static final String CITACAO_AMBIGUA = "CITACAO_AMBIGUA";

    private final String campo;
    private final String codigo;

    public ExtracaoRelatoInvalidaException(String campo, String codigo) {
        super("Extração de relato inválida: campo '" + campo + "' " + codigo);
        this.campo = campo;
        this.codigo = codigo;
    }

    public String getCampo() {
        return campo;
    }

    public String getCodigo() {
        return codigo;
    }
}
