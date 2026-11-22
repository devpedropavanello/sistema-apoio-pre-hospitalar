package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.util.Objects;
import java.util.Optional;

public final class Localizacao {

    public static final int TAMANHO_MAXIMO_ENDERECO = 500;

    public static final String CAMPO = "localizacao";
    public static final String CAMPO_LATITUDE = "latitude";
    public static final String CAMPO_LONGITUDE = "longitude";
    public static final String CAMPO_ENDERECO = "enderecoInformado";
    public static final String CAMPO_PRECISAO_METROS = "precisaoMetros";
    public static final String CAMPO_ORIGEM_COORDENADAS = "origemCoordenadas";
    public static final String CAMPO_ORIGEM_ENDERECO = "origemEndereco";
    public static final String CAMPO_ENDERECO_CONFIRMADO = "enderecoConfirmado";
    public static final String CAMPO_DISPOSITIVO_NO_LOCAL = "dispositivoNoLocal";

    public static final String COORDENADAS_INCOMPLETAS = "COORDENADAS_INCOMPLETAS";
    public static final String FORA_DO_INTERVALO = "FORA_DO_INTERVALO";
    public static final String TAMANHO_EXCEDIDO = "TAMANHO_EXCEDIDO";
    public static final String FORMATO_INVALIDO = "FORMATO_INVALIDO";
    public static final String LOCALIZACAO_INSUFICIENTE = "LOCALIZACAO_INSUFICIENTE";
    public static final String METADADOS_INCOMPATIVEIS = "METADADOS_INCOMPATIVEIS";

    private final Double latitude;
    private final Double longitude;
    private final String enderecoInformado;
    private final Double precisaoMetros;
    private final OrigemCoordenadas origemCoordenadas;
    private final OrigemEndereco origemEndereco;
    private final Boolean enderecoConfirmado;
    private final Boolean dispositivoNoLocal;

    private Localizacao(Double latitude, Double longitude, String enderecoInformado, Double precisaoMetros,
            OrigemCoordenadas origemCoordenadas, OrigemEndereco origemEndereco, Boolean enderecoConfirmado,
            Boolean dispositivoNoLocal) {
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
        validarMetadados(latitude != null, enderecoNormalizado != null, precisaoMetros, origemCoordenadas,
                origemEndereco, enderecoConfirmado, dispositivoNoLocal);

        this.latitude = latitude;
        this.longitude = longitude;
        this.enderecoInformado = enderecoNormalizado;
        this.precisaoMetros = precisaoMetros;
        this.origemCoordenadas = origemCoordenadas;
        this.origemEndereco = origemEndereco;
        this.enderecoConfirmado = enderecoConfirmado;
        this.dispositivoNoLocal = dispositivoNoLocal;
    }

    public static Localizacao create(Double latitude, Double longitude, String enderecoInformado) {
        return new Localizacao(latitude, longitude, enderecoInformado, null, null, null, null, null);
    }

    public static Localizacao create(Double latitude, Double longitude, String enderecoInformado,
            Double precisaoMetros, OrigemCoordenadas origemCoordenadas, OrigemEndereco origemEndereco,
            Boolean enderecoConfirmado, Boolean dispositivoNoLocal) {
        return new Localizacao(latitude, longitude, enderecoInformado, precisaoMetros, origemCoordenadas,
                origemEndereco, enderecoConfirmado, dispositivoNoLocal);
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

    public Optional<Double> precisaoMetros() {
        return Optional.ofNullable(precisaoMetros);
    }

    public Optional<OrigemCoordenadas> origemCoordenadas() {
        return Optional.ofNullable(origemCoordenadas);
    }

    public Optional<OrigemEndereco> origemEndereco() {
        return Optional.ofNullable(origemEndereco);
    }

    public Optional<Boolean> enderecoConfirmado() {
        return Optional.ofNullable(enderecoConfirmado);
    }

    public Optional<Boolean> dispositivoNoLocal() {
        return Optional.ofNullable(dispositivoNoLocal);
    }

    private static void validarMetadados(boolean temCoordenadas, boolean temEndereco, Double precisaoMetros,
            OrigemCoordenadas origemCoordenadas, OrigemEndereco origemEndereco, Boolean enderecoConfirmado,
            Boolean dispositivoNoLocal) {
        if (precisaoMetros != null && (!Double.isFinite(precisaoMetros) || precisaoMetros < 0)) {
            throw new OcorrenciaInvalidaException(CAMPO_PRECISAO_METROS, FORA_DO_INTERVALO);
        }
        if (Boolean.FALSE.equals(dispositivoNoLocal)
                && (!temEndereco || temCoordenadas || precisaoMetros != null || origemCoordenadas != null)) {
            throw incompativel(CAMPO_DISPOSITIVO_NO_LOCAL);
        }
        if (origemCoordenadas != null && (!temCoordenadas || !Boolean.TRUE.equals(dispositivoNoLocal))) {
            throw incompativel(CAMPO_ORIGEM_COORDENADAS);
        }
        if (precisaoMetros != null && (!temCoordenadas || origemCoordenadas != OrigemCoordenadas.DISPOSITIVO)) {
            throw incompativel(CAMPO_PRECISAO_METROS);
        }
        if (origemEndereco != null && !temEndereco) {
            throw incompativel(CAMPO_ORIGEM_ENDERECO);
        }
        if (enderecoConfirmado != null && !temEndereco) {
            throw incompativel(CAMPO_ENDERECO_CONFIRMADO);
        }
    }

    private static OcorrenciaInvalidaException incompativel(String campo) {
        return new OcorrenciaInvalidaException(campo, METADADOS_INCOMPATIVEIS);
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
                && Objects.equals(enderecoInformado, outra.enderecoInformado)
                && Objects.equals(precisaoMetros, outra.precisaoMetros)
                && origemCoordenadas == outra.origemCoordenadas
                && origemEndereco == outra.origemEndereco
                && Objects.equals(enderecoConfirmado, outra.enderecoConfirmado)
                && Objects.equals(dispositivoNoLocal, outra.dispositivoNoLocal);
    }

    @Override
    public int hashCode() {
        return Objects.hash(latitude, longitude, enderecoInformado, precisaoMetros, origemCoordenadas,
                origemEndereco, enderecoConfirmado, dispositivoNoLocal);
    }
}
