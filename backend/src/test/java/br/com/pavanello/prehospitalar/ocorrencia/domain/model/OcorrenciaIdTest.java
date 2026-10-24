package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OcorrenciaIdTest {

    @Test
    void preservaOValorInformadoNoConstrutor() {
        UUID valor = UUID.fromString("00000000-0000-0000-0000-000000000001");
        assertEquals(valor, new OcorrenciaId(valor).value());
    }

    @Test
    void naoRestringeVersaoNemConteudoDoUuid() {
        UUID nulo = new UUID(0L, 0L);
        UUID versao1 = UUID.fromString("c232ab00-9414-11ec-b3c8-9e6bdeced846");
        assertAll(
                () -> assertEquals(nulo, new OcorrenciaId(nulo).value()),
                () -> assertEquals(versao1, new OcorrenciaId(versao1).value()));
    }

    @Test
    void rejeitaValorNulo() {
        assertThrows(NullPointerException.class, () -> new OcorrenciaId(null));
    }

    @Test
    void geraIdentificadorComValorNaoNulo() {
        assertNotNull(OcorrenciaId.generate().value());
    }

    @Test
    void geraIdentificadoresDistintos() {
        assertNotEquals(OcorrenciaId.generate(), OcorrenciaId.generate());
    }

    @Test
    void comparaPorValor() {
        UUID valor = UUID.randomUUID();
        OcorrenciaId primeiro = new OcorrenciaId(valor);
        OcorrenciaId segundo = new OcorrenciaId(valor);
        OcorrenciaId outro = new OcorrenciaId(UUID.randomUUID());
        assertAll(
                () -> assertEquals(primeiro, segundo),
                () -> assertNotEquals(primeiro, outro));
    }

    @Test
    void valoresIguaisPossuemMesmoHashCode() {
        UUID valor = UUID.randomUUID();
        assertEquals(new OcorrenciaId(valor).hashCode(), new OcorrenciaId(valor).hashCode());
    }
}
