package br.com.pavanello.prehospitalar.ocorrencia.application.exception;

public class ParametrosConsultaInvalidosException extends RuntimeException {

    private final String parametro;
    private final String codigo;

    public ParametrosConsultaInvalidosException(String parametro, String codigo) {
        super("Parâmetro de consulta '" + parametro + "' inválido: " + codigo);
        this.parametro = parametro;
        this.codigo = codigo;
    }

    public String getParametro() {
        return parametro;
    }

    public String getCodigo() {
        return codigo;
    }
}
