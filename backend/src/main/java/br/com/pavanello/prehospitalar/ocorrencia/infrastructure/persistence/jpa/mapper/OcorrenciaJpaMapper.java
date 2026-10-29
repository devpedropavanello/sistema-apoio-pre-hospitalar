package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaResumoResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.OcorrenciaResumoProjecao;

import java.util.Objects;

public final class OcorrenciaJpaMapper {

    /**
     * Converte a linha persistida em resultado de leitura sem aplicar as regras de criação do agregado:
     * descrição e telefone são repassados como gravados. Falha, em vez de normalizar, quando a localização
     * persistida não é representável por {@link Localizacao} com os mesmos valores.
     */
    public OcorrenciaDetalheResult toDetalhe(OcorrenciaJpaEntity entity) {
        OcorrenciaJpaEntity entidadeValidada = Objects.requireNonNull(
                entity,
                "Entidade JPA da ocorrência não pode ser nula"
        );

        return new OcorrenciaDetalheResult(
                new OcorrenciaId(entidadeValidada.getId()),
                entidadeValidada.getDescricao(),
                entidadeValidada.getTelefoneContato(),
                toLocalizacao(entidadeValidada),
                entidadeValidada.getStatus(),
                entidadeValidada.getRegistradaEm()
        );
    }

    public OcorrenciaResumoResult toResumo(OcorrenciaResumoProjecao projecao) {
        OcorrenciaResumoProjecao projecaoValidada = Objects.requireNonNull(
                projecao,
                "Projeção de resumo da ocorrência não pode ser nula"
        );

        return new OcorrenciaResumoResult(
                new OcorrenciaId(projecaoValidada.id()),
                projecaoValidada.status(),
                projecaoValidada.registradaEm()
        );
    }

    public OcorrenciaJpaEntity toNewEntity(Ocorrencia ocorrencia) {
        Ocorrencia ocorrenciaValidada = Objects.requireNonNull(
                ocorrencia,
                "Ocorrência não pode ser nula"
        );

        Localizacao localizacao = ocorrenciaValidada.localizacao();

        return new OcorrenciaJpaEntity(
                ocorrenciaValidada.id().value(),
                ocorrenciaValidada.descricao(),
                ocorrenciaValidada.telefoneContato(),
                localizacao.latitude().orElse(null),
                localizacao.longitude().orElse(null),
                localizacao.enderecoInformado().orElse(null),
                ocorrenciaValidada.status(),
                ocorrenciaValidada.registradaEm()
        );
    }

    private static Localizacao toLocalizacao(OcorrenciaJpaEntity entity) {
        Localizacao localizacao;
        try {
            localizacao = Localizacao.create(
                    entity.getLatitude(),
                    entity.getLongitude(),
                    entity.getEnderecoInformado()
            );
        } catch (OcorrenciaInvalidaException erro) {
            throw new DadosPersistidosInconsistentesException(entity.getId(), erro);
        }

        if (!Objects.equals(entity.getEnderecoInformado(), localizacao.enderecoInformado().orElse(null))) {
            throw new DadosPersistidosInconsistentesException(entity.getId(), null);
        }
        return localizacao;
    }
}
