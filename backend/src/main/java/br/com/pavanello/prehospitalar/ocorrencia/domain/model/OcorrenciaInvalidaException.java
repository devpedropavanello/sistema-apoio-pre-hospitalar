package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

public class OcorrenciaInvalidaException extends RuntimeException {

    private final String campo;
    private final String codigo;

    public OcorrenciaInvalidaException(String campo, String codigo) {
        super("Campo '" + campo + "' inválido: " + codigo);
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
