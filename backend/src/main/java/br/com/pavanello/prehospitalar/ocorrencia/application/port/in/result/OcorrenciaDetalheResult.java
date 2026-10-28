package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result;

import java.time.Instant;
import java.util.Objects;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.Localizacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

/**
 * Dados de leitura de uma ocorrência exatamente como persistidos. Não normaliza nem completa valores.
 */
public record OcorrenciaDetalheResult(
        OcorrenciaId id,
        String descricao,
        String telefoneContato,
        Localizacao localizacao,
        StatusOcorrencia status,
        Instant registradaEm) {

    public OcorrenciaDetalheResult {
        Objects.requireNonNull(id, "Identificador da ocorrência não pode ser nulo");
        Objects.requireNonNull(descricao, "Descrição da ocorrência não pode ser nula");
        Objects.requireNonNull(telefoneContato, "Telefone de contato da ocorrência não pode ser nulo");
        Objects.requireNonNull(localizacao, "Localização da ocorrência não pode ser nula");
        Objects.requireNonNull(status, "Status da ocorrência não pode ser nulo");
        Objects.requireNonNull(registradaEm, "Instante de registro da ocorrência não pode ser nulo");
    }
}
