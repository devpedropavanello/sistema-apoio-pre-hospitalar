package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaResumoResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AvaliacaoOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaInvalidaException;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository.OcorrenciaResumoProjecao;

import java.util.Objects;

public final class OcorrenciaJpaMapper {

    public Ocorrencia toDomain(OcorrenciaJpaEntity entity) {
        OcorrenciaJpaEntity entidadeValidada = Objects.requireNonNull(
                entity,
                "Entidade JPA da ocorrência não pode ser nula"
        );

        try {
            return Ocorrencia.reconstituir(
                    new OcorrenciaId(entidadeValidada.getId()),
                    entidadeValidada.getDescricao(),
                    entidadeValidada.getTelefoneContato(),
                    toLocalizacao(entidadeValidada),
                    entidadeValidada.getStatus(),
                    entidadeValidada.getRegistradaEm(),
                    toAvaliacao(entidadeValidada)
            );
        } catch (OcorrenciaInvalidaException | NullPointerException erro) {
            throw new DadosPersistidosInconsistentesException(entidadeValidada.getId(), erro);
        }
    }

    private static AvaliacaoOcorrencia toAvaliacao(OcorrenciaJpaEntity entity) {
        boolean ausente = entity.getAvaliacaoObservacoes() == null
                && entity.getAvaliadaEm() == null
                && entity.getAvaliadorIssuer() == null
                && entity.getAvaliadorSubject() == null
                && entity.getAvaliadorPapel() == null;
        if (ausente) {
            return null;
        }
        if (entity.getStatus() != StatusOcorrencia.AVALIADA
                || !"REGULADOR".equals(entity.getAvaliadorPapel())) {
            throw new DadosPersistidosInconsistentesException(entity.getId(), null);
        }

        AutorAvaliacao autor = AutorAvaliacao.create(entity.getAvaliadorIssuer(), entity.getAvaliadorSubject());
        AvaliacaoOcorrencia avaliacao = AvaliacaoOcorrencia.create(
                entity.getAvaliacaoObservacoes(), autor, entity.getAvaliadaEm());
        if (!Objects.equals(entity.getAvaliadorIssuer(), autor.issuer())
                || !Objects.equals(entity.getAvaliadorSubject(), autor.subject())
                || !Objects.equals(entity.getAvaliacaoObservacoes(), avaliacao.observacoes())
                || !Objects.equals(entity.getAvaliadaEm(), avaliacao.avaliadaEm())) {
            throw new DadosPersistidosInconsistentesException(entity.getId(), null);
        }
        return avaliacao;
    }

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
                entidadeValidada.getRegistradaEm(),
                toAvaliacaoDetalhe(entidadeValidada)
        );
    }

    private static OcorrenciaDetalheResult.Avaliacao toAvaliacaoDetalhe(OcorrenciaJpaEntity entity) {
        if (entity.getStatus() != StatusOcorrencia.AVALIADA
                || entity.getAvaliacaoObservacoes() == null
                || entity.getAvaliadaEm() == null) {
            return null;
        }
        return new OcorrenciaDetalheResult.Avaliacao(entity.getAvaliacaoObservacoes(), entity.getAvaliadaEm());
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
                ocorrenciaValidada.registradaEm(),
                null,
                null,
                null,
                null,
                null,
                localizacao.precisaoMetros().orElse(null),
                localizacao.origemCoordenadas().orElse(null),
                localizacao.origemEndereco().orElse(null),
                localizacao.enderecoConfirmado().orElse(null),
                localizacao.dispositivoNoLocal().orElse(null)
        );
    }

    private static Localizacao toLocalizacao(OcorrenciaJpaEntity entity) {
        Localizacao localizacao;
        try {
            localizacao = Localizacao.create(
                    entity.getLatitude(),
                    entity.getLongitude(),
                    entity.getEnderecoInformado(),
                    entity.getPrecisaoMetros(),
                    entity.getOrigemCoordenadas(),
                    entity.getOrigemEndereco(),
                    entity.getEnderecoConfirmado(),
                    entity.getDispositivoNoLocal()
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
