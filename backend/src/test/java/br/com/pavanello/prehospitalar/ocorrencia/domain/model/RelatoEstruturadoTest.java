package br.com.pavanello.prehospitalar.ocorrencia.domain.model;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RelatoEstruturadoTest {

    private static final OrigemInformacao ORIGEM = OrigemInformacao.ESTRUTURACAO_MANUAL;

    private static InformacaoRelatada informado(String valor) {
        return InformacaoRelatada.create(EstadoInformacao.INFORMADO, valor, ORIGEM);
    }

    @Test
    void aceitaQueixaPrincipalInformada() {
        RelatoEstruturado relato = RelatoEstruturado.create(informado("Dor no peito"));
        assertAll(
                () -> assertEquals(EstadoInformacao.INFORMADO, relato.queixaPrincipal().estado()),
                () -> assertEquals(Optional.of("Dor no peito"), relato.queixaPrincipal().valor()));
    }

    @Test
    void aceitaQueixaPrincipalNaoInformada() {
        RelatoEstruturado relato = RelatoEstruturado.create(
                InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, null));
        assertAll(
                () -> assertEquals(EstadoInformacao.NAO_INFORMADO, relato.queixaPrincipal().estado()),
                () -> assertEquals(Optional.empty(), relato.queixaPrincipal().valor()),
                () -> assertEquals(Optional.empty(), relato.queixaPrincipal().origem()));
    }

    @Test
    void aceitaQueixaPrincipalExplicitamenteDesconhecida() {
        RelatoEstruturado relato = RelatoEstruturado.create(
                InformacaoRelatada.create(EstadoInformacao.DESCONHECIDO, null, ORIGEM));
        assertAll(
                () -> assertEquals(EstadoInformacao.DESCONHECIDO, relato.queixaPrincipal().estado()),
                () -> assertEquals(Optional.empty(), relato.queixaPrincipal().valor()),
                () -> assertEquals(Optional.of(ORIGEM), relato.queixaPrincipal().origem()));
    }

    @Test
    void rejeitaQueixaPrincipalNula() {
        OcorrenciaInvalidaException e = assertThrows(OcorrenciaInvalidaException.class,
                () -> RelatoEstruturado.create(null));
        assertAll(
                () -> assertEquals("queixaPrincipal", e.getCampo()),
                () -> assertEquals("OBRIGATORIO", e.getCodigo()));
    }

    @Test
    void preservaAInformacaoRecebida() {
        InformacaoRelatada queixa = informado("Dor no peito");
        assertSame(queixa, RelatoEstruturado.create(queixa).queixaPrincipal());
    }

    @Test
    void relatosComMesmoConteudoSaoEquivalentes() {
        assertAll(
                () -> assertEquals(
                        RelatoEstruturado.create(informado(" Dor no peito ")),
                        RelatoEstruturado.create(informado("Dor no peito"))),
                () -> assertEquals(
                        RelatoEstruturado.create(informado(" Dor no peito ")).hashCode(),
                        RelatoEstruturado.create(informado("Dor no peito")).hashCode()));
    }

    @Test
    void relatosComConteudoDiferenteNaoSaoEquivalentes() {
        RelatoEstruturado base = RelatoEstruturado.create(informado("Dor no peito"));
        assertAll(
                () -> assertNotEquals(base, RelatoEstruturado.create(informado("Dor abdominal"))),
                () -> assertNotEquals(base, RelatoEstruturado.create(
                        InformacaoRelatada.create(EstadoInformacao.NAO_INFORMADO, null, null))),
                () -> assertNotEquals(base, null),
                () -> assertNotEquals(base, "Dor no peito"));
    }
}
