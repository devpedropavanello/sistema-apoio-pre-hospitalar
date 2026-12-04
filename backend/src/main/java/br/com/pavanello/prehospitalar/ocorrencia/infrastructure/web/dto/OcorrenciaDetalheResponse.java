package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.result.OcorrenciaDetalheResult;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.StatusOcorrencia;

public record OcorrenciaDetalheResponse(
        UUID id,
        StatusOcorrencia status,
        Instant registradaEm,
        String descricao,
        String telefoneContato,
        LocalizacaoResponse localizacao,
        @JsonInclude(JsonInclude.Include.NON_NULL) AvaliacaoResponse avaliacao) {

    public static OcorrenciaDetalheResponse fromResult(OcorrenciaDetalheResult result) {
        return fromResult(result, false);
    }

    public static OcorrenciaDetalheResponse fromResult(OcorrenciaDetalheResult result, boolean incluirAvaliacao) {
        return new OcorrenciaDetalheResponse(
                result.id().value(),
                result.status(),
                result.registradaEm(),
                result.descricao(),
                result.telefoneContato(),
                LocalizacaoResponse.fromDomain(result.localizacao()),
                incluirAvaliacao ? AvaliacaoResponse.fromResult(result.avaliacao()) : null);
    }

    public record AvaliacaoResponse(String observacoes, Instant avaliadaEm) {

        static AvaliacaoResponse fromResult(OcorrenciaDetalheResult.Avaliacao avaliacao) {
            if (avaliacao == null) {
                return null;
            }
            return new AvaliacaoResponse(avaliacao.observacoes(), avaliacao.avaliadaEm());
        }
    }
}
