package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import java.time.Instant;
import java.util.UUID;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

public record OcorrenciaDetalheResponse(
        UUID id,
        StatusOcorrencia status,
        Instant registradaEm,
        String descricao,
        String telefoneContato,
        LocalizacaoResponse localizacao) {

    public static OcorrenciaDetalheResponse fromResult(OcorrenciaDetalheResult result) {
        return new OcorrenciaDetalheResponse(
                result.id().value(),
                result.status(),
                result.registradaEm(),
                result.descricao(),
                result.telefoneContato(),
                LocalizacaoResponse.fromDomain(result.localizacao()));
    }
}
