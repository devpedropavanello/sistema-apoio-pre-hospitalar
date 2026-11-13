package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import jakarta.validation.constraints.NotBlank;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.AvaliarOcorrenciaCommand;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;

public record AvaliarOcorrenciaRequest(@NotBlank String observacoes) {

    public AvaliarOcorrenciaCommand toCommand(OcorrenciaId id, AutorAvaliacao autor) {
        return new AvaliarOcorrenciaCommand(id, observacoes, autor);
    }
}
