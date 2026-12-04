package br.com.pavanello.prehospitalar.ocorrencia.application.port.out;

import java.util.Objects;
import java.util.regex.Pattern;

public record HashComando(int versao, String valor) {

    private static final Pattern SHA_256_HEXADECIMAL = Pattern.compile("[0-9a-f]{64}");

    public HashComando {
        if (versao < 1) {
            throw new IllegalArgumentException("Versão do hash do comando deve ser positiva");
        }
        Objects.requireNonNull(valor, "Valor do hash do comando não pode ser nulo");
        if (!SHA_256_HEXADECIMAL.matcher(valor).matches()) {
            throw new IllegalArgumentException("Hash do comando deve ser SHA-256 em hexadecimal minúsculo");
        }
    }
}
