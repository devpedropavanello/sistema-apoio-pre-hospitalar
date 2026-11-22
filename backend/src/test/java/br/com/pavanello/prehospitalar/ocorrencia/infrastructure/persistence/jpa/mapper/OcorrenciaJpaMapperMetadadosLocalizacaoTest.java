package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemCoordenadas;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OrigemEndereco;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OcorrenciaJpaMapperMetadadosLocalizacaoTest {

    private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000071");
    private static final String DESCRICAO = "Descrição sintética da ocorrência";
    private static final String TELEFONE = "+5511999990000";
    private static final String ENDERECO = "Rua Sintética, 100";
    private static final Instant REGISTRADA_EM = Instant.parse("2026-01-01T12:00:00.123456Z");

    private final OcorrenciaJpaMapper mapper = new OcorrenciaJpaMapper();

    private static Ocorrencia ocorrencia(Localizacao localizacao) {
        return Ocorrencia.create(new OcorrenciaId(ID), DESCRICAO, TELEFONE, localizacao, REGISTRADA_EM);
    }

    private static OcorrenciaJpaEntity entidade(Double latitude, Double longitude, String endereco, Double precisao,
            OrigemCoordenadas origemCoordenadas, OrigemEndereco origemEndereco, Boolean confirmado,
            Boolean dispositivoNoLocal) {
        return new OcorrenciaJpaEntity(ID, DESCRICAO, TELEFONE, latitude, longitude, endereco,
                StatusOcorrencia.RECEBIDA, REGISTRADA_EM, null, null, null, null, null, precisao,
                origemCoordenadas, origemEndereco, confirmado, dispositivoNoLocal);
    }

    @Test
    void toNewEntityPreservaOsCincoMetadadosOpcionais() {
        OcorrenciaJpaEntity entity = mapper.toNewEntity(ocorrencia(Localizacao.create(-23.5, -46.6, ENDERECO, 12.5,
                OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.SUGESTAO_CORRIGIDA, false, true)));

        assertAll(
                () -> assertEquals(12.5, entity.getPrecisaoMetros()),
                () -> assertEquals(OrigemCoordenadas.DISPOSITIVO, entity.getOrigemCoordenadas()),
                () -> assertEquals(OrigemEndereco.SUGESTAO_CORRIGIDA, entity.getOrigemEndereco()),
                () -> assertEquals(Boolean.FALSE, entity.getEnderecoConfirmado()),
                () -> assertEquals(Boolean.TRUE, entity.getDispositivoNoLocal()),
                () -> assertEquals(-23.5, entity.getLatitude()),
                () -> assertEquals(-46.6, entity.getLongitude()),
                () -> assertEquals(ENDERECO, entity.getEnderecoInformado()));
    }

    @Test
    void toNewEntityPreservaPrecisaoZeroSemConverterParaNull() {
        OcorrenciaJpaEntity entity = mapper.toNewEntity(ocorrencia(Localizacao.create(0.0, 0.0, null, 0.0,
                OrigemCoordenadas.DISPOSITIVO, null, null, true)));

        assertEquals(0.0, entity.getPrecisaoMetros());
        assertEquals(0.0, entity.getLatitude());
    }

    @Test
    void toNewEntityDeixaMetadadosNulosParaLocalizacaoLegada() {
        OcorrenciaJpaEntity entity = mapper.toNewEntity(ocorrencia(Localizacao.create(1.0, 2.0, ENDERECO)));

        assertAll(
                () -> assertNull(entity.getPrecisaoMetros()),
                () -> assertNull(entity.getOrigemCoordenadas()),
                () -> assertNull(entity.getOrigemEndereco()),
                () -> assertNull(entity.getEnderecoConfirmado()),
                () -> assertNull(entity.getDispositivoNoLocal()));
    }

    @Test
    void toDomainReconstituiOsMetadadosPersistidos() {
        Ocorrencia reconstituida = mapper.toDomain(entidade(-23.5, -46.6, ENDERECO, 7.0,
                OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.MANUAL, false, true));

        assertEquals(Localizacao.create(-23.5, -46.6, ENDERECO, 7.0, OrigemCoordenadas.DISPOSITIVO,
                OrigemEndereco.MANUAL, false, true), reconstituida.localizacao());
    }

    @Test
    void toDomainNaoInfereMetadadosParaRegistrosAnteriores() {
        Localizacao localizacao = mapper.toDomain(entidade(1.0, 2.0, ENDERECO, null, null, null, null, null))
                .localizacao();

        assertAll(
                () -> assertEquals(Optional.empty(), localizacao.precisaoMetros()),
                () -> assertEquals(Optional.empty(), localizacao.origemCoordenadas()),
                () -> assertEquals(Optional.empty(), localizacao.origemEndereco()),
                () -> assertEquals(Optional.empty(), localizacao.enderecoConfirmado()),
                () -> assertEquals(Optional.empty(), localizacao.dispositivoNoLocal()));
    }

    @Test
    void toDomainDistingueFalsoDeAusente() {
        Localizacao falso = mapper.toDomain(entidade(null, null, ENDERECO, null, null, null, false, false))
                .localizacao();

        assertEquals(Optional.of(false), falso.enderecoConfirmado());
        assertEquals(Optional.of(false), falso.dispositivoNoLocal());
    }

    @Test
    void toDetalheCarregaOsMetadadosNaLocalizacaoDoResultado() {
        OcorrenciaDetalheResult detalhe = mapper.toDetalhe(entidade(1.0, 2.0, ENDERECO, 3.0,
                OrigemCoordenadas.DISPOSITIVO, OrigemEndereco.SUGESTAO, true, true));

        assertEquals(Optional.of(3.0), detalhe.localizacao().precisaoMetros());
        assertEquals(Optional.of(true), detalhe.localizacao().dispositivoNoLocal());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("combinacoesPersistidasIncoerentes")
    void naoAceitaSilenciosamenteMetadadosPersistidosIncoerentes(String nome, OcorrenciaJpaEntity entity) {
        assertThrows(DadosPersistidosInconsistentesException.class, () -> mapper.toDomain(entity));
        assertThrows(DadosPersistidosInconsistentesException.class, () -> mapper.toDetalhe(entity));
    }

    static Stream<Arguments> combinacoesPersistidasIncoerentes() {
        return Stream.of(
                Arguments.of("precisão negativa",
                        entidade(1.0, 2.0, null, -1.0, OrigemCoordenadas.DISPOSITIVO, null, null, true)),
                Arguments.of("precisão não finita",
                        entidade(1.0, 2.0, null, Double.NaN, OrigemCoordenadas.DISPOSITIVO, null, null, true)),
                Arguments.of("precisão sem origem",
                        entidade(1.0, 2.0, null, 5.0, null, null, null, null)),
                Arguments.of("origem sem coordenadas",
                        entidade(null, null, ENDERECO, null, OrigemCoordenadas.DISPOSITIVO, null, null, true)),
                Arguments.of("origem do dispositivo sem declaração",
                        entidade(1.0, 2.0, null, null, OrigemCoordenadas.DISPOSITIVO, null, null, null)),
                Arguments.of("origem do endereço sem endereço",
                        entidade(1.0, 2.0, null, null, null, OrigemEndereco.MANUAL, null, null)),
                Arguments.of("confirmação sem endereço",
                        entidade(1.0, 2.0, null, null, null, null, true, null)),
                Arguments.of("dispositivo fora do local com coordenadas",
                        entidade(1.0, 2.0, ENDERECO, null, null, null, null, false)),
                Arguments.of("origem do endereço com endereço somente de tabulação",
                        entidade(1.0, 2.0, "\t", null, null, OrigemEndereco.MANUAL, null, null)),
                Arguments.of("confirmação com endereço somente de tabulação",
                        entidade(1.0, 2.0, "\t", null, null, null, false, null)),
                Arguments.of("dispositivo fora do local com endereço somente de tabulação",
                        entidade(null, null, "\t", null, null, null, null, false)));
    }
}
