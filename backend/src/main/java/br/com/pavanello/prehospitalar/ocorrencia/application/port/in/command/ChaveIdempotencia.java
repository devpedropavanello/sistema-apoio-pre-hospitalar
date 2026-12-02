package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ChaveIdempotenciaInvalidaException;

public record ChaveIdempotencia(UUID valor) {

    private static final Pattern FORMATO_CANONICO = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final int VERSAO_ALEATORIA = 4;
    private static final int VARIANTE_RFC_9562 = 2;

    public ChaveIdempotencia {
        Objects.requireNonNull(valor, "Valor da chave de idempotência não pode ser nulo");
        if (valor.version() != VERSAO_ALEATORIA || valor.variant() != VARIANTE_RFC_9562) {
            throw new ChaveIdempotenciaInvalidaException();
        }
    }

    public static ChaveIdempotencia de(String texto) {
        if (texto == null || !FORMATO_CANONICO.matcher(texto).matches()) {
            throw new ChaveIdempotenciaInvalidaException();
        }
        return new ChaveIdempotencia(UUID.fromString(texto));
    }

    @Override
    public String toString() {
        return "ChaveIdempotencia[valor=***]";
    }
}
