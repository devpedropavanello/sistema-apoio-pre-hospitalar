package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ChaveIdempotenciaInvalidaException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ChaveIdempotenciaTest {

    private static final String V4_MINUSCULA = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";
    private static final String V4_MAIUSCULA = "3F2504E0-4F89-41D3-9A0C-0305E82C3301";

    @Test
    void aceitaUuidV4Canonico() {
        assertEquals(UUID.fromString(V4_MINUSCULA), ChaveIdempotencia.de(V4_MINUSCULA).valor());
    }

    @Test
    void trataMaiusculasEMinusculasComoAMesmaChave() {
        assertEquals(ChaveIdempotencia.de(V4_MINUSCULA), ChaveIdempotencia.de(V4_MAIUSCULA));
    }

    @Test
    void aceitaUuidAleatorioGeradoPelaPlataforma() {
        UUID gerado = UUID.randomUUID();

        assertEquals(gerado, ChaveIdempotencia.de(gerado.toString()).valor());
    }

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @NullSource
    @ValueSource(strings = {
            "",
            " ",
            "3f2504e0-4f89-11d3-9a0c-0305e82c3301",
            "01890a5d-ac96-774b-bcce-b302099a8057",
            "00000000-0000-0000-0000-000000000000",
            "3f2504e0-4f89-41d3-ca0c-0305e82c3301",
            "3f2504e0-4f89-41d3-0a0c-0305e82c3301",
            "3f2504e04f8941d39a0c0305e82c3301",
            "3f2504e0-4f89-41d3-9a0c-0305e82c33",
            "3f2504e0-4f89-41d3-9a0c-0305e82c33010",
            "3f2504e0-4f89-41d3-9a0c-0305e82c330g",
            " 3f2504e0-4f89-41d3-9a0c-0305e82c3301",
            "3f2504e0-4f89-41d3-9a0c-0305e82c3301 ",
            "3f2504e0-4f89-41d3-9a0c-0305e82c3301\n",
            "{3f2504e0-4f89-41d3-9a0c-0305e82c3301}",
            "urn:uuid:3f2504e0-4f89-41d3-9a0c-0305e82c3301",
            "3f2504e0-4f89-41d3-9a0c-0305e82c3301,3f2504e0-4f89-41d3-9a0c-0305e82c3302",
            "1-1-1-1-1",
            "３f2504e0-4f89-41d3-9a0c-0305e82c3301"
    })
    void rejeitaTextoForaDoFormatoCanonicoDeUuidV4(String texto) {
        assertThrows(ChaveIdempotenciaInvalidaException.class, () -> ChaveIdempotencia.de(texto));
    }

    @Test
    void rejeitaUuidNuloNoConstrutor() {
        assertThrows(NullPointerException.class, () -> new ChaveIdempotencia(null));
    }

    @Test
    void rejeitaUuidQueNaoSejaV4NoConstrutor() {
        UUID v1 = UUID.fromString("3f2504e0-4f89-11d3-9a0c-0305e82c3301");

        assertThrows(ChaveIdempotenciaInvalidaException.class, () -> new ChaveIdempotencia(v1));
    }

    @Test
    void mensagemDaExcecaoNaoReveloValorRecebido() {
        ChaveIdempotenciaInvalidaException erro = assertThrows(
                ChaveIdempotenciaInvalidaException.class, () -> ChaveIdempotencia.de("valor-secreto-invalido"));

        assertEquals(false, erro.getMessage().contains("valor-secreto-invalido"));
    }

    @Test
    void toStringNaoReveloAChave() {
        assertEquals(false, ChaveIdempotencia.de(V4_MINUSCULA).toString().contains(V4_MINUSCULA));
    }
}
