package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaResumoResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.OcorrenciaResumoProjecao;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OcorrenciaJpaMapperLeituraTest {

    private static final UUID UUID_FIXO = UUID.fromString("0198a5f0-1111-7222-8333-444455556666");
    private static final String DESCRICAO = "Descrição sintética da ocorrência";
    private static final String TELEFONE = "+5511999990000";
    private static final String ENDERECO = "Rua Sintética, 100";
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");

    private final OcorrenciaJpaMapper mapper = new OcorrenciaJpaMapper();

    @Test
    void detalhePreservaTodosOsCamposPersistidos() {
        OcorrenciaJpaEntity entity = entity(-23.55052, -46.633308, ENDERECO);

        OcorrenciaDetalheResult detalhe = mapper.toDetalhe(entity);

        assertEquals(new OcorrenciaId(UUID_FIXO), detalhe.id());
        assertEquals(DESCRICAO, detalhe.descricao());
        assertEquals(TELEFONE, detalhe.telefoneContato());
        assertEquals(StatusOcorrencia.RECEBIDA, detalhe.status());
        assertEquals(REGISTRADA_EM, detalhe.registradaEm());
        assertEquals(Localizacao.create(-23.55052, -46.633308, ENDERECO), detalhe.localizacao());
    }

    @Test
    void detalheNaoAlteraDescricaoNemTelefoneJaPersistidos() {
        String descricaoComBordas = "  Descrição com bordas \n";
        OcorrenciaJpaEntity entity = new OcorrenciaJpaEntity(
                UUID_FIXO, descricaoComBordas, TELEFONE, null, null, ENDERECO,
                StatusOcorrencia.RECEBIDA, REGISTRADA_EM);

        OcorrenciaDetalheResult detalhe = mapper.toDetalhe(entity);

        assertSame(descricaoComBordas, detalhe.descricao());
        assertEquals("  Descrição com bordas \n", detalhe.descricao());
    }

    @Test
    void detalhePreservaMicrossegundosDoInstante() {
        Instant instante = Instant.parse("2026-03-04T05:06:07.654321Z");
        OcorrenciaJpaEntity entity = new OcorrenciaJpaEntity(
                UUID_FIXO, DESCRICAO, TELEFONE, null, null, ENDERECO, StatusOcorrencia.RECEBIDA, instante);

        assertEquals(instante, mapper.toDetalhe(entity).registradaEm());
        assertEquals(654_321_000, mapper.toDetalhe(entity).registradaEm().getNano());
    }

    @Test
    void detalhePreservaCoordenadasZeroSemConverterParaAusentes() {
        OcorrenciaDetalheResult detalhe = mapper.toDetalhe(entity(0.0, 0.0, null));

        assertEquals(0.0, detalhe.localizacao().latitude().orElseThrow());
        assertEquals(0.0, detalhe.localizacao().longitude().orElseThrow());
        assertTrue(detalhe.localizacao().enderecoInformado().isEmpty());
    }

    @Test
    void detalhePreservaLocalizacaoSomenteComEndereco() {
        OcorrenciaDetalheResult detalhe = mapper.toDetalhe(entity(null, null, ENDERECO));

        assertTrue(detalhe.localizacao().latitude().isEmpty());
        assertTrue(detalhe.localizacao().longitude().isEmpty());
        assertEquals(ENDERECO, detalhe.localizacao().enderecoInformado().orElseThrow());
    }

    @Test
    void detalhePreservaLocalizacaoSomenteComCoordenadas() {
        OcorrenciaDetalheResult detalhe = mapper.toDetalhe(entity(10.5, -20.5, null));

        assertEquals(10.5, detalhe.localizacao().latitude().orElseThrow());
        assertEquals(-20.5, detalhe.localizacao().longitude().orElseThrow());
        assertTrue(detalhe.localizacao().enderecoInformado().isEmpty());
    }

    @Test
    void detalheFalhaEmVezDeNormalizarEnderecoPersistidoComBordasEmBranco() {
        OcorrenciaJpaEntity entity = entity(null, null, "  " + ENDERECO + "  ");

        DadosPersistidosInconsistentesException erro = assertThrows(
                DadosPersistidosInconsistentesException.class, () -> mapper.toDetalhe(entity));

        assertEquals(UUID_FIXO, erro.getOcorrenciaId());
    }

    @Test
    void detalheFalhaQuandoCoordenadasPersistidasNaoVemEmPar() {
        OcorrenciaJpaEntity entity = entity(1.0, null, ENDERECO);

        DadosPersistidosInconsistentesException erro = assertThrows(
                DadosPersistidosInconsistentesException.class, () -> mapper.toDetalhe(entity));

        assertInstanceOf(OcorrenciaInvalidaException.class, erro.getCause());
        assertEquals(UUID_FIXO, erro.getOcorrenciaId());
    }

    @Test
    void detalheFalhaQuandoNaoHaLocalizacaoPersistida() {
        OcorrenciaJpaEntity entity = entity(null, null, null);

        DadosPersistidosInconsistentesException erro = assertThrows(
                DadosPersistidosInconsistentesException.class, () -> mapper.toDetalhe(entity));

        assertInstanceOf(OcorrenciaInvalidaException.class, erro.getCause());
    }

    @Test
    void mensagemDaFalhaNaoExpoeDescricaoTelefoneNemEndereco() {
        OcorrenciaJpaEntity entity = entity(null, null, "  " + ENDERECO + "  ");

        DadosPersistidosInconsistentesException erro = assertThrows(
                DadosPersistidosInconsistentesException.class, () -> mapper.toDetalhe(entity));

        assertTrue(erro.getMessage().contains(UUID_FIXO.toString()), erro.getMessage());
        assertFalse(erro.getMessage().contains(DESCRICAO), erro.getMessage());
        assertFalse(erro.getMessage().contains(TELEFONE), erro.getMessage());
        assertFalse(erro.getMessage().contains(ENDERECO), erro.getMessage());
    }

    @Test
    void detalheRejeitaEntidadeNula() {
        assertThrows(NullPointerException.class, () -> mapper.toDetalhe(null));
    }

    @Test
    void detalheDeOcorrenciaRecebidaNaoProjetaAvaliacao() {
        assertNull(mapper.toDetalhe(entity(null, null, ENDERECO)).avaliacao());
    }

    @Test
    void detalheDeOcorrenciaAvaliadaProjetaObservacoesEInstanteLiteralmente() {
        String observacoes = "Linha 1 com acentuação\n<b>Linha 2</b> 𝄞";
        Instant avaliadaEm = Instant.parse("2026-01-01T13:14:15.654321Z");
        OcorrenciaJpaEntity entity = avaliada(observacoes, avaliadaEm);

        OcorrenciaDetalheResult detalhe = mapper.toDetalhe(entity);

        assertEquals(StatusOcorrencia.AVALIADA, detalhe.status());
        assertSame(observacoes, detalhe.avaliacao().observacoes());
        assertEquals(avaliadaEm, detalhe.avaliacao().avaliadaEm());
        assertEquals(654_321_000, detalhe.avaliacao().avaliadaEm().getNano());
    }

    @Test
    void detalheDeOcorrenciaAvaliadaSemDadosDeAvaliacaoNaoProjetaAvaliacao() {
        assertNull(mapper.toDetalhe(avaliada(null, Instant.parse("2026-01-01T13:00:00Z"))).avaliacao());
        assertNull(mapper.toDetalhe(avaliada("Observações", null)).avaliacao());
    }

    @Test
    void detalheDeOcorrenciaRecebidaComColunasDeAvaliacaoNaoProjetaAvaliacao() {
        OcorrenciaJpaEntity entity = new OcorrenciaJpaEntity(
                UUID_FIXO, DESCRICAO, TELEFONE, null, null, ENDERECO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM,
                "Observações", Instant.parse("2026-01-01T13:00:00Z"), "issuer", "subject", "REGULADOR");

        assertNull(mapper.toDetalhe(entity).avaliacao());
    }

    @Test
    void resumoPreservaIdentificadorStatusEInstante() {
        OcorrenciaResumoProjecao projecao = new OcorrenciaResumoProjecao(
                UUID_FIXO, StatusOcorrencia.RECEBIDA, REGISTRADA_EM);

        OcorrenciaResumoResult resumo = mapper.toResumo(projecao);

        assertEquals(new OcorrenciaId(UUID_FIXO), resumo.id());
        assertEquals(StatusOcorrencia.RECEBIDA, resumo.status());
        assertEquals(REGISTRADA_EM, resumo.registradaEm());
    }

    @Test
    void resumoRejeitaProjecaoNula() {
        assertThrows(NullPointerException.class, () -> mapper.toResumo(null));
    }

    private static OcorrenciaJpaEntity avaliada(String observacoes, Instant avaliadaEm) {
        return new OcorrenciaJpaEntity(
                UUID_FIXO, DESCRICAO, TELEFONE, null, null, ENDERECO, StatusOcorrencia.AVALIADA, REGISTRADA_EM,
                observacoes, avaliadaEm, "issuer-sintetico", "subject-sintetico", "REGULADOR");
    }

    private static OcorrenciaJpaEntity entity(Double latitude, Double longitude, String endereco) {
        return new OcorrenciaJpaEntity(
                UUID_FIXO, DESCRICAO, TELEFONE, latitude, longitude, endereco,
                StatusOcorrencia.RECEBIDA, REGISTRADA_EM);
    }
}
