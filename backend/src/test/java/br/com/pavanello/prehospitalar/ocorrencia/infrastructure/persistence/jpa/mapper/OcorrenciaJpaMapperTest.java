package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OcorrenciaJpaMapperTest {

    private static final String DESCRICAO = "Descrição sintética da ocorrência";
    private static final String TELEFONE = "+5511999990000";
    private static final String ENDERECO = "Rua Sintética, 100";
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");

    private final OcorrenciaJpaMapper mapper = new OcorrenciaJpaMapper();

    @Test
    void preservaIdentificadorComoUuid() {
        UUID uuid = UUID.randomUUID();

        OcorrenciaJpaEntity entity = mapper.toNewEntity(
                ocorrencia(new OcorrenciaId(uuid), DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM)
        );

        assertEquals(uuid, entity.getId());
    }

    @Test
    void preservaDescricaoETelefoneNormalizadosPeloDominio() {
        Ocorrencia ocorrencia = Ocorrencia.create(
                OcorrenciaId.generate(),
                "  Descrição com espaços nas bordas \n",
                "  +5511999990000 ",
                Localizacao.create(null, null, ENDERECO),
                REGISTRADA_EM
        );

        OcorrenciaJpaEntity entity = mapper.toNewEntity(ocorrencia);

        assertEquals("Descrição com espaços nas bordas", entity.getDescricao());
        assertEquals("+5511999990000", entity.getTelefoneContato());
        assertSame(ocorrencia.descricao(), entity.getDescricao());
        assertSame(ocorrencia.telefoneContato(), entity.getTelefoneContato());
    }

    @Test
    void preservaStatusRecebida() {
        OcorrenciaJpaEntity entity = mapper.toNewEntity(ocorrenciaComEndereco());

        assertEquals(StatusOcorrencia.RECEBIDA, entity.getStatus());
    }

    @Test
    void preservaInstanteSemTruncarNemArredondar() {
        Instant comNanossegundos = Instant.parse("2026-01-01T12:00:00.123456789Z");

        OcorrenciaJpaEntity entity = mapper.toNewEntity(
                ocorrencia(OcorrenciaId.generate(), DESCRICAO, Localizacao.create(null, null, ENDERECO), comNanossegundos)
        );

        assertEquals(comNanossegundos, entity.getRegistradaEm());
        assertEquals(789, entity.getRegistradaEm().getNano() % 1000);
    }

    @Test
    void mapeiaLocalizacaoSomentePorEndereco() {
        OcorrenciaJpaEntity entity = mapper.toNewEntity(ocorrenciaComEndereco());

        assertEquals(ENDERECO, entity.getEnderecoInformado());
        assertNull(entity.getLatitude());
        assertNull(entity.getLongitude());
    }

    @Test
    void mapeiaLocalizacaoSomentePorCoordenadas() {
        OcorrenciaJpaEntity entity = mapper.toNewEntity(
                ocorrencia(OcorrenciaId.generate(), DESCRICAO, Localizacao.create(-23.55052, -46.633308, null), REGISTRADA_EM)
        );

        assertEquals(-23.55052, entity.getLatitude());
        assertEquals(-46.633308, entity.getLongitude());
        assertNull(entity.getEnderecoInformado());
    }

    @Test
    void mapeiaLocalizacaoComEnderecoECoordenadas() {
        OcorrenciaJpaEntity entity = mapper.toNewEntity(
                ocorrencia(OcorrenciaId.generate(), DESCRICAO, Localizacao.create(10.5, -20.5, ENDERECO), REGISTRADA_EM)
        );

        assertEquals(10.5, entity.getLatitude());
        assertEquals(-20.5, entity.getLongitude());
        assertEquals(ENDERECO, entity.getEnderecoInformado());
    }

    @Test
    void preservaCoordenadasZeroSemConverterParaNull() {
        OcorrenciaJpaEntity entity = mapper.toNewEntity(
                ocorrencia(OcorrenciaId.generate(), DESCRICAO, Localizacao.create(0.0, 0.0, null), REGISTRADA_EM)
        );

        assertNotNull(entity.getLatitude());
        assertNotNull(entity.getLongitude());
        assertEquals(0.0, entity.getLatitude());
        assertEquals(0.0, entity.getLongitude());
    }

    @Test
    void preservaZeroNegativoBitABit() {
        OcorrenciaJpaEntity entity = mapper.toNewEntity(
                ocorrencia(OcorrenciaId.generate(), DESCRICAO, Localizacao.create(-0.0, -0.0, null), REGISTRADA_EM)
        );

        assertEquals(Double.doubleToLongBits(-0.0), Double.doubleToLongBits(entity.getLatitude()));
        assertEquals(Double.doubleToLongBits(-0.0), Double.doubleToLongBits(entity.getLongitude()));
    }

    @Test
    void convertePresencaAusenciaDeOptionalParaNull() {
        OcorrenciaJpaEntity somenteEndereco = mapper.toNewEntity(ocorrenciaComEndereco());
        OcorrenciaJpaEntity somenteCoordenadas = mapper.toNewEntity(
                ocorrencia(OcorrenciaId.generate(), DESCRICAO, Localizacao.create(1.0, 2.0, null), REGISTRADA_EM)
        );

        assertNull(somenteEndereco.getLatitude());
        assertNull(somenteEndereco.getLongitude());
        assertNull(somenteCoordenadas.getEnderecoInformado());
    }

    @Test
    void preservaExtremosGeograficos() {
        OcorrenciaJpaEntity maximo = mapper.toNewEntity(
                ocorrencia(OcorrenciaId.generate(), DESCRICAO, Localizacao.create(90.0, 180.0, null), REGISTRADA_EM)
        );
        OcorrenciaJpaEntity minimo = mapper.toNewEntity(
                ocorrencia(OcorrenciaId.generate(), DESCRICAO, Localizacao.create(-90.0, -180.0, null), REGISTRADA_EM)
        );
        double quaseMaximo = Math.nextDown(90.0);
        OcorrenciaJpaEntity precisao = mapper.toNewEntity(
                ocorrencia(OcorrenciaId.generate(), DESCRICAO, Localizacao.create(quaseMaximo, -quaseMaximo, null), REGISTRADA_EM)
        );

        assertEquals(90.0, maximo.getLatitude());
        assertEquals(180.0, maximo.getLongitude());
        assertEquals(-90.0, minimo.getLatitude());
        assertEquals(-180.0, minimo.getLongitude());
        assertEquals(Double.doubleToLongBits(quaseMaximo), Double.doubleToLongBits(precisao.getLatitude()));
        assertEquals(Double.doubleToLongBits(-quaseMaximo), Double.doubleToLongBits(precisao.getLongitude()));
    }

    @Test
    void preservaCaracteresSuplementaresUnicode() {
        String emoji = "😀";
        String descricao = emoji.repeat(4000);
        String endereco = emoji.repeat(500);

        OcorrenciaJpaEntity entity = mapper.toNewEntity(
                ocorrencia(OcorrenciaId.generate(), descricao, Localizacao.create(null, null, endereco), REGISTRADA_EM)
        );

        assertEquals(descricao, entity.getDescricao());
        assertEquals(endereco, entity.getEnderecoInformado());
        assertEquals(4000, entity.getDescricao().codePointCount(0, entity.getDescricao().length()));
        assertEquals(500, entity.getEnderecoInformado().codePointCount(0, entity.getEnderecoInformado().length()));
    }

    @Test
    void naoAplicaTransformacaoAdicionalAosTextosDoDominio() {
        String descricao = "Linha 1\nLinha 2\t com   espaços internos e acentuação: ação";
        String endereco = "Av. Brasil,   s/n — Bairro \"Centro\"";
        Ocorrencia ocorrencia = ocorrencia(
                OcorrenciaId.generate(), descricao, Localizacao.create(null, null, endereco), REGISTRADA_EM
        );

        OcorrenciaJpaEntity entity = mapper.toNewEntity(ocorrencia);

        assertSame(ocorrencia.descricao(), entity.getDescricao());
        assertSame(ocorrencia.telefoneContato(), entity.getTelefoneContato());
        assertSame(ocorrencia.localizacao().enderecoInformado().orElseThrow(), entity.getEnderecoInformado());
        assertEquals(descricao, entity.getDescricao());
        assertEquals(endereco, entity.getEnderecoInformado());
    }

    @Test
    void produzEntidadeNovaACadaChamada() {
        Ocorrencia ocorrencia = ocorrenciaComEndereco();

        OcorrenciaJpaEntity primeira = mapper.toNewEntity(ocorrencia);
        OcorrenciaJpaEntity segunda = mapper.toNewEntity(ocorrencia);

        assertNotSame(primeira, segunda);
        assertTrue(primeira.isNew());
        assertTrue(segunda.isNew());
        assertEquals(primeira.getId(), segunda.getId());
    }

    @Test
    void rejeitaOcorrenciaNula() {
        NullPointerException erro = assertThrows(NullPointerException.class, () -> mapper.toNewEntity(null));

        assertEquals("Ocorrência não pode ser nula", erro.getMessage());
    }

    private static Ocorrencia ocorrenciaComEndereco() {
        return ocorrencia(OcorrenciaId.generate(), DESCRICAO, Localizacao.create(null, null, ENDERECO), REGISTRADA_EM);
    }

    private static Ocorrencia ocorrencia(OcorrenciaId id, String descricao, Localizacao localizacao, Instant registradaEm) {
        return Ocorrencia.create(id, descricao, TELEFONE, localizacao, registradaEm);
    }
}
