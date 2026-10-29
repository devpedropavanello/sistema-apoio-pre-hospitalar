package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.persistence.jpa.repository;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

import java.time.Instant;
import java.util.UUID;

/**
 * Projeção da listagem: apenas as colunas necessárias ao resumo. Não inclui descrição,
 * telefone nem localização.
 */
public record OcorrenciaResumoProjecao(
        UUID id,
        StatusOcorrencia status,
        Instant registradaEm
) {
}
