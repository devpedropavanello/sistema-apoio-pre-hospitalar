package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

import br.com.pavanello.prehospitalar.ocorrencia.application.exception.ChaveIdempotenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.ChaveIdempotencia;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LeitorChaveIdempotenciaTest {

    private static final String CABECALHO = "Idempotency-Key";
    private static final String CHAVE_A = "3f2504e0-4f89-41d3-9a0c-0305e82c3301";
    private static final String CHAVE_B = "7c9e6679-7425-40de-944b-e07fc1f90ae7";

    @Test
    void cabecalhoAusenteSignificaComportamentoLegado() {
        assertNull(LeitorChaveIdempotencia.ler(new MockHttpServletRequest()));
    }

    @Test
    void cabecalhoValidoProduzAChave() {
        MockHttpServletRequest requisicao = new MockHttpServletRequest();
        requisicao.addHeader(CABECALHO, CHAVE_A);

        assertEquals(ChaveIdempotencia.de(CHAVE_A), LeitorChaveIdempotencia.ler(requisicao));
    }

    @Test
    void nomeDoCabecalhoNaoDistingueCaixa() {
        MockHttpServletRequest requisicao = new MockHttpServletRequest();
        requisicao.addHeader("idempotency-key", CHAVE_A);

        assertEquals(ChaveIdempotencia.de(CHAVE_A), LeitorChaveIdempotencia.ler(requisicao));
    }

    @Test
    void uuidAleatorioDaPlataformaEhAceito() {
        UUID gerado = UUID.randomUUID();
        MockHttpServletRequest requisicao = new MockHttpServletRequest();
        requisicao.addHeader(CABECALHO, gerado.toString());

        assertEquals(gerado, LeitorChaveIdempotencia.ler(requisicao).valor());
    }

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(strings = {
            "",
            " ",
            "nao-e-uuid",
            "3f2504e0-4f89-11d3-9a0c-0305e82c3301",
            "3f2504e04f8941d39a0c0305e82c3301",
            CHAVE_A + "," + CHAVE_B,
            CHAVE_A + ", " + CHAVE_B
    })
    void cabecalhoPresenteEInvalidoEhRejeitado(String valor) {
        MockHttpServletRequest requisicao = new MockHttpServletRequest();
        requisicao.addHeader(CABECALHO, valor);

        assertThrows(ChaveIdempotenciaInvalidaException.class, () -> LeitorChaveIdempotencia.ler(requisicao));
    }

    @Test
    void cabecalhoDuplicadoEhRejeitadoMesmoComValoresIguais() {
        MockHttpServletRequest requisicao = new MockHttpServletRequest();
        requisicao.addHeader(CABECALHO, CHAVE_A);
        requisicao.addHeader(CABECALHO, CHAVE_A);

        assertThrows(ChaveIdempotenciaInvalidaException.class, () -> LeitorChaveIdempotencia.ler(requisicao));
    }

    @Test
    void cabecalhoDuplicadoComValoresDiferentesEhRejeitado() {
        MockHttpServletRequest requisicao = new MockHttpServletRequest();
        requisicao.addHeader(CABECALHO, CHAVE_A);
        requisicao.addHeader(CABECALHO, CHAVE_B);

        assertThrows(ChaveIdempotenciaInvalidaException.class, () -> LeitorChaveIdempotencia.ler(requisicao));
    }

    @Test
    void cabecalhoDuplicadoComUmValorInvalidoEhRejeitado() {
        MockHttpServletRequest requisicao = new MockHttpServletRequest();
        requisicao.addHeader(CABECALHO, CHAVE_A);
        requisicao.addHeader(CABECALHO, "");

        assertThrows(ChaveIdempotenciaInvalidaException.class, () -> LeitorChaveIdempotencia.ler(requisicao));
    }
}
