package br.com.pavanello.prehospitalar.seguranca.infrastructure.identidade;

import java.time.Instant;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TotpDeTesteTest {

    private static final String SEGREDO_RFC_6238_SHA1 = "12345678901234567890";
    private static final String SEGREDO_RFC_6238_SHA256 = "12345678901234567890123456789012";
    private static final String SEGREDO_RFC_6238_SHA512 =
            "1234567890123456789012345678901234567890123456789012345678901234";

    private static final String POLITICA_PADRAO_DO_REALM = """
            {"otpPolicyType":"totp","otpPolicyAlgorithm":"HmacSHA1","otpPolicyDigits":6,
             "otpPolicyPeriod":30,"otpPolicyLookAheadWindow":1}""";

    @ParameterizedTest(name = "{0} em t={2}s gera {3}")
    @MethodSource("vetoresDaRfc6238")
    void geraOsCodigosDeReferenciaDaRfc6238(String algoritmo, String segredo, long instante, String esperado) {
        TotpDeTeste totp = new TotpDeTeste(algoritmo, 8, 30, 1);

        assertEquals(esperado, totp.codigo(segredo, Instant.ofEpochSecond(instante)));
    }

    static Stream<Arguments> vetoresDaRfc6238() {
        return Stream.of(
                Arguments.of("HmacSHA1", SEGREDO_RFC_6238_SHA1, 59L, "94287082"),
                Arguments.of("HmacSHA1", SEGREDO_RFC_6238_SHA1, 1111111109L, "07081804"),
                Arguments.of("HmacSHA1", SEGREDO_RFC_6238_SHA1, 1111111111L, "14050471"),
                Arguments.of("HmacSHA1", SEGREDO_RFC_6238_SHA1, 1234567890L, "89005924"),
                Arguments.of("HmacSHA1", SEGREDO_RFC_6238_SHA1, 2000000000L, "69279037"),
                Arguments.of("HmacSHA1", SEGREDO_RFC_6238_SHA1, 20000000000L, "65353130"),
                Arguments.of("HmacSHA256", SEGREDO_RFC_6238_SHA256, 59L, "46119246"),
                Arguments.of("HmacSHA512", SEGREDO_RFC_6238_SHA512, 59L, "90693936"));
    }

    @Test
    void respeitaAQuantidadeDeDigitosDaPolitica() {
        TotpDeTeste seisDigitos = new TotpDeTeste("HmacSHA1", 6, 30, 1);

        assertEquals("287082", seisDigitos.codigo(SEGREDO_RFC_6238_SHA1, Instant.ofEpochSecond(59)));
    }

    @Test
    void mantemOCodigoDentroDaMesmaJanelaDeTempoEMudaNaJanelaSeguinte() {
        TotpDeTeste totp = new TotpDeTeste("HmacSHA1", 6, 30, 1);

        assertEquals(totp.codigo(SEGREDO_RFC_6238_SHA1, Instant.ofEpochSecond(60)),
                totp.codigo(SEGREDO_RFC_6238_SHA1, Instant.ofEpochSecond(89)));
        assertNotEquals(totp.codigo(SEGREDO_RFC_6238_SHA1, Instant.ofEpochSecond(89)),
                totp.codigo(SEGREDO_RFC_6238_SHA1, Instant.ofEpochSecond(90)));
    }

    @Test
    void leOsParametrosEfetivosDaPoliticaOtpDoRealm() {
        TotpDeTeste totp = TotpDeTeste.daPoliticaDoRealm(POLITICA_PADRAO_DO_REALM);

        assertEquals("HmacSHA1", totp.algoritmo());
        assertEquals(6, totp.digitos());
        assertEquals(30, totp.periodoEmSegundos());
        assertEquals(1, totp.janelaDeTolerancia());
    }

    @Test
    void recusaPoliticaDoRealmQueNaoSejaTotp() {
        String hotp = POLITICA_PADRAO_DO_REALM.replace("\"totp\"", "\"hotp\"");

        assertThrows(IllegalArgumentException.class, () -> TotpDeTeste.daPoliticaDoRealm(hotp));
    }

    @Test
    void codigoExpiradoFicaForaDaJanelaDeToleranciaMesmoSeORelogioAvancarUmaJanela() {
        TotpDeTeste totp = new TotpDeTeste("HmacSHA1", 6, 30, 1);
        Instant agora = Instant.ofEpochSecond(1_700_000_000L);
        String expirado = totp.codigoExpirado(SEGREDO_RFC_6238_SHA1, agora);

        for (int janela = -1; janela <= 1; janela++) {
            Instant naJanela = agora.plusSeconds(30L * janela);
            assertNotEquals(expirado, totp.codigo(SEGREDO_RFC_6238_SHA1, naJanela),
                    "Código expirado coincide com um código aceitável na janela " + janela);
        }
    }

    @Test
    void codigoIncorretoTemOsDigitosDaPoliticaEFicaForaDeTodaAJanelaAceitavel() {
        TotpDeTeste totp = new TotpDeTeste("HmacSHA1", 6, 30, 1);
        Instant agora = Instant.now();

        String incorreto = totp.codigoIncorreto(SEGREDO_RFC_6238_SHA1);

        assertTrue(incorreto.matches("[0-9]{6}"));
        for (int janela = -2; janela <= 2; janela++) {
            assertNotEquals(incorreto, totp.codigo(SEGREDO_RFC_6238_SHA1, agora.plusSeconds(30L * janela)),
                    "Código incorreto coincide com um código aceitável na janela " + janela);
        }
    }

    @Test
    void segredoAleatorioTemTamanhoDoKeycloakEEhDiferenteACadaChamada() {
        TotpDeTeste totp = new TotpDeTeste("HmacSHA1", 6, 30, 1);

        String primeiro = totp.segredoAleatorio();
        String segundo = totp.segredoAleatorio();

        assertEquals(20, primeiro.length());
        assertTrue(primeiro.matches("[A-Za-z0-9]{20}"));
        assertNotEquals(primeiro, segundo);
    }

    @Test
    void credencialDeImportacaoDescreveOtpComOsParametrosDaPolitica() {
        TotpDeTeste totp = new TotpDeTeste("HmacSHA1", 6, 30, 1);
        String segredo = totp.segredoAleatorio();

        String credencial = totp.credencialDeImportacao(segredo);

        assertTrue(credencial.contains("\"type\":\"otp\""));
        assertTrue(credencial.contains(segredo));
        assertTrue(credencial.contains("\\\"subType\\\":\\\"totp\\\""));
        assertTrue(credencial.contains("\\\"digits\\\":6"));
        assertTrue(credencial.contains("\\\"period\\\":30"));
        assertTrue(credencial.contains("\\\"algorithm\\\":\\\"HmacSHA1\\\""));
    }
}
