package br.com.pavanello.prehospitalar.ocorrencia.infrastructure.web.dto;

import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.ChaveIdempotencia;
import br.com.pavanello.prehospitalar.ocorrencia.application.port.in.command.RegistrarOcorrenciaCommand;

public record RegistrarOcorrenciaRequest(
        String descricao,
        String telefoneContato,
        LocalizacaoRequest localizacao) {

    public RegistrarOcorrenciaCommand toCommand() {
        return toCommand(null);
    }

    public RegistrarOcorrenciaCommand toCommand(ChaveIdempotencia chaveIdempotencia) {
        return new RegistrarOcorrenciaCommand(
                descricao,
                telefoneContato,
                localizacao == null ? null : localizacao.toInput(),
                chaveIdempotencia);
    }
}
