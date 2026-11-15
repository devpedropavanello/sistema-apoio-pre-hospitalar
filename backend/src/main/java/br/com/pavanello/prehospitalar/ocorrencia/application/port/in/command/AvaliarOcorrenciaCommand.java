package br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command;

import java.util.Objects;

import br.com.pavanello.prehospitalar.ocorrencia.domain.model.AutorAvaliacao;
import br.com.pavanello.prehospitalar.ocorrencia.domain.model.OcorrenciaId;

public record AvaliarOcorrenciaCommand(
        OcorrenciaId id,
        String observacoes,
        AutorAvaliacao autor) {

    public AvaliarOcorrenciaCommand {
        Objects.requireNonNull(id, "Identificador da ocorrência não pode ser nulo");
        Objects.requireNonNull(autor, "Autoria da avaliação não pode ser nula");
    }
}
