package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.mapper;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Ocorrencia;
import br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.entity.OcorrenciaJpaEntity;

import java.util.Objects;

public final class OcorrenciaJpaMapper {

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
}
