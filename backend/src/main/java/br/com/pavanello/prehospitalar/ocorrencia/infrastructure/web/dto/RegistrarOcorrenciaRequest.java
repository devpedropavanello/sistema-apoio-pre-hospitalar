package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;

public record RegistrarOcorrenciaRequest(
        String descricao,
        String telefoneContato,
        LocalizacaoRequest localizacao) {

    public RegistrarOcorrenciaCommand toCommand() {
        return new RegistrarOcorrenciaCommand(
                descricao,
                telefoneContato,
                localizacao == null ? null : localizacao.toInput());
    }
}
