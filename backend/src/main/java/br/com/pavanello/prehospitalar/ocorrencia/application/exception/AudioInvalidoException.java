package br.com.pavanello.prehospitalar.ocorrencia.application.exception;

public class AudioInvalidoException extends RuntimeException {

    public static final String CAMPO_CONTEUDO = "conteudo";
    public static final String CAMPO_FORMATO_MIDIA = "formatoMidia";

    public static final String AUSENTE = "AUSENTE";
    public static final String VAZIO = "VAZIO";
    public static final String TAMANHO_EXCEDIDO = "TAMANHO_EXCEDIDO";
    public static final String FORMATO_NAO_ACEITO = "FORMATO_NAO_ACEITO";

    private final String campo;
    private final String codigo;

    public AudioInvalidoException(String campo, String codigo) {
        super("Áudio inválido: campo '" + campo + "' " + codigo);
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
