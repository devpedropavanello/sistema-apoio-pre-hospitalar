package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.util.Objects;
import java.util.Optional;

public final class Localizacao {

    public static final int TAMANHO_MAXIMO_ENDERECO = 500;

    public static final String CAMPO = "localizacao";
    public static final String CAMPO_LATITUDE = "latitude";
    public static final String CAMPO_LONGITUDE = "longitude";
    public static final String CAMPO_ENDERECO = "enderecoInformado";

    public static final String COORDENADAS_INCOMPLETAS = "COORDENADAS_INCOMPLETAS";
    public static final String FORA_DO_INTERVALO = "FORA_DO_INTERVALO";
    public static final String TAMANHO_EXCEDIDO = "TAMANHO_EXCEDIDO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";
    public static final String LOCALIZACAO_INSUFICIENTE = "LOCALIZACAO_INSUFICIENTE";

    private final Double latitude;
    private final Double longitude;
    private final String enderecoInformado;

    private Localizacao(Double latitude, Double longitude, String enderecoInformado) {
        String enderecoNormalizado = normalizar(enderecoInformado);

        if ((latitude == null) != (longitude == null)) {
            throw new OcorrenciaInvalidaException(CAMPO, COORDENADAS_INCOMPLETAS);
        }
        if (latitude != null) {
            validarIntervalo(CAMPO_LATITUDE, latitude, 90);
            validarIntervalo(CAMPO_LONGITUDE, longitude, 180);
        }
        if (enderecoNormalizado != null && tamanho(enderecoNormalizado) > TAMANHO_MAXIMO_ENDERECO) {
            throw new OcorrenciaInvalidaException(CAMPO_ENDERECO, TAMANHO_EXCEDIDO);
        }
        if (enderecoNormalizado != null && enderecoNormalizado.indexOf('\0') >= 0) {
            throw new OcorrenciaInvalidaException(CAMPO_ENDERECO, FORMATO_INVALIDO);
        }
        if (latitude == null && enderecoNormalizado == null) {
            throw new OcorrenciaInvalidaException(CAMPO, LOCALIZACAO_INSUFICIENTE);
        }

        this.latitude = latitude;
        this.longitude = longitude;
        this.enderecoInformado = enderecoNormalizado;
    }

    public static Localizacao create(Double latitude, Double longitude, String enderecoInformado) {
        return new Localizacao(latitude, longitude, enderecoInformado);
    }

    public Optional<Double> latitude() {
        return Optional.ofNullable(latitude);
    }

    public Optional<Double> longitude() {
        return Optional.ofNullable(longitude);
    }

    public Optional<String> enderecoInformado() {
        return Optional.ofNullable(enderecoInformado);
    }

    private static String normalizar(String endereco) {
        if (endereco == null) {
            return null;
        }
        String normalizado = endereco.strip();
        return normalizado.isEmpty() ? null : normalizado;
    }

    private static int tamanho(String texto) {
        return texto.codePointCount(0, texto.length());
    }

    private static void validarIntervalo(String campo, double valor, double limite) {
        if (!Double.isFinite(valor) || valor < -limite || valor > limite) {
            throw new OcorrenciaInvalidaException(campo, FORA_DO_INTERVALO);
        }
    }

    @Override
    public boolean equals(Object objeto) {
        if (this == objeto) {
            return true;
        }
        if (!(objeto instanceof Localizacao outra)) {
            return false;
        }
        return Objects.equals(latitude, outra.latitude)
                && Objects.equals(longitude, outra.longitude)
                && Objects.equals(enderecoInformado, outra.enderecoInformado);
    }

    @Override
    public int hashCode() {
        return Objects.hash(latitude, longitude, enderecoInformado);
    }
}
