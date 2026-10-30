package br.com.pavanello.prehospitalar.seguranca.infrastructure.configuration;

import java.time.Duration;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SegurancaJwksPropertiesTest {

    @Test
    void usaTimeoutsConservadoresEFinitosQuandoAusentes() {
        SegurancaJwksProperties propriedades = new SegurancaJwksProperties(null, null);

        assertEquals(Duration.ofSeconds(2), propriedades.jwkSetConnectTimeout());
        assertEquals(Duration.ofSeconds(3), propriedades.jwkSetReadTimeout());
    }

    @ParameterizedTest(name = "timeout válido: {0}")
    @MethodSource("timeoutsValidos")
    void aceitaTimeoutsDentroDosLimitesPreservandoOsValores(Duration valor) {
        SegurancaJwksProperties propriedades = new SegurancaJwksProperties(valor, valor);

        assertEquals(valor, propriedades.jwkSetConnectTimeout());
        assertEquals(valor, propriedades.jwkSetReadTimeout());
    }

    static Stream<Duration> timeoutsValidos() {
        return Stream.of(Duration.ofMillis(1), Duration.ofMillis(400), Duration.ofSeconds(10));
    }

    @ParameterizedTest(name = "jwk-set-connect-timeout inválido: {0}")
    @MethodSource("timeoutsInvalidos")
    void rejeitaConnectTimeoutForaDosLimites(Duration valor) {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class,
                () -> new SegurancaJwksProperties(valor, Duration.ofSeconds(1)));

        assertTrue(erro.getMessage().startsWith("Propriedade app.security.jwt.jwk-set-connect-timeout "),
                erro.getMessage());
    }

    @ParameterizedTest(name = "jwk-set-read-timeout inválido: {0}")
    @MethodSource("timeoutsInvalidos")
    void rejeitaReadTimeoutForaDosLimites(Duration valor) {
        IllegalArgumentException erro = assertThrows(IllegalArgumentException.class,
                () -> new SegurancaJwksProperties(Duration.ofSeconds(1), valor));

        assertTrue(erro.getMessage().startsWith("Propriedade app.security.jwt.jwk-set-read-timeout "),
                erro.getMessage());
    }

    static Stream<Arguments> timeoutsInvalidos() {
        return Stream.of(
                Arguments.of(Duration.ZERO),
                Arguments.of(Duration.ofNanos(999_999)),
                Arguments.of(Duration.ofSeconds(-1)),
                Arguments.of(Duration.ofSeconds(10).plusMillis(1)),
                Arguments.of(Duration.ofHours(1))
        );
    }
}
