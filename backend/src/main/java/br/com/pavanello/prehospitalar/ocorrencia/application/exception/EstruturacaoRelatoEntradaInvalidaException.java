package br.com.pavanello.prehospitalar.ocorrencia.application.exception;

public class EstruturacaoRelatoEntradaInvalidaException extends RuntimeException {

    public static final String CAMPO_DESCRICAO = "descricao";

    public static final String OBRIGATORIO = "OBRIGATORIO";
    public static final String TAMANHO_EXCEDIDO = "TAMANHO_EXCEDIDO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";

    private final String campo;
    private final String codigo;

    public EstruturacaoRelatoEntradaInvalidaException(String campo, String codigo) {
        super("Entrada de estruturação de relato inválida: campo '" + campo + "' " + codigo);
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
